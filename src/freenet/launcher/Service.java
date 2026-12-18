package freenet.launcher;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.RandomAccessFile;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.channels.OverlappingFileLockException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/**
 * Runs one Java program (the node or the WebSocket bridge) and starts it again when it stops.
 * This replaces the Tanuki wrapper: exit code 100 means "restart me" (2 seconds), any other non-zero
 * code is a crash (5 seconds, doubled up to 5 minutes, give up after 10 quick crashes), 0 ends.
 * Its output goes to a {@link DailyLog}. For the node a watchdog checks the web interface.
 *
 * Other launcher commands talk to it through files in run/: name.stop, name.restart, name.dump.
 * name.lock is locked while it runs, so a crash of the launcher never leaves a stale "running".
 */
final class Service {
	static final int EXIT_RESTART = 100;

	final String name;
	final String mainClass;
	final List<String> args;
	final List<String> jvmOptions;
	final boolean watchdog;
	final Home home;
	final Settings settings;
	final DailyLog log;

	private volatile Process child;
	private volatile boolean stopping;
	private final CountDownLatch finished = new CountDownLatch(1);

	Service(Home home, Settings settings, String name, String mainClass, List<String> args, List<String> jvmOptions, boolean watchdog) {
		this.home = home;
		this.settings = settings;
		this.name = name;
		this.mainClass = mainClass;
		this.args = args;
		this.jvmOptions = jvmOptions;
		this.watchdog = watchdog;
		this.log = new DailyLog(home.logs, name, settings.logMaxBytes, settings.logMaxParts, settings.logKeepDays);
	}

	File request(String what) {
		return new File(home.run, name + "." + what);
	}

	File pidFile() {
		return new File(home.run, name + ".pid");
	}

	File launcherPidFile() {
		return new File(home.run, name + "-launcher.pid");
	}

	long launcherPid() {
		try {
			return Long.parseLong(new String(Files.readAllBytes(launcherPidFile().toPath()), StandardCharsets.UTF_8).trim());
		} catch (IOException | NumberFormatException e) {
			return -1;
		}
	}

	File lockFile() {
		return new File(home.run, name + ".lock");
	}

	/** True while a launcher runs this service (its lock is taken). */
	boolean isRunning() {
		File f = lockFile();
		if (!f.exists())
			return false;
		try (RandomAccessFile raf = new RandomAccessFile(f, "rw"); FileChannel ch = raf.getChannel()) {
			FileLock lock = ch.tryLock();
			if (lock == null)
				return true;
			lock.release();
			return false;
		} catch (OverlappingFileLockException e) {
			return true;
		} catch (IOException e) {
			return false;
		}
	}

	long childPid() {
		try {
			return Long.parseLong(new String(Files.readAllBytes(pidFile().toPath()), StandardCharsets.UTF_8).trim());
		} catch (IOException | NumberFormatException e) {
			return -1;
		}
	}

	/** Run in the foreground until stopped. Returns the exit code for the launcher. */
	int run() throws IOException, InterruptedException {
		home.prepare();
		try (RandomAccessFile raf = new RandomAccessFile(lockFile(), "rw"); FileChannel ch = raf.getChannel()) {
			FileLock lock = ch.tryLock();
			if (lock == null) {
				System.out.println(title() + " is already running");
				return 1;
			}
			Runtime.getRuntime().addShutdownHook(new Thread(new Runnable() {
				@Override
				public void run() {
					stopping = true;
					Process p = child;
					if (p != null)
						p.destroy();
					try {
						finished.await(settings.stopTimeout + 10, TimeUnit.SECONDS);
					} catch (InterruptedException e) {
						// exit
					}
				}
			}, "launcher-shutdown"));
			Files.write(launcherPidFile().toPath(), Long.toString(Processes.currentPid()).getBytes(StandardCharsets.UTF_8));
			try {
				return loop();
			} finally {
				pidFile().delete();
				launcherPidFile().delete();
				lock.release();
				log.close();
				finished.countDown();
			}
		}
	}

	private int loop() throws IOException, InterruptedException {
		for (String what : new String[] { "stop", "restart", "dump" })
			request(what).delete();
		log.note(title() + " launcher started (pid " + Processes.currentPid() + ", Java " + System.getProperty("java.version") + ", home " + home.home + ")");
		int quick = 0;
		int delay = settings.restartDelay;
		while (!stopping) {
			long started = System.currentTimeMillis();
			Process p = startChild();
			long pid = Processes.pid(p);
			Files.write(pidFile().toPath(), Long.toString(pid).getBytes(StandardCharsets.UTF_8));
			log.note(title() + " started (pid " + pid + ")");
			Thread watcher = watchdog && settings.watchdogGrace > 0 ? startWatchdog(p, pid) : null;
			boolean restartAsked = waitForChild(p, pid);
			if (watcher != null)
				watcher.interrupt();
			int code = p.exitValue();
			pidFile().delete();
			if (stopping || request("stop").exists()) {
				log.note(title() + " stopped (code " + code + ")");
				break;
			}
			if (restartAsked) {
				log.note(title() + " restarting as asked");
				quick = 0;
				delay = settings.restartDelay;
				continue;
			}
			if (code == 0) {
				log.note(title() + " exited normally (code 0), not restarting");
				break;
			}
			if (code == EXIT_RESTART) {
				log.note(title() + " asked for a restart (code 100)");
				quick = 0;
				delay = settings.restartDelay;
				if (pause(2))
					break;
				continue;
			}
			long ran = (System.currentTimeMillis() - started) / 1000;
			if (ran < 120) {
				quick++;
			} else {
				quick = 0;
				delay = settings.restartDelay;
			}
			if (quick >= settings.restartGiveUp) {
				log.note(title() + " keeps failing at startup (" + quick + " times), giving up. Fix the problem above, then start again.");
				return 2;
			}
			log.note(title() + " exited with code " + code + " after " + ran + "s, restarting in " + delay + "s");
			if (pause(delay))
				break;
			delay = Math.min(delay * 2, settings.restartDelayMax);
		}
		for (String what : new String[] { "stop", "restart", "dump" })
			request(what).delete();
		log.note(title() + " launcher stopped");
		return 0;
	}

	String title() {
		return name.equals("node") ? "Node" : "Bridge";
	}

	private Process startChild() throws IOException {
		List<String> command = new ArrayList<String>();
		command.add(Home.javaCommand());
		command.addAll(jvmOptions);
		command.add("-cp");
		command.add(home.classPath());
		command.add(mainClass);
		command.addAll(args);
		ProcessBuilder pb = new ProcessBuilder(command).directory(home.data).redirectErrorStream(true);
		Map<String, String> env = pb.environment();
		env.put("HY_SUPERVISED", "1");
		env.put("HY_LOG_DIR", home.logs.getPath());
		final Process p = pb.start();
		p.getOutputStream().close();
		Thread pump = new Thread(new Runnable() {
			@Override
			public void run() {
				byte[] buffer = new byte[8192];
				try (InputStream in = p.getInputStream()) {
					int n;
					while ((n = in.read(buffer)) > 0)
						log.write(buffer, 0, n);
				} catch (IOException e) {
					// child ended
				}
			}
		}, name + "-output");
		pump.setDaemon(true);
		pump.start();
		return p;
	}

	/** Wait for the child, handling the request files. Returns true when a restart was asked. */
	private boolean waitForChild(Process p, long pid) throws InterruptedException {
		child = p;
		try {
			while (!p.waitFor(1, TimeUnit.SECONDS)) {
				if (request("dump").delete()) {
					log.note("thread dump of " + title().toLowerCase() + " (pid " + pid + ")");
					String text = Processes.threadDump(pid);
					if (text != null)
						log.write(text.getBytes(StandardCharsets.UTF_8));
				}
				boolean stop = stopping || request("stop").exists();
				boolean restart = request("restart").delete();
				if (stop || restart) {
					log.note(stop ? "stopping " + title().toLowerCase() : "restarting " + title().toLowerCase());
					end(p);
					return restart && !stop;
				}
			}
			return false;
		} finally {
			child = null;
		}
	}

	/** Ask the child to stop (it parks the node), kill it after stopTimeout. */
	private void end(Process p) throws InterruptedException {
		p.destroy();
		if (!p.waitFor(settings.stopTimeout, TimeUnit.SECONDS)) {
			log.note(title() + " did not stop within " + settings.stopTimeout + "s, killing it");
			p.destroyForcibly();
			p.waitFor();
		}
	}

	/** Sleep, but wake up for a stop request. Returns true when a stop was asked. */
	private boolean pause(int seconds) throws InterruptedException {
		for (int i = 0; i < seconds * 2; i++) {
			if (stopping || request("stop").exists())
				return true;
			Thread.sleep(500);
		}
		return stopping || request("stop").exists();
	}

	private Thread startWatchdog(final Process p, final long pid) {
		Thread t = new Thread(new Runnable() {
			@Override
			public void run() {
				try {
					Thread.sleep(settings.watchdogGrace * 1000L);
					int fails = 0;
					while (p.isAlive()) {
						if (answers(settings.fproxyUrl, 20000)) {
							fails = 0;
						} else if (++fails >= settings.watchdogFailures) {
							log.note("watchdog: no answer from " + settings.fproxyUrl + " " + fails + " times, thread dump then kill");
							String text = Processes.threadDump(pid);
							if (text != null)
								log.write(text.getBytes(StandardCharsets.UTF_8));
							Thread.sleep(3000);
							p.destroyForcibly();
							return;
						}
						Thread.sleep(settings.watchdogInterval * 1000L);
					}
				} catch (InterruptedException e) {
					// child ended
				}
			}
		}, name + "-watchdog");
		t.setDaemon(true);
		t.start();
		return t;
	}

	/** True when the web interface answers with any HTTP status below 500. */
	static boolean answers(String url, int timeoutMillis) {
		HttpURLConnection c = null;
		try {
			c = (HttpURLConnection) new URL(url).openConnection();
			c.setConnectTimeout(timeoutMillis);
			c.setReadTimeout(timeoutMillis);
			c.setInstanceFollowRedirects(false);
			return c.getResponseCode() < 500;
		} catch (IOException | RuntimeException e) {
			return false;
		} finally {
			if (c != null)
				c.disconnect();
		}
	}
}
