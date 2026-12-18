package freenet.clients.wsbridge;

import java.io.ByteArrayOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.Socket;

/** One accepted WebSocket connection (RFC 6455): frame reading, fragmentation, ping/pong, close. */
final class WsConnection {
	static final int CLOSE_NORMAL = 1000;
	static final int CLOSE_POLICY = 1008;
	static final int CLOSE_TOO_BIG = 1009;
	static final int CLOSE_INTERNAL = 1011;
	static final int CLOSE_UNAUTHORIZED = 4001;

	private final Socket socket;
	private final InputStream in;
	private final OutputStream out;
	private final int maxMessageBytes;
	private volatile boolean closed;

	WsConnection(Socket socket, InputStream in, OutputStream out, int maxMessageBytes) {
		this.socket = socket;
		this.in = in;
		this.out = out;
		this.maxMessageBytes = maxMessageBytes;
	}

	String remote() { return String.valueOf(socket.getRemoteSocketAddress()); }

	boolean isClosed() { return closed; }

	void setReadTimeout(int millis) throws IOException { socket.setSoTimeout(millis); }

	/** Next complete text message, or null when the peer closed the connection. */
	String readText() throws IOException {
		ByteArrayOutputStream msg = null;
		boolean text = false;
		while (true) {
			int b0 = in.read();
			if (b0 < 0) throw new EOFException();
			int b1 = readByte();
			boolean fin = (b0 & 0x80) != 0;
			int opcode = b0 & 0x0f;
			if ((b0 & 0x70) != 0) { close(CLOSE_POLICY, "reserved bits"); return null; }
			if ((b1 & 0x80) == 0) { close(CLOSE_POLICY, "client frames must be masked"); return null; }
			long len = b1 & 0x7f;
			if (len == 126) len = (readByte() << 8) | readByte();
			else if (len == 127) {
				len = 0;
				for (int i = 0; i < 8; i++) len = (len << 8) | readByte();
				if (len < 0) { close(CLOSE_TOO_BIG, "too big"); return null; }
			}
			boolean control = opcode >= 8;
			if (control && (len > 125 || !fin)) { close(CLOSE_POLICY, "bad control frame"); return null; }
			long already = msg == null ? 0 : msg.size();
			if (len + already > maxMessageBytes) { close(CLOSE_TOO_BIG, "message too big"); return null; }
			byte[] mask = new byte[4];
			readFully(mask);
			byte[] payload = new byte[(int) len];
			readFully(payload);
			for (int i = 0; i < payload.length; i++) payload[i] ^= mask[i & 3];

			switch (opcode) {
				case 0x8:
					close(CLOSE_NORMAL, "");
					return null;
				case 0x9:
					writeFrame(0xA, payload);
					continue;
				case 0xA:
					continue;
				case 0x1:
					if (msg != null) { close(CLOSE_POLICY, "unexpected new message"); return null; }
					msg = new ByteArrayOutputStream();
					text = true;
					break;
				case 0x0:
					if (msg == null) { close(CLOSE_POLICY, "unexpected continuation"); return null; }
					break;
				default:
					close(CLOSE_POLICY, "only text frames are supported");
					return null;
			}
			msg.write(payload, 0, payload.length);
			if (fin && text) return new String(msg.toByteArray(), FcpCodec.UTF8);
		}
	}

	void sendText(String s) throws IOException {
		writeFrame(0x1, s.getBytes(FcpCodec.UTF8));
	}

	void close(int code, String reason) {
		if (closed) return;
		closed = true;
		try {
			byte[] r = reason.getBytes(FcpCodec.UTF8);
			if (r.length > 120) r = new byte[0];
			byte[] p = new byte[2 + r.length];
			p[0] = (byte) (code >> 8);
			p[1] = (byte) code;
			System.arraycopy(r, 0, p, 2, r.length);
			synchronized (out) { writeRaw(0x8, p); }
		} catch (IOException ignored) {
			// peer already gone
		}
		try { socket.close(); } catch (IOException ignored) { }
	}

	private void writeFrame(int opcode, byte[] payload) throws IOException {
		if (closed) throw new IOException("closed");
		synchronized (out) { writeRaw(opcode, payload); }
	}

	private void writeRaw(int opcode, byte[] payload) throws IOException {
		ByteArrayOutputStream h = new ByteArrayOutputStream(10);
		h.write(0x80 | opcode);
		if (payload.length < 126) h.write(payload.length);
		else if (payload.length < 65536) { h.write(126); h.write(payload.length >> 8); h.write(payload.length); }
		else {
			h.write(127);
			for (int i = 7; i >= 0; i--) h.write((int) (((long) payload.length) >> (8 * i)));
		}
		out.write(h.toByteArray());
		out.write(payload);
		out.flush();
	}

	private int readByte() throws IOException {
		int b = in.read();
		if (b < 0) throw new EOFException();
		return b;
	}

	private void readFully(byte[] buf) throws IOException {
		int off = 0;
		while (off < buf.length) {
			int r = in.read(buf, off, buf.length - off);
			if (r < 0) throw new EOFException();
			off += r;
		}
	}
}
