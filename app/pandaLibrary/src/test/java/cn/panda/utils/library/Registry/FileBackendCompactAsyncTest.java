package cn.panda.utils.library.Registry;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * P2-4: 后台 compact 不得阻塞读写，也不得覆盖并发写入。
 * <ul>
 *   <li>重建索引/数据区在锁外进行，可在写入过程中调用</li>
 *   <li>期间发生的写入会让本次快照作废（按代次校验），不会丢数据</li>
 *   <li>compact 结果落盘后可以正常重开</li>
 * </ul>
 */
public class FileBackendCompactAsyncTest {

    private static final String REGISTRY_NAME = "compact-async";
    private static final String NAME = REGISTRY_NAME + ".regbin";
    private static final long TIMEOUT_MS = 10_000;

    private File dir;
    private LocalFileAccess access;

    @Before
    public void setUp() throws IOException {
        dir = Files.createTempDirectory("reg-compact-async").toFile();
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

    private static byte[] value(int size, char fill) {
        byte[] data = new byte[size];
        Arrays.fill(data, (byte) fill);
        return data;
    }

    private static void await(String message, BooleanSupplier condition) throws InterruptedException {
        long deadline = System.currentTimeMillis() + TIMEOUT_MS;
        while (System.currentTimeMillis() < deadline) {
            if (condition.getAsBoolean()) {
                return;
            }
            Thread.sleep(10);
        }
        assertTrue(message, condition.getAsBoolean());
    }

    private static FileBackend backendWithGarbage(LocalFileAccess access) throws Exception {
        FileBackend backend = FileBackend.open(NAME, access);
        backend.setAutoCompact(true);
        backend.setCompactThreshold(0.3f);
        backend.addEntry("k", 1, value(200, 'a'));
        for (int i = 0; i < 10; i++) {
            backend.updateEntryData("k", 1, value(200, (char) ('b' + i)));
        }
        backend.save();
        return backend;
    }

    @Test
    public void compactAsync_reclaims_garbage_without_blocking_and_persists() throws Exception {
        FileBackend backend = backendWithGarbage(access);
        assertTrue("应存在大量死值", backend.getGarbageRatio() > 0.5f);
        assertTrue(backend.shouldCompactAsync());

        byte[] expected = backend.getValueData(backend.getIndexTable().findByName("k"));

        backend.compactAsync();
        await("后台 compact 应把死值清零，当前: " + backend.getGarbageRatio(),
                () -> backend.getGarbageRatio() == 0f);

        // compact 只搬移字节，不应改变任何值
        assertArrayEquals(expected, backend.getValueData(backend.getIndexTable().findByName("k")));
        assertEquals(200, backend.getDataLength());

        backend.save();

        FileBackend loaded = FileBackend.open(NAME, access);
        assertEquals(1, loaded.getIndexTable().count());
        assertArrayEquals(expected, loaded.getValueData(loaded.getIndexTable().findByName("k")));
        assertEquals("落盘后不应再有死值", 0f, loaded.getGarbageRatio(), 0.0001f);
    }

    @Test
    public void compactAsync_does_nothing_when_disabled_or_below_threshold() throws Exception {
        FileBackend backend = FileBackend.open(NAME, access);
        backend.setAutoCompact(false);
        backend.addEntry("k", 1, value(100, 'a'));
        for (int i = 0; i < 9; i++) {
            backend.updateEntryData("k", 1, value(100, (char) ('b' + i)));
        }
        assertFalse(backend.shouldCompactAsync());

        backend.compactAsync();
        Thread.sleep(200);
        assertTrue("autoCompact=false 时不应回收", backend.getGarbageRatio() > 0.5f);

        backend.setAutoCompact(true);
        backend.setCompactThreshold(0.99f);
        assertFalse(backend.shouldCompactAsync());
        backend.compactAsync();
        Thread.sleep(200);
        assertTrue("低于阈值时不应回收", backend.getGarbageRatio() > 0.5f);
    }

    @Test
    public void writes_during_compact_are_never_lost() throws Exception {
        FileBackend backend = FileBackend.open(NAME, access);
        backend.setAutoCompact(true);
        backend.setCompactThreshold(0.3f);
        backend.addEntry("k", 1, value(64, 'a'));

        final int iterations = 400;
        CountDownLatch started = new CountDownLatch(1);
        Thread writer = new Thread(() -> {
            started.countDown();
            for (int i = 0; i < iterations; i++) {
                // 不做 sleep：与后台 compact 抢同一个 lock
                backend.updateEntryData("k", 1, value(64, (char) ('A' + (i % 26))));
            }
        }, "compact-writer");
        writer.start();
        started.await(5, TimeUnit.SECONDS);

        while (writer.isAlive()) {
            backend.compactAsync();
            Thread.sleep(5);
        }
        writer.join(TimeUnit.SECONDS.toMillis(10));
        assertFalse("writer 线程未结束", writer.isAlive());

        // 写完后触发一次最终 compact，确保回收成功
        backend.compactAsync();
        await("最终 compact 应完成，当前: " + backend.getGarbageRatio(),
                () -> backend.getGarbageRatio() == 0f);

        byte[] expected = backend.getValueData(backend.getIndexTable().findByName("k"));
        assertEquals(64, expected.length);
        assertEquals("最后一次写入必须保留",
                (byte) ('A' + ((iterations - 1) % 26)), expected[0]);

        backend.save();
        FileBackend loaded = FileBackend.open(NAME, access);
        assertEquals(1, loaded.getIndexTable().count());
        assertArrayEquals(expected, loaded.getValueData(loaded.getIndexTable().findByName("k")));
    }

    @Test
    public void registry_async_save_triggers_background_compact() throws Exception {
        RegistrySettings settings = RegistrySettings.defaults()
                .setFlushIntervalMs(0)
                .setFlushDirtyThreshold(0)
                .setUndoEnabled(false)
                .setRedoLogEnabled(false)
                .setAutoCompact(true)
                .setCompactThreshold(0.3f);

        Registry registry = new Registry(REGISTRY_NAME, access, settings);
        try {
            registry.setBytes("blob", value(256, 'a'));
            for (int i = 0; i < 20; i++) {
                registry.setBytes("blob", value(256, (char) ('b' + i)));
            }
            registry.saveAsync();
            registry.save();

            FileBackend backend = FileBackend.open(NAME, access);
            assertArrayEquals(value(256, (char) ('b' + 19)),
                    (byte[]) Serializer.deserialize(
                            backend.getValueData(backend.getIndexTable().findByName("blob"))));
            assertTrue("compact 后不应保留 21 份旧值: " + backend.getDataLength(),
                    backend.getDataLength() <= 512);
        } finally {
            registry.close();
        }
    }
}
