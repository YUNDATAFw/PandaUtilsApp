package cn.panda.utils.library.Registry;

import cn.panda.utils.library.Registry.exceptions.ImportFormatException;
import cn.panda.utils.library.Registry.exceptions.InvalidTypeError;
import cn.panda.utils.library.Registry.exceptions.SchemaViolationException;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.io.File;
import java.io.IOException;
import java.io.StringReader;
import java.io.StringWriter;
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
 * Phase 3 P3-5: 导入 / 导出。
 *
 * <p>覆盖：全类型往返、前缀过滤、三种冲突模式、TTL、关系、原子回滚、
 * 崩溃后 redo 恢复、JSON 严格校验与错误输入。
 */
public class ImportExportTest {

    private static final String SOURCE = "ie-source";
    private static final String TARGET = "ie-target";

    private File dir;
    private LocalFileAccess access;
    private final List<Registry> opened = new ArrayList<>();

    @Before
    public void setUp() throws IOException {
        dir = Files.createTempDirectory("reg-import-export").toFile();
        access = new LocalFileAccess(dir);
    }

    @After
    public void tearDown() {
        for (Registry registry : opened) {
            try {
                registry.close();
            } catch (RuntimeException ignored) {
                // best effort
            }
        }
        opened.clear();
        File[] files = dir.listFiles();
        if (files != null) {
            for (File f : files) {
                f.delete();
            }
        }
        dir.delete();
    }

    private static RegistrySettings settings() {
        return RegistrySettings.defaults()
                .setFlushIntervalMs(0)
                .setFlushDirtyThreshold(0)
                .setUndoEnabled(false)
                .setTtlCleanupEnabled(false);
    }

    private Registry open(String name) {
        return open(name, settings());
    }

    private Registry open(String name, RegistrySettings settings) {
        Registry registry = new Registry(name, access, settings);
        opened.add(registry);
        return registry;
    }

    private static RegistryImporter importer(Registry registry) {
        return new RegistryImporter(registry);
    }

    private static RegistryExporter exporter(Registry registry) {
        return new RegistryExporter(registry);
    }

    // ------------------------------------------------------------------ roundtrip

    @Test
    public void export_import_roundtrip_preserves_all_types() {
        Registry source = open(SOURCE);
        source.setString("str", "line1\nline2\t\"quoted\" 中文 😀");
        source.setInt("int", 42);
        source.setLong("long", Long.MIN_VALUE);
        source.setBoolean("bool", true);
        source.setBytes("bytes", new byte[]{0, 1, -1, 127, -128});
        source.setFloat("float", 1.25f);
        source.setDouble("double", Math.PI);
        source.setList("list", Arrays.asList("a", 1, true));
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("k", "v");
        map.put("n", 7_000_000_000L);
        source.setMap("map", map);
        source.setSet("set", new LinkedHashSet<>(Arrays.asList("x", "y")));
        source.setTuple("tuple", 1, "two", true);
        source.setMulti("multi", "a", "a", "b");
        source.set("datetime", RegistryDateTime.ofEpochMillis(1_700_000_000_123L));
        source.set("timestamp", RegistryTimestamp.of(1_700_000_000_456L));

        String json = exporter(source).exportJson();
        assertTrue(json.contains("\"format\": \"panda-utils/registry-export\""));
        assertTrue(json.contains("\"type\": \"bytes\""));
        assertTrue(json.contains("\"encoding\": \"base64\""));

        Registry target = open(TARGET);
        RegistryImporter.Result result = importer(target).importJson(json, RegistryImporter.Mode.REPLACE);

        assertEquals(14, result.getInserted());
        assertEquals(0, result.getUpdated());
        assertArrayEquals(new byte[]{0, 1, -1, 127, -128}, target.getBytes("bytes"));
        assertEquals(42, target.getInt("int"));
        assertEquals(Long.MIN_VALUE, (long) target.get("long"));
        assertTrue(target.getBoolean("bool"));
        assertEquals(1.25f, target.getFloat("float"), 0f);
        assertEquals(Math.PI, (Double) target.get("double"), 0d);
        assertEquals(Arrays.asList("a", 1, true), target.getList("list"));
        assertEquals(map, target.getMap("map"));
        assertEquals(new LinkedHashSet<>(Arrays.asList("x", "y")), target.getSet("set"));
        assertEquals("line1\nline2\t\"quoted\" 中文 😀", target.getString("str"));
        assertEquals(RegistryTuple.of(1, "two", true), target.get("tuple"));
        assertEquals(RegistryMulti.of("a", "a", "b"), target.get("multi"));
        assertEquals(1_700_000_000_123L,
                ((RegistryDateTime) target.get("datetime")).getEpochMillis());
        assertEquals(RegistryTimestamp.of(1_700_000_000_456L), target.get("timestamp"));
    }

    @Test
    public void int_boundaries_roundtrip() {
        long[] values = {Long.MIN_VALUE, Long.MAX_VALUE, 0L, -1L, 127L, 128L, -128L, -129L,
                32767L, 32768L, 2_147_483_647L, -2_147_483_648L};
        Registry source = open(SOURCE);
        for (int i = 0; i < values.length; i++) {
            source.setLong("v" + i, values[i]);
        }
        String json = exporter(source).exportJson();
        Registry target = open(TARGET);
        importer(target).importJson(json, RegistryImporter.Mode.REPLACE);
        for (int i = 0; i < values.length; i++) {
            assertEquals(values[i], (long) target.get("v" + i));
        }
    }

    @Test
    public void null_entry_roundtrips() throws Exception {
        Registry target = open(TARGET);
        String json = "{\"format\":\"panda-utils/registry-export\",\"formatVersion\":1,"
                + "\"entries\":[{\"key\":\"nullkey\",\"type\":\"null\",\"value\":null}],"
                + "\"relations\":[]}";
        importer(target).importJson(json, RegistryImporter.Mode.REPLACE);

        assertTrue(target.exists("nullkey"));
        assertNull(target.get("nullkey"));

        String exported = exporter(target).exportJson();
        assertTrue(exported.contains("\"type\": \"null\""));
        assertTrue(exported.contains("\"value\": null"));
    }

    @Test
    public void prefix_export_filters_keys_and_relations() {
        Registry source = open(SOURCE);
        source.setString("app.a", "1");
        source.setString("app.b", "2");
        source.setString("other.c", "3");
        source.link("app.a", "app.b");
        source.link("app.b", "other.c");

        String json = exporter(source).exportJson("app.");
        Registry target = open(TARGET);
        RegistryImporter.Result result = importer(target).importJson(json, RegistryImporter.Mode.REPLACE);

        assertEquals(Arrays.asList("app.a", "app.b"), target.list());
        assertEquals("app.b", target.getRelations().getRefTarget("app.a"));
        assertEquals(1, result.getRelationsImported());
        assertEquals(0, result.getRelationsDropped());
        assertFalse(target.exists("other.c"));
    }

    @Test
    public void export_of_empty_registry_imports_as_noop() {
        Registry source = open(SOURCE);
        String json = exporter(source).exportJson();
        assertTrue(json.contains("\"keyCount\": 0"));

        Registry target = open(TARGET);
        RegistryImporter.Result result = importer(target).importJson(json, RegistryImporter.Mode.REPLACE);
        assertEquals(0, result.getWritten());
        assertEquals(0, result.getInserted());
        assertEquals(0, result.getUpdated());
        assertEquals(0, result.getSkipped());
    }

    @Test
    public void writer_and_reader_overloads_work() throws IOException {
        Registry source = open(SOURCE);
        source.setString("a", "1");
        StringWriter writer = new StringWriter();
        exporter(source).exportJson("a", writer);

        Registry target = open(TARGET);
        importer(target).importJson(new StringReader(writer.toString()),
                RegistryImporter.Mode.REPLACE);
        assertEquals("1", target.getString("a"));
    }

    // -------------------------------------------------------------- conflict modes

    @Test
    public void replace_mode_overwrites_value_and_type() {
        Registry source = open(SOURCE);
        source.setString("k", "imported");

        Registry target = open(TARGET);
        target.setInt("k", 7);
        RegistryImporter.Result result = importer(target)
                .importJson(exporter(source).exportJson(), RegistryImporter.Mode.REPLACE);

        assertEquals("imported", target.getString("k"));
        assertEquals(1, result.getUpdated());
        assertEquals(0, result.getInserted());
    }

    @Test
    public void skip_mode_keeps_existing_value_and_ttl() {
        Registry source = open(SOURCE);
        source.setString("k", "imported");
        source.setString("new", "n");

        Registry target = open(TARGET);
        target.setString("k", "original");
        target.setTtl("k", 60_000L);

        RegistryImporter.Result result = importer(target)
                .importJson(exporter(source).exportJson(), RegistryImporter.Mode.SKIP);

        assertEquals("original", target.getString("k"));
        assertTrue(target.getTtl("k") > 0L);
        assertEquals("n", target.getString("new"));
        assertEquals(1, result.getSkipped());
        assertEquals(1, result.getInserted());
    }

    @Test
    public void merge_mode_merges_collections_and_overwrites_scalars() {
        Registry source = open(SOURCE);
        source.setList("list", Arrays.asList("a", "a"));
        source.setSet("set", new LinkedHashSet<>(Arrays.asList("a", "b")));
        Map<String, Object> importedMap = new LinkedHashMap<>();
        importedMap.put("k", "imported");
        importedMap.put("i", 2);
        source.setMap("map", importedMap);
        source.setTuple("tuple", 2, 3);
        source.setMulti("multi", "y", "x");
        source.setString("scalar", "imported");

        Registry target = open(TARGET);
        target.setList("list", Arrays.asList("b"));
        target.setSet("set", new LinkedHashSet<>(Arrays.asList("b", "c")));
        Map<String, Object> existingMap = new LinkedHashMap<>();
        existingMap.put("k", "existing");
        existingMap.put("t", 1);
        target.setMap("map", existingMap);
        target.setTuple("tuple", 1);
        target.setMulti("multi", "x");
        target.setInt("scalar", 1);

        RegistryImporter.Result result = importer(target)
                .importJson(exporter(source).exportJson(), RegistryImporter.Mode.MERGE);

        assertEquals(Arrays.asList("b", "a", "a"), target.getList("list"));
        assertEquals(new LinkedHashSet<>(Arrays.asList("b", "c", "a")), target.getSet("set"));
        Map<String, Object> expectedMap = new LinkedHashMap<>();
        expectedMap.put("k", "imported");
        expectedMap.put("t", 1);
        expectedMap.put("i", 2);
        assertEquals(expectedMap, target.getMap("map"));
        assertEquals(RegistryTuple.of(1, 2, 3), target.get("tuple"));
        assertEquals(RegistryMulti.of("x", "y", "x"), target.get("multi"));
        assertEquals("imported", target.getString("scalar"));
        assertEquals(5, result.getMerged());
    }

    @Test
    public void merge_falls_back_to_replace_when_types_differ() {
        Registry source = open(SOURCE);
        source.setSet("k", new LinkedHashSet<>(Arrays.asList("a")));

        Registry target = open(TARGET);
        target.setList("k", Arrays.asList("b"));

        importer(target).importJson(exporter(source).exportJson(), RegistryImporter.Mode.MERGE);
        assertEquals(new LinkedHashSet<>(Arrays.asList("a")), target.getSet("k"));
    }

    // ------------------------------------------------------------------------ ttl

    @Test
    public void ttl_is_exported_as_remaining_and_reapplied() {
        Registry source = open(SOURCE);
        source.setString("k", "v");
        source.setTtl("k", 120_000L);
        String json = exporter(source).exportJson();
        assertTrue(json.contains("\"ttl\":"));

        Registry target = open(TARGET);
        RegistryImporter.Result result = importer(target)
                .importJson(json, RegistryImporter.Mode.REPLACE);
        assertEquals(1, result.getTtlApplied());
        assertTrue(target.getTtl("k") > 0L);
        assertTrue(target.getTtl("k") <= 120_000L);
    }

    @Test
    public void import_without_ttl_clears_existing_ttl() {
        Registry source = open(SOURCE);
        source.setString("k", "v");

        Registry target = open(TARGET);
        target.setString("k", "old");
        target.setTtl("k", 60_000L);

        RegistryImporter.Result result = importer(target)
                .importJson(exporter(source).exportJson(), RegistryImporter.Mode.REPLACE);
        assertEquals(1, result.getTtlCleared());
        assertEquals(-1L, target.getTtl("k"));
    }

    @Test
    public void expired_ttl_is_not_exported() {
        Registry source = open(SOURCE);
        source.setString("k", "v");
        source.setTtl("k", 1L);
        try {
            Thread.sleep(20L);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        String json = exporter(source).exportJson();
        assertFalse(json.contains("\"ttl\":"));
    }

    // ------------------------------------------------------------------ relations

    @Test
    public void relations_roundtrip() {
        Registry source = open(SOURCE);
        source.setString("a", "1");
        source.setString("b", "2");
        source.setString("c", "3");
        source.setString("d", "4");
        source.setString("e", "5");
        source.link("a", "b");
        source.associate("c", "d");
        source.mutual("b", "e");

        String json = exporter(source).exportJson();
        Registry target = open(TARGET);
        RegistryImporter.Result result = importer(target)
                .importJson(json, RegistryImporter.Mode.REPLACE);

        assertEquals(3, result.getRelationsImported());
        assertEquals("b", target.getRelations().getRefTarget("a"));
        assertEquals("c", target.getRelations().getOnewaySource("d"));
        assertTrue(target.getRelations().getMutualPartners("b").contains("e"));
        assertTrue(target.getRelations().getMutualPartners("e").contains("b"));
    }

    @Test
    public void dangling_and_conflicting_relations_are_dropped() {
        Registry source = open(SOURCE);
        source.setString("a", "1");
        source.setString("b", "2");
        String json = exporter(source).exportJson();

        Registry target = open(TARGET);
        target.setString("a", "old");
        target.setString("x", "x");
        target.link("a", "x");
        // 文件里 a -> b 是 oneway，与现有 ref 冲突；b 存在所以不是悬空
        json = json.replace("\"relations\": []",
                "\"relations\": [{\"source\": \"a\", \"target\": \"b\", \"type\": \"oneway\"},"
                        + "{\"source\": \"a\", \"target\": \"missing\", \"type\": \"ref\"}]");

        RegistryImporter.Result result = importer(target)
                .importJson(json, RegistryImporter.Mode.SKIP);

        assertEquals(0, result.getRelationsImported());
        assertEquals(2, result.getRelationsDropped());
        assertEquals("x", target.getRelations().getRefTarget("a"));
    }

    // ------------------------------------------------------------- atomic rollback

    @Schema("ie.")
    public static class StrictImportSchema {
        @Schema.Field(type = Serializer.STRING)
        String bad;
    }

    @Test
    public void strict_schema_failure_rolls_back_values_relations_ttl_and_events() {
        RegistrySettings strict = settings()
                .setSchemaMode(SchemaRegistry.Mode.STRICT)
                .setSchemaRegistry(new SchemaRegistry().register(StrictImportSchema.class));
        Registry target = open(TARGET, strict);
        target.setString("ie.a", "1");
        target.setString("ie.b", "2");
        target.link("ie.a", "ie.b");
        target.setTtl("ie.a", 60_000L);

        final List<RegistryEvent> events = new ArrayList<>();
        target.addChangeListener(events::add);

        String json = "{\"format\":\"panda-utils/registry-export\",\"formatVersion\":1,"
                + "\"entries\":["
                + "{\"key\":\"ie.a\",\"type\":\"string\",\"value\":\"replaced\"},"
                + "{\"key\":\"ie.b\",\"type\":\"string\",\"value\":\"replaced\"},"
                + "{\"key\":\"ie.bad\",\"type\":\"int\",\"value\":5}"
                + "],\"relations\":[]}";

        try {
            importer(target).importJson(json, RegistryImporter.Mode.REPLACE);
            fail("Expected SchemaViolationException");
        } catch (SchemaViolationException expected) {
            // expected
        }

        assertEquals("1", target.getString("ie.a"));
        assertEquals("2", target.getString("ie.b"));
        assertFalse(target.exists("ie.bad"));
        assertEquals("ie.b", target.getRelations().getRefTarget("ie.a"));
        assertTrue("TTL 应随回滚恢复", target.getTtl("ie.a") > 0L);
        assertTrue("失败导入不应投递事件: " + events, events.isEmpty());
    }

    @Test
    public void duplicate_key_in_file_is_rejected_without_writing() {
        Registry target = open(TARGET);
        target.setString("a", "original");
        String json = "{\"format\":\"panda-utils/registry-export\",\"formatVersion\":1,"
                + "\"entries\":["
                + "{\"key\":\"a\",\"type\":\"string\",\"value\":\"1\"},"
                + "{\"key\":\"a\",\"type\":\"string\",\"value\":\"2\"}"
                + "]}";
        try {
            importer(target).importJson(json, RegistryImporter.Mode.REPLACE);
            fail("Expected ImportFormatException");
        } catch (ImportFormatException expected) {
            assertTrue(expected.getMessage().contains("Duplicate key"));
        }
        assertEquals("original", target.getString("a"));
    }

    // ------------------------------------------------------------- invalid input

    @Test
    public void malformed_json_is_rejected() {
        Registry target = open(TARGET);
        try {
            importer(target).importJson("{\"entries\": [", RegistryImporter.Mode.REPLACE);
            fail("Expected ImportFormatException");
        } catch (ImportFormatException expected) {
            // expected
        }
    }

    @Test
    public void wrong_format_marker_is_rejected() {
        Registry target = open(TARGET);
        try {
            importer(target).importJson(
                    "{\"format\":\"other\",\"formatVersion\":1,\"entries\":[]}",
                    RegistryImporter.Mode.REPLACE);
            fail("Expected ImportFormatException");
        } catch (ImportFormatException expected) {
            assertTrue(expected.getMessage().contains("Unsupported import format"));
        }
    }

    @Test
    public void unknown_type_name_is_rejected() {
        Registry target = open(TARGET);
        String json = "{\"format\":\"panda-utils/registry-export\",\"formatVersion\":1,"
                + "\"entries\":[{\"key\":\"a\",\"type\":\"ref\",\"value\":null}]}";
        try {
            importer(target).importJson(json, RegistryImporter.Mode.REPLACE);
            fail("Expected ImportFormatException");
        } catch (ImportFormatException expected) {
            // ref 是 V1/V2 旧类型，不可导入
            assertTrue(expected.getCause() instanceof InvalidTypeError);
        }
        assertFalse(target.exists("a"));
    }

    @Test
    public void invalid_base64_is_rejected_before_any_write() {
        Registry target = open(TARGET);
        String json = "{\"format\":\"panda-utils/registry-export\",\"formatVersion\":1,"
                + "\"entries\":[{\"key\":\"a\",\"type\":\"string\",\"value\":\"ok\"},"
                + "{\"key\":\"b\",\"type\":\"bytes\",\"encoding\":\"base64\",\"value\":\"%%%\"}]}";
        try {
            importer(target).importJson(json, RegistryImporter.Mode.REPLACE);
            fail("Expected ImportFormatException");
        } catch (ImportFormatException expected) {
            // expected
        }
        assertFalse(target.exists("a"));
    }

    @Test
    public void negative_ttl_is_rejected() {
        Registry target = open(TARGET);
        String json = "{\"format\":\"panda-utils/registry-export\",\"formatVersion\":1,"
                + "\"entries\":[{\"key\":\"a\",\"type\":\"string\",\"value\":\"1\",\"ttl\":-5}]}";
        try {
            importer(target).importJson(json, RegistryImporter.Mode.REPLACE);
            fail("Expected ImportFormatException");
        } catch (ImportFormatException expected) {
            assertTrue(expected.getMessage().contains("negative ttl"));
        }
    }

    @Test
    public void trailing_content_is_rejected() {
        Registry target = open(TARGET);
        String json = "{\"format\":\"panda-utils/registry-export\",\"formatVersion\":1,"
                + "\"entries\":[]} x";
        try {
            importer(target).importJson(json, RegistryImporter.Mode.REPLACE);
            fail("Expected ImportFormatException");
        } catch (ImportFormatException expected) {
            assertTrue(expected.getMessage().contains("trailing"));
        }
    }

    @Test
    public void invalid_mode_is_rejected() {
        Registry target = open(TARGET);
        try {
            importer(target).importJson(
                    "{\"format\":\"panda-utils/registry-export\",\"formatVersion\":1,"
                            + "\"entries\":[]}", null);
            fail("Expected IllegalArgumentException");
        } catch (IllegalArgumentException expected) {
            // expected
        }
    }

    // ------------------------------------------------------------- crash recovery

    @Test
    public void unsaved_import_is_replayed_from_redo() {
        Registry target = open(TARGET);
        String json = "{\"format\":\"panda-utils/registry-export\",\"formatVersion\":1,"
                + "\"entries\":["
                + "{\"key\":\"a\",\"type\":\"string\",\"value\":\"1\",\"ttl\":120000},"
                + "{\"key\":\"b\",\"type\":\"int\",\"value\":2}"
                + "],\"relations\":[{\"source\":\"a\",\"target\":\"b\",\"type\":\"ref\"}]}";
        importer(target).importJson(json, RegistryImporter.Mode.REPLACE);
        // 模拟进程被杀：不调用 save() / close()

        Registry reopened = open(TARGET);
        assertEquals("1", reopened.getString("a"));
        assertEquals(2, reopened.getInt("b"));
        assertTrue("TTL 应通过 redo 恢复", reopened.getTtl("a") > 0L);
        assertEquals("b", reopened.getRelations().getRefTarget("a"));
    }

    @Test
    public void import_reports_counts_and_emits_one_event_per_written_key() {
        Registry target = open(TARGET);
        target.setString("existing", "1");
        final List<RegistryEvent> events = new ArrayList<>();
        target.addChangeListener(events::add);

        String json = "{\"format\":\"panda-utils/registry-export\",\"formatVersion\":1,"
                + "\"entries\":["
                + "{\"key\":\"existing\",\"type\":\"string\",\"value\":\"2\"},"
                + "{\"key\":\"fresh\",\"type\":\"string\",\"value\":\"3\"}"
                + "],\"relations\":[]}";
        RegistryImporter.Result result = importer(target)
                .importJson(json, RegistryImporter.Mode.REPLACE);

        assertEquals(1, result.getInserted());
        assertEquals(1, result.getUpdated());
        assertEquals(2, result.getWritten());
        assertEquals(2, events.size());
        assertNotNull(events.get(0));
        assertEquals(RegistryEvent.Type.SET, events.get(0).getType());
    }

    // ------------------------------------------------------------------- helpers

    @Test
    public void base64_roundtrips_every_length_and_rejects_garbage() {
        for (int length = 0; length < 16; length++) {
            byte[] data = new byte[length];
            for (int i = 0; i < length; i++) {
                data[i] = (byte) (i * 37 + 11);
            }
            String encoded = RegistryBase64.encode(data);
            assertEquals("length " + length, encoded.length() % 4, 0);
            assertArrayEquals("length " + length, data, RegistryBase64.decode(encoded));
        }
        try {
            RegistryBase64.decode("%%%");
            fail("Expected ImportFormatException");
        } catch (ImportFormatException expected) {
            // expected
        }
        try {
            RegistryBase64.decode("AA=A");
            fail("Expected ImportFormatException");
        } catch (ImportFormatException expected) {
            // expected
        }
    }

    @Test
    public void json_parser_is_strict_and_decodes_escapes() {
        Map<?, ?> parsed = (Map<?, ?>) RegistryJson.parse(
                "{\"s\":\"a\\u4e2d\\n\\\"b\",\"n\":-12,\"f\":1.5,\"t\":true,\"z\":null,"
                        + "\"a\":[1,2]}");
        assertEquals("a中\n\"b", parsed.get("s"));
        assertEquals(-12L, parsed.get("n"));
        assertEquals(1.5d, (Double) parsed.get("f"), 0d);
        assertEquals(Boolean.TRUE, parsed.get("t"));
        assertNull(parsed.get("z"));

        String[] invalid = {
                "{\"a\":1,\"a\":2}",
                "{\"a\":1} trailing",
                "{\"a\":\"\u0001\"}",
                "{\"a\":\"\\x\"}",
                "{\"a\":01}",
                "{\"a\":1.}",
        };
        for (String text : invalid) {
            try {
                RegistryJson.parse(text);
                fail("Expected ImportFormatException for: " + text);
            } catch (ImportFormatException expected) {
                // expected
            }
        }
    }
}
