package cn.panda.utils.library.Registry;

import cn.panda.utils.library.Registry.SnapshotManager.SnapshotFile;
import cn.panda.utils.library.Registry.SnapshotManager.SnapshotInfo;
import cn.panda.utils.library.Registry.exceptions.SnapshotException;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/**
 * Phase 3 P3-7: 文件级快照。
 *
 * <p>覆盖创建/恢复往返、CRC 与大小校验、未关闭拒绝、标签校验、
 * 缺失 redo/WAL 清理、清单字段、轮转与删除。
 */
public class SnapshotManagerTest {

    private static final String NAME = "snapshot-test";

    private File dir;
    private LocalFileAccess access;
    private final List<Registry> opened = new ArrayList<>();

    @Before
    public void setUp() throws IOException {
        dir = Files.createTempDirectory("reg-snapshot").toFile();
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
            for (File file : files) {
                file.delete();
            }
        }
        dir.delete();
    }

    private static RegistrySettings settings() {
        return RegistrySettings.defaults()
                .setFlushIntervalMs(0)
                .setFlushDirtyThreshold(0)
                .setUndoEnabled(false)
                .setTtlCleanupEnabled(false)
                .setAutoCompact(false);
    }

    private Registry open() {
        return open(settings());
    }

    private Registry open(RegistrySettings settings) {
        Registry registry = new Registry(NAME, access, settings);
        opened.add(registry);
        return registry;
    }

    private static SnapshotManager snapshots(Registry registry) {
        return new SnapshotManager(registry);
    }

    private static String mainFile() {
        return NAME + ".regbin";
    }

    // -------------------------------------------------------------- roundtrip

    @Test
    public void create_then_restore_roundtrip() {
        Registry registry = open();
        registry.setString("a", "1");
        registry.setString("b", "2");
        registry.setInt("n", 42);

        SnapshotInfo info = snapshots(registry).createSnapshot("v1");
        assertEquals(NAME, info.getRegistryName());
        assertEquals("v1", info.getTag());
        assertEquals(3, info.getKeyCount());
        assertTrue(info.getCreatedAt() > 0);
        assertTrue(info.getTotalBytes() > 0);
        assertTrue(info.getStorageVersion() >= FileBackend.VERSION);
        assertTrue(hasRole(info, SnapshotManager.ROLE_MAIN));
        assertTrue(access.exists(NAME + ".snapshot.v1.regbin"));
        assertTrue(access.exists(NAME + ".snapshot.v1.manifest.json"));

        registry.setString("a", "changed");
        registry.delete("b");
        registry.setString("c", "new");
        registry.close();

        SnapshotInfo restored = snapshots(registry).restoreSnapshot("v1");
        assertEquals("v1", restored.getTag());

        Registry reopened = open();
        assertEquals("1", reopened.getString("a"));
        assertEquals("2", reopened.getString("b"));
        assertEquals(42, reopened.getInt("n"));
        assertNull(reopened.get("c"));
    }

    @Test
    public void empty_registry_can_be_snapshotted_and_restored() {
        Registry registry = open();
        SnapshotInfo info = snapshots(registry).createSnapshot("empty");
        assertEquals(0, info.getKeyCount());
        assertTrue(access.exists(mainFile()));

        registry.setString("later", "value");
        registry.close();

        snapshots(registry).restoreSnapshot("empty");
        Registry reopened = open();
        assertNull(reopened.get("later"));
        assertNull(reopened.get("missing"));
    }

    @Test
    public void snapshot_includes_redo_log_when_present() {
        Registry registry = open();
        registry.setString("a", "1");
        SnapshotInfo info = snapshots(registry).createSnapshot("with-redo");
        assertTrue(access.exists(NAME + ".regbin.redo"));
        assertTrue("应包含 redo 文件: " + info, hasRole(info, SnapshotManager.ROLE_REDO));
    }

    @Test
    public void overwriting_same_tag_replaces_old_snapshot() {
        Registry registry = open();
        SnapshotManager manager = snapshots(registry);
        registry.setString("a", "1");
        manager.createSnapshot("same");
        registry.setString("a", "2");
        SnapshotInfo second = manager.createSnapshot("same");

        assertEquals(1, manager.listSnapshots().size());
        assertEquals(1, second.getKeyCount());
        registry.close();

        manager.restoreSnapshot("same");
        Registry reopened = open();
        assertEquals("2", reopened.getString("a"));
    }

    // ------------------------------------------------------------------ errors

    @Test
    public void restore_requires_closed_registry() {
        Registry registry = open();
        registry.setString("a", "1");
        SnapshotManager manager = snapshots(registry);
        manager.createSnapshot("v1");

        try {
            manager.restoreSnapshot("v1");
            fail("Expected SnapshotException");
        } catch (SnapshotException expected) {
            assertEquals("restoreSnapshot", expected.getOperation());
            assertEquals("v1", expected.getTag());
        }
        assertEquals("1", registry.getString("a"));
    }

    @Test
    public void restore_unknown_tag_fails() {
        Registry registry = open();
        registry.setString("a", "1");
        registry.close();
        try {
            snapshots(registry).restoreSnapshot("missing");
            fail("Expected SnapshotException");
        } catch (SnapshotException expected) {
            assertEquals("missing", expected.getTag());
        }
    }

    @Test
    public void corrupted_snapshot_file_is_rejected_without_touching_current_data() throws Exception {
        Registry registry = open();
        registry.setString("a", "original");
        snapshots(registry).createSnapshot("corrupt");
        registry.setString("a", "current");
        registry.close();

        File snapshotMain = new File(dir, NAME + ".snapshot.corrupt.regbin");
        assertTrue(snapshotMain.isFile());
        RandomAccessFile raf = new RandomAccessFile(snapshotMain, "rw");
        try {
            long length = raf.length();
            raf.seek(length - 1);
            int value = raf.read();
            raf.seek(length - 1);
            raf.write(value ^ 0xFF);
        } finally {
            raf.close();
        }

        try {
            snapshots(registry).restoreSnapshot("corrupt");
            fail("Expected SnapshotException");
        } catch (SnapshotException expected) {
            assertTrue(expected.getMessage().contains("corrupt")
                    || expected.getMessage().contains("CRC"));
        }

        Registry reopened = open();
        assertEquals("current", reopened.getString("a"));
    }

    @Test
    public void corrupted_manifest_is_rejected() throws Exception {
        Registry registry = open();
        registry.setString("a", "original");
        snapshots(registry).createSnapshot("bad-manifest");
        registry.setString("a", "current");
        registry.close();

        File manifest = new File(dir, NAME + ".snapshot.bad-manifest.manifest.json");
        FileOutputStream out = new FileOutputStream(manifest);
        try {
            out.write("{\"format\":\"wrong\"}".getBytes(StandardCharsets.UTF_8));
        } finally {
            out.close();
        }

        try {
            snapshots(registry).restoreSnapshot("bad-manifest");
            fail("Expected SnapshotException");
        } catch (SnapshotException expected) {
            assertEquals("bad-manifest", expected.getTag());
        }

        Registry reopened = open();
        assertEquals("current", reopened.getString("a"));
    }

    @Test
    public void restore_removes_redo_and_wal_missing_from_snapshot() {
        RegistrySettings noRedo = settings()
                .setRedoLogEnabled(false)
                .setUndoEnabled(false);
        Registry registry = open(noRedo);
        registry.setString("a", "snapshot");
        SnapshotInfo info = snapshots(registry).createSnapshot("main-only");
        assertFalse(hasRole(info, SnapshotManager.ROLE_REDO));
        assertFalse(hasRole(info, SnapshotManager.ROLE_WAL));

        registry.setString("a", "current");
        registry.close();

        writeFile(NAME + ".regbin.redo", "stale-redo");
        writeFile(NAME + ".regbin.wal", "stale-wal");

        snapshots(registry).restoreSnapshot("main-only");
        assertFalse(access.exists(NAME + ".regbin.redo"));
        assertFalse(access.exists(NAME + ".regbin.wal"));

        Registry reopened = open(noRedo);
        assertEquals("snapshot", reopened.getString("a"));
    }

    @Test
    public void invalid_tags_are_rejected() throws Exception {
        Registry registry = open();
        SnapshotManager manager = snapshots(registry);
        String[] invalid = {
                "", "a/b", "a\\b", "..", "a..b", "a b", "a?b", "tag\n",
                "01234567890123456789012345678901234567890123456789012345678901234"
        };
        for (String tag : invalid) {
            try {
                manager.createSnapshot(tag);
                fail("Expected IllegalArgumentException for tag: " + tag);
            } catch (IllegalArgumentException expected) {
                // expected
            }
        }
        registry.close();
        try {
            manager.restoreSnapshot("../escape");
            fail("Expected IllegalArgumentException");
        } catch (IllegalArgumentException expected) {
            // expected
        }
    }

    @Test
    public void valid_tags_are_accepted() {
        Registry registry = open();
        registry.setString("a", "1");
        SnapshotManager manager = snapshots(registry);
        String[] valid = {"v1", "before-import", "a.b_c-1", "2026.10.29", "x"};
        for (String tag : valid) {
            SnapshotInfo info = manager.createSnapshot(tag, 0);
            assertEquals(tag, info.getTag());
        }
        assertEquals(valid.length, manager.listSnapshots().size());
    }

    // ---------------------------------------------------------------- manifest

    @Test
    public void manifest_contains_required_fields_and_crc() throws Exception {
        Registry registry = open();
        registry.setString("a", "1");
        registry.setString("b", "2");
        snapshots(registry).createSnapshot("fields");

        File manifest = new File(dir, NAME + ".snapshot.fields.manifest.json");
        assertTrue(manifest.isFile());
        String json = new String(Files.readAllBytes(manifest.toPath()), StandardCharsets.UTF_8);
        Object parsed = RegistryJson.parse(json);
        assertTrue(parsed instanceof Map);
        @SuppressWarnings("unchecked")
        Map<String, Object> root = (Map<String, Object>) parsed;

        assertEquals(SnapshotManager.FORMAT, root.get("format"));
        assertEquals(Long.valueOf(SnapshotManager.FORMAT_VERSION), root.get("formatVersion"));
        assertEquals(NAME, root.get("registry"));
        assertEquals("fields", root.get("tag"));
        assertEquals(Long.valueOf(2), root.get("keyCount"));
        assertTrue(((Long) root.get("createdAt")) > 0L);
        assertTrue(((Long) root.get("storageVersion")) >= FileBackend.VERSION);

        Object filesValue = root.get("files");
        assertTrue(filesValue instanceof List);
        Set<String> roles = new HashSet<>();
        for (Object item : (List<?>) filesValue) {
            @SuppressWarnings("unchecked")
            Map<String, Object> file = (Map<String, Object>) item;
            String role = (String) file.get("role");
            String name = (String) file.get("name");
            roles.add(role);
            assertTrue(name.startsWith(NAME + ".snapshot.fields."));
            assertTrue(((Long) file.get("size")) > 0L);
            long crc = (Long) file.get("crc32");
            assertTrue(crc >= 0L && crc <= 0xFFFFFFFFL);
        }
        assertTrue(roles.contains(SnapshotManager.ROLE_MAIN));

        SnapshotInfo listed = snapshots(registry).listSnapshots().get(0);
        assertEquals("fields", listed.getTag());
        assertEquals(2, listed.getKeyCount());
        assertNotNull(listed.getFiles().get(0));
    }

    // --------------------------------------------------------------- retention

    @Test
    public void keep_n_retains_newest_snapshots() throws Exception {
        Registry registry = open();
        registry.setString("a", "1");
        SnapshotManager manager = snapshots(registry);

        manager.createSnapshot("s1", 2);
        Thread.sleep(5);
        manager.createSnapshot("s2", 2);
        Thread.sleep(5);
        manager.createSnapshot("s3", 2);

        List<SnapshotInfo> listed = manager.listSnapshots();
        assertEquals(2, listed.size());
        assertEquals("s3", listed.get(0).getTag());
        assertEquals("s2", listed.get(1).getTag());
        assertFalse(access.exists(NAME + ".snapshot.s1.manifest.json"));
        assertFalse(access.exists(NAME + ".snapshot.s1.regbin"));

        assertEquals(1, manager.pruneSnapshots(1));
        assertEquals(1, manager.listSnapshots().size());
        assertEquals("s3", manager.listSnapshots().get(0).getTag());

        assertTrue(manager.deleteSnapshot("s3"));
        assertFalse(manager.deleteSnapshot("s3"));
        assertTrue(manager.listSnapshots().isEmpty());
    }

    @Test
    public void deleting_snapshot_removes_all_related_files() {
        Registry registry = open();
        registry.setString("a", "1");
        SnapshotManager manager = snapshots(registry);
        manager.createSnapshot("gone");

        assertTrue(access.exists(NAME + ".snapshot.gone.regbin"));
        assertTrue(manager.deleteSnapshot("gone"));
        assertFalse(access.exists(NAME + ".snapshot.gone.regbin"));
        assertFalse(access.exists(NAME + ".snapshot.gone.redo"));
        assertFalse(access.exists(NAME + ".snapshot.gone.wal"));
        assertFalse(access.exists(NAME + ".snapshot.gone.manifest.json"));
    }

    // ------------------------------------------------------------------ helpers

    private static boolean hasRole(SnapshotInfo info, String role) {
        for (SnapshotFile file : info.getFiles()) {
            if (role.equals(file.getRole())) {
                return true;
            }
        }
        return false;
    }

    private void writeFile(String name, String content) {
        try {
            File file = new File(dir, name);
            FileOutputStream out = new FileOutputStream(file);
            try {
                out.write(content.getBytes(StandardCharsets.UTF_8));
            } finally {
                out.close();
            }
        } catch (IOException e) {
            throw new RuntimeException(e);
        }
    }
}
