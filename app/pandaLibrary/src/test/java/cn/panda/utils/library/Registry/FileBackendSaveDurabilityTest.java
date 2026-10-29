package cn.panda.utils.library.Registry;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * P2-1 / P2-10 回归：同步 {@code save()} 不能因为「dirty 已被异步保存清零、但快照还没写盘」而直接返回。
 * <p>否则调用方在 save() 之后立刻打开文件会读到旧文件，甚至（首次保存时）文件还不存在。
 */
public class FileBackendSaveDurabilityTest {

    private static final String NAME = "durability.regbin";

    private File dir;
    private LocalFileAccess delegate;
    private BlockingAccess access;

    @Before
    public void setUp() throws IOException {
        dir = Files.createTempDirectory("reg-durability").toFile();
        delegate = new LocalFileAccess(dir);
        access = new BlockingAccess(delegate);
    }

    @After
    public void tearDown() {
        access.release();
        File[] files = dir.listFiles();
        if (files != null) {
            for (File f : files) {
                f.delete();
            }
        }
        dir.delete();
    }

    private static byte[] bytes(String value) {
        return value.getBytes(StandardCharsets.UTF_8);
    }

    @Test
    public void sync_save_waits_for_in_flight_async_snapshot() throws Exception {
        FileBackend backend = FileBackend.open(NAME, access);
        backend.addEntry("k", Serializer.STRING, bytes("v1"));
        backend.save();

        backend.updateEntryData("k", Serializer.STRING, bytes("v2"));

        access.arm();
        backend.saveAsync();
        assertTrue("异步保存应进入写临时文件阶段",
                access.awaitWriteStarted(5, TimeUnit.SECONDS));

        Thread syncSave = new Thread(() -> {
            try {
                backend.save();
            } catch (IOException e) {
                throw new RuntimeException(e);
            }
        }, "sync-save");
        syncSave.start();
        syncSave.join(300);
        assertTrue("save() 必须等待在途的异步快照落盘", syncSave.isAlive());

        access.release();
        syncSave.join(TimeUnit.SECONDS.toMillis(10));
        assertFalse("save() 应在异步快照完成后返回", syncSave.isAlive());
        backend.close();

        FileBackend loaded = FileBackend.open(NAME, access);
        assertArrayEquals(bytes("v2"),
                loaded.getValueData(loaded.getIndexTable().findByName("k")));
    }

    /** 打开主文件的临时文件时阻塞，直到测试放行。 */
    private static final class BlockingAccess implements FileAccess {

        private final LocalFileAccess delegate;
        private final AtomicBoolean armed = new AtomicBoolean(false);
        private final CountDownLatch writeStarted = new CountDownLatch(1);
        private final CountDownLatch released = new CountDownLatch(1);

        BlockingAccess(LocalFileAccess delegate) {
            this.delegate = delegate;
        }

        void arm() {
            armed.set(true);
        }

        void release() {
            released.countDown();
        }

        boolean awaitWriteStarted(long timeout, TimeUnit unit) throws InterruptedException {
            return writeStarted.await(timeout, unit);
        }

        @Override
        public InputStream openRead(String fileName) throws IOException {
            return delegate.openRead(fileName);
        }

        @Override
        public synchronized OutputStream openWrite(String fileName) throws IOException {
            if (armed.get() && fileName.equals(NAME + ".tmp")) {
                writeStarted.countDown();
                try {
                    if (!released.await(10, TimeUnit.SECONDS)) {
                        throw new IOException("timed out waiting for release");
                    }
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new IOException("interrupted", e);
                }
            }
            return delegate.openWrite(fileName);
        }

        @Override
        public OutputStream openAppend(String fileName) throws IOException {
            return delegate.openAppend(fileName);
        }

        @Override
        public boolean exists(String fileName) {
            return delegate.exists(fileName);
        }

        @Override
        public boolean delete(String fileName) {
            return delegate.delete(fileName);
        }

        @Override
        public long length(String fileName) {
            return delegate.length(fileName);
        }

        @Override
        public void rename(String from, String to) throws IOException {
            delegate.rename(from, to);
        }

        @Override
        public String[] listFiles() {
            return delegate.listFiles();
        }
    }
}
