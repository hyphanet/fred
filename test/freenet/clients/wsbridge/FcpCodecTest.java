package freenet.clients.wsbridge;

import static org.junit.Assert.*;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.Map;

import org.junit.Test;

public class FcpCodecTest {
	@Test
	public void readsPlainMessage() throws IOException {
		FcpCodec.Message m = FcpCodec.read(new ByteArrayInputStream("NodeHello\nVersion=Fred,0.7\nEndMessage\n".getBytes("UTF-8")), 100);
		assertEquals("NodeHello", m.name);
		assertEquals("Fred,0.7", m.fields.get("Version"));
		assertNull(m.data);
	}

	@Test
	public void roundTripWithData() throws IOException {
		Map<String, String> f = new LinkedHashMap<String, String>();
		f.put("Identifier", "x");
		f.put("DataLength", "4");
		ByteArrayOutputStream out = new ByteArrayOutputStream();
		FcpCodec.write(out, "AllData", f, new byte[] { 1, 2, 3, 4 });
		FcpCodec.Message m = FcpCodec.read(new ByteArrayInputStream(out.toByteArray()), 100);
		assertArrayEquals(new byte[] { 1, 2, 3, 4 }, m.data);
	}

	@Test(expected = IOException.class)
	public void rejectsOversizedData() throws IOException {
		FcpCodec.read(new ByteArrayInputStream("AllData\nDataLength=500\nData\n".getBytes("UTF-8")), 100);
	}

	@Test(expected = IOException.class)
	public void rejectsInjectedNewline() throws IOException {
		Map<String, String> f = new LinkedHashMap<String, String>();
		f.put("A", "b\nEndMessage\nEvil");
		FcpCodec.write(new ByteArrayOutputStream(), "X", f, null);
	}
}
