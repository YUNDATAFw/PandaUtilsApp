package cn.panda.utils.library.Registry;

import cn.panda.utils.library.Registry.exceptions.FileCorruptedException;
import cn.panda.utils.library.Registry.exceptions.MagicMismatchException;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Arrays;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/**
 * 掉电撕裂/损坏 registry 文件的加载行为：
 * 任何结构不一致都必须抛 FileCorruptedException（引擎据此隔离重建），
 * 不允许泄漏 IndexOutOfBounds/NegativeArraySize 等裸运行时异常，也不允许 OOM。
 */
public class FileBackendCorruptionTest {

    private static final String NAME = "t.regbin";

    private File dir;
    private LocalFileAccess access;

    @Before
    public void setUp() throws IOException {
        dir = Files.createTempDirectory("fbk-corrupt").toFile();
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

    private File file() {
        return new File(dir, NAME);
    }

    private byte[] writeValid(int entries, int valueSize) throws IOException {
        FileBackend backend = FileBackend.open(NAME, access);
        for (int i = 0; i < entries; i++) {
            byte[] value = new byte[valueSize];
            Arrays.fill(value, (byte) ('a' + (i % 26)));
            backend.addEntry("k" + i, 1, value);
        }
        backend.save();
        return Files.readAllBytes(file().toPath());
    }

    private void patch(int offset, byte[] data) throws IOException {
        byte[] raw = Files.readAllBytes(file().toPath());
        System.arraycopy(data, 0, raw, offset, data.length);
        try (FileOutputStream fos = new FileOutputStream(file())) {
            fos.write(raw);
        }
    }

    private static final int KEY_COUNT = FileBackend.OFFSET_KEY_COUNT;
    private static final int INDEX_OFFSET = FileBackend.OFFSET_INDEX;
    private static final int DATA_OFFSET = FileBackend.OFFSET_DATA;

    private FileCorruptedException expectCorrupt() {
        try {
            FileBackend.open(NAME, access);
        } catch (FileCorruptedException e) {
            return e;
        } catch (RuntimeException e) {
            fail("Expected FileCorruptedException but got " + e.getClass().getName() + ": " + e.getMessage());
        }
        fail("Expected FileCorruptedException but load succeeded");
        return null;
    }

    // ---- 基线 ----

    @Test
    public void roundtrip_ok() throws Exception {
        writeValid(3, 8);
        FileBackend loaded = FileBackend.open(NAME, access);
        assertEquals(3, loaded.getIndexTable().count());
        IndexTable.IndexEntry entry = loaded.getIndexTable().findByName("k1");
        assertArrayEquals("bbbbbbbb".getBytes(StandardCharsets.UTF_8), loaded.getValueData(entry));
    }

    @Test
    public void roundtrip_compressed_ok() throws Exception {
        writeValid(2, 256);
        FileBackend loaded = FileBackend.open(NAME, access);
        assertEquals(2, loaded.getIndexTable().count());
        IndexTable.IndexEntry entry = loaded.getIndexTable().findByName("k0");
        byte[] value = loaded.getValueData(entry);
        assertEquals(256, value.length);
        assertTrue(value[0] == 'a');
    }

    @Test
    public void missing_file_opens_empty() {
        FileBackend backend = FileBackend.open(NAME, access);
        assertEquals(0, backend.getIndexTable().count());
    }

    // ---- 头部偏移撕裂（真实事故：offset = -1015823501）----

    @Test
    public void negative_indexOffset_throws_corrupted_not_runtime() throws Exception {
        writeValid(1, 8);
        patch(INDEX_OFFSET, ByteBuffer.allocate(4).putInt(-1015823501).array());
        FileCorruptedException e = expectCorrupt();
        assertNotNull(e);
        assertTrue(e.getMessage().contains("indexOffset"));
    }

    @Test
    public void negative_dataOffset_throws_corrupted() throws Exception {
        writeValid(1, 8);
        patch(DATA_OFFSET, ByteBuffer.allocate(4).putInt(Integer.MIN_VALUE).array());
        assertNotNull(expectCorrupt());
    }

    @Test
    public void dataOffset_beyond_file_throws_corrupted() throws Exception {
        writeValid(1, 8);
        patch(DATA_OFFSET, ByteBuffer.allocate(4).putInt(Integer.MAX_VALUE).array());
        assertNotNull(expectCorrupt());
    }

    @Test
    public void inverted_offsets_throws_corrupted() throws Exception {
        writeValid(2, 8);
        // dataOffset < indexOffset
        int indexOffset = getHeaderInt(Files.readAllBytes(file().toPath()), INDEX_OFFSET);
        patch(DATA_OFFSET, ByteBuffer.allocate(4).putInt(indexOffset - 1).array());
        assertNotNull(expectCorrupt());
    }

    // ---- 撕裂头部：全是垃圾字节 ----

    @Test
    public void garbage_header_offsets_throws_corrupted() throws Exception {
        writeValid(1, 8);
        byte[] garbage = new byte[8];
        Arrays.fill(garbage, (byte) 0xC0);
        patch(INDEX_OFFSET, garbage);
        FileCorruptedException e = expectCorrupt();
        assertNotNull(e);
        assertTrue(e.getMessage().contains("Corrupt header offsets"));
    }

    // ---- 索引区撕裂 ----

    @Test
    public void negative_entry_length_throws_corrupted() throws Exception {
        byte[] raw = writeValid(1, 8);
        int dataOffset = getHeaderInt(raw, DATA_OFFSET);
        // 单条目索引区：length 字段是 dataOffset 之前的最后 4 字节
        patch(dataOffset - 4, ByteBuffer.allocate(4).putInt(-1).array());
        FileCorruptedException e = expectCorrupt();
        assertNotNull(e);
        assertTrue(e.getMessage().contains("out of range"));
    }

    @Test
    public void entry_offset_beyond_dataArea_throws_corrupted() throws Exception {
        byte[] raw = writeValid(1, 8);
        int dataOffset = getHeaderInt(raw, DATA_OFFSET);
        patch(dataOffset - 8, ByteBuffer.allocate(4).putInt(0x7FFFFFFF).array());
        assertNotNull(expectCorrupt());
    }

    @Test
    public void truncated_index_area_throws_corrupted() throws Exception {
        byte[] raw = writeValid(3, 8);
        int indexOffset = getHeaderInt(raw, INDEX_OFFSET);
        int dataOffset = getHeaderInt(raw, DATA_OFFSET);
        // 把索引区截掉一半（dataOffset 收缩），条目解析越界
        int cut = indexOffset + (dataOffset - indexOffset) / 2;
        patch(DATA_OFFSET, ByteBuffer.allocate(4).putInt(cut).array());
        assertNotNull(expectCorrupt());
    }

    // ---- keyCount 交叉校验 ----

    @Test
    public void keyCount_mismatch_throws_corrupted() throws Exception {
        writeValid(3, 8);
        patch(KEY_COUNT, ByteBuffer.allocate(4).putInt(5).array()); // header 记 5，实际 3
        FileCorruptedException e = expectCorrupt();
        assertNotNull(e);
        assertTrue(e.getMessage().contains("keyCount mismatch"));
    }

    @Test
    public void v3_header_keyCount_supports_more_than_255_keys() throws Exception {
        // 默认写 V3：4 字节 keyCount，300 个键不会被截断
        byte[] raw = writeValid(300, 4);
        assertEquals(300, getHeaderInt(raw, KEY_COUNT));
        FileBackend loaded = FileBackend.open(NAME, access);
        assertEquals(300, loaded.getIndexTable().count());
        assertNotNull(loaded.getIndexTable().findByName("k299"));
    }

    @Test
    public void v1_header_keyCount_300_overflows_byte_and_loads_full() throws Exception {
        // 冻结的 V1 夹具：save 写 (byte)300 = 44，load 必须按索引区扫描到全部 300 条
        java.util.List<LegacyFixture.Entry> entries = new java.util.ArrayList<>();
        for (int i = 0; i < 300; i++) {
            entries.add(LegacyFixture.entry("k" + i, new byte[]{1, 2, 3, 4}));
        }
        LegacyFixture.write(dir.toPath(), NAME, LegacyFixture.v1(entries));

        byte[] raw = Files.readAllBytes(file().toPath());
        assertEquals(1, raw[5]); // version 1
        assertEquals(300 & 0xFF, raw[7] & 0xFF);
        FileBackend loaded = FileBackend.open(NAME, access);
        assertEquals(300, loaded.getIndexTable().count());
        assertNotNull(loaded.getIndexTable().findByName("k299"));
    }

    // ---- 文件过短 / magic 不匹配（既有行为保持）----

    @Test
    public void too_short_file_throws_corrupted() throws Exception {
        try (FileOutputStream fos = new FileOutputStream(file())) {
            fos.write(new byte[]{'R', 'G', 'B', 0x00, 0x01});
        }
        FileCorruptedException e = expectCorrupt();
        assertNotNull(e);
        assertTrue(e.getMessage().contains("too short"));
    }

    @Test
    public void bad_magic_throws_magic_mismatch() throws Exception {
        writeValid(1, 8);
        patch(0, new byte[]{'X', 'X', 'X', 'X'});
        try {
            FileBackend.open(NAME, access);
            fail("Expected MagicMismatchException");
        } catch (MagicMismatchException expected) {
            // 既有行为
        }
    }

    // ---- 压缩数据撕裂 ----

    @Test
    public void garbage_decompress_length_throws_corrupted_not_oom() throws Exception {
        byte[] raw = writeValid(1, 256);
        int flags = raw[6] & 0xFF;
        assertTrue("fixture must be compressed", (flags & FileBackend.FLAG_COMPRESSED) != 0);
        int dataOffset = getHeaderInt(raw, DATA_OFFSET);
        patch(dataOffset, ByteBuffer.allocate(4).putInt(-99999).array());
        FileCorruptedException e = expectCorrupt();
        assertNotNull(e);
        assertTrue(e.getMessage().contains("Invalid decompressed size"));
    }

    @Test
    public void random_garbage_file_throws_corrupted() throws Exception {
        byte[] junk = new byte[4096];
        ByteBuffer.wrap(junk).put(FileBackend.MAGIC).putShort((short) FileBackend.VERSION);
        for (int i = FileBackend.HEADER_SIZE; i < junk.length; i++) {
            junk[i] = (byte) (i * 31);
        }
        try (FileOutputStream fos = new FileOutputStream(file())) {
            fos.write(junk);
        }
        expectCorrupt();
    }

    // ---- 无异常泄漏断言：所有损坏路径的异常类型必须是 FileCorruptedException ----

    @Test
    public void no_raw_runtime_exceptions_escape() throws Exception {
        byte[] raw = writeValid(2, 8);
        // 逐一：负 indexOffset、MIN dataOffset、keyCount 不匹配
        for (int field = 0; field < 3; field++) {
            Files.write(file().toPath(), raw);
            if (field == 0) {
                patch(INDEX_OFFSET, ByteBuffer.allocate(4).putInt(-1015823501).array());
            } else if (field == 1) {
                patch(DATA_OFFSET, ByteBuffer.allocate(4).putInt(Integer.MIN_VALUE).array());
            } else {
                patch(KEY_COUNT, ByteBuffer.allocate(4).putInt(9).array());
            }
            try {
                FileBackend.open(NAME, access);
                fail("corruption #" + field + " should not load");
            } catch (FileCorruptedException expected) {
                assertFalse(expected.getMessage().isEmpty());
            }
        }
    }

    private static int getHeaderInt(byte[] raw, int offset) {
        return ByteBuffer.wrap(raw, offset, 4).getInt();
    }
}
