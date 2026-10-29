package cn.panda.utils.library.Registry;

import cn.panda.utils.library.Registry.exceptions.TransactionConflictException;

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
import static org.junit.Assert.fail;

/**
 * P2-3: 事务必须先缓冲、提交时原子应用。
 * <ul>
 *   <li>提交后所有操作一次性生效，并可落盘重开</li>
 *   <li>rollback/close 只丢弃缓冲，不会误删事务开始前就存在的 key</li>
 *   <li>提交期间任何一步失败都要完整回滚（数据、版本、undo 历史）</li>
 *   <li>乐观并发控制：期间被他人改过的 key 提交时抛 {@link TransactionConflictException}</li>
 *   <li>提交写入一条 TX redo 批，崩溃后整批回放</li>
 * </ul>
 */
public class RegistryTransactionTest {

    /** Registry 会在名字后追加 {@code .regbin}，redo 再追加 {@code .redo}。 */
    private static final String NAME = "tx";
    private static final String REGBIN = NAME + ".regbin";

    private File dir;
    private LocalFileAccess access;

    @Before
    public void setUp() throws IOException {
        dir = Files.createTempDirectory("reg-tx").toFile();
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

    private static RegistrySettings settingsWithUndo() {
        return RegistrySettings.defaults()
                .setFlushIntervalMs(0)
                .setFlushDirtyThreshold(0)
                .setUndoEnabled(true)
                .setWalMaxEntries(100)
                .setMaxUndoDepth(100);
    }

    @Test
    public void commit_applies_all_operations_at_once() {
        Registry registry = new Registry(NAME, access, settings());
        try {
            Transaction tx = registry.beginTransaction();
            tx.set("a", "1");
            tx.set("b", 2L);
            tx.add("User", "name", "panda");
            assertNull("提交前不应可见", registry.get("a"));
            assertEquals(0, registry.list().size());

            tx.commit();

            assertFalse(tx.isActive());
            assertEquals("1", registry.getString("a"));
            assertEquals(2, registry.getInt("b"));
            assertEquals("panda", registry.getString("User.name"));
            assertEquals(3, registry.list().size());

            registry.save();
        } finally {
            registry.close();
        }

        Registry reopened = new Registry(NAME, access, settings());
        try {
            assertEquals("1", reopened.getString("a"));
            assertEquals(2, reopened.getInt("b"));
            assertEquals("panda", reopened.getString("User.name"));
        } finally {
            reopened.close();
        }
    }

    @Test
    public void rollback_and_close_discard_buffered_operations() {
        Registry registry = new Registry(NAME, access, settings());
        try {
            Transaction rolledBack = registry.beginTransaction();
            rolledBack.set("a", "1");
            rolledBack.delete("whatever");
            rolledBack.rollback();

            assertFalse(rolledBack.isActive());
            assertNull(registry.get("a"));
            assertEquals(0, registry.list().size());

            Transaction closed = registry.beginTransaction();
            closed.set("b", "2");
            closed.close();

            assertFalse(closed.isActive());
            assertNull(registry.get("b"));
            assertEquals(0, registry.list().size());
        } finally {
            registry.close();
        }
    }

    @Test
    public void rollback_does_not_delete_pre_existing_keys() {
        Registry registry = new Registry(NAME, access, settings());
        try {
            registry.setString("k", "old");

            Transaction tx = registry.beginTransaction();
            tx.set("k", "new");
            tx.delete("k");
            tx.rollback();

            assertEquals("old", registry.getString("k"));
            assertTrue(registry.exists("k"));
        } finally {
            registry.close();
        }
    }

    @Test
    public void concurrent_modification_causes_conflict_and_keeps_winner() {
        Registry registry = new Registry(NAME, access, settings());
        try {
            registry.setString("k", "old");

            Transaction tx = registry.beginTransaction();
            tx.set("k", "mine");
            // 事务外写入，模拟另一次提交
            registry.setString("k", "theirs");

            try {
                tx.commit();
                fail("提交应检测到冲突");
            } catch (TransactionConflictException expected) {
                assertTrue(expected.getMessage().contains("k"));
            }

            assertFalse(tx.isActive());
            assertEquals("theirs", registry.getString("k"));

            // 冲突后事务管理器必须已清理，可以继续开启新事务
            Transaction next = registry.beginTransaction();
            next.set("k2", "v2");
            next.commit();
            assertEquals("v2", registry.getString("k2"));
        } finally {
            registry.close();
        }
    }

    @Test
    public void failure_while_applying_rolls_back_data_and_undo_history() {
        Registry registry = new Registry(NAME, access, settingsWithUndo());
        try {
            registry.setString("base", "0");
            int undoBefore = registry.getUndoCount();
            assertEquals(1, undoBefore);

            Transaction tx = registry.beginTransaction();
            tx.set("base", "1");
            tx.set("bad", null); // set() 会拒绝 null，提交中途失败
            try {
                tx.commit();
                fail("提交应因 null 值失败");
            } catch (IllegalArgumentException expected) {
                assertTrue(expected.getMessage().contains("null"));
            }

            assertEquals("提交失败后必须恢复原值", "0", registry.getString("base"));
            assertNull(registry.get("bad"));
            assertEquals("undo 历史不应残留事务中的记录",
                    undoBefore, registry.getUndoCount());

            // undo 历史仍然可用且指向事务之前的状态
            registry.setString("base", "2");
            registry.undo();
            assertEquals("0", registry.getString("base"));
        } finally {
            registry.close();
        }
    }

    @Test
    public void committed_transaction_is_replayed_as_one_batch_after_crash() {
        RegistrySettings redoOn = settings().setRedoLogEnabled(true);

        Registry crashed = new Registry(NAME, access, redoOn);
        Transaction tx = crashed.beginTransaction();
        tx.set("x", "1");
        tx.set("y", "2");
        tx.commit();
        // 模拟进程被杀：不 save()/close()

        Registry reopened = new Registry(NAME, access, redoOn);
        try {
            assertEquals("1", reopened.getString("x"));
            assertEquals("2", reopened.getString("y"));
        } finally {
            reopened.close();
        }

        // 重新打开触发的落盘会把 TX 批 checkpoint 掉
        assertEquals(0, RedoLog.open(REGBIN, access).size());
    }

    @Test
    public void rolled_back_transaction_leaves_no_redo_records() {
        RegistrySettings redoOn = settings().setRedoLogEnabled(true);

        Registry crashed = new Registry(NAME, access, redoOn);
        Transaction tx = crashed.beginTransaction();
        tx.set("x", "1");
        tx.rollback();

        Registry reopened = new Registry(NAME, access, redoOn);
        try {
            assertNull(reopened.get("x"));
            assertEquals(0, reopened.list().size());
        } finally {
            reopened.close();
        }
    }
}
