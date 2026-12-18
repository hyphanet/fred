package freenet.clients.wsbridge;

import static org.junit.Assert.*;

import java.util.Map;

import org.junit.Test;

public class JsonTest {
	@Test
	public void roundTrip() {
		String text = "{\"t\":\"fcp\",\"id\":3,\"name\":\"Hello \\\"x\\\"\",\"fields\":{\"A\":\"b\\nc\"},\"ok\":true,\"n\":null}";
		Map<String, Object> m = Json.parseObject(text);
		assertEquals("fcp", m.get("t"));
		assertEquals(Long.valueOf(3), m.get("id"));
		assertEquals("Hello \"x\"", m.get("name"));
		assertEquals(m, Json.parseObject(Json.write(m)));
	}

	@Test(expected = IllegalArgumentException.class)
	public void rejectsTrailingData() { Json.parse("{} x"); }

	@Test(expected = IllegalArgumentException.class)
	public void rejectsDeepNesting() {
		StringBuilder b = new StringBuilder();
		for (int i = 0; i < 50; i++) b.append('[');
		Json.parse(b.toString());
	}

	@Test(expected = IllegalArgumentException.class)
	public void rejectsBrokenInput() { Json.parse("{\"a\":"); }
}
