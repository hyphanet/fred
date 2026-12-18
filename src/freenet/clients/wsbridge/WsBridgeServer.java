package freenet.clients.wsbridge;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.security.KeyStore;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.logging.Level;
import java.util.logging.Logger;

import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SSLContext;

/**
 * Optional WebSocket front end for the FCP server. It never touches the node: every session
 * opens its own plain FCP connection and relays messages one-to-one.
 */
public final class WsBridgeServer {
	private static final Logger LOG = Logger.getLogger(WsBridgeServer.class.getName());
	private static final String GUID = "258EAFA5-E914-47DA-95CA-C5AB0DC85B11";

	private final WsBridgeConfig cfg;
	private final byte[] tokenHash;
	private final AtomicInteger active = new AtomicInteger();
	private final Map<String, BridgeSession> sessions = new HashMap<String, BridgeSession>();
	private final SecureRandom random = new SecureRandom();
	private ServerSocket server;
	private volatile boolean stopped;

	WsBridgeServer(WsBridgeConfig cfg) {
		this.cfg = cfg;
		this.tokenHash = sha256(cfg.token.getBytes(FcpCodec.UTF8));
	}

	public static WsBridgeServer create(File configFile) throws IOException {
		return new WsBridgeServer(WsBridgeConfig.loadOrCreate(configFile));
	}

	public int port() { return server.getLocalPort(); }

	public String token() { return cfg.token; }

	public void start() throws IOException {
		InetAddress addr = InetAddress.getByName(cfg.bind);
		if (cfg.tlsKeystore.isEmpty()) {
			server = new ServerSocket(cfg.port, 50, addr);
		} else {
			try {
				KeyStore ks = KeyStore.getInstance(cfg.tlsKeystore.matches("(?i).*\\.(p12|pfx)$") ? "PKCS12" : KeyStore.getDefaultType());
				try (InputStream in = new FileInputStream(cfg.tlsKeystore)) { ks.load(in, cfg.tlsKeystorePassword.toCharArray()); }
				KeyManagerFactory kmf = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
				kmf.init(ks, cfg.tlsKeystorePassword.toCharArray());
				SSLContext ctx = SSLContext.getInstance("TLS");
				ctx.init(kmf.getKeyManagers(), null, null);
				server = ctx.getServerSocketFactory().createServerSocket(cfg.port, 50, addr);
			} catch (IOException e) {
				throw e;
			} catch (Exception e) {
				throw new IOException("TLS setup failed: " + e.getMessage(), e);
			}
		}
		Thread acceptor = new Thread(new Runnable() { public void run() { acceptLoop(); } }, "wsbridge-accept");
		acceptor.setDaemon(true);
		acceptor.start();
		Thread reaper = new Thread(new Runnable() { public void run() { reapLoop(); } }, "wsbridge-reaper");
		reaper.setDaemon(true);
		reaper.start();
	}

	public void stop() {
		stopped = true;
		try { server.close(); } catch (IOException ignored) { }
		synchronized (sessions) {
			for (BridgeSession s : sessions.values()) s.kill("bridge stopped");
			sessions.clear();
		}
	}

	private void acceptLoop() {
		while (!stopped) {
			final Socket s;
			try { s = server.accept(); } catch (IOException e) { if (!stopped) LOG.warning("accept failed: " + e); return; }
			if (active.incrementAndGet() > cfg.maxConnections) {
				active.decrementAndGet();
				try {
					s.getOutputStream().write("HTTP/1.1 503 Service Unavailable\r\nConnection: close\r\nContent-Length: 0\r\n\r\n".getBytes(FcpCodec.UTF8));
				} catch (IOException ignored) { }
				try { s.close(); } catch (IOException ignored) { }
				continue;
			}
			Thread t = new Thread(new Runnable() {
				public void run() {
					try { handle(s); } finally { active.decrementAndGet(); try { s.close(); } catch (IOException ignored) { } }
				}
			}, "wsbridge-conn");
			t.setDaemon(true);
			t.start();
		}
	}

	private void reapLoop() {
		while (!stopped) {
			try { Thread.sleep(1000); } catch (InterruptedException e) { return; }
			long now = System.currentTimeMillis();
			synchronized (sessions) {
				java.util.Iterator<BridgeSession> it = sessions.values().iterator();
				while (it.hasNext()) {
					BridgeSession b = it.next();
					if (b.expired(now)) { b.kill("expired"); it.remove(); }
				}
			}
		}
	}

	private void handle(Socket s) {
		WsConnection c = null;
		BridgeSession session = null;
		try {
			s.setSoTimeout(cfg.authTimeoutSeconds * 1000);
			s.setTcpNoDelay(true);
			InputStream in = new BufferedInputStream(s.getInputStream());
			OutputStream out = s.getOutputStream();
			if (!handshake(in, out)) return;
			c = new WsConnection(s, in, out, cfg.maxMessageBytes);

			// Login comes before anything else.
			String first = c.readText();
			if (first == null) return;
			Map<String, Object> auth;
			try { auth = Json.parseObject(first); } catch (IllegalArgumentException e) { auth = null; }
			if (auth == null || !"auth".equals(auth.get("t")) || !tokenOk(auth.get("app"))) {
				try { Thread.sleep(1000); } catch (InterruptedException ignored) { }
				c.close(WsConnection.CLOSE_UNAUTHORIZED, "unauthorized");
				LOG.warning("login refused from " + c.remote());
				return;
			}
			String wanted = auth.get("session") instanceof String ? (String) auth.get("session") : null;
			long acked = BridgeSession.num(auth.get("ack"));
			boolean resumed = false;
			if (wanted != null) {
				synchronized (sessions) { session = sessions.get(wanted); }
				if (session == null || session.isDead()) {
					c.sendText("{\"t\":\"error\",\"code\":\"unknown_session\"}");
					c.close(WsConnection.CLOSE_POLICY, "unknown session");
					return;
				}
				resumed = true;
			} else {
				byte[] raw = new byte[16];
				random.nextBytes(raw);
				StringBuilder id = new StringBuilder();
				for (byte b : raw) id.append(String.format("%02x", b));
				session = new BridgeSession(id.toString(), cfg);
				synchronized (sessions) { sessions.put(session.id, session); }
				session.start();
			}
			Map<String, Object> ready = new LinkedHashMap<String, Object>();
			ready.put("t", "ready");
			ready.put("session", session.id);
			ready.put("resumed", Boolean.valueOf(resumed));
			ready.put("lastClientId", Long.valueOf(session.lastClientId()));
			ready.put("maxMessageBytes", Long.valueOf(cfg.maxMessageBytes));
			c.sendText(Json.write(ready));
			session.attach(c, Math.max(0, acked));

			c.setReadTimeout(cfg.idleTimeoutSeconds * 1000);
			while (true) {
				String text = c.readText();
				if (text == null) break;
				Map<String, Object> f;
				try { f = Json.parseObject(text); } catch (IllegalArgumentException e) {
					c.close(WsConnection.CLOSE_POLICY, "bad json");
					break;
				}
				session.onFrame(c, f);
			}
		} catch (SocketTimeoutException e) {
			if (c != null) c.close(WsConnection.CLOSE_POLICY, "timeout");
		} catch (IOException e) {
			if (c != null) c.close(WsConnection.CLOSE_POLICY, "protocol error");
			LOG.log(Level.FINE, "connection ended: " + e);
		} finally {
			if (session != null && c != null) session.detach(c);
		}
	}

	private boolean tokenOk(Object given) {
		if (!(given instanceof String)) return false;
		// Compare fixed-length hashes in constant time so timing reveals nothing about the token.
		return MessageDigest.isEqual(tokenHash, sha256(((String) given).getBytes(FcpCodec.UTF8)));
	}

	private static byte[] sha256(byte[] b) {
		try { return MessageDigest.getInstance("SHA-256").digest(b); } catch (NoSuchAlgorithmException e) { throw new IllegalStateException(e); }
	}

	private boolean handshake(InputStream in, OutputStream out) throws IOException {
		String request = readHeader(in);
		if (request == null) { reply(out, "400 Bad Request"); return false; }
		String[] lines = request.split("\r\n");
		String[] rl = lines[0].split(" ");
		if (rl.length != 3 || !rl[0].equals("GET")) { reply(out, "405 Method Not Allowed"); return false; }
		Map<String, String> h = new HashMap<String, String>();
		for (int i = 1; i < lines.length; i++) {
			int colon = lines[i].indexOf(':');
			if (colon > 0) h.put(lines[i].substring(0, colon).trim().toLowerCase(), lines[i].substring(colon + 1).trim());
		}
		String path = rl[1].split("\\?")[0];
		if (!path.equals(cfg.path)) { reply(out, "404 Not Found"); return false; }
		String origin = h.get("origin");
		if (origin != null && !cfg.allowedOrigins.contains(origin)) {
			LOG.warning("origin refused: " + origin);
			reply(out, "403 Forbidden");
			return false;
		}
		String key = h.get("sec-websocket-key");
		String upgrade = h.get("upgrade");
		String conn = h.get("connection");
		if (key == null || upgrade == null || !upgrade.equalsIgnoreCase("websocket") || conn == null
			|| !conn.toLowerCase().contains("upgrade") || !"13".equals(h.get("sec-websocket-version"))) {
			reply(out, "400 Bad Request");
			return false;
		}
		String accept = Base64.getEncoder().encodeToString(sha1((key + GUID).getBytes(FcpCodec.UTF8)));
		out.write(("HTTP/1.1 101 Switching Protocols\r\nUpgrade: websocket\r\nConnection: Upgrade\r\nSec-WebSocket-Accept: "
			+ accept + "\r\n\r\n").getBytes(FcpCodec.UTF8));
		out.flush();
		return true;
	}

	private static byte[] sha1(byte[] b) {
		try { return MessageDigest.getInstance("SHA-1").digest(b); } catch (NoSuchAlgorithmException e) { throw new IllegalStateException(e); }
	}

	private static String readHeader(InputStream in) throws IOException {
		ByteArrayOutputStream b = new ByteArrayOutputStream();
		int c, state = 0;
		while (state < 4 && (c = in.read()) >= 0) {
			if (b.size() >= 8192) return null;
			b.write(c);
			state = (c == '\r' && (state == 0 || state == 2)) ? state + 1 : (c == '\n' && (state == 1 || state == 3)) ? state + 1 : 0;
		}
		return state == 4 ? new String(b.toByteArray(), FcpCodec.UTF8) : null;
	}

	private static void reply(OutputStream out, String status) throws IOException {
		out.write(("HTTP/1.1 " + status + "\r\nConnection: close\r\nContent-Length: 0\r\n\r\n").getBytes(FcpCodec.UTF8));
		out.flush();
	}
}
