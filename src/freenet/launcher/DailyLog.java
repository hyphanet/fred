package freenet.launcher;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * A log that starts a new file every day: logs/name-2026-12-18.log. When a file reaches maxBytes,
 * the day goes on in name-2026-12-18.1.log, .2.log and so on, and only the last maxParts files of a
 * day are kept. Files are never renamed, so "tail -f" and editors keep working. Files older than
 * keepDays days are deleted. Thread safe.
 */
final class DailyLog {
	private final File dir;
	private final String name;
	private final long maxBytes;
	private final int maxParts;
	private final int keepDays;
	private final Pattern pattern;

	private OutputStream out;
	private LocalDate day;
	private int part;
	private long size;

	DailyLog(File dir, String name, long maxBytes, int maxParts, int keepDays) {
		this.dir = dir;
		this.name = name;
		this.maxBytes = maxBytes;
		this.maxParts = maxParts;
		this.keepDays = keepDays;
		this.pattern = Pattern.compile(Pattern.quote(name) + "-(\\d{4}-\\d{2}-\\d{2})(?:\\.(\\d+))?\\.log");
	}

	static File file(File dir, String name, LocalDate day, int part) {
		return new File(dir, name + "-" + day + (part == 0 ? "" : "." + part) + ".log");
	}

	/** The newest file of this log, or null. */
	static File latest(File dir, String name) {
		DailyLog log = new DailyLog(dir, name, 1, 1, 1);
		File best = null;
		String bestKey = null;
		for (File f : log.files()) {
			Matcher m = log.pattern.matcher(f.getName());
			if (!m.matches())
				continue;
			String key = m.group(1) + String.format("%06d", m.group(2) == null ? 0 : Integer.parseInt(m.group(2)));
			if (bestKey == null || key.compareTo(bestKey) > 0) {
				best = f;
				bestKey = key;
			}
		}
		return best;
	}

	private List<File> files() {
		List<File> out = new ArrayList<File>();
		File[] list = dir.listFiles();
		if (list != null)
			for (File f : list)
				if (f.isFile() && pattern.matcher(f.getName()).matches())
					out.add(f);
		return out;
	}

	/** One line from the launcher itself, with time and a [launcher] mark. */
	void note(String message) {
		String time = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss").format(new Date());
		write(("[launcher " + time + "] " + message + System.lineSeparator()).getBytes(StandardCharsets.UTF_8));
	}

	/** Raw output of a process, written as it comes. */
	synchronized void write(byte[] bytes, int offset, int length) {
		try {
			open();
			out.write(bytes, offset, length);
			out.flush();
			size += length;
		} catch (IOException e) {
			System.err.println("Cannot write log in " + dir + ": " + e);
		}
	}

	void write(byte[] bytes) {
		write(bytes, 0, bytes.length);
	}

	private void open() throws IOException {
		LocalDate today = LocalDate.now();
		if (out != null && today.equals(day) && size < maxBytes)
			return;
		close();
		if (!today.equals(day)) {
			day = today;
			part = 0;
			// Go on after the last part of today, for example after a restart.
			while (file(dir, name, day, part + 1).exists())
				part++;
			prune();
		}
		File f = file(dir, name, day, part);
		if (f.length() >= maxBytes) {
			part++;
			f = file(dir, name, day, part);
			int oldest = part - maxParts + 1;
			for (int p = 0; p < oldest; p++)
				file(dir, name, day, p).delete();
		}
		if (!dir.isDirectory())
			dir.mkdirs();
		out = new FileOutputStream(f, true);
		size = f.length();
	}

	/** Delete the files older than keepDays. */
	private void prune() {
		LocalDate first = day.minusDays(keepDays - 1);
		for (File f : files()) {
			Matcher m = pattern.matcher(f.getName());
			if (m.matches() && LocalDate.parse(m.group(1)).isBefore(first))
				f.delete();
		}
	}

	synchronized void close() {
		if (out != null) {
			try {
				out.close();
			} catch (IOException e) {
				// ignore
			}
			out = null;
		}
	}
}
