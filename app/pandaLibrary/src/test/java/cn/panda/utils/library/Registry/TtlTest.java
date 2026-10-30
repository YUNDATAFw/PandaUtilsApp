package cn.panda.utils.library.Registry;

import cn.panda.utils.library.Registry.exceptions.FileCorruptedException;
import cn.panda.utils.library.Registry.exceptions.KeyNotFoundException;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.io.File;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/**
 * Phase 3 P3-4: TTL 过期清理 + V4 扩展段。
 *
 * <p>覆盖：API 边界、持久化往返、V3→V4 升级、redo 崩溃恢复、后台调度、
 * 关系级联、变更事件、元数据编解码与损坏检测。
 */
public class TtlTest {

    private static final String NAME = "ttl-test";
    private static final String REGBIN = NAME + ".regbin";

    private File dir;
    private LocalFileAccess access;

    @Before
    public void setUp() throws IOException {
        dir = Files.createTempDirectory("reg-ttl").toFile();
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

    /** 默认关闭后台清理，保证用例可确定性控制过期时点。 */
    private static RegistrySettings settings() {
        return RegistrySettings.defaults()
                .setFlushIntervalMs(0)
                .setFlushDirtyThreshold(0)
                .setUndoEnabled(false)
                .setTtlCleanupEnabled(false);
    }

    private static RegistrySettings backgroundSettings() {
        return settings().setTtlCleanupEnabled(true);
    }

    private Registry open() {
        return new Registry(NAME, access, settings());
    }

    private Registry open(RegistrySettings settings) {
        return new Registry(NAME, access, settings);
    }

    private static void sleep(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private static void awaitGone(Registry registry, String key) {
        long deadline = System.currentTimeMillis() + 5000L;
        while (System.currentTimeMillis() < deadline) {
            if (!registry.exists(key)) {
                return;
            }
            sleep(20L);
        }
        assertFalse("key '" + key + "' should be purged by background TTL", registry.exists(key));
    }

    private int versionOnDisk() throws IOException {
        byte[] raw = readFile();
        return ByteBuffer.wrap(raw, 4, 2).getShort();
    }

    private int metaLengthOnDisk() throws IOException {
        byte[] raw = readFile();
        int version = ByteBuffer.wrap(raw, 4, 2).getShort();
        if (version < 4) {
            return 0;
        }
        return ByteBuffer.wrap(raw, FileBackend.OFFSET_META_LENGTH, 4).getInt();
    }

    private byte[] readFile() throws IOException {
        return Files.readAllBytes(new File(dir, REGBIN).toPath());
    }

    private static final class Recorder implements ChangeListener {
        final List<RegistryEvent> events = new ArrayList<>();

        @Override
        public void onChange(RegistryEvent event) {
            events.add(event);
        }
    }

    // ---------------------------------------------------------------- API edges

    @Test
    public void setTtl_requires_existing_key() {
        Registry registry = open();
        try {
            registry.setTtl("missing", 1000L);
            fail("Expected KeyNotFoundException");
        } catch (KeyNotFoundException expected) {
            // expected
        } finally {
            registry.close();
        }
    }

    @Test
    public void setTtl_rejects_non_positive_duration() {
        Registry registry = open();
        try {
            registry.setString("a", "1");
            try {
                registry.setTtl("a", 0);
                fail("Expected IllegalArgumentException");
            } catch (IllegalArgumentException expected) {
                // expected
            }
            try {
                registry.setTtl("a", -5);
                fail("Expected IllegalArgumentException");
            } catch (IllegalArgumentException expected) {
                // expected
            }
        } finally {
            registry.close();
        }
    }

    @Test
    public void getTtl_returns_remaining_and_minus_one_when_absent() {
        Registry registry = open();
        try {
            registry.setString("a", "1");
            assertEquals(-1L, registry.getTtl("a"));
            assertEquals(-1L, registry.getTtlExpireAt("a"));
            assertFalse(registry.hasTtl("a"));

            registry.setTtl("a", 60_000L);
            long remaining = registry.getTtl("a");
            assertTrue("剩余时间应大于 0: " + remaining, remaining > 0L);
            assertTrue("剩余时间不应超过设置值: " + remaining, remaining <= 60_000L);
            assertTrue(registry.getTtlExpireAt("a") > System.currentTimeMillis());
            assertTrue(registry.hasTtl("a"));
            assertEquals(1, registry.getTtlCount());
        } finally {
            registry.close();
        }
    }

    @Test
    public void clearTtl_removes_metadata() {
        Registry registry = open();
        try {
            registry.setString("a", "1");
            registry.setTtl("a", 60_000L);
            assertTrue(registry.clearTtl("a"));
            assertFalse(registry.clearTtl("a"));
            assertEquals(-1L, registry.getTtl("a"));
            assertEquals(0, registry.getTtlCount());
        } finally {
            registry.close();
        }
    }

    @Test
    public void delete_clears_ttl() {
        Registry registry = open();
        try {
            registry.setString("a", "1");
            registry.setTtl("a", 60_000L);
            registry.delete("a");
            assertEquals(-1L, registry.getTtl("a"));
            assertEquals(0, registry.getTtlCount());
        } finally {
            registry.close();
        }
    }

    @Test
    public void overwriting_value_keeps_ttl() {
        Registry registry = open();
        try {
            registry.setString("a", "1");
            registry.setTtl("a", 60_000L);
            registry.setString("a", "2");
            assertEquals("2", registry.getString("a"));
            assertTrue(registry.getTtl("a") > 0L);
        } finally {
            registry.close();
        }
    }

    // ---------------------------------------------------------------- purge

    @Test
    public void purge_removes_only_expired_keys_and_emits_delete_event() {
        Registry registry = open();
        Recorder recorder = new Recorder();
        try {
            registry.setString("expired", "x");
            registry.setString("alive", "y");
            registry.setTtl("expired", 1L);
            registry.setTtl("alive", 60_000L);
            registry.addChangeListener(recorder);

            sleep(20L);
            assertEquals(1, registry.purgeExpiredTtl());

            assertNull(registry.get("expired"));
            assertFalse(registry.exists("expired"));
            assertEquals("y", registry.getString("alive"));
            assertEquals(-1L, registry.getTtl("expired"));
            assertTrue(registry.getTtl("alive") > 0L);

            assertEquals(1, recorder.events.size());
            assertEquals(RegistryEvent.Type.DELETE, recorder.events.get(0).getType());
            assertEquals("expired", recorder.events.get(0).getKey());
            assertEquals("x", recorder.events.get(0).getOldValue());

            assertEquals("再次清理没有可删除项", 0, registry.purgeExpiredTtl());
        } finally {
            registry.close();
        }
    }

    @Test
    public void purge_cascades_relations() {
        Registry registry = open();
        try {
            registry.setString("a", "1");
            registry.setString("b", "2");
            registry.link("a", "b");
            registry.setTtl("a", 1L);

            sleep(20L);
            assertEquals(1, registry.purgeExpiredTtl());

            assertFalse(registry.exists("a"));
            assertEquals("2", registry.getString("b"));
            assertNull("关系应随 key 级联删除", registry.getRelations().getRefTarget("a"));
        } finally {
            registry.close();
        }
    }

    // ------------------------------------------------------------ persistence

    @Test
    public void ttl_survives_save_and_reopen_in_v4() throws Exception {
        Registry registry = open();
        try {
            registry.setString("a", "1");
            registry.setTtl("a", 60_000L);
            registry.save();
        } finally {
            registry.close();
        }

        assertEquals("首次写 TTL 应升级 V4", FileBackend.VERSION_V4, versionOnDisk());
        assertTrue(metaLengthOnDisk() > 0);

        Registry reopened = open();
        try {
            assertTrue(reopened.getTtl("a") > 0L);
            assertEquals(FileBackend.VERSION_V4, reopened.getStorageVersion());
            assertEquals("1", reopened.getString("a"));
        } finally {
            reopened.close();
        }
    }

    @Test
    public void v3_file_without_ttl_stays_v3() throws Exception {
        Registry registry = open();
        try {
            registry.setString("a", "1");
            registry.save();
            assertEquals(FileBackend.VERSION, registry.getStorageVersion());
        } finally {
            registry.close();
        }
        assertEquals(FileBackend.VERSION, versionOnDisk());
        assertEquals(0, metaLengthOnDisk());

        Registry reopened = open();
        try {
            assertEquals(FileBackend.VERSION, reopened.getStorageVersion());
            assertEquals("1", reopened.getString("a"));
        } finally {
            reopened.close();
        }
    }

    @Test
    public void v4_upgrade_is_one_way() throws Exception {
        Registry registry = open();
        try {
            registry.setString("a", "1");
            registry.setTtl("a", 60_000L);
            registry.save();
            assertTrue(registry.clearTtl("a"));
            registry.save();
            assertEquals(FileBackend.VERSION_V4, registry.getStorageVersion());
        } finally {
            registry.close();
        }
        assertEquals("清除全部 TTL 后仍按 V4 写", FileBackend.VERSION_V4, versionOnDisk());
    }

    @Test
    public void unsaved_ttl_is_replayed_from_redo_after_crash() {
        Registry crashed = open();
        // 模拟进程被杀：不调用 save()/close()
        crashed.setString("a", "1");
        crashed.setTtl("a", 60_000L);

        Registry reopened = open();
        try {
            assertEquals("1", reopened.getString("a"));
            assertTrue("未落盘的 TTL 应通过 redo 恢复", reopened.getTtl("a") > 0L);
        } finally {
            reopened.close();
        }
    }

    @Test
    public void deleted_key_does_not_resurrect_ttl_after_replay() {
        Registry crashed = open();
        crashed.setString("a", "1");
        crashed.setTtl("a", 60_000L);
        crashed.delete("a");

        Registry reopened = open();
        try {
            assertNull(reopened.get("a"));
            assertEquals(-1L, reopened.getTtl("a"));
            assertEquals(0, reopened.getTtlCount());
        } finally {
            reopened.close();
        }
    }

    @Test
    public void expired_ttl_is_removed_from_metadata_on_delete_and_persist() throws Exception {
        Registry registry = open();
        try {
            registry.setString("a", "1");
            registry.setTtl("a", 60_000L);
            registry.delete("a");
            registry.save();
        } finally {
            registry.close();
        }

        Registry reopened = open();
        try {
            assertEquals(-1L, reopened.getTtl("a"));
            assertEquals(0, reopened.getTtlCount());
        } finally {
            reopened.close();
        }
    }

    // ------------------------------------------------------------- background

    @Test
    public void background_cleanup_removes_expired_key() {
        Registry registry = open(backgroundSettings());
        try {
            registry.setString("a", "1");
            registry.setTtl("a", 30L);
            awaitGone(registry, "a");
            assertEquals(-1L, registry.getTtl("a"));
        } finally {
            registry.close();
        }
    }

    @Test
    public void disabled_background_cleanup_keeps_expired_key_until_manual_purge() {
        Registry registry = open();
        try {
            registry.setString("a", "1");
            registry.setTtl("a", 1L);
            sleep(30L);
            assertTrue("后台清理关闭时 key 仍应存在", registry.exists("a"));
            assertEquals(1, registry.purgeExpiredTtl());
            assertFalse(registry.exists("a"));
        } finally {
            registry.close();
        }
    }

    @Test
    public void already_expired_ttl_is_purged_shortly_after_open() {
        Registry registry = open();
        registry.setString("a", "1");
        registry.setTtl("a", 40L);
        registry.save();
        registry.close();

        sleep(80L);

        Registry reopened = open(backgroundSettings());
        try {
            awaitGone(reopened, "a");
            assertEquals(-1L, reopened.getTtl("a"));
        } finally {
            reopened.close();
        }
    }

    @Test
    public void redo_compaction_keeps_latest_ttl_snapshot() {
        RegistrySettings settings = settings().setRedoCompactThreshold(1);
        Registry crashed = open(settings);
        // 模拟崩溃：不 save/close，让全部 TTL 都靠 redo 恢复
        crashed.setString("a", "1");
        crashed.setString("b", "2");
        crashed.setTtl("a", 60_000L);
        crashed.setTtl("b", 60_000L);
        crashed.setTtl("a", 120_000L);

        Registry reopened = open(settings);
        try {
            assertEquals(2, reopened.getTtlCount());
            assertTrue(reopened.getTtl("a") > reopened.getTtl("b"));
            assertEquals("1", reopened.getString("a"));
            assertEquals("2", reopened.getString("b"));
        } finally {
            reopened.close();
        }
    }

    // ------------------------------------------------------------- metadata

    @Test
    public void metadata_codec_roundtrip() {
        Map<String, Long> source = new HashMap<>();
        source.put("b", 200L);
        source.put("a", 100L);
        byte[] encoded = TtlManager.encode(source);
        Map<String, Long> decoded = TtlManager.decode(encoded, "test");
        assertEquals(source, decoded);
        assertTrue(TtlManager.encode(new HashMap<String, Long>()).length == 0);
    }

    @Test
    public void corrupt_metadata_is_rejected() {
        byte[] encoded = TtlManager.encode(java.util.Collections.singletonMap("a", 1L));
        byte[] truncated = new byte[encoded.length - 1];
        System.arraycopy(encoded, 0, truncated, 0, truncated.length);
        try {
            TtlManager.decode(truncated, "test");
            fail("Expected FileCorruptedException");
        } catch (FileCorruptedException expected) {
            // expected
        }

        byte[] badVersion = encoded.clone();
        badVersion[3] = (byte) 9;
        try {
            TtlManager.decode(badVersion, "test");
            fail("Expected FileCorruptedException");
        } catch (FileCorruptedException expected) {
            // expected
        }
    }

    @Test
    public void manager_poll_skips_overwritten_deadlines() {
        AtomicLong now = new AtomicLong(1_000L);
        TtlManager manager = new TtlManager(() -> { }, null, now::get);
        manager.put("a", 1_100L);
        manager.put("a", 1_300L);
        manager.put("b", 1_200L);

        assertEquals(0, manager.pollExpired(1_150L).size());
        now.set(1_150L);
        assertEquals(150L, manager.getRemaining("a"));
        assertEquals(50L, manager.getRemaining("b"));

        List<String> expired = manager.pollExpired(1_250L);
        assertEquals(1, expired.size());
        assertEquals("b", expired.get(0));
        assertEquals(-1L, manager.getRemaining("b"));

        expired = manager.pollExpired(1_400L);
        assertEquals(1, expired.size());
        assertEquals("a", expired.get(0));
        manager.close();
    }

    @Test
    public void corrupt_v4_metadata_recovers_from_backup() throws Exception {
        Registry registry = open();
        try {
            registry.setString("a", "1");
            registry.setTtl("a", 60_000L);
            registry.save();
            registry.setString("b", "2");
            registry.save();
        } finally {
            registry.close();
        }

        byte[] raw = readFile();
        int metaOffset = ByteBuffer.wrap(raw, FileBackend.OFFSET_META, 4).getInt();
        // 破坏扩展段版本号（同时也会让 CRC 不匹配），期望从 .bak 恢复
        raw[metaOffset + 3] = (byte) 9;
        Files.write(new File(dir, REGBIN).toPath(), raw);

        FileBackend recovered = FileBackend.open(REGBIN, access);
        assertTrue(recovered.isRecoveredFromBackup());
        assertTrue(recovered.getTtlMetadata().containsKey("a"));
        assertTrue(recovered.getTtlMetadata().get("a") > System.currentTimeMillis());
    }

    @Test
    public void manager_replace_all_rebuilds_schedule_state() {
        AtomicLong now = new AtomicLong(1_000L);
        TtlManager manager = new TtlManager(() -> { }, null, now::get);
        manager.put("old", 5_000L);

        Map<String, Long> replacement = new HashMap<>();
        replacement.put("new", 2_000L);
        manager.replaceAll(replacement);

        assertEquals(-1L, manager.getRemaining("old"));
        assertEquals(1_000L, manager.getRemaining("new"));
        assertEquals(1, manager.size());
        manager.close();
    }
}
