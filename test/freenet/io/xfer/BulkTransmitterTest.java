package freenet.io.xfer;

import static org.junit.Assert.assertTrue;
import static org.mockito.Mockito.mock;

import org.junit.Test;

import freenet.io.comm.AsyncMessageCallback;
import freenet.io.comm.ByteCounter;
import freenet.io.comm.Message;
import freenet.io.comm.MessageCore;
import freenet.node.MessageItem;
import freenet.node.NullBasePeerNode;
import freenet.support.PooledExecutor;
import freenet.support.io.ByteArrayRandomAccessBuffer;

public class BulkTransmitterTest {
	@Test(timeout = 5000)
	public void completionBeforeFinalWait() throws Exception {
		// Deliver completion synchronously as the last packet is marked queued.
		MessageCore core = new MessageCore(new PooledExecutor() {
			@Override public void execute(Runnable job) { job.run(); }
		});
		NullBasePeerNode peer = new NullBasePeerNode() {
			@Override public MessageItem sendAsync(Message msg, AsyncMessageCallback cb, ByteCounter ctr) {
				cb.acknowledged();
				return null;
			}
		};
		PartiallyReceivedBulk file = new PartiallyReceivedBulk(core, 1, 1, new ByteArrayRandomAccessBuffer(1), true);
		assertTrue(new BulkTransmitter(file, peer, 1, false, mock(ByteCounter.class), false,
				(sender, failed) -> sender.completed()).send());
	}
}
