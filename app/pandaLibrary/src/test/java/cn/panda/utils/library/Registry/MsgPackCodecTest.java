package cn.panda.utils.library.Registry;

import org.junit.Test;

import java.io.IOException;
import java.util.*;

import static org.junit.Assert.*;

public class MsgPackCodecTest {

    // 比较数值（忽略 Integer/Long 区别）
    private static boolean numericEquals(Object a, Object b) {
        if (a instanceof Number && b instanceof Number) {
            return ((Number) a).longValue() == ((Number) b).longValue();
        }
        return Objects.equals(a, b);
    }

    // 递归比较集合/Map（忽略具体实现类，只比内容）
    private static boolean deepContentEquals(Object a, Object b) {
        if (a == null || b == null) return a == b;
        if (a instanceof List && b instanceof List) {
            List<?> la = (List<?>) a;
            List<?> lb = (List<?>) b;
            if (la.size() != lb.size()) return false;
            for (int i = 0; i < la.size(); i++) {
                if (!deepContentEquals(la.get(i), lb.get(i))) return false;
            }
            return true;
        }
        if (a instanceof Map && b instanceof Map) {
            Map<?, ?> ma = (Map<?, ?>) a;
            Map<?, ?> mb = (Map<?, ?>) b;
            if (ma.size() != mb.size()) return false;
            for (Object k : ma.keySet()) {
                if (!mb.containsKey(k)) return false;
                if (!deepContentEquals(ma.get(k), mb.get(k))) return false;
            }
            return true;
        }
        if (a instanceof Set && b instanceof Collection) {
            Set<?> sa = (Set<?>) a;
            Collection<?> cb = (Collection<?>) b;
            if (sa.size() != cb.size()) return false;
            return cb.containsAll(sa);
        }
        return numericEquals(a, b);
    }

    private void roundtrip(Object value) throws IOException {
        byte[] packed = MsgPackCodec.pack(value);
        Object unpacked = MsgPackCodec.unpack(packed);
        assertEquals("Roundtrip failed for: " + (value != null ? value.getClass().getName() : "null"), value, unpacked);
    }

    private void roundtripValue(Object value) throws IOException {
        byte[] packed = MsgPackCodec.pack(value);
        Object unpacked = MsgPackCodec.unpack(packed);
        assertTrue("Value mismatch for: " + (value != null ? value.getClass().getName() : "null"), numericEquals(value, unpacked));
    }

    private void roundtripContent(Object value) throws IOException {
        byte[] packed = MsgPackCodec.pack(value);
        Object unpacked = MsgPackCodec.unpack(packed);
        assertTrue("Content mismatch for: " + (value != null ? value.getClass().getName() : "null"), deepContentEquals(value, unpacked));
    }

    private void roundtripWithCustomCheck(Object value, java.util.function.BiPredicate<Object, Object> checker) throws IOException {
        byte[] packed = MsgPackCodec.pack(value);
        Object unpacked = MsgPackCodec.unpack(packed);
        assertTrue("Custom check failed for: " + (value != null ? value.getClass().getName() : "null"), checker.test(value, unpacked));
    }

    @Test
    public void testNull() throws IOException {
        byte[] packed = MsgPackCodec.pack(null);
        Object unpacked = MsgPackCodec.unpack(packed);
        assertNull(unpacked);
    }

    @Test
    public void testBoolean() throws IOException {
        roundtrip(true);
        roundtrip(false);
    }

    @Test
    public void testInteger() throws IOException {
        roundtrip(0);
        roundtrip(127);
        roundtrip(-1);
        roundtrip(128);
        roundtrip(-129);
        roundtrip(32767);
        roundtrip(-32768);
        roundtrip(2147483647);
        roundtrip(-2147483648);
    }

    @Test
    public void testLong() throws IOException {
        // MsgPack encodes integers as smallest possible type, so small longs come back as Integer
        roundtripValue(0L);
        roundtripValue(127L);
        roundtripValue(-1L);
        roundtripValue(128L);
        roundtripValue(-129L);
        roundtripValue(32767L);
        roundtripValue(-32768L);
        roundtripValue(2147483647L);
        roundtripValue(-2147483648L);
        // Large longs that don't fit in int come back as Long
        roundtripValue((long) Integer.MAX_VALUE + 1);
        roundtripValue((long) Integer.MIN_VALUE - 1);
        roundtrip(Long.MAX_VALUE);
        roundtrip(Long.MIN_VALUE);
    }

    @Test
    public void testFloat() throws IOException {
        roundtrip(0.0f);
        roundtrip(1.5f);
        roundtrip(-1.5f);
        roundtrip(Float.MAX_VALUE);
        roundtrip(Float.MIN_VALUE);
    }

    @Test
    public void testDouble() throws IOException {
        // 关键测试：Double 精度不丢失
        roundtrip(0.0);
        roundtrip(1.5);
        roundtrip(-1.5);
        roundtrip(Math.PI);
        roundtrip(Double.MAX_VALUE);
        roundtrip(Double.MIN_VALUE);
        // 验证精度：Double 有 53 位精度
        double precise = 1.1234567890123456789;
        byte[] packed = MsgPackCodec.pack(precise);
        Object unpacked = MsgPackCodec.unpack(packed);
        assertEquals("Double precision lost!", precise, unpacked);
    }

    @Test
    public void testString() throws IOException {
        roundtrip("");
        roundtrip("hello");
        roundtrip("中文测试");
        roundtrip("😀🎉"); // emoji
        roundtrip("a".repeat(1000));
    }

    @Test
    public void testBytes() throws IOException {
        roundtripWithCustomCheck(new byte[0], (a, b) -> Arrays.equals((byte[]) a, (byte[]) b));
        roundtripWithCustomCheck(new byte[]{1, 2, 3, 4, 5}, (a, b) -> Arrays.equals((byte[]) a, (byte[]) b));
        roundtripWithCustomCheck(new byte[256], (a, b) -> Arrays.equals((byte[]) a, (byte[]) b));
    }

    @Test
    public void testList() throws IOException {
        roundtripContent(new ArrayList<>());
        roundtripContent(new ArrayList<>(Arrays.asList(1, 2, 3)));
        roundtripContent(new ArrayList<>(Arrays.asList("a", "b", "c")));
        roundtripContent(new ArrayList<>(Arrays.asList(1L, 2L, 3L)));
        roundtripContent(new ArrayList<>(Arrays.asList(1.0, 2.0)));
        // 嵌套列表
        roundtripContent(new ArrayList<>(Arrays.asList(new ArrayList<>(Arrays.asList(1, 2)), new ArrayList<>(Arrays.asList(3, 4)))));
    }

    @Test
    public void testSet() throws IOException {
        // Set 序列化为数组，反序列化为 List
        Set<String> set = new HashSet<>(Arrays.asList("a", "b", "c"));
        byte[] packed = MsgPackCodec.pack(set);
        Object unpacked = MsgPackCodec.unpack(packed);
        assertTrue("Set should deserialize as List", unpacked instanceof List);
        List<?> list = (List<?>) unpacked;
        assertEquals(3, list.size());
        assertTrue(list.containsAll(set));

        // LinkedHashSet 保持插入顺序
        Set<Integer> linked = new LinkedHashSet<>(Arrays.asList(3, 1, 2));
        roundtripContent(linked);
    }

    @Test
    public void testMap() throws IOException {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("int", 123);
        map.put("str", "hello");
        map.put("double", 3.14);
        map.put("list", new ArrayList<>(Arrays.asList(1, 2, 3)));
        map.put("nested", new LinkedHashMap<String, Object>() {{ put("k", "v"); }});
        roundtripContent(map);

        // 空 Map
        roundtripContent(new LinkedHashMap<>());
    }

    @Test
    public void testComplexNesting() throws IOException {
        Map<String, Object> complex = new LinkedHashMap<>();
        complex.put("users", new ArrayList<>(Arrays.asList(
                Map.of("id", 1L, "name", "Alice", "tags", new HashSet<>(Arrays.asList("admin", "user"))),
                Map.of("id", 2L, "name", "Bob", "tags", new HashSet<>(Arrays.asList("user")))
        )));
        complex.put("config", Map.of(
                "version", 2.5,
                "enabled", true,
                "limits", new ArrayList<>(Arrays.asList(100, 200, 300))
        ));
        roundtripContent(complex);
    }

    @Test
    public void testUnsupportedTypeThrows() {
        try {
            MsgPackCodec.pack(new Object());
            fail("Should throw for unsupported type");
        } catch (IOException expected) {
            assertTrue(expected.getMessage().contains("Unsupported type"));
        }
    }

    @Test
    public void testFloatVsDoublePrecision() throws IOException {
        // Float 写入时精度截断，读回时也是 Float 精度
        float f = 1.123456789f;
        float fUnpacked = (Float) MsgPackCodec.unpack(MsgPackCodec.pack(f));
        assertEquals(f, fUnpacked, 0.000001f);

        // Double 精度完整保持
        double d = 1.123456789;
        double dUnpacked = (Double) MsgPackCodec.unpack(MsgPackCodec.pack(d));
        assertEquals(d, dUnpacked, 1e-15);
    }
}