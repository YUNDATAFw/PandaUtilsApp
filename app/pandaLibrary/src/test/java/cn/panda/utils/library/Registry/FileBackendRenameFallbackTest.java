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

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/**
 * P2-5: rename 在跨文件系统/SAF 上可能不可用，必须退化为 copy + fsync + delete。
 * <p>这里用一个「rename 永远失败」的 FileAccess 包一层，验证主文件、备份轮转和 WAL 都不会丢数据。
 */
public class FileBackendRenameFallbackTest {

    private static final String NAME = "rename.regbin";

    private File dir;
    private LocalFileAccess delegate;
    private NoRenameAccess access;

    @Before
    public void setUp() throws IOException {
        dir = Files.createTempDirectory("reg-rename").toFile();
        delegate = new LocalFileAccess(dir);
        access = new NoRenameAccess(delegate);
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

    @Test
    public void save_and_reload_without_working_rename() throws Exception {
        FileBackend backend = new FileBackend(NAME, access);
        byte[] data = Serializer.serialize("v1");
        backend.addEntry("k", Serializer.STRING, data);
        backend.save();

        assertTrue(delegate.exists(NAME));

        // 第二次保存会走「主文件 -> .bak」的 rename 兜底
        backend.updateEntryData("k", Serializer.STRING, Serializer.serialize("v2"));
        backend.save();

        FileBackend loaded = FileBackend.open(NAME, access);
        byte[] value = loaded.getValueData(loaded.getIndexTable().findByName("k"));
        assertEquals("v2", Serializer.deserialize(value));
        assertTrue(delegate.exists(NAME + ".bak"));
    }

    @Test
    public void wal_save_and_reload_without_working_rename() throws Exception {
        WALBackend wal = new WALBackend(NAME + ".wal", access, 100);
        wal.append(new WALBackend.WALEntry(
                1L, 1, WALBackend.OP_SET, 1L, "k", Serializer.STRING,
                "old".getBytes(StandardCharsets.UTF_8)));
        wal.save();

        WALBackend loaded = WALBackend.open(NAME, access, 100);
        assertEquals(1, loaded.getEntryCount());
        assertEquals("k", loaded.getEntries().get(0).getOldName());
    }

    /** 所有 rename 都抛 IOException，但读写/删除正常。 */
    private static final class NoRenameAccess implements FileAccess {

        private final LocalFileAccess delegate;

        NoRenameAccess(LocalFileAccess delegate) {
            this.delegate = delegate;
        }

        @Override
        public InputStream openRead(String fileName) throws IOException {
            return delegate.openRead(fileName);
        }

        @Override
        public OutputStream openWrite(String fileName) throws IOException {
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
            throw new IOException("rename not supported in this test");
        }

        @Override
        public String[] listFiles() {
            return delegate.listFiles();
        }
    }
}
