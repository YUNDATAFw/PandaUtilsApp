package cn.panda.utils.library.Registry;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * P2-1: 进程在保存前崩溃（没有 close、没有 save）时，重新打开必须从 redo log 补齐数据与关系。
 */
public class RegistryRedoRecoveryTest {

    /** Registry 会在名字后追加 {@code .regbin}，这里保持不带后缀，便于直接打开同名 redo。 */
    private static final String NAME = "redo-recovery";
    private static final String REGBIN = NAME + ".regbin";

    private File dir;
    private LocalFileAccess access;

    @Before
    public void setUp() throws IOException {
        dir = Files.createTempDirectory("reg-redo-recovery").toFile();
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

    private static RegistrySettings settings() {
        return RegistrySettings.defaults()
                .setFlushIntervalMs(0)
                .setFlushDirtyThreshold(0)
                .setUndoEnabled(false);
    }

    @Test
    public void unsaved_values_and_relations_are_replayed_after_crash() {
        Registry crashed = new Registry(NAME, access, settings());
        // 模拟进程被杀：不调用 save()/close()
        crashed.setString("a", "1");
        crashed.setString("b", "2");
        crashed.link("a", "b");

        Registry reopened = new Registry(NAME, access, settings());
        try {
            assertEquals("1", reopened.getString("a"));
            assertEquals("2", reopened.getString("b"));
            assertEquals("b", reopened.getRelations().getRefTarget("a"));
        } finally {
            reopened.close();
        }
        // 重新打开产生的快照落盘后，redo 应该被 checkpoint 清空
        assertEquals(0, RedoLog.open(REGBIN, access).size());
    }

    @Test
    public void deleted_key_stays_deleted_after_replay() {
        Registry crashed = new Registry(NAME, access, settings());
        crashed.setString("x", "1");
        crashed.setString("y", "2");
        crashed.delete("x");

        Registry reopened = new Registry(NAME, access, settings());
        try {
            assertNull(reopened.get("x"));
            assertEquals("2", reopened.getString("y"));
        } finally {
            reopened.close();
        }
    }

    @Test
    public void replay_is_idempotent_across_multiple_reopens() {
        Registry crashed = new Registry(NAME, access, settings());
        crashed.setString("k", "v");

        Registry first = new Registry(NAME, access, settings());
        assertEquals("v", first.getString("k"));
        // 不 save/close，模拟再次崩溃

        Registry second = new Registry(NAME, access, settings());
        try {
            assertEquals("v", second.getString("k"));
            assertEquals(1, second.list().size());
        } finally {
            second.close();
        }
    }

    @Test
    public void explicit_save_checkpoints_redo_and_skips_replay() throws Exception {
        Registry registry = new Registry(NAME, access, settings());
        try {
            registry.setString("k", "v");
            registry.save();
        } finally {
            registry.close();
        }

        assertEquals(0, RedoLog.open(REGBIN, access).size());

        // 主文件已经包含该值，不再依赖 redo
        assertTrue(access.exists(REGBIN));
        Registry reopened = new Registry(NAME, access, settings());
        try {
            assertEquals("v", reopened.getString("k"));
        } finally {
            reopened.close();
        }
    }
}
