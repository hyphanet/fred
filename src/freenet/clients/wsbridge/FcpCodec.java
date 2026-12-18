package freenet.clients.wsbridge;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.Charset;
import java.util.LinkedHashMap;
import java.util.Map;

/** Reads and writes classic FCP text messages (Name, Key=Value lines, EndMessage or Data). */
final class FcpCodec {
	static final Charset UTF8 = Charset.forName("UTF-8");
	private static final int MAX_LINE = 64 * 1024;
	private static final int MAX_FIELDS = 512;

	static final class Message {
		final String name;
		final Map<String, String> fields;
		final byte[] data; // null when the message has no data part

		Message(String name, Map<String, String> fields, byte[] data) {
			this.name = name;
			this.fields = fields;
			this.data = data;
		}
	}

	private FcpCodec() {}

	/** Returns null on clean end of stream before a message starts. */
	static Message read(InputStream in, long maxDataBytes) throws IOException {
		String name = readLine(in);
		while (name != null && name.isEmpty()) name = readLine(in);
		if (name == null) return null;
		Map<String, String> fields = new LinkedHashMap<String, String>();
		while (true) {
			String line = readLine(in);
			if (line == null) throw new IOException("stream ended inside message");
			if (line.equals("EndMessage")) return new Message(name, fields, null);
			if (line.equals("Data")) {
				String len = fields.get("DataLength");
				if (len == null) throw new IOException("Data without DataLength");
				long n;
				try { n = Long.parseLong(len.trim()); } catch (NumberFormatException e) { throw new IOException("bad DataLength"); }
				if (n < 0 || n > maxDataBytes) throw new IOException("DataLength " + n + " exceeds limit " + maxDataBytes);
				byte[] data = new byte[(int) n];
				int off = 0;
				while (off < data.length) {
					int r = in.read(data, off, data.length - off);
					if (r < 0) throw new IOException("stream ended inside data");
					off += r;
				}
				return new Message(name, fields, data);
			}
			int eq = line.indexOf('=');
			if (eq < 0) throw new IOException("bad line: " + line);
			if (fields.size() >= MAX_FIELDS) throw new IOException("too many fields");
			fields.put(line.substring(0, eq), line.substring(eq + 1));
		}
	}

	static void write(OutputStream out, String name, Map<String, String> fields, byte[] data) throws IOException {
		StringBuilder b = new StringBuilder();
		b.append(name).append('\n');
		for (Map.Entry<String, String> e : fields.entrySet()) {
			String k = e.getKey(), v = e.getValue();
			if (k.isEmpty() || k.indexOf('=') >= 0 || k.indexOf('\n') >= 0 || v.indexOf('\n') >= 0 || name.indexOf('\n') >= 0)
				throw new IOException("illegal character in FCP message");
			b.append(k).append('=').append(v).append('\n');
		}
		b.append(data == null ? "EndMessage\n" : "Data\n");
		out.write(b.toString().getBytes(UTF8));
		if (data != null) out.write(data);
		out.flush();
	}

	private static String readLine(InputStream in) throws IOException {
		ByteArrayOutputStream b = new ByteArrayOutputStream();
		int c;
		while ((c = in.read()) >= 0) {
			if (c == '\n') return new String(b.toByteArray(), UTF8);
			if (b.size() >= MAX_LINE) throw new IOException("line too long");
			b.write(c);
		}
		return b.size() == 0 ? null : new String(b.toByteArray(), UTF8);
	}
}
