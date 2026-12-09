package name.krot.adbsshtunnel;

import static org.junit.Assert.*;
import java.util.*;
import org.junit.Test;

public final class JsonTest {
    @Test public void writesPrimitives() {
        assertEquals("null", Json.write(null));
        assertEquals("true", Json.write(Boolean.TRUE));
        assertEquals("false", Json.write(Boolean.FALSE));
        assertEquals("42", Json.write(42L));
        assertEquals("42", Json.write(42));
        assertEquals("2.5", Json.write(2.5d));
        assertEquals("\"a\\\"b\\\\c\\n\"", Json.write("a\"b\\c\n"));
    }
    @Test public void writesObjectsAndLists() {
        Map<String,Object> map = new LinkedHashMap<>();
        map.put("ok", true);
        map.put("items", java.util.Arrays.asList("a", 1L, null));
        assertEquals("{\"ok\":true,\"items\":[\"a\",1,null]}", Json.write(map));
        assertEquals("[]", Json.write(List.of()));
        assertEquals("{}", Json.write(Map.of()));
    }
    @Test public void writesControlAndNonAsciiCharacters() {
        assertEquals("\"\\u0001\\u001f\"", Json.write("\u0001\u001f"));
        String cyrillic = "Привет";
        assertEquals("\"" + cyrillic + "\"", Json.write(cyrillic));
    }
    @Test public void rejectsUnsupportedValues() {
        assertThrows(IllegalArgumentException.class, () -> Json.write(new Object()));
        assertThrows(IllegalArgumentException.class, () -> Json.write(Double.NaN));
        assertThrows(IllegalArgumentException.class, () -> Json.write(new String[]{"a"}));
    }
    @Test public void parsesObjectsListsAndNumbers() {
        Object value = Json.parse("{\"a\":[1,2.5,true,null,\"x\\u0041\"],\"b\":{\"c\":-7}}");
        Map<?,?> map = (Map<?,?>) value;
        List<?> list = (List<?>) map.get("a");
        assertEquals(1L, list.get(0));
        assertEquals(2.5d, (Double) list.get(1), 0.0);
        assertEquals(Boolean.TRUE, list.get(2));
        assertNull(list.get(3));
        assertEquals("xA", list.get(4));
        assertEquals(-7L, ((Map<?,?>) map.get("b")).get("c"));
    }
    @Test public void roundTripsWrittenValues() {
        Map<String,Object> value = new LinkedHashMap<>();
        value.put("text", "Привет \"мир\"\n");
        value.put("list", List.of(1L, 2L));
        value.put("nested", Map.of("ok", true));
        assertEquals(value, Json.parse(Json.write(value)));
    }
    @Test public void rejectsMalformedInput() {
        for (String bad : new String[]{"", "{", "}", "[1,]", "{\"a\":}", "{\"a\" 1}",
                "\"unterminated", "\"\\q\"", "{\"a\":1}x", "[1 2]", "{\"a\":1,}",
                "\"\\u00\"", "{\"a\":01}"}) {
            assertThrows("input: " + bad, IllegalArgumentException.class, () -> Json.parse(bad));
        }
        Map<?,?> numericKey = (Map<?,?>) Json.parse("{\"1\":2}");
        assertEquals(2L, numericKey.get("1"));
        assertThrows(IllegalArgumentException.class, () -> Json.parse("{1:2}"));
        assertThrows(IllegalArgumentException.class, () -> Json.parse(null));
    }
    @Test public void rejectsDeepNesting() {
        StringBuilder deep = new StringBuilder();
        for (int i = 0; i < 40; i++) deep.append('[');
        deep.append('1');
        for (int i = 0; i < 40; i++) deep.append(']');
        assertThrows(IllegalArgumentException.class, () -> Json.parse(deep.toString()));
    }
}