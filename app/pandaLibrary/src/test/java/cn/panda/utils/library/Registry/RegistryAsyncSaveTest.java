package cn.panda.utils.library.Registry;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * P2-7 / P2-10 异步落盘路径：
 * <ul>
 *   <li>{@code flushDirtyThreshold=1} 时数据与关系能在没有显式 save 的情况下自行落盘</li>
 *   <li>并发写入 + 异步保存后，同步 save 的代次保护不会丢更新</li>
 * </ul>
 */
public class RegistryAsyncSaveTest {

    private static final String NAME = "async.regbin";
    private static final long TIMEOUT_MS = 10_000;

    private File dir;
    private LocalFileAccess access;

    @Before
    public void setUp() throws IOException {
        dir = Files.createTempDirectory("reg-async").toFile();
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

    private static RegistrySettings asyncSettings() {
        return RegistrySettings.defaults()
                .setFlushIntervalMs(0)
                .setFlushDirtyThreshold(1)
                .setUndoEnabled(false);
    }

    private static RegistrySettings syncSettings() {
        return RegistrySettings.defaults()
                .setFlushIntervalMs(0)
                .setFlushDirtyThreshold(0)
                .setUndoEnabled(false);
    }

    private static boolean waitUntil(long timeoutMs, BooleanSupplier condition) throws Exception {
        long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMs);
        while (System.nanoTime() < deadline) {
            if (condition.getAsBoolean()) {
                return true;
            }
            Thread.sleep(10);
        }
        return condition.getAsBoolean();
    }

    /** 直接读盘探测，避免依赖 Registry 的内存状态。 */
    private boolean diskHasKeyAndRef(String key, String target) {
        try {
            FileBackend probe = FileBackend.open(NAME + ".regbin", access);
            probe.getValueData(probe.getIndexTable().findByName(key));
            for (RelationManager.Relation relation : RelationCodec.decode(probe.getRelationsData())) {
                if (RelationManager.REL_REF.equals(relation.getRelType())
                        && key.equals(relation.getSource())
                        && target.equals(relation.getTarget())) {
                    return true;
                }
            }
            return false;
        } catch (Throwable notYet) {
            return false;
        }
    }

    @Test
    public void flush_threshold_persists_data_and_relations_without_explicit_save() throws Exception {
        Registry registry = new Registry(NAME, access, asyncSettings());
        try {
            registry.setString("a", "1");
            registry.setString("b", "2");
            registry.link("a", "b");

            assertTrue("flushDirtyThreshold=1 应触发异步落盘",
                    waitUntil(TIMEOUT_MS, () -> diskHasKeyAndRef("a", "b")));
        } finally {
            registry.close();
        }

        Registry reopened = new Registry(NAME, access, syncSettings());
        try {
            assertEquals("1", reopened.getString("a"));
            assertEquals("b", reopened.getRelations().getRefTarget("a"));
        } finally {
            reopened.close();
        }
    }

    @Test
    public void concurrent_writers_with_async_save_keep_all_updates() throws Exception {
        final int threads = 4;
        final int perThread = 25;
        Registry registry = new Registry(NAME, access, asyncSettings());
        try {
            ExecutorService pool = Executors.newFixedThreadPool(threads);
            CountDownLatch start = new CountDownLatch(1);
            List<Future<?>> futures = new ArrayList<>();
            for (int t = 0; t < threads; t++) {
                final int threadId = t;
                futures.add(pool.submit(() -> {
                    start.await();
                    for (int i = 0; i < perThread; i++) {
                        registry.setString("k" + threadId + "_" + i, threadId + ":" + i);
                    }
                    return null;
                }));
            }
            start.countDown();
            for (Future<?> future : futures) {
                future.get(60, TimeUnit.SECONDS);
            }
            pool.shutdown();

            // 写入终态标记并同步落盘：代次保护保证最终文件包含所有更新
            registry.setString("__final__", "ok");
            registry.save();
            assertFalse(registry.isDirty());
        } finally {
            registry.close();
        }

        Registry reopened = new Registry(NAME, access, syncSettings());
        try {
            assertEquals(threads * perThread + 1, reopened.list().size());
            for (int t = 0; t < threads; t++) {
                for (int i = 0; i < perThread; i++) {
                    assertEquals(t + ":" + i, reopened.getString("k" + t + "_" + i));
                }
            }
            assertEquals("ok", reopened.getString("__final__"));
        } finally {
            reopened.close();
        }
    }

    @Test
    public void sync_save_after_pending_async_save_keeps_latest_value() throws Exception {
        Registry registry = new Registry(NAME, access, asyncSettings());
        try {
            registry.setString("k", "v1");
            registry.setString("k", "v2");
            registry.save();
        } finally {
            registry.close();
        }

        Registry reopened = new Registry(NAME, access, syncSettings());
        try {
            assertEquals("v2", reopened.getString("k"));
        } finally {
            reopened.close();
        }
    }
}
