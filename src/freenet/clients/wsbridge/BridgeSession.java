package freenet.clients.wsbridge;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.Socket;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * One bridged FCP session: a private TCP connection to the node's FCP server plus the state needed
 * to survive a dropped WebSocket (numbered events, cumulative acks, retry, resume).
 *
 * Frames (JSON text):
 *   client -> bridge: auth, fcp{id,name,fields,chunks}, chunk{id,i,b64}, ack{n}
 *   bridge -> client: ready, fcp{seq,name,fields,chunks}, chunk{seq,i,b64}, ack{n}, error{code}
 * Acks are cumulative: ack n means "everything up to and including n arrived".
 */
final class BridgeSession {
	private static final Logger LOG = Logger.getLogger(BridgeSession.class.getName());
	private static final int CHUNK_BYTES = 32 * 1024;
	private static final int MAX_ATTEMPTS = 5;
	private static final long STALL_MILLIS = 60000;

	private static final class Pending {
		final long seq;
		final List<String> frames;
		final int bytes;
		Pending(long seq, List<String> frames, int bytes) { this.seq = seq; this.frames = frames; this.bytes = bytes; }
	}

	final String id;
	private final WsBridgeConfig cfg;
	private final Socket upstream;
	private final OutputStream upOut;
	private final Object lock = new Object();

	// guarded by lock
	private final LinkedHashMap<Long, Pending> pending = new LinkedHashMap<Long, Pending>();
	private long pendingBytes;
	private long nextSeq = 1;
	private long sentSeq;          // highest seq written to the current connection
	private int attempts;
	private long lastSendAt;
	private WsConnection conn;
	private long detachedAt = System.currentTimeMillis();
	private boolean dead;
	private long lastClientId;     // highest client message id forwarded to FCP
	private long upId = -1;        // client message being assembled
	private String upName;
	private Map<String, String> upFields;
	private int upChunks;
	private int upNext;
	private java.io.ByteArrayOutputStream upData;
	private long ackToSend;        // pending cumulative ack for the client

	BridgeSession(String id, WsBridgeConfig cfg) throws IOException {
		this.id = id;
		this.cfg = cfg;
		this.upstream = new Socket(cfg.fcpHost, cfg.fcpPort);
		this.upOut = upstream.getOutputStream();
	}

	void start() {
		Thread r = new Thread(new Runnable() { public void run() { readUpstream(); } }, "wsbridge-fcp-" + id.substring(0, 6));
		r.setDaemon(true);
		r.start();
		Thread s = new Thread(new Runnable() { public void run() { sendLoop(); } }, "wsbridge-send-" + id.substring(0, 6));
		s.setDaemon(true);
		s.start();
	}

	long lastClientId() { synchronized (lock) { return lastClientId; } }

	/** Attach a (new or resumed) connection and replay every unacknowledged event. */
	void attach(WsConnection c, long ackedUpTo) {
		WsConnection old;
		synchronized (lock) {
			old = conn;
			conn = c;
			dropAcked(ackedUpTo);
			sentSeq = 0;
			attempts = 0;
			lock.notifyAll();
		}
		if (old != null && old != c) old.close(WsConnection.CLOSE_POLICY, "session taken over");
	}

	void detach(WsConnection c) {
		synchronized (lock) {
			if (conn == c) { conn = null; detachedAt = System.currentTimeMillis(); }
		}
	}

	boolean expired(long now) {
		synchronized (lock) {
			return dead || (conn == null && now - detachedAt >= cfg.resumeSeconds * 1000L);
		}
	}

	boolean isDead() { synchronized (lock) { return dead; } }

	void kill(String why) {
		WsConnection c;
		synchronized (lock) {
			if (dead) return;
			dead = true;
			c = conn;
			conn = null;
			pending.clear();
			lock.notifyAll();
		}
		LOG.fine("session " + id + " closed: " + why);
		try { upstream.close(); } catch (IOException ignored) { }
		if (c != null) c.close(WsConnection.CLOSE_INTERNAL, why);
	}

	/** Handle one frame from the client (after auth). Returns false when the connection must close. */
	void onFrame(WsConnection c, Map<String, Object> f) throws IOException {
		Object t = f.get("t");
		if ("ack".equals(t)) {
			synchronized (lock) { dropAcked(num(f.get("n"))); lock.notifyAll(); }
		} else if ("fcp".equals(t)) {
			beginClientMessage(f);
		} else if ("chunk".equals(t)) {
			clientChunk(f);
		} else {
			throw new IOException("unknown frame type");
		}
	}

	// ---- client -> FCP ----

	@SuppressWarnings("unchecked")
	private void beginClientMessage(Map<String, Object> f) throws IOException {
		long id = num(f.get("id"));
		Object name = f.get("name");
		if (!(name instanceof String) || id < 1) throw new IOException("bad fcp frame");
		Map<String, String> fields = new LinkedHashMap<String, String>();
		Object fo = f.get("fields");
		if (fo instanceof Map) {
			for (Map.Entry<String, Object> e : ((Map<String, Object>) fo).entrySet()) {
				if (!(e.getValue() instanceof String) && !(e.getValue() instanceof Number) && !(e.getValue() instanceof Boolean))
					throw new IOException("field values must be strings");
				fields.put(e.getKey(), String.valueOf(e.getValue()));
			}
		}
		int chunks = (int) Math.max(0, Math.min(num(f.get("chunks")), Integer.MAX_VALUE));
		synchronized (lock) {
			if (id <= lastClientId) { upId = -1; ackToSend = lastClientId; lock.notifyAll(); upSkip = id; return; }
			if (id != lastClientId + 1) throw new IOException("client ids must be sequential");
			if (upId != -1) throw new IOException("previous message incomplete");
			if (chunks == 0) {
				writeUpstream((String) name, fields, null);
				lastClientId = id;
				ackToSend = id;
				lock.notifyAll();
				return;
			}
			upId = id;
			upName = (String) name;
			upFields = fields;
			upChunks = chunks;
			upNext = 0;
			upData = new java.io.ByteArrayOutputStream();
		}
	}

	private long upSkip = -1;

	private void clientChunk(Map<String, Object> f) throws IOException {
		long id = num(f.get("id"));
		synchronized (lock) {
			if (id == upSkip) return;               // duplicate of a message already forwarded
			if (id != upId || num(f.get("i")) != upNext) throw new IOException("unexpected chunk");
			Object b = f.get("b64");
			if (!(b instanceof String)) throw new IOException("bad chunk");
			byte[] part = Base64.getDecoder().decode((String) b);
			if (upData.size() + (long) part.length > cfg.maxPendingBytes) throw new IOException("upload too large for one message");
			upData.write(part, 0, part.length);
			upNext++;
			if (upNext == upChunks) {
				byte[] data = upData.toByteArray();
				upFields.put("DataLength", Integer.toString(data.length));
				writeUpstream(upName, upFields, data);
				lastClientId = id;
				ackToSend = id;
				upId = -1;
				upData = null;
				lock.notifyAll();
			}
		}
	}

	private void writeUpstream(String name, Map<String, String> fields, byte[] data) throws IOException {
		FcpCodec.write(upOut, name, fields, data);
	}

	// ---- FCP -> client ----

	private void readUpstream() {
		try {
			InputStream in = upstream.getInputStream();
			while (true) {
				FcpCodec.Message m = FcpCodec.read(in, cfg.maxPendingBytes);
				if (m == null) break;
				enqueue(m);
			}
			kill("FCP connection closed");
		} catch (IOException e) {
			kill(isDead() ? "closed" : "FCP error: " + e.getMessage());
		}
	}

	private void enqueue(FcpCodec.Message m) throws IOException {
		List<String> frames = new ArrayList<String>();
		int bytes = 0;
		Map<String, Object> head = new LinkedHashMap<String, Object>();
		head.put("t", "fcp");
		head.put("seq", Long.valueOf(0)); // patched below once the seq is known
		head.put("name", m.name);
		head.put("fields", new LinkedHashMap<String, Object>(m.fields));
		int chunks = m.data == null ? 0 : Math.max(1, (m.data.length + CHUNK_BYTES - 1) / CHUNK_BYTES);
		if (chunks > 0) head.put("chunks", Long.valueOf(chunks));
		synchronized (lock) {
			long deadline = System.currentTimeMillis() + STALL_MILLIS;
			long size = m.data == null ? 0 : m.data.length;
			while (!dead && !pending.isEmpty() && pendingBytes + size > cfg.maxPendingBytes) {
				long left = deadline - System.currentTimeMillis();
				if (left <= 0) throw new IOException("client stopped acknowledging events");
				try { lock.wait(left); } catch (InterruptedException e) { throw new IOException("interrupted"); }
			}
			if (dead) return;
			long seq = nextSeq++;
			head.put("seq", Long.valueOf(seq));
			String h = Json.write(head);
			frames.add(h);
			bytes += h.length();
			for (int i = 0; i < chunks; i++) {
				int off = i * CHUNK_BYTES;
				int len = Math.min(CHUNK_BYTES, m.data.length - off);
				Map<String, Object> c = new LinkedHashMap<String, Object>();
				c.put("t", "chunk");
				c.put("seq", Long.valueOf(seq));
				c.put("i", Long.valueOf(i));
				c.put("b64", Base64.getEncoder().encodeToString(java.util.Arrays.copyOfRange(m.data, off, off + len)));
				String cf = Json.write(c);
				frames.add(cf);
				bytes += cf.length();
			}
			pending.put(seq, new Pending(seq, frames, bytes));
			pendingBytes += bytes;
			lock.notifyAll();
		}
	}

	private void dropAcked(long upTo) {
		java.util.Iterator<Pending> it = pending.values().iterator();
		while (it.hasNext()) {
			Pending p = it.next();
			if (p.seq > upTo) break;
			pendingBytes -= p.bytes;
			it.remove();
		}
	}

	/** Single writer per session: sends new events, client acks, and retries stale ones. */
	private void sendLoop() {
		while (true) {
			List<String> out = new ArrayList<String>();
			WsConnection c;
			long upTo = 0;
			long ack = 0;
			synchronized (lock) {
				while (true) {
					if (dead) return;
					long now = System.currentTimeMillis();
					c = conn;
					if (c != null) {
						boolean retry = sentSeq > 0 && !pending.isEmpty() && now - lastSendAt >= cfg.retryMillis
							&& pending.values().iterator().next().seq <= sentSeq;
						if (retry) {
							if (++attempts > MAX_ATTEMPTS) {
								// connection is not delivering; let the client resume on a new one
								WsConnection bad = c;
								conn = null;
								detachedAt = now;
								lock.notifyAll();
								new Thread(() -> bad.close(WsConnection.CLOSE_POLICY, "no acknowledgements")).start();
								continue;
							}
							sentSeq = 0;
						}
						for (Pending p : pending.values()) {
							if (p.seq > sentSeq) { out.addAll(p.frames); upTo = p.seq; }
						}
						ack = ackToSend;
						if (!out.isEmpty() || ack > 0) break;
					}
					try { lock.wait(Math.max(200, Math.min(cfg.retryMillis, 1000))); } catch (InterruptedException e) { return; }
				}
				if (!out.isEmpty()) { sentSeq = upTo; lastSendAt = System.currentTimeMillis(); }
				ackToSend = 0;
			}
			try {
				if (ack > 0) c.sendText("{\"t\":\"ack\",\"n\":" + ack + "}");
				for (String s : out) c.sendText(s);
			} catch (IOException e) {
				detach(c);
				c.close(WsConnection.CLOSE_INTERNAL, "write failed");
			}
		}
	}

	static long num(Object o) {
		if (o instanceof Number) return ((Number) o).longValue();
		return -1;
	}
}
