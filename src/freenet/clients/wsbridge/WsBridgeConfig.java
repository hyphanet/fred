package freenet.clients.wsbridge;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.attribute.PosixFilePermissions;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.List;
import java.util.Properties;

/**
 * Bridge settings, kept in one properties file. On first run the file is created with a random
 * token (owner-only permissions), so nothing has to be exported or copied by hand.
 */
final class WsBridgeConfig {
	String bind = "127.0.0.1";
	int port = 9482;
	String path = "/fcp";
	String fcpHost = "127.0.0.1";
	int fcpPort = 9481;
	String token;
	List<String> allowedOrigins = new ArrayList<String>();
	int maxMessageBytes = 1 << 20;
	int maxConnections = 8;
	int authTimeoutSeconds = 10;
	int idleTimeoutSeconds = 300;
	int resumeSeconds = 60;
	int maxPendingBytes = 16 << 20;
	int retryMillis = 5000;
	String tlsKeystore = "";
	String tlsKeystorePassword = "";

	boolean isLoopback() {
		return bind.equals("127.0.0.1") || bind.equals("::1") || bind.equals("localhost");
	}

	static WsBridgeConfig loadOrCreate(File file) throws IOException {
		if (!file.exists()) create(file);
		Properties p = new Properties();
		try (InputStream in = Files.newInputStream(file.toPath())) { p.load(in); }
		WsBridgeConfig c = new WsBridgeConfig();
		c.bind = p.getProperty("bind", c.bind).trim();
		c.port = intOf(p, "port", c.port, 0, 65535);
		c.path = p.getProperty("path", c.path).trim();
		c.fcpHost = p.getProperty("fcpHost", c.fcpHost).trim();
		c.fcpPort = intOf(p, "fcpPort", c.fcpPort, 1, 65535);
		c.token = p.getProperty("token", "").trim();
		for (String o : p.getProperty("allowedOrigins", "").split(",")) {
			if (!o.trim().isEmpty()) c.allowedOrigins.add(o.trim());
		}
		c.maxMessageBytes = intOf(p, "maxMessageBytes", c.maxMessageBytes, 1024, 64 << 20);
		c.maxConnections = intOf(p, "maxConnections", c.maxConnections, 1, 1024);
		c.authTimeoutSeconds = intOf(p, "authTimeoutSeconds", c.authTimeoutSeconds, 1, 120);
		c.idleTimeoutSeconds = intOf(p, "idleTimeoutSeconds", c.idleTimeoutSeconds, 10, 86400);
		c.resumeSeconds = intOf(p, "resumeSeconds", c.resumeSeconds, 0, 3600);
		c.maxPendingBytes = intOf(p, "maxPendingBytes", c.maxPendingBytes, 1 << 16, 256 << 20);
		c.retryMillis = intOf(p, "retryMillis", c.retryMillis, 500, 600000);
		c.tlsKeystore = p.getProperty("tlsKeystore", "").trim();
		c.tlsKeystorePassword = p.getProperty("tlsKeystorePassword", "");
		if (c.token.length() < 32) throw new IOException("token in " + file + " must be at least 32 characters");
		if (!c.path.startsWith("/")) throw new IOException("path must start with /");
		if (!c.isLoopback() && c.tlsKeystore.isEmpty())
			throw new IOException("bind=" + c.bind + " is not local: set tlsKeystore so connections use wss://");
		return c;
	}

	private static int intOf(Properties p, String key, int def, int min, int max) throws IOException {
		String v = p.getProperty(key);
		if (v == null || v.trim().isEmpty()) return def;
		try {
			int n = Integer.parseInt(v.trim());
			if (n < min || n > max) throw new NumberFormatException();
			return n;
		} catch (NumberFormatException e) {
			throw new IOException(key + " must be an integer from " + min + " to " + max);
		}
	}

	private static void create(File file) throws IOException {
		byte[] raw = new byte[32];
		new SecureRandom().nextBytes(raw);
		StringBuilder token = new StringBuilder();
		for (byte b : raw) token.append(String.format("%02x", b));
		String text =
			"# Hyphanet WebSocket bridge. Created automatically on first start.\n"
			+ "# Only local connections are accepted unless tlsKeystore is set.\n"
			+ "bind=127.0.0.1\n"
			+ "port=9482\n"
			+ "path=/fcp\n"
			+ "fcpHost=127.0.0.1\n"
			+ "fcpPort=9481\n"
			+ "token=" + token + "\n"
			+ "# Web pages allowed to connect, comma separated, e.g. http://127.0.0.1:8888\n"
			+ "allowedOrigins=\n"
			+ "maxMessageBytes=1048576\n"
			+ "maxConnections=8\n"
			+ "authTimeoutSeconds=10\n"
			+ "idleTimeoutSeconds=300\n"
			+ "resumeSeconds=60\n"
			+ "maxPendingBytes=16777216\n"
			+ "retryMillis=5000\n"
			+ "tlsKeystore=\n"
			+ "tlsKeystorePassword=\n";
		File parent = file.getAbsoluteFile().getParentFile();
		if (parent != null) parent.mkdirs();
		Files.createFile(file.toPath(), java.nio.file.attribute.PosixFilePermissions.asFileAttribute(
			PosixFilePermissions.fromString("rw-------")));
		try (OutputStream out = Files.newOutputStream(file.toPath())) { out.write(text.getBytes(FcpCodec.UTF8)); }
	}
}
