package freenet.clients.wsbridge;

import static org.junit.Assert.*;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.file.Files;
import java.security.MessageDigest;
import java.util.Base64;
import java.util.Map;
import java.util.Random;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

/** End to end: real bridge, fake FCP server that answers each message with an echo. */
public class WsBridgeServerTest {
	private ServerSocket fcp;
	private WsBridgeServer bridge;
	private File dir;
	private String token;

	@Before
	public void setUp() throws Exception {
		fcp = new ServerSocket(0, 5, java.net.InetAddress.getByName("127.0.0.1"));
		Thread t = new Thread(new Runnable() {
			public void run() {
				try {
					while (true) {
						final Socket s = fcp.accept();
						new Thread(new Runnable() { public void run() { echo(s); } }).start();
					}
				} catch (IOException ignored) { }
			}
		});
		t.setDaemon(true);
		t.start();

		dir = Files.createTempDirectory("wsbridge").toFile();
		File conf = new File(dir, "wsbridge.conf");
		WsBridgeConfig.loadOrCreate(conf); // creates the file with a token
		String text = new String(Files.readAllBytes(conf.toPath()), "UTF-8")
			.replace("port=9482", "port=0").replace("fcpPort=9481", "fcpPort=" + fcp.getLocalPort())
			.replace("allowedOrigins=", "allowedOrigins=http://ok.example")
			.replace("retryMillis=5000", "retryMillis=500").replace("resumeSeconds=60", "resumeSeconds=5");
		Files.write(conf.toPath(), text.getBytes("UTF-8"));
		bridge = WsBridgeServer.create(conf);
		bridge.start();
		token = bridge.token();
	}

	@After
	public void tearDown() throws Exception {
		bridge.stop();
		fcp.close();
	}

	/** Fake node: echoes "Name" as "Echo<Name>" with the same fields and data. */
	private static void echo(Socket s) {
		try {
			InputStream in = s.getInputStream();
			OutputStream out = s.getOutputStream();
			FcpCodec.Message m;
			while ((m = FcpCodec.read(in, 1 << 20)) != null) FcpCodec.write(out, "Echo" + m.name, m.fields, m.data);
		} catch (IOException ignored) { }
	}

	@Test
	public void configFileIsCreatedWithRandomToken() {
		assertTrue(token.length() >= 32);
		assertTrue(new File(dir, "wsbridge.conf").exists());
	}

	@Test
	public void loginThenEcho() throws Exception {
		TestClient c = TestClient.connect(bridge.port(), null);
		c.send("{\"t\":\"auth\",\"app\":\"" + token + "\"}");
		Map<String, Object> ready = Json.parseObject(c.recv());
		assertEquals("ready", ready.get("t"));
		c.send("{\"t\":\"fcp\",\"id\":1,\"name\":\"ClientHello\",\"fields\":{\"Name\":\"t\"}}");
		Map<String, Object> ack = Json.parseObject(c.recv());
		Map<String, Object> ev = Json.parseObject(c.recv());
		if (!"fcp".equals(ev.get("t"))) { Map<String, Object> x = ack; ack = ev; ev = x; }
		assertEquals("ack", ack.get("t"));
		assertEquals("EchoClientHello", ev.get("name"));
		c.send("{\"t\":\"ack\",\"n\":" + ev.get("seq") + "}");
		c.closeQuietly();
	}

	@Test
	public void wrongTokenIsClosedWith4001() throws Exception {
		TestClient c = TestClient.connect(bridge.port(), null);
		c.send("{\"t\":\"auth\",\"app\":\"nope\"}");
		assertEquals(4001, c.recvCloseCode());
	}

	@Test
	public void anythingBeforeLoginIsRefused() throws Exception {
		TestClient c = TestClient.connect(bridge.port(), null);
		c.send("{\"t\":\"fcp\",\"id\":1,\"name\":\"ClientHello\"}");
		assertEquals(4001, c.recvCloseCode());
	}

	@Test
	public void unlistedOriginGets403() throws Exception {
		try {
			TestClient.connect(bridge.port(), "http://evil.example");
			fail("handshake should fail");
		} catch (IOException e) {
			assertTrue(e.getMessage(), e.getMessage().contains("403"));
		}
	}

	@Test
	public void listedOriginIsAccepted() throws Exception {
		TestClient c = TestClient.connect(bridge.port(), "http://ok.example");
		c.closeQuietly();
	}

	@Test
	public void largeDataIsChunkedBothWays() throws Exception {
		byte[] data = new byte[100000];
		new Random(1).nextBytes(data);
		TestClient c = TestClient.connect(bridge.port(), null);
		c.send("{\"t\":\"auth\",\"app\":\"" + token + "\"}");
		c.recv();
		int chunks = (data.length + 32767) / 32768;
		c.send("{\"t\":\"fcp\",\"id\":1,\"name\":\"Put\",\"fields\":{\"Identifier\":\"x\"},\"chunks\":" + chunks + "}");
		for (int i = 0; i < chunks; i++) {
			int off = i * 32768, len = Math.min(32768, data.length - off);
			byte[] part = java.util.Arrays.copyOfRange(data, off, off + len);
			c.send("{\"t\":\"chunk\",\"id\":1,\"i\":" + i + ",\"b64\":\"" + Base64.getEncoder().encodeToString(part) + "\"}");
		}
		ByteArrayOutputStream got = new ByteArrayOutputStream();
		int expect = -1, seen = 0;
		while (expect < 0 || seen < expect) {
			Map<String, Object> f = Json.parseObject(c.recv());
			if ("fcp".equals(f.get("t"))) expect = ((Long) f.get("chunks")).intValue();
			else if ("chunk".equals(f.get("t"))) { got.write(Base64.getDecoder().decode((String) f.get("b64"))); seen++; }
		}
		assertArrayEquals(data, got.toByteArray());
		c.closeQuietly();
	}

	@Test
	public void unackedEventsAreReplayedAfterResume() throws Exception {
		TestClient c = TestClient.connect(bridge.port(), null);
		c.send("{\"t\":\"auth\",\"app\":\"" + token + "\"}");
		String session = (String) Json.parseObject(c.recv()).get("session");
		c.send("{\"t\":\"fcp\",\"id\":1,\"name\":\"Ping\",\"fields\":{}}");
		boolean got = false;
		while (!got) got = "fcp".equals(Json.parseObject(c.recv()).get("t"));
		c.closeQuietly(); // dropped without acknowledging the event

		TestClient d = TestClient.connect(bridge.port(), null);
		d.send("{\"t\":\"auth\",\"app\":\"" + token + "\",\"session\":\"" + session + "\",\"ack\":0}");
		Map<String, Object> ready = Json.parseObject(d.recv());
		assertEquals(Boolean.TRUE, ready.get("resumed"));
		assertEquals(Long.valueOf(1), ready.get("lastClientId"));
		Map<String, Object> ev = Json.parseObject(d.recv());
		assertEquals("EchoPing", ev.get("name"));
		d.closeQuietly();
	}

	@Test
	public void oversizedMessageClosesWith1009() throws Exception {
		TestClient c = TestClient.connect(bridge.port(), null);
		StringBuilder big = new StringBuilder("{\"t\":\"auth\",\"app\":\"");
		for (int i = 0; i < (1 << 20) + 10; i++) big.append('a');
		try { c.send(big.append("\"}").toString()); } catch (IOException e) { return; } // bridge already cut the connection: also correct
		assertEquals(1009, c.recvCloseCode());
	}

	// ---- minimal client ----
	static final class TestClient {
		final Socket s;
		final InputStream in;
		final OutputStream out;
		TestClient(Socket s) throws IOException { this.s = s; in = s.getInputStream(); out = s.getOutputStream(); s.setSoTimeout(8000); }

		static TestClient connect(int port, String origin) throws Exception {
			Socket s = new Socket("127.0.0.1", port);
			TestClient c = new TestClient(s);
			byte[] k = new byte[16];
			new Random().nextBytes(k);
			String key = Base64.getEncoder().encodeToString(k);
			c.out.write(("GET /fcp HTTP/1.1\r\nHost: x\r\nUpgrade: websocket\r\nConnection: Upgrade\r\nSec-WebSocket-Version: 13\r\nSec-WebSocket-Key: "
				+ key + "\r\n" + (origin != null ? "Origin: " + origin + "\r\n" : "") + "\r\n").getBytes("UTF-8"));
			StringBuilder h = new StringBuilder();
			while (!h.toString().endsWith("\r\n\r\n")) { int b = c.in.read(); if (b < 0) break; h.append((char) b); }
			String status = h.toString().split("\r\n")[0];
			if (!status.contains("101")) throw new IOException(status);
			String expect = Base64.getEncoder().encodeToString(MessageDigest.getInstance("SHA-1").digest((key + "258EAFA5-E914-47DA-95CA-C5AB0DC85B11").getBytes("UTF-8")));
			assertTrue(h.toString().contains(expect));
			return c;
		}

		void send(String text) throws IOException {
			byte[] p = text.getBytes("UTF-8");
			ByteArrayOutputStream f = new ByteArrayOutputStream();
			f.write(0x81);
			if (p.length < 126) f.write(0x80 | p.length);
			else if (p.length < 65536) { f.write(0x80 | 126); f.write(p.length >> 8); f.write(p.length); }
			else { f.write(0x80 | 127); for (int i = 7; i >= 0; i--) f.write((int) (((long) p.length) >> (8 * i))); }
			byte[] m = { 1, 2, 3, 4 };
			f.write(m);
			for (int i = 0; i < p.length; i++) f.write(p[i] ^ m[i & 3]);
			out.write(f.toByteArray());
			out.flush();
		}

		/** Returns text of the next text frame; fails on close. */
		String recv() throws IOException {
			Object o = frame();
			if (o instanceof Integer) throw new IOException("closed with " + o);
			return (String) o;
		}

		int recvCloseCode() throws IOException {
			Object o;
			try { o = frame(); } catch (IOException e) { return -1; }
			assertTrue("expected close, got " + o, o instanceof Integer);
			return (Integer) o;
		}

		private Object frame() throws IOException {
			int b0 = in.read(), b1 = in.read();
			if (b0 < 0 || b1 < 0) throw new IOException("eof");
			long len = b1 & 0x7f;
			if (len == 126) len = (in.read() << 8) | in.read();
			else if (len == 127) { len = 0; for (int i = 0; i < 8; i++) len = (len << 8) | in.read(); }
			byte[] p = new byte[(int) len];
			int off = 0;
			while (off < p.length) { int r = in.read(p, off, p.length - off); if (r < 0) throw new IOException("eof"); off += r; }
			if ((b0 & 0x0f) == 8) return p.length >= 2 ? ((p[0] & 0xff) << 8) | (p[1] & 0xff) : 1005;
			return new String(p, "UTF-8");
		}

		void closeQuietly() { try { s.close(); } catch (IOException ignored) { } }
	}
}
