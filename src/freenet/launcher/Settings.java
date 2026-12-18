package freenet.launcher;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** conf/hyphanet.conf: "key = value" lines, # starts a comment. Missing keys take the defaults. */
final class Settings {
	private final Map<String, String> values = new HashMap<String, String>();

	String fproxyUrl;
	int watchdogGrace, watchdogInterval, watchdogFailures;
	long logMaxBytes;
	int logMaxParts, logKeepDays;
	int restartDelay, restartDelayMax, restartGiveUp;
	int stopTimeout;
	List<String> jvmOptions, bridgeJvmOptions;

	static Settings load(File file) throws IOException {
		Settings s = new Settings();
		if (file.isFile()) {
			int number = 0;
			for (String line : Files.readAllLines(file.toPath(), StandardCharsets.UTF_8)) {
				number++;
				String text = line.trim();
				if (text.isEmpty() || text.startsWith("#"))
					continue;
				int eq = text.indexOf('=');
				if (eq <= 0)
					throw new IOException(file + " line " + number + ": expected key = value");
				s.values.put(text.substring(0, eq).trim(), text.substring(eq + 1).trim());
			}
		}
		s.fproxyUrl = s.string("fproxyUrl", "http://127.0.0.1:8888/");
		s.watchdogGrace = s.number("watchdogGrace", 300);
		s.watchdogInterval = Math.max(5, s.number("watchdogInterval", 60));
		s.watchdogFailures = Math.max(1, s.number("watchdogFailures", 3));
		s.logMaxBytes = Math.max(65536, s.number("logMaxBytes", 2097152));
		s.logMaxParts = Math.max(1, s.number("logMaxParts", 5));
		s.logKeepDays = Math.max(1, s.number("logKeepDays", 14));
		s.restartDelay = Math.max(1, s.number("restartDelay", 5));
		s.restartDelayMax = Math.max(s.restartDelay, s.number("restartDelayMax", 300));
		s.restartGiveUp = Math.max(1, s.number("restartGiveUp", 10));
		s.stopTimeout = Math.max(5, s.number("stopTimeout", 120));
		s.jvmOptions = split(s.string("jvmOptions", "-Xmx1536m -Djava.io.tmpdir=./tmp/"));
		s.bridgeJvmOptions = split(s.string("bridgeJvmOptions", "-Xmx64m"));
		return s;
	}

	private String string(String key, String fallback) {
		String v = values.get(key);
		return v == null || v.isEmpty() ? fallback : v;
	}

	private int number(String key, int fallback) {
		String v = values.get(key);
		if (v == null || v.isEmpty())
			return fallback;
		try {
			return Integer.parseInt(v);
		} catch (NumberFormatException e) {
			throw new IllegalArgumentException("hyphanet.conf: " + key + " must be a whole number, not \"" + v + "\"");
		}
	}

	/** Split on spaces; "double quotes" keep spaces inside one option. */
	static List<String> split(String text) {
		List<String> out = new ArrayList<String>();
		StringBuilder current = new StringBuilder();
		boolean quoted = false, any = false;
		for (char c : text.toCharArray()) {
			if (c == '"') {
				quoted = !quoted;
				any = true;
			} else if (Character.isWhitespace(c) && !quoted) {
				if (any)
					out.add(current.toString());
				current.setLength(0);
				any = false;
			} else {
				current.append(c);
				any = true;
			}
		}
		if (any)
			out.add(current.toString());
		return out;
	}
}
