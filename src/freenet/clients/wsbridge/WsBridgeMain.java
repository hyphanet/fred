package freenet.clients.wsbridge;

import java.io.File;

/**
 * Starts the optional WebSocket bridge as its own process, next to the node.
 * Usage: java -cp freenet.jar freenet.clients.wsbridge.WsBridgeMain [wsbridge.conf]
 */
public final class WsBridgeMain {
	private WsBridgeMain() {}

	public static void main(String[] args) throws Exception {
		File conf = new File(args.length > 0 ? args[0] : "wsbridge.conf");
		boolean fresh = !conf.exists();
		WsBridgeServer server = WsBridgeServer.create(conf);
		server.start();
		if (fresh) System.out.println("Created " + conf.getAbsolutePath() + " (contains the access token, owner-only).");
		System.out.println("Hyphanet WebSocket bridge listening on port " + server.port() + ". Press Ctrl+C to stop.");
		Thread.currentThread().join();
	}
}
