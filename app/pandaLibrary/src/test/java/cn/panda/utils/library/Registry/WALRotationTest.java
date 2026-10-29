package cn.panda.utils.library.Registry;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/** P2-6: WAL 达到上限后自动轮转，而不是让正常写入失败。 */
public class WALRotationTest {

    /** Registry 会在名字后追加 .regbin；WALBackend.open 再追加 .wal。 */
    private static final String NAME = "rotation";

    private File dir;
    private LocalFileAccess access;

    @Before
    public void setUp() throws IOException {
        dir = Files.createTempDirectory("reg-wal-rotate").toFile();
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

    private static WALBackend.WALEntry entry(int txId, String name) {
        return new WALBackend.WALEntry(1L, txId, WALBackend.OP_SET, txId,
                name, Serializer.STRING, name.getBytes(StandardCharsets.UTF_8));
    }

    @Test
    public void compact_keeps_recent_half_and_persists() throws Exception {
        WALBackend wal = new WALBackend(NAME + ".wal", access, 10);
        for (int i = 1; i <= 10; i++) {
            wal.append(entry(i, "k" + i));
        }
        assertTrue(wal.shouldCompact());

        wal.compact();
        assertEquals(5, wal.getEntryCount());
        assertEquals("k6", wal.getEntries().get(0).getOldName());
        assertFalse(wal.shouldCompact());

        wal.save();
        WALBackend loaded = WALBackend.open(NAME, access, 10);
        assertEquals(5, loaded.getEntryCount());
        assertEquals("k10", loaded.getEntries().get(4).getOldName());
    }

    @Test
    public void registry_rotates_wal_instead_of_failing() {
        RegistrySettings settings = RegistrySettings.defaults()
                .setFlushIntervalMs(0)
                .setFlushDirtyThreshold(0)
                .setUndoEnabled(true)
                .setMaxUndoDepth(20)
                .setWalMaxEntries(20)
                .setRedoLogEnabled(false);

        Registry registry = new Registry(NAME, access, settings);
        try {
            for (int i = 0; i < 200; i++) {
                registry.setString("k" + i, "v" + i);
            }
            registry.save();

            WALBackend wal = WALBackend.open(NAME, access, 20);
            assertTrue("WAL 不应无限增长", wal.getEntryCount() <= 20);

            // 轮转后最近的 undo 仍然有效
            registry.setString("last", "value");
            registry.undo();
            assertEquals("", registry.getString("last"));
        } finally {
            registry.close();
        }
    }

    @Test
    public void undoing_after_rotation_does_not_throw() {
        RegistrySettings settings = RegistrySettings.defaults()
                .setFlushIntervalMs(0)
                .setFlushDirtyThreshold(0)
                .setUndoEnabled(true)
                .setMaxUndoDepth(5)
                .setWalMaxEntries(5)
                .setRedoLogEnabled(false);

        Registry registry = new Registry(NAME, access, settings);
        try {
            for (int i = 0; i < 20; i++) {
                registry.setString("k", "v" + i);
            }
            // 只有最近 5 条历史可撤销；循环 undo 不应抛异常
            for (int i = 0; i < 20; i++) {
                registry.undo();
            }
            assertEquals(0, registry.getUndoCount());
        } finally {
            registry.close();
        }
    }
}
