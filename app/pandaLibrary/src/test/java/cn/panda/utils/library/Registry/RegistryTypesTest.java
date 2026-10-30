package cn.panda.utils.library.Registry;

import cn.panda.utils.library.Registry.exceptions.InvalidTypeError;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/**
 * Phase 3 P3-1: DATETIME / TIMESTAMP / TUPLE / MULTI / SET 的类型保真测试。
 *
 * <p>重点不是「能写进去」，而是「重新打开后仍是原类型」——
 * 旧实现用 {@code Serializer.deserialize(byte[])} 不看索引 typeId，
 * Set 会退化成 List，LocalDateTime 等类型会直接落成 NULL。
 */
public class RegistryTypesTest {

    private static final String NAME = "types";

    private File dir;
    private LocalFileAccess access;

    @Before
    public void setUp() throws IOException {
        dir = Files.createTempDirectory("reg-types").toFile();
        access = new LocalFileAccess(dir);
    }

    @After
    public void tearDown() {
        File[] files = dir.listFiles();
        if (files != null) {
            for (File f : files) {
                f.delete();
            }
        }
        dir.delete();
    }

    private RegistrySettings settings() {
        return RegistrySettings.defaults()
                .setFlushIntervalMs(0)
                .setFlushDirtyThreshold(0)
                .setUndoEnabled(false);
    }

    private Registry open() {
        return new Registry(NAME, access, settings());
    }

    private Registry openWithUndo() {
        return new Registry(NAME, access, RegistrySettings.defaults()
                .setFlushIntervalMs(0)
                .setFlushDirtyThreshold(0)
                .setUndoEnabled(true));
    }

    private int typeOnDisk(String key) throws IOException {
        FileBackend backend = FileBackend.open(NAME + ".regbin", access);
        return backend.getIndexTable().findByName(key).getTypeId();
    }

    // ---------------------------------------------------------------- DATETIME

    @Test
    public void datetime_roundtrip_keeps_type_and_iso_string() throws Exception {
        long millis = 1704067200123L; // 2024-01-01T00:00:00.123Z
        Registry registry = open();
        try {
            registry.set("dt", RegistryDateTime.ofEpochMillis(millis));
        } finally {
            registry.close();
        }

        assertEquals(Serializer.DATETIME, typeOnDisk("dt"));

        Registry reopened = open();
        try {
            Object value = reopened.get("dt");
            assertTrue("DATETIME 必须还原成 RegistryDateTime，而不是 Map", value instanceof RegistryDateTime);
            assertEquals(millis, ((RegistryDateTime) value).getEpochMillis());
            assertEquals("2024-01-01T00:00:00.123Z", ((RegistryDateTime) value).getIso8601());
        } finally {
            reopened.close();
        }
    }

    @Test
    public void datetime_accepts_iso_string_with_offset() {
        RegistryDateTime utc = RegistryDateTime.ofIso8601("2024-01-01T00:00:00.000Z");
        RegistryDateTime shanghai = RegistryDateTime.ofIso8601("2024-01-01T08:00:00.000+08:00");

        assertEquals(utc.getEpochMillis(), shanghai.getEpochMillis());
        assertEquals("2024-01-01T08:00:00.000+08:00", shanghai.getIso8601());
    }

    @Test
    public void datetime_rejects_unparseable_input() {
        try {
            RegistryDateTime.ofIso8601("not-a-date");
            fail("Expected IllegalArgumentException");
        } catch (IllegalArgumentException expected) {
            assertTrue(expected.getMessage().contains("ISO-8601"));
        }
    }

    // --------------------------------------------------------------- TIMESTAMP

    @Test
    public void timestamp_roundtrip_keeps_int64_millis() throws Exception {
        long millis = Long.MAX_VALUE - 7;
        Registry registry = open();
        try {
            registry.set("ts", RegistryTimestamp.of(millis));
        } finally {
            registry.close();
        }

        assertEquals(Serializer.TIMESTAMP, typeOnDisk("ts"));

        Registry reopened = open();
        try {
            Object value = reopened.get("ts");
            assertTrue(value instanceof RegistryTimestamp);
            assertEquals(millis, ((RegistryTimestamp) value).getEpochMillis());
        } finally {
            reopened.close();
        }
    }

    // ------------------------------------------------------------------ TUPLE

    @Test
    public void tuple_roundtrip_keeps_order_and_size() throws Exception {
        Registry registry = open();
        try {
            registry.setTuple("tuple", "a", 1L, true, "a");
        } finally {
            registry.close();
        }

        assertEquals(Serializer.TUPLE, typeOnDisk("tuple"));

        Registry reopened = open();
        try {
            Object value = reopened.get("tuple");
            assertTrue(value instanceof RegistryTuple);
            RegistryTuple tuple = (RegistryTuple) value;
            assertEquals(4, tuple.size());
            assertEquals("a", tuple.get(0));
            assertEquals(1, ((Number) tuple.get(1)).intValue());
            assertEquals(Boolean.TRUE, tuple.get(2));
            assertEquals("a", tuple.get(3));
        } finally {
            reopened.close();
        }
    }

    @Test
    public void object_array_is_stored_as_tuple() throws Exception {
        Registry registry = open();
        try {
            registry.set("arr", new Object[]{"x", 2L, false});
        } finally {
            registry.close();
        }

        assertEquals(Serializer.TUPLE, typeOnDisk("arr"));

        Registry reopened = open();
        try {
            Object value = reopened.get("arr");
            assertTrue(value instanceof RegistryTuple);
            assertEquals(3, ((RegistryTuple) value).size());
            assertEquals("x", ((RegistryTuple) value).get(0));
        } finally {
            reopened.close();
        }
    }

    @Test
    public void primitive_array_is_stored_as_tuple() throws Exception {
        Registry registry = open();
        try {
            registry.set("ints", new int[]{1, 2, 3});
        } finally {
            registry.close();
        }

        assertEquals(Serializer.TUPLE, typeOnDisk("ints"));

        Registry reopened = open();
        try {
            RegistryTuple tuple = (RegistryTuple) reopened.get("ints");
            assertEquals(Arrays.asList(1, 2, 3), tuple.asList());
        } finally {
            reopened.close();
        }
    }

    // ------------------------------------------------------------------ MULTI

    @Test
    public void multi_preserves_order_and_duplicates() throws Exception {
        Registry registry = open();
        try {
            registry.setMulti("tags", Arrays.asList("a", "b", "a"));
        } finally {
            registry.close();
        }

        assertEquals(Serializer.MULTI, typeOnDisk("tags"));

        Registry reopened = open();
        try {
            Object value = reopened.get("tags");
            assertTrue(value instanceof RegistryMulti);
            assertEquals(Arrays.asList("a", "b", "a"), ((RegistryMulti) value).asList());
        } finally {
            reopened.close();
        }
    }

    @Test
    public void multi_varargs_overload_works() throws Exception {
        Registry registry = open();
        try {
            registry.setMulti("m", 1L, 1L, 2L);
        } finally {
            registry.close();
        }

        Registry reopened = open();
        try {
            RegistryMulti multi = (RegistryMulti) reopened.get("m");
            assertEquals(3, multi.size());
            assertEquals(1, ((Number) multi.get(0)).intValue());
            assertEquals(1, ((Number) multi.get(1)).intValue());
            assertEquals(2, ((Number) multi.get(2)).intValue());
        } finally {
            reopened.close();
        }
    }

    // -------------------------------------------------------------------- SET

    @Test
    public void set_is_restored_as_set_not_list() throws Exception {
        Set<String> tags = new LinkedHashSet<>(Arrays.asList("x", "y", "x"));
        Registry registry = open();
        try {
            registry.set("set", tags);
        } finally {
            registry.close();
        }

        assertEquals(Serializer.SET, typeOnDisk("set"));

        Registry reopened = open();
        try {
            Object value = reopened.get("set");
            assertTrue("SET 必须还原成 Set，旧实现会退化成 List", value instanceof Set);
            assertEquals(tags, value);
        } finally {
            reopened.close();
        }
    }

    // --------------------------------------------------------- type integrity

    @Test
    public void unsupported_value_type_fails_fast_without_writing() {
        Registry registry = open();
        try {
            try {
                registry.set("bad", new Object());
                fail("Expected InvalidTypeError");
            } catch (InvalidTypeError expected) {
                assertTrue(expected.getMessage().contains("bad"));
            }
            assertFalse("失败写入不应留下 key", registry.exists("bad"));
        } finally {
            registry.close();
        }
    }

    @Test
    public void serializer_rejects_unknown_types_instead_of_returning_null() {
        try {
            Serializer.getTypeId(new Object());
            fail("Expected InvalidTypeError");
        } catch (InvalidTypeError expected) {
            assertTrue(expected.getMessage().contains("Unsupported value type"));
        }
        assertEquals(Serializer.NULL, Serializer.getTypeId((Object) null));
    }

    @Test
    public void scanner_infers_field_types_and_skips_unsupported_fields() {
        Map<String, Integer> types = RegistryScanner.scanTypes(Sample.class);

        assertEquals(Integer.valueOf(Serializer.BOOL), types.get("flag"));
        assertEquals(Integer.valueOf(Serializer.INT), types.get("count"));
        assertEquals(Integer.valueOf(Serializer.INT), types.get("big"));
        assertEquals(Integer.valueOf(Serializer.FLOAT), types.get("ratio"));
        assertEquals(Integer.valueOf(Serializer.STRING), types.get("text"));
        assertEquals(Integer.valueOf(Serializer.BYTES), types.get("blob"));
        assertEquals(Integer.valueOf(Serializer.LIST), types.get("list"));
        assertEquals(Integer.valueOf(Serializer.SET), types.get("set"));
        assertEquals(Integer.valueOf(Serializer.DICT), types.get("dict"));
        assertEquals(Integer.valueOf(Serializer.DATETIME), types.get("datetime"));
        assertEquals(Integer.valueOf(Serializer.TIMESTAMP), types.get("timestamp"));
        assertEquals(Integer.valueOf(Serializer.TUPLE), types.get("tuple"));
        assertEquals(Integer.valueOf(Serializer.TUPLE), types.get("ints"));
        assertEquals(Integer.valueOf(Serializer.MULTI), types.get("multi"));

        assertFalse("不支持的类型应跳过，而不是清空整张表", types.containsKey("unsupported"));
        assertFalse(types.containsKey("CONSTANT"));
        assertFalse(types.containsKey("fixed"));
    }

    // ------------------------------------------------------------------ retype

    @Test
    public void retype_to_new_types_uses_typed_defaults() throws Exception {
        Registry registry = open();
        try {
            registry.set("x", "s");
            registry.retype("x", Serializer.DATETIME);
            assertEquals(0L, ((RegistryDateTime) registry.get("x")).getEpochMillis());

            registry.retype("x", Serializer.TIMESTAMP);
            assertEquals(0L, ((RegistryTimestamp) registry.get("x")).getEpochMillis());

            registry.retype("x", Serializer.TUPLE);
            assertEquals(0, ((RegistryTuple) registry.get("x")).size());

            registry.retype("x", Serializer.MULTI);
            assertEquals(0, ((RegistryMulti) registry.get("x")).size());
        } finally {
            registry.close();
        }

        Registry reopened = open();
        try {
            assertTrue(reopened.get("x") instanceof RegistryMulti);
        } finally {
            reopened.close();
        }
    }

    // ------------------------------------------------------- undo / redo types

    @Test
    public void undo_redo_preserves_datetime_type() throws Exception {
        RegistryDateTime first = RegistryDateTime.ofEpochMillis(1000L);
        RegistryDateTime second = RegistryDateTime.ofEpochMillis(2000L);

        Registry registry = openWithUndo();
        try {
            registry.set("dt", first);
            registry.set("dt", second);

            registry.undo();
            assertEquals(first, registry.get("dt"));

            registry.redo();
            assertEquals(second, registry.get("dt"));
        } finally {
            registry.close();
        }

        Registry reopened = open();
        try {
            assertEquals(second, reopened.get("dt"));
            assertTrue(reopened.get("dt") instanceof RegistryDateTime);
        } finally {
            reopened.close();
        }
    }

    // ----------------------------------------------------------- direct codec

    @Test
    public void typed_deserialize_restores_wrappers_without_registry() {
        byte[] datetime = Serializer.serialize(RegistryDateTime.ofEpochMillis(123456789L));
        Object decodedDate = Serializer.deserialize(Serializer.DATETIME, datetime);
        assertTrue(decodedDate instanceof RegistryDateTime);
        assertEquals(123456789L, ((RegistryDateTime) decodedDate).getEpochMillis());

        byte[] timestamp = Serializer.serialize(RegistryTimestamp.of(42L));
        Object decodedTs = Serializer.deserialize(Serializer.TIMESTAMP, timestamp);
        assertTrue(decodedTs instanceof RegistryTimestamp);
        assertEquals(42L, ((RegistryTimestamp) decodedTs).getEpochMillis());

        byte[] tuple = Serializer.serialize(RegistryTuple.of("a", 1L));
        assertTrue(Serializer.deserialize(Serializer.TUPLE, tuple) instanceof RegistryTuple);

        byte[] multi = Serializer.serialize(RegistryMulti.of("a", "a"));
        Object decodedMulti = Serializer.deserialize(Serializer.MULTI, multi);
        assertTrue(decodedMulti instanceof RegistryMulti);
        assertEquals(Arrays.asList("a", "a"), ((RegistryMulti) decodedMulti).asList());
    }

    @Test
    public void typed_deserialize_rejects_legacy_relation_types() {
        try {
            Serializer.deserialize(Serializer.REF, Serializer.serialize("target"));
            fail("Expected InvalidTypeError");
        } catch (InvalidTypeError expected) {
            assertTrue(expected.getMessage().contains("legacy"));
        }
    }

    @Test
    public void untyped_deserialize_still_returns_raw_msgpack_shape() {
        byte[] data = Serializer.serialize(RegistryDateTime.ofEpochMillis(1000L));
        Object raw = Serializer.deserialize(data);
        assertTrue("无 typeId 时只能看到原始 map", raw instanceof Map);
        assertNotNull(((Map<?, ?>) raw).get(RegistryDateTime.FIELD_EPOCH_MILLIS));
    }

    @Test
    public void list_and_dict_keep_their_types() throws Exception {
        List<Object> list = new ArrayList<>(Arrays.asList("a", 1L, true));
        Map<String, Object> dict = new LinkedHashMap<>();
        dict.put("n", 1L);
        dict.put("s", "x");

        Registry registry = open();
        try {
            registry.set("list", list);
            registry.set("dict", dict);
        } finally {
            registry.close();
        }

        Registry reopened = open();
        try {
            Object reopenedList = reopened.get("list");
            assertTrue(reopenedList instanceof List);
            assertEquals(3, ((List<?>) reopenedList).size());

            Object reopenedDict = reopened.get("dict");
            assertTrue(reopenedDict instanceof Map);
            assertEquals("x", ((Map<?, ?>) reopenedDict).get("s"));
        } finally {
            reopened.close();
        }
    }

    @SuppressWarnings("unused")
    private static final class Sample {
        static int STATIC_FIELD;
        final int fixed = 0;

        boolean flag;
        int count;
        long big;
        double ratio;
        String text;
        byte[] blob;
        List<String> list;
        Set<String> set;
        Map<String, String> dict;
        RegistryDateTime datetime;
        RegistryTimestamp timestamp;
        RegistryTuple tuple;
        RegistryMulti multi;
        int[] ints;
        Object unsupported;
    }
}
