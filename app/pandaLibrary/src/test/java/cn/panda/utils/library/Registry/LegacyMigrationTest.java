package cn.panda.utils.library.Registry;

import cn.panda.utils.library.Registry.exceptions.VersionMismatchException;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.io.File;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.List;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/**
 * Phase 3A: 打开 V1/V2 文件时一次性升级为当前格式并覆盖原文件。
 */
public class LegacyMigrationTest {

    private static final String NAME = "mig";

    private File dir;
    private LocalFileAccess access;

    @Before
    public void setUp() throws IOException {
        dir = Files.createTempDirectory("reg-migrate").toFile();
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

    private File regbin() {
        return new File(dir, NAME + ".regbin");
    }

    private File file(String suffix) {
        return new File(dir, NAME + ".regbin" + suffix);
    }

    private int versionOf(File f) throws IOException {
        byte[] raw = Files.readAllBytes(f.toPath());
        return ByteBuffer.wrap(raw, 4, 2).getShort();
    }

    private int versionOnDisk() throws IOException {
        return versionOf(regbin());
    }

    private void write(byte[] content) throws IOException {
        LegacyFixture.write(dir.toPath(), NAME + ".regbin", content);
    }

    @Test
    public void v2_upgrades_in_place_and_keeps_values() throws Exception {
        byte[] original = LegacyFixture.v2(
                LegacyFixture.entry("a", "hello"),
                LegacyFixture.entry("n", 42L));
        write(original);

        Registry registry = open();
        try {
            assertEquals(2, registry.getMigratedFromVersion());
            assertNotNull(registry.getMigrationReport());
            assertEquals(2, registry.getMigrationReport().getFromVersion());
            assertEquals(FileBackend.VERSION, registry.getMigrationReport().getToVersion());
            assertEquals("hello", registry.get("a"));
            assertEquals(42, ((Number) registry.get("n")).intValue());
            assertFalse("升级后文件已是 V3", registry.getMigratedFromVersion() == 3);
        } finally {
            registry.close();
        }

        assertEquals(FileBackend.VERSION, versionOnDisk());
        assertTrue("旧格式原始字节要保留为 .legacy.bak", file(".legacy.bak").exists());
        assertArrayEquals(original, Files.readAllBytes(file(".legacy.bak").toPath()));
        assertTrue("writeFile 会把升级前的文件转成 .bak", file(".bak").exists());
        assertEquals(2, versionOf(file(".bak")));

        Registry reopened = open();
        try {
            assertEquals("再次打开不应再迁移", 0, reopened.getMigratedFromVersion());
            assertNull(reopened.getMigrationReport());
            assertEquals("hello", reopened.get("a"));
        } finally {
            reopened.close();
        }
    }

    @Test
    public void v1_upgrades_in_place() throws Exception {
        write(LegacyFixture.v1(LegacyFixture.entry("a", "one")));

        Registry registry = open();
        try {
            assertEquals(1, registry.getMigratedFromVersion());
            assertEquals("one", registry.get("a"));
        } finally {
            registry.close();
        }
        assertEquals(FileBackend.VERSION, versionOnDisk());
        assertEquals(1, versionOf(file(".legacy.bak")));
    }

    @Test
    public void upgrade_is_idempotent() throws Exception {
        write(LegacyFixture.v2(LegacyFixture.entry("a", "x")));

        open().close();
        byte[] afterFirst = Files.readAllBytes(regbin().toPath());
        open().close();
        byte[] afterSecond = Files.readAllBytes(regbin().toPath());

        assertArrayEquals("第二次打开是纯 V3 读取，不应改写文件", afterFirst, afterSecond);
    }

    @Test
    public void legacy_ref_becomes_segment_relation_and_null_entry() throws Exception {
        write(LegacyFixture.v2(
                LegacyFixture.relation("a", Serializer.REF, "b"),
                LegacyFixture.entry("b", "x")));

        Registry registry = open();
        try {
            assertEquals("b", registry.getRelations().getRefTarget("a"));
            assertNull("关系 source 不应再把目标 key 字节当 MsgPack 解码", registry.get("a"));
            assertEquals("x", registry.get("b"));
            assertTrue(registry.list().contains("a"));
            assertTrue(registry.list().contains("b"));
            assertEquals(1, registry.getMigrationReport().getRefsConverted());
            assertTrue(registry.getMigrationReport().getDroppedRelations().isEmpty());
        } finally {
            registry.close();
        }

        FileBackend backend = FileBackend.open(NAME + ".regbin", access);
        assertEquals(Serializer.NULL,
                backend.getIndexTable().findByName("a").getTypeId());
        assertTrue("关系应写入关系段", backend.getRelationsData().length > 0);
        assertEquals("b", backend.getIndexTable().findByName("b").getName());

        Registry reopened = open();
        try {
            assertEquals("b", reopened.getRelations().getRefTarget("a"));
            assertNull(reopened.get("a"));
        } finally {
            reopened.close();
        }
    }

    @Test
    public void dissociate_after_upgrade_is_stable() throws Exception {
        write(LegacyFixture.v2(
                LegacyFixture.relation("a", Serializer.REF, "b"),
                LegacyFixture.entry("b", "x")));

        Registry registry = open();
        try {
            registry.dissociateRef("a");
        } finally {
            registry.close();
        }

        Registry reopened = open();
        try {
            assertNull("升级转换后 dissociate 不应被旧 REF 条目复活",
                    reopened.getRelations().getRefTarget("a"));
            assertEquals("x", reopened.get("b"));
        } finally {
            reopened.close();
        }
    }

    @Test
    public void legacy_oneway_and_mutual_are_converted() throws Exception {
        write(LegacyFixture.v2(
                LegacyFixture.relation("a", Serializer.ASSOC_ONEWAY, "b"),
                LegacyFixture.entry("b", "x"),
                LegacyFixture.relation("c", Serializer.ASSOC_MUTUAL, "d"),
                LegacyFixture.entry("d", "y")));

        Registry registry = open();
        try {
            assertEquals(1, registry.getMigrationReport().getOnewaysConverted());
            assertEquals(1, registry.getMigrationReport().getMutualsConverted());
            assertEquals("a", registry.getRelations().getOnewaySource("b"));
            assertTrue(registry.getRelations().getMutualPartners("c").contains("d"));
            assertTrue(registry.getRelations().getMutualPartners("d").contains("c"));
        } finally {
            registry.close();
        }

        Registry reopened = open();
        try {
            assertEquals("a", reopened.getRelations().getOnewaySource("b"));
            assertTrue(reopened.getRelations().getMutualPartners("d").contains("c"));
        } finally {
            reopened.close();
        }
    }

    @Test
    public void dangling_legacy_relation_is_dropped_and_reported() throws Exception {
        write(LegacyFixture.v2(
                LegacyFixture.relation("a", Serializer.REF, "missing")));

        Registry registry = open();
        try {
            assertNull(registry.getRelations().getRefTarget("a"));
            assertNull(registry.get("a"));
            assertTrue(registry.list().contains("a"));
            assertEquals(1, registry.getMigrationReport().getDanglingDropped());
            assertTrue(registry.getMigrationReport().hasLoss());
            assertEquals(1, registry.getMigrationReport().getDroppedRelations().size());
        } finally {
            registry.close();
        }
    }

    @Test
    public void cyclic_legacy_relations_keep_first_edge() throws Exception {
        write(LegacyFixture.v2(
                LegacyFixture.relation("a", Serializer.REF, "b"),
                LegacyFixture.relation("b", Serializer.REF, "a")));

        Registry registry = open();
        try {
            assertEquals(1, registry.getMigrationReport().getRefsConverted());
            assertEquals(1, registry.getMigrationReport().getCycleDropped());
            assertEquals("b", registry.getRelations().getRefTarget("a"));
            assertNull(registry.getRelations().getRefTarget("b"));
        } finally {
            registry.close();
        }
    }

    @Test
    public void unknown_legacy_types_are_preserved_as_bytes() throws Exception {
        write(LegacyFixture.v2(
                LegacyFixture.entry("x", Serializer.MULTI, new byte[]{1, 2, 3})));

        Registry registry = open();
        try {
            assertEquals(1, registry.getMigrationReport().getUnknownTypeEntries());
            assertEquals("x", registry.getMigrationReport().getUnknownTypeKeys().get(0));
            Object value = registry.get("x");
            assertTrue(value instanceof byte[]);
            assertArrayEquals(new byte[]{1, 2, 3}, (byte[]) value);
        } finally {
            registry.close();
        }

        FileBackend backend = FileBackend.open(NAME + ".regbin", access);
        assertEquals(Serializer.BYTES, backend.getIndexTable().findByName("x").getTypeId());
    }

    @Test
    public void stale_redo_and_wal_from_legacy_era_are_purged() throws Exception {
        write(LegacyFixture.v2(
                LegacyFixture.relation("a", Serializer.REF, "b"),
                LegacyFixture.entry("b", "x")));
        Files.write(file(".redo").toPath(), "STALE_REDO_MARKER".getBytes(StandardCharsets.UTF_8));
        Files.write(file(".wal").toPath(), "STALE_WAL_MARKER".getBytes(StandardCharsets.UTF_8));

        Registry registry = open();
        try {
            assertFalse("旧 redo 必须先删除，否则回放会让旧 REF 条目复活", file(".redo").exists());
            assertFalse("旧 WAL 引用旧索引布局，必须删除", file(".wal").exists());
            assertFalse(file(".redo.corrupt").exists());
            assertEquals(0, registry.getUndoCount());
            assertEquals("b", registry.getRelations().getRefTarget("a"));
        } finally {
            registry.close();
        }
    }

    @Test
    public void upgrade_cleans_stale_tmp_file() throws Exception {
        write(LegacyFixture.v2(LegacyFixture.entry("a", "x")));
        Files.write(file(".tmp").toPath(), new byte[]{9, 9, 9});

        open().close();
        assertFalse(file(".tmp").exists());
    }

    @Test
    public void upgrade_can_be_disabled_and_leaves_file_untouched() throws Exception {
        byte[] original = LegacyFixture.v2(LegacyFixture.entry("a", "x"));
        write(original);
        RegistrySettings strict = settings().setUpgradeLegacyOnOpen(false);

        try {
            new Registry(NAME, access, strict);
            fail("Expected VersionMismatchException");
        } catch (VersionMismatchException expected) {
            assertTrue(expected.getMessage().contains("legacy format"));
        }
        assertArrayEquals("拒绝升级时绝不能改动原文件", original,
                Files.readAllBytes(regbin().toPath()));
    }

    @Test
    public void legacy_backup_can_be_disabled() throws Exception {
        write(LegacyFixture.v2(LegacyFixture.entry("a", "x")));
        RegistrySettings noBackup = settings().setKeepLegacyBackup(false);

        Registry registry = new Registry(NAME, access, noBackup);
        try {
            assertNull(registry.getMigrationReport().getBackupName());
            assertEquals("x", registry.get("a"));
        } finally {
            registry.close();
        }
        assertFalse(file(".legacy.bak").exists());
        assertTrue("常规 .bak 仍由 writeFile 生成", file(".bak").exists());
    }

    @Test
    public void legacy_backup_can_be_discarded_after_upgrade() throws Exception {
        write(LegacyFixture.v2(LegacyFixture.entry("a", "x")));

        Registry registry = open();
        try {
            assertTrue(file(".legacy.bak").exists());
            registry.discardLegacyBackup();
            assertFalse(file(".legacy.bak").exists());
        } finally {
            registry.close();
        }
    }

    @Test
    public void compressed_legacy_file_upgrades_correctly() throws Exception {
        byte[] repetitive = new byte[8192];
        for (int i = 0; i < repetitive.length; i++) {
            repetitive[i] = (byte) ('a' + (i % 4));
        }
        write(LegacyFixture.v2Compressed(
                LegacyFixture.entry("blob", repetitive),
                LegacyFixture.relation("r", Serializer.REF, "blob")));

        Registry registry = open();
        try {
            assertArrayEquals(repetitive, (byte[]) registry.get("blob"));
            assertEquals("blob", registry.getRelations().getRefTarget("r"));
        } finally {
            registry.close();
        }

        Registry reopened = open();
        try {
            assertArrayEquals(repetitive, (byte[]) reopened.get("blob"));
        } finally {
            reopened.close();
        }
    }

    @Test
    public void migration_report_is_exposed_for_observability() throws Exception {
        write(LegacyFixture.v2(
                LegacyFixture.entry("a", "x"),
                LegacyFixture.relation("r", Serializer.REF, "a")));

        Registry registry = open();
        try {
            MigrationReport report = registry.getMigrationReport();
            assertNotNull(report);
            assertEquals(1, report.getDataEntries());
            assertEquals(1, report.getRefsConverted());
            assertFalse(report.hasLoss());
            assertTrue(report.toString().contains("refs=1"));
            List<String> unknown = report.getUnknownTypeKeys();
            assertTrue(unknown.isEmpty());
        } finally {
            registry.close();
        }
    }
}
