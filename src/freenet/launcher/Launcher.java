package freenet.launcher;

import java.io.File;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

/**
 * Starts, stops and watches the Hyphanet node without the Tanuki wrapper. The same program on every
 * system: make start calls it, and so do the installers (their menu entry "Hyphanet" runs "app").
 *
 * <pre>
 * java -jar lib/hyphanet.jar start | stop | restart | status | dump | logs [lines] | setup
 * java -jar lib/hyphanet.jar bridge-start | bridge-stop | bridge-status
 * java -jar lib/hyphanet.jar run          the supervisor in the foreground (start runs this in the background)
 * java -jar lib/hyphanet.jar app          start if needed, then open the web interface (default without arguments)
 * </pre>
 *
 * Settings: conf/hyphanet.conf. Folders: see {@link Home}.
 */
public final class Launcher {
	private static final String NODE_MAIN = "freenet.node.NodeStarter";
	private static final String BRIDGE_MAIN = "freenet.clients.wsbridge.WsBridgeMain";

	private final Home home;
	private final Settings settings;

	private Launcher(Home home, Settings settings) {
		this.home = home;
		this.settings = settings;
	}

	public static void main(String[] args) {
		String command = args.length == 0 ? "app" : args[0].toLowerCase(Locale.ROOT);
		List<String> rest = Arrays.asList(args).subList(Math.min(1, args.length), args.length);
		int code;
		try {
			Home home = Home.find();
			if (command.equals("help") || command.equals("--help") || command.equals("-h")) {
				usage();
				code = 0;
			} else {
				home.prepare();
				Launcher launcher = new Launcher(home, Settings.load(home.settingsFile()));
				code = launcher.command(command, rest);
			}
		} catch (IllegalArgumentException e) {
			System.err.println(e.getMessage());
			code = 1;
		} catch (Exception e) {
			System.err.println("Error: " + e);
			code = 1;
		}
		System.exit(code);
	}

	private static void usage() {
		System.out.println("Usage: java -jar hyphanet.jar <command>");
		System.out.println("  start | stop | restart | status   control the node in the background");
		System.out.println("  dump                              write a thread dump to the node log");
		System.out.println("  logs [lines]                      show the end of the node log (default 50 lines)");
		System.out.println("  bridge-start | bridge-stop | bridge-status   the optional WebSocket bridge");
		System.out.println("  run                               run the node in the foreground (Ctrl+C stops it)");
		System.out.println("  app                               start if needed and open the web interface");
		System.out.println("  setup                             create the folders and the settings file");
		System.out.println("Folder: " + Home.find().home);
	}

	private int command(String command, List<String> rest) throws Exception {
		Service node = node();
		Service bridge = bridge();
		if (command.equals("run"))
			return node.run();
		if (command.equals("bridge-run"))
			return bridge.run();
		if (command.equals("start"))
			return start(node, true);
		if (command.equals("stop"))
			return stop(node);
		if (command.equals("restart"))
			return restart(node);
		if (command.equals("status"))
			return status(node);
		if (command.equals("dump"))
			return dump(node);
		if (command.equals("logs"))
			return logs(node, rest.isEmpty() ? 50 : Integer.parseInt(rest.get(0)));
		if (command.equals("bridge-start"))
			return start(bridge, true);
		if (command.equals("bridge-stop"))
			return stop(bridge);
		if (command.equals("bridge-status"))
			return status(bridge);
		if (command.equals("bridge-logs"))
			return logs(bridge, rest.isEmpty() ? 50 : Integer.parseInt(rest.get(0)));
		if (command.equals("setup"))
			return setup();
		if (command.equals("app"))
			return app(node);
		throw new IllegalArgumentException("Unknown command \"" + command + "\". Run: java -jar hyphanet.jar help");
	}

	private Service node() {
		return new Service(home, settings, "node", NODE_MAIN, Arrays.asList("freenet.ini"), settings.jvmOptions, true);
	}

	private Service bridge() {
		return new Service(home, settings, "wsbridge", BRIDGE_MAIN,
			Arrays.asList(new File(home.conf, "wsbridge.conf").getPath()), settings.bridgeJvmOptions, false);
	}

	private int setup() {
		System.out.println("Hyphanet folder: " + home.home);
		System.out.println("  settings  " + home.settingsFile());
		System.out.println("  node data " + home.data);
		System.out.println("  logs      " + home.logs);
		return 0;
	}

	/** Start the launcher of this service in the background and check that it runs. */
	private int start(Service s, boolean verbose) throws IOException, InterruptedException {
		if (s.isRunning()) {
			if (verbose)
				System.out.println(s.title() + " already running (launcher pid " + s.launcherPid() + ", java pid " + s.childPid() + ")");
			return 0;
		}
		long old = s.childPid();
		if (Processes.isAlive(old)) {
			System.out.println("An earlier " + s.title().toLowerCase() + " still runs without its launcher (java pid " + old + "). Stop that process first.");
			return 1;
		}
		s.pidFile().delete();
		List<String> command = new ArrayList<String>();
		// nohup keeps the node running when the terminal is closed (Linux, BSD, macOS).
		if (!Home.isWindows() && new File("/usr/bin/nohup").canExecute())
			command.add("/usr/bin/nohup");
		command.add(Home.javaCommand());
		command.add("-Xmx64m");
		command.add("-Dhyphanet.home=" + home.home.getPath());
		command.add("-cp");
		command.add(absoluteClassPath());
		command.add(Launcher.class.getName());
		command.add(s.name.equals("node") ? "run" : "bridge-run");
		File out = new File(home.run, s.name + "-launcher.out");
		ProcessBuilder pb = new ProcessBuilder(command).directory(home.data).redirectErrorStream(true)
			.redirectOutput(ProcessBuilder.Redirect.appendTo(out));
		pb.redirectInput(ProcessBuilder.Redirect.from(nullFile()));
		Process p = pb.start();
		// Wait until the launcher runs the program, then a few seconds to catch a crash at startup.
		for (int i = 0; i < 40 && s.childPid() <= 0 && p.isAlive(); i++)
			Thread.sleep(250);
		Thread.sleep(3000);
		if (p.isAlive() && s.isRunning() && Processes.isAlive(s.childPid())) {
			if (verbose) {
				if (s.name.equals("node"))
					System.out.println("Node started (launcher pid " + Processes.pid(p) + ", java pid " + s.childPid() + "). Open " + settings.fproxyUrl);
				else
					System.out.println("Bridge started (java pid " + s.childPid() + "). Settings and token: " + new File(home.conf, "wsbridge.conf"));
			}
			return 0;
		}
		File log = DailyLog.latest(home.logs, s.name);
		System.out.println(s.title() + " failed to start. See " + (log != null ? log : out));
		return 1;
	}

	/** The class path of this JVM with absolute paths, because the launcher runs in data/. */
	private static String absoluteClassPath() {
		StringBuilder sb = new StringBuilder();
		for (String entry : System.getProperty("java.class.path").split(java.util.regex.Pattern.quote(File.pathSeparator))) {
			if (entry.isEmpty())
				continue;
			if (sb.length() > 0)
				sb.append(File.pathSeparator);
			sb.append(new File(entry).getAbsolutePath());
		}
		return sb.toString();
	}

	private static File nullFile() {
		return new File(Home.isWindows() ? "NUL" : "/dev/null");
	}

	private int stop(Service s) throws IOException, InterruptedException {
		if (!s.isRunning()) {
			System.out.println(s.title() + " not running");
			return 0;
		}
		touch(s.request("stop"));
		int wait = settings.stopTimeout + 15;
		for (int i = 0; i < wait * 2 && s.isRunning(); i++)
			Thread.sleep(500);
		if (s.isRunning()) {
			System.out.println(s.title() + " did not stop within " + wait + "s (launcher pid " + s.launcherPid() + ")");
			return 1;
		}
		s.request("stop").delete();
		System.out.println(s.title() + " stopped");
		return 0;
	}

	private int restart(Service s) throws IOException, InterruptedException {
		if (!s.isRunning())
			return start(s, true);
		long old = s.childPid();
		touch(s.request("restart"));
		int wait = settings.stopTimeout + 30;
		for (int i = 0; i < wait * 2; i++) {
			long pid = s.childPid();
			if (pid > 0 && pid != old) {
				System.out.println(s.title() + " restarted (java pid " + pid + ")");
				return 0;
			}
			if (!s.isRunning())
				break;
			Thread.sleep(500);
		}
		System.out.println(s.title() + " did not restart. See " + DailyLog.latest(home.logs, s.name));
		return 1;
	}

	private int status(Service s) {
		if (!s.isRunning()) {
			System.out.println(s.title() + " not running");
			return 3;
		}
		String line = s.title() + " running (launcher pid " + s.launcherPid() + ", java pid " + s.childPid() + ")";
		if (s.name.equals("node"))
			line += Service.answers(settings.fproxyUrl, 3000) ? ", web interface " + settings.fproxyUrl : ", web interface not answering yet";
		System.out.println(line);
		return 0;
	}

	private int dump(Service s) throws IOException, InterruptedException {
		if (!s.isRunning()) {
			System.out.println(s.title() + " not running");
			return 1;
		}
		File request = s.request("dump");
		touch(request);
		for (int i = 0; i < 20 && request.exists(); i++)
			Thread.sleep(250);
		Thread.sleep(1000);
		System.out.println("Thread dump written to " + DailyLog.latest(home.logs, s.name));
		return 0;
	}

	private int logs(Service s, int lines) throws IOException {
		File log = DailyLog.latest(home.logs, s.name);
		if (log == null) {
			System.out.println("No log yet in " + home.logs);
			return 0;
		}
		// Read only the end of the file, so a big log is not loaded at once.
		try (RandomAccessFile raf = new RandomAccessFile(log, "r")) {
			long length = raf.length();
			long from = Math.max(0, length - Math.max(1, lines) * 400L);
			byte[] bytes = new byte[(int) (length - from)];
			raf.seek(from);
			raf.readFully(bytes);
			String[] all = new String(bytes, StandardCharsets.UTF_8).split("\r?\n", -1);
			int end = all.length > 0 && all[all.length - 1].isEmpty() ? all.length - 1 : all.length;
			int first = Math.max(from > 0 ? 1 : 0, end - lines);
			System.out.println("==> " + log + " <==");
			for (int i = first; i < end; i++)
				System.out.println(all[i]);
		}
		return 0;
	}

	/** The menu entry of the installers: start the node if needed, then open the web interface. */
	private int app(Service s) throws IOException, InterruptedException {
		Splash splash = Splash.show(home);
		try {
			if (!s.isRunning() && start(s, false) != 0) {
				Splash.error(splash, "Hyphanet could not start. The log is in\n" + home.logs);
				return 1;
			}
			for (int i = 0; i < 360 && s.isRunning(); i++) {
				if (Service.answers(settings.fproxyUrl, 2000))
					break;
				Thread.sleep(500);
			}
		} finally {
			Splash.close(splash);
		}
		if (!s.isRunning()) {
			Splash.error(null, "Hyphanet stopped while starting. The log is in\n" + home.logs);
			return 1;
		}
		browse(settings.fproxyUrl);
		return 0;
	}

	static void browse(String url) {
		try {
			if (java.awt.Desktop.isDesktopSupported() && java.awt.Desktop.getDesktop().isSupported(java.awt.Desktop.Action.BROWSE)) {
				java.awt.Desktop.getDesktop().browse(new URI(url));
				return;
			}
		} catch (Exception | LinkageError e) {
			// try the system command below
		}
		String os = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
		String[] command = os.startsWith("windows") ? new String[] { "rundll32", "url.dll,FileProtocolHandler", url }
			: os.startsWith("mac") ? new String[] { "open", url } : new String[] { "xdg-open", url };
		try {
			new ProcessBuilder(command).start();
		} catch (IOException e) {
			System.out.println("Open " + url + " in your browser");
		}
	}

	private static void touch(File f) throws IOException {
		if (!f.exists() && !f.createNewFile() && !f.exists())
			throw new IOException("Cannot create " + f);
	}
}
