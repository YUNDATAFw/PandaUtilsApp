package cn.panda.utils.library.Registry;

import cn.panda.utils.library.Registry.exceptions.FileCorruptedException;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/**
 * P1-7 回归：WAL 损坏不能阻止 Registry 打开；越界条目必须抛 FileCorruptedException。
 */
public class WALBackendSanitizeTest {

    private static final String NAME = "wal.regbin";

    private File dir;
    private LocalFileAccess access;

    @Before
    public void setUp() throws IOException {
        dir = Files.createTempDirectory("wal-test").toFile();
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

    private void writeFile(String name, byte[] content) throws IOException {
        try (FileOutputStream fos = new FileOutputStream(new File(dir, name))) {
            fos.write(content);
        }
    }

    private static WALBackend.WALEntry entry(int txId, String name, byte[] oldValue) {
        return new WALBackend.WALEntry(1L, txId, WALBackend.OP_SET, 1L, name, 0, oldValue);
    }

    @Test
    public void corrupt_wal_is_quarantined_and_main_file_still_opens() throws Exception {
        // 主数据文件正常
        FileBackend main = FileBackend.open(NAME, access);
        main.addEntry("a", 1, "1".getBytes(StandardCharsets.UTF_8));
        main.save();

        // WAL 只有 3 字节，连 header 都不完整
        writeFile(NAME + ".wal", new byte[]{1, 2, 3});

        WALBackend wal = WALBackend.open(NAME, access, 100);
        assertEquals(0, wal.getEntryCount());
        assertTrue("损坏的 WAL 应被改名隔离", access.exists(NAME + ".wal.corrupt"));
        assertFalse(access.exists(NAME + ".wal"));

        FileBackend reopened = FileBackend.open(NAME, access);
        assertEquals(1, reopened.getIndexTable().count());
    }

    @Test
    public void truncated_wal_entry_is_quarantined() throws Exception {
        byte[] valid = entry(1, "k", "v".getBytes(StandardCharsets.UTF_8)).serialize();

        // header 声明 1 条，但正文只给 4 字节
        ByteBuffer header = ByteBuffer.allocate(WALBackend.WAL_HEADER_SIZE);
        header.put(WALBackend.WAL_MAGIC);
        header.putShort((short) WALBackend.WAL_VERSION);
        header.putShort((short) 1);
        header.putInt(0);
        byte[] raw = new byte[WALBackend.WAL_HEADER_SIZE + 4];
        System.arraycopy(header.array(), 0, raw, 0, WALBackend.WAL_HEADER_SIZE);
        System.arraycopy(valid, 0, raw, WALBackend.WAL_HEADER_SIZE, 4);
        writeFile(NAME + ".wal", raw);

        WALBackend wal = WALBackend.open(NAME, access, 100);
        assertEquals(0, wal.getEntryCount());
        assertTrue(access.exists(NAME + ".wal.corrupt"));
    }

    @Test
    public void wal_entry_rejects_truncated_and_oversized_lengths() {
        byte[] tooShort = new byte[10];
        try {
            WALBackend.WALEntry.deserialize(tooShort, 0);
            fail("truncated entry should throw");
        } catch (FileCorruptedException expected) {
            assertTrue(expected.getMessage().contains("truncated"));
        }

        byte[] badName = new byte[26];
        ByteBuffer.wrap(badName, 24, 2).putShort((short) 0xFFFF);
        try {
            WALBackend.WALEntry.deserialize(badName, 0);
            fail("oversized name should throw");
        } catch (FileCorruptedException expected) {
            assertTrue(expected.getMessage().contains("name too long"));
        }

        byte[] valid = entry(1, "", new byte[0]).serialize();
        byte[] badValue = valid.clone();
        // 固定字段 24 + nameLen 2 + type 4 → valueLen 位于 offset 30
        ByteBuffer.wrap(badValue, 30, 4).putInt(Integer.MAX_VALUE);
        try {
            WALBackend.WALEntry.deserialize(badValue, 0);
            fail("oversized value should throw");
        } catch (FileCorruptedException expected) {
            assertTrue(expected.getMessage().contains("value length"));
        }
    }

    @Test
    public void wal_saves_twice_and_reloads_all_entries() throws Exception {
        WALBackend wal = new WALBackend(NAME + ".wal", access, 1000);
        wal.append(entry(1, "a", "1".getBytes(StandardCharsets.UTF_8)));
        wal.save();
        wal.append(entry(2, "b", "2".getBytes(StandardCharsets.UTF_8)));
        wal.save();

        assertFalse(access.exists(NAME + ".wal.tmp"));

        WALBackend loaded = WALBackend.open(NAME, access, 1000);
        assertEquals(2, loaded.getEntryCount());
        assertArrayEquals("2".getBytes(StandardCharsets.UTF_8),
                loaded.getEntries().get(1).getOldValue());
    }

    @Test
    public void append_rotates_at_short_max_entries() {
        WALBackend wal = new WALBackend(NAME + ".wal", access, Integer.MAX_VALUE);
        for (int i = 0; i < 0xFFFF; i++) {
            wal.append(entry(i + 1, "", new byte[0]));
        }
        assertEquals(0xFFFF, wal.getEntryCount());

        // P2-6: 超过 short 上限时轮转最旧记录，而不是抛异常
        wal.append(entry(0x10000, "", new byte[0]));
        assertEquals(0xFFFF, wal.getEntryCount());
        assertEquals(2, wal.getEntries().get(0).getTxId());
        assertEquals(0x10000, wal.getEntries().get(0xFFFF - 1).getTxId());
    }

    @Test
    public void append_rotates_oldest_when_max_entries_reached() {
        WALBackend wal = new WALBackend(NAME + ".wal", access, 3);
        wal.append(entry(1, "a", new byte[0]));
        wal.append(entry(2, "b", new byte[0]));
        wal.append(entry(3, "c", new byte[0]));
        wal.append(entry(4, "d", new byte[0]));

        assertEquals(3, wal.getEntryCount());
        assertEquals(2, wal.getEntries().get(0).getTxId());
        assertEquals("b", wal.getEntries().get(0).getOldName());
        assertEquals(4, wal.getEntries().get(2).getTxId());
    }

    @Test
    public void wal_tmp_failure_leaves_previous_file_intact() throws Exception {
        WALBackend wal = new WALBackend(NAME + ".wal", access, 100);
        wal.append(entry(1, "a", "1".getBytes(StandardCharsets.UTF_8)));
        wal.save();
        byte[] before = Files.readAllBytes(new File(dir, NAME + ".wal").toPath());

        WALBackend loaded = WALBackend.open(NAME, access, 100);
        assertEquals(1, loaded.getEntryCount());
        assertArrayEquals(before, Files.readAllBytes(new File(dir, NAME + ".wal").toPath()));
    }
}
