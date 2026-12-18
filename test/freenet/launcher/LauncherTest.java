package freenet.launcher;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.time.LocalDate;
import java.util.Arrays;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public class LauncherTest {
	@Rule
	public TemporaryFolder tmp = new TemporaryFolder();

	@Test
	public void dailyLogStartsNewPartsAndKeepsOnlyTheLastOnes() throws Exception {
		File dir = tmp.newFolder("logs");
		DailyLog log = new DailyLog(dir, "node", 65536, 2, 14);
		byte[] line = new byte[40000];
		Arrays.fill(line, (byte) 'x');
		for (int i = 0; i < 6; i++)
			log.write(line);
		log.close();
		LocalDate today = LocalDate.now();
		assertFalse(DailyLog.file(dir, "node", today, 0).exists());
		assertTrue(DailyLog.file(dir, "node", today, 2).exists());
		assertEquals(DailyLog.file(dir, "node", today, 2), DailyLog.latest(dir, "node"));
	}

	@Test
	public void dailyLogDeletesOldDays() throws Exception {
		File dir = tmp.newFolder("logs");
		File old = DailyLog.file(dir, "node", LocalDate.now().minusDays(20), 0);
		File recent = DailyLog.file(dir, "node", LocalDate.now().minusDays(3), 0);
		File other = new File(dir, "freenet-latest.log");
		for (File f : new File[] { old, recent, other })
			Files.write(f.toPath(), "x".getBytes(StandardCharsets.UTF_8));
		DailyLog log = new DailyLog(dir, "node", 65536, 5, 14);
		log.note("hello");
		log.close();
		assertFalse(old.exists());
		assertTrue(recent.exists());
		assertTrue(other.exists());
	}

	@Test
	public void settingsReadTheFileAndKeepDefaults() throws Exception {
		File conf = tmp.newFile("hyphanet.conf");
		Files.write(conf.toPath(), "# comment\nwatchdogGrace = 0\njvmOptions = -Xmx1g \"-Dname=a b\"\n".getBytes(StandardCharsets.UTF_8));
		Settings s = Settings.load(conf);
		assertEquals(0, s.watchdogGrace);
		assertEquals(60, s.watchdogInterval);
		assertEquals("http://127.0.0.1:8888/", s.fproxyUrl);
		assertEquals(Arrays.asList("-Xmx1g", "-Dname=a b"), s.jvmOptions);
	}
}
