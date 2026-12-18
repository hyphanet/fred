package freenet.clients.wsbridge;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Minimal JSON reader/writer for the bridge frames. Supports objects, arrays, strings,
 * integers, booleans and null. Nesting depth is limited so hostile input cannot exhaust the stack.
 */
final class Json {
	private static final int MAX_DEPTH = 8;

	private final String s;
	private int pos;

	private Json(String s) { this.s = s; }

	static Object parse(String text) {
		Json p = new Json(text);
		Object v = p.value(0);
		p.skipWs();
		if (p.pos != p.s.length()) throw new IllegalArgumentException("trailing data");
		return v;
	}

	@SuppressWarnings("unchecked")
	static Map<String, Object> parseObject(String text) {
		Object v = parse(text);
		if (!(v instanceof Map)) throw new IllegalArgumentException("object expected");
		return (Map<String, Object>) v;
	}

	private void skipWs() {
		while (pos < s.length() && " \t\r\n".indexOf(s.charAt(pos)) >= 0) pos++;
	}

	private Object value(int depth) {
		if (depth > MAX_DEPTH) throw new IllegalArgumentException("too deep");
		skipWs();
		if (pos >= s.length()) throw new IllegalArgumentException("unexpected end");
		char c = s.charAt(pos);
		if (c == '{') return object(depth);
		if (c == '[') return array(depth);
		if (c == '"') return string();
		if (s.startsWith("true", pos)) { pos += 4; return Boolean.TRUE; }
		if (s.startsWith("false", pos)) { pos += 5; return Boolean.FALSE; }
		if (s.startsWith("null", pos)) { pos += 4; return null; }
		return number();
	}

	private Map<String, Object> object(int depth) {
		Map<String, Object> m = new LinkedHashMap<String, Object>();
		pos++;
		skipWs();
		if (peek() == '}') { pos++; return m; }
		while (true) {
			skipWs();
			if (peek() != '"') throw new IllegalArgumentException("key expected");
			String k = string();
			skipWs();
			expect(':');
			m.put(k, value(depth + 1));
			skipWs();
			char c = next();
			if (c == '}') return m;
			if (c != ',') throw new IllegalArgumentException("',' expected");
		}
	}

	private List<Object> array(int depth) {
		List<Object> l = new ArrayList<Object>();
		pos++;
		skipWs();
		if (peek() == ']') { pos++; return l; }
		while (true) {
			l.add(value(depth + 1));
			skipWs();
			char c = next();
			if (c == ']') return l;
			if (c != ',') throw new IllegalArgumentException("',' expected");
		}
	}

	private String string() {
		expect('"');
		StringBuilder b = new StringBuilder();
		while (true) {
			char c = next();
			if (c == '"') return b.toString();
			if (c < 0x20) throw new IllegalArgumentException("control char in string");
			if (c != '\\') { b.append(c); continue; }
			char e = next();
			switch (e) {
				case '"': b.append('"'); break;
				case '\\': b.append('\\'); break;
				case '/': b.append('/'); break;
				case 'b': b.append('\b'); break;
				case 'f': b.append('\f'); break;
				case 'n': b.append('\n'); break;
				case 'r': b.append('\r'); break;
				case 't': b.append('\t'); break;
				case 'u':
					if (pos + 4 > s.length()) throw new IllegalArgumentException("bad escape");
					b.append((char) Integer.parseInt(s.substring(pos, pos + 4), 16));
					pos += 4;
					break;
				default: throw new IllegalArgumentException("bad escape");
			}
		}
	}

	private Long number() {
		int start = pos;
		if (peek() == '-') pos++;
		while (pos < s.length() && Character.isDigit(s.charAt(pos))) pos++;
		if (start == pos || pos - start > 18) throw new IllegalArgumentException("bad number");
		return Long.valueOf(s.substring(start, pos));
	}

	private char peek() {
		if (pos >= s.length()) throw new IllegalArgumentException("unexpected end");
		return s.charAt(pos);
	}

	private char next() {
		char c = peek();
		pos++;
		return c;
	}

	private void expect(char c) {
		if (next() != c) throw new IllegalArgumentException("'" + c + "' expected");
	}

	static String write(Object v) {
		StringBuilder b = new StringBuilder();
		write(b, v);
		return b.toString();
	}

	private static void write(StringBuilder b, Object v) {
		if (v == null) b.append("null");
		else if (v instanceof String) quote(b, (String) v);
		else if (v instanceof Number || v instanceof Boolean) b.append(v);
		else if (v instanceof Map) {
			b.append('{');
			boolean first = true;
			for (Map.Entry<?, ?> e : ((Map<?, ?>) v).entrySet()) {
				if (!first) b.append(',');
				first = false;
				quote(b, String.valueOf(e.getKey()));
				b.append(':');
				write(b, e.getValue());
			}
			b.append('}');
		} else if (v instanceof List) {
			b.append('[');
			boolean first = true;
			for (Object o : (List<?>) v) {
				if (!first) b.append(',');
				first = false;
				write(b, o);
			}
			b.append(']');
		} else throw new IllegalArgumentException("unsupported type " + v.getClass());
	}

	private static void quote(StringBuilder b, String str) {
		b.append('"');
		for (int i = 0; i < str.length(); i++) {
			char c = str.charAt(i);
			switch (c) {
				case '"': b.append("\\\""); break;
				case '\\': b.append("\\\\"); break;
				case '\n': b.append("\\n"); break;
				case '\r': b.append("\\r"); break;
				case '\t': b.append("\\t"); break;
				default:
					if (c < 0x20) b.append(String.format("\\u%04x", (int) c));
					else b.append(c);
			}
		}
		b.append('"');
	}
}
