package freenet.launcher;

import java.io.File;
import java.lang.reflect.Method;

/**
 * Process ids and signals. Uses the Java 9+ process API through reflection, so that fred itself
 * still compiles for Java 8; the launcher needs Java 17 or newer to run.
 */
final class Processes {
	private Processes() {}

	static long pid(Process p) {
		try {
			return ((Long) Process.class.getMethod("pid").invoke(p)).longValue();
		} catch (ReflectiveOperationException | RuntimeException e) {
			return -1;
		}
	}

	static long currentPid() {
		try {
			Class<?> handle = Class.forName("java.lang.ProcessHandle");
			Object current = handle.getMethod("current").invoke(null);
			return ((Long) handle.getMethod("pid").invoke(current)).longValue();
		} catch (ReflectiveOperationException | RuntimeException e) {
			return -1;
		}
	}

	static boolean isAlive(long pid) {
		if (pid <= 0)
			return false;
		try {
			Class<?> handle = Class.forName("java.lang.ProcessHandle");
			Method of = handle.getMethod("of", long.class);
			Object optional = of.invoke(null, pid);
			Object present = optional.getClass().getMethod("isPresent").invoke(optional);
			if (!((Boolean) present).booleanValue())
				return false;
			Object h = optional.getClass().getMethod("get").invoke(optional);
			return ((Boolean) handle.getMethod("isAlive").invoke(h)).booleanValue();
		} catch (ReflectiveOperationException | RuntimeException e) {
			return false;
		}
	}

	/**
	 * Ask the JVM with this pid for a thread dump. It goes to the standard output of that JVM, which
	 * the launcher writes to the node log. On Windows there is no SIGQUIT, so jcmd is used and its
	 * output is returned instead.
	 */
	static String threadDump(long pid) {
		if (pid <= 0)
			return null;
		try {
			if (!Home.isWindows()) {
				new ProcessBuilder("kill", "-QUIT", Long.toString(pid)).inheritIO().start().waitFor();
				return null;
			}
			File jcmd = new File(new File(System.getProperty("java.home"), "bin"), "jcmd.exe");
			if (!jcmd.isFile())
				return "No thread dump: jcmd.exe is missing in " + jcmd.getParent();
			Process p = new ProcessBuilder(jcmd.getPath(), Long.toString(pid), "Thread.print").redirectErrorStream(true).start();
			java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
			byte[] buffer = new byte[8192];
			int n;
			while ((n = p.getInputStream().read(buffer)) > 0)
				out.write(buffer, 0, n);
			p.waitFor();
			return out.toString("UTF-8");
		} catch (Exception e) {
			return "No thread dump: " + e;
		}
	}
}
