package cn.panda.utils.library.Registry;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Arrays;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * P2-7 / P2-8：
 * <ul>
 *   <li>data 区使用可增长缓冲区，逻辑长度不包含空闲容量</li>
 *   <li>update/delete 产生的死值可由 autoCompact 在落盘前回收</li>
 *   <li>compressThreshold 下沉到 FileBackend 后仍然可控</li>
 * </ul>
 */
public class FileBackendAutoCompactTest {

    private static final String NAME = "gc.regbin";

    private File dir;
    private LocalFileAccess access;

    @Before
    public void setUp() throws IOException {
        dir = Files.createTempDirectory("fbk-gc").toFile();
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

    @Test
    public void dataLength_excludes_growth_capacity() {
        FileBackend backend = FileBackend.open(NAME, access);
        for (int i = 0; i < 100; i++) {
            backend.addEntry("k" + i, 1, value(3, (char) ('a' + i % 26)));
        }
        assertEquals(300, backend.getDataLength());
        assertEquals(300, backend.getLiveDataLength());
        assertEquals(0f, backend.getGarbageRatio(), 0.0001f);
    }

    @Test
    public void autoCompact_reclaims_overwritten_values_on_save() throws Exception {
        FileBackend backend = FileBackend.open(NAME, access);
        backend.setAutoCompact(true);
        backend.setCompactThreshold(0.3f);
        backend.addEntry("k", 1, value(200, 'a'));

        for (int i = 0; i < 10; i++) {
            backend.updateEntryData("k", 1, value(200, (char) ('b' + i)));
        }
        assertEquals("更新是追加写，此时死值占比应很高", true, backend.getGarbageRatio() > 0.8f);

        assertTrue("落盘前应触发 auto compact", backend.autoCompactIfNeeded());
        backend.save();
        assertTrue("compact 后 data 区不应保留 11 份旧值: "
                + backend.getDataLength(), backend.getDataLength() <= 400);

        FileBackend loaded = FileBackend.open(NAME, access);
        assertEquals(1, loaded.getIndexTable().count());
        assertArrayEquals(value(200, 'k'), // 'b' + 9 == 'k'
                loaded.getValueData(loaded.getIndexTable().findByName("k")));
    }

    @Test
    public void autoCompact_disabled_keeps_garbage_until_manual_compact() throws Exception {
        FileBackend backend = FileBackend.open(NAME, access);
        backend.setAutoCompact(false);
        backend.addEntry("k", 1, value(100, 'a'));
        for (int i = 0; i < 9; i++) {
            backend.updateEntryData("k", 1, value(100, (char) ('b' + i)));
        }
        assertFalse(backend.autoCompactIfNeeded());
        backend.save();
        assertTrue(backend.getDataLength() >= 1000);

        backend.compact();
        assertEquals(100, backend.getDataLength());
        assertEquals(0f, backend.getGarbageRatio(), 0.0001f);
    }

    @Test
    public void compressThreshold_zero_disables_compression_but_keeps_data() throws Exception {
        FileBackend backend = FileBackend.open(NAME, access);
        backend.setCompressThreshold(0);
        backend.addEntry("blob", 1, value(4096, 'x'));
        backend.save();

        byte[] raw = Files.readAllBytes(new File(dir, NAME).toPath());
        int flags = raw[6] & 0xFF;
        assertFalse("threshold=0 表示不压缩", (flags & FileBackend.FLAG_COMPRESSED) != 0);

        FileBackend loaded = FileBackend.open(NAME, access);
        assertArrayEquals(value(4096, 'x'),
                loaded.getValueData(loaded.getIndexTable().findByName("blob")));
    }

    @Test
    public void compressThreshold_defaults_to_compressing_large_payload() throws Exception {
        FileBackend backend = FileBackend.open(NAME, access);
        backend.addEntry("blob", 1, value(4096, 'x'));
        backend.save();

        byte[] raw = Files.readAllBytes(new File(dir, NAME).toPath());
        assertTrue((raw[6] & FileBackend.FLAG_COMPRESSED) != 0);

        FileBackend loaded = FileBackend.open(NAME, access);
        assertArrayEquals(value(4096, 'x'),
                loaded.getValueData(loaded.getIndexTable().findByName("blob")));
    }

    @Test
    public void high_threshold_skips_compression_even_for_large_payload() throws Exception {
        FileBackend backend = FileBackend.open(NAME, access);
        backend.setCompressThreshold(1 << 20);
        backend.addEntry("blob", 1, value(4096, 'y'));
        backend.save();

        byte[] raw = Files.readAllBytes(new File(dir, NAME).toPath());
        assertFalse((raw[6] & FileBackend.FLAG_COMPRESSED) != 0);
        assertTrue(new String(raw, StandardCharsets.ISO_8859_1).contains("yyyy"));
    }
}
