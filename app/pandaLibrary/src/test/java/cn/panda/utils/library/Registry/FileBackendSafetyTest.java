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
import java.util.zip.CRC32;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/**
 * Phase 0 回归测试：
 * <ul>
 *   <li>P0-1 同一 key 多次更新后索引不能重复、落盘后仍可加载</li>
 *   <li>P0-2 compact 不能重新分配 ID，数据必须仍然正确</li>
 *   <li>P0-3 写入走 tmp + rename，并保留上一版本 .bak</li>
 *   <li>P1-8 新文件整文件 CRC 能检出 header 篡改，旧文件仍可加载</li>
 * </ul>
 */
public class FileBackendSafetyTest {

    private static final String NAME = "safety.regbin";

    private File dir;
    private LocalFileAccess access;

    @Before
    public void setUp() throws IOException {
        dir = Files.createTempDirectory("fbk-safety").toFile();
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

    private File file(String name) {
        return new File(dir, name);
    }

    private void patch(int offset, byte[] data) throws IOException {
        byte[] raw = Files.readAllBytes(file(NAME).toPath());
        System.arraycopy(data, 0, raw, offset, data.length);
        try (FileOutputStream fos = new FileOutputStream(file(NAME))) {
            fos.write(raw);
        }
    }

    // ---- P0-1 ----

    @Test
    public void repeated_update_keeps_single_entry_and_latest_value() throws Exception {
        FileBackend backend = FileBackend.open(NAME, access);
        backend.addEntry("k", 1, "v1".getBytes(StandardCharsets.UTF_8));
        backend.updateEntryData("k", 1, "v2".getBytes(StandardCharsets.UTF_8));
        backend.updateEntryData("k", 1, "v3".getBytes(StandardCharsets.UTF_8));
        assertEquals(1, backend.getIndexTable().count());
        backend.save();

        byte[] raw = Files.readAllBytes(file(NAME).toPath());
        assertEquals("V3 header keyCount 必须是去重后的数量", 1,
                ByteBuffer.wrap(raw, FileBackend.OFFSET_KEY_COUNT, 4).getInt());

        FileBackend loaded = FileBackend.open(NAME, access);
        assertEquals(1, loaded.getIndexTable().count());
        assertArrayEquals("v3".getBytes(StandardCharsets.UTF_8),
                loaded.getValueData(loaded.getIndexTable().findByName("k")));
    }

    @Test
    public void update_then_delete_roundtrip() throws Exception {
        FileBackend backend = FileBackend.open(NAME, access);
        backend.addEntry("a", 1, "a1".getBytes(StandardCharsets.UTF_8));
        backend.addEntry("b", 1, "b1".getBytes(StandardCharsets.UTF_8));
        backend.updateEntryData("a", 1, "a2".getBytes(StandardCharsets.UTF_8));
        backend.deleteEntry("b");
        backend.save();

        FileBackend loaded = FileBackend.open(NAME, access);
        assertEquals(1, loaded.getIndexTable().count());
        assertArrayEquals("a2".getBytes(StandardCharsets.UTF_8),
                loaded.getValueData(loaded.getIndexTable().findByName("a")));
    }

    // ---- P0-2 ----

    @Test
    public void compact_preserves_ids_and_values() throws Exception {
        FileBackend backend = FileBackend.open(NAME, access);
        // 故意让索引顺序与 ID 顺序相反，旧版 compact 会按 name 顺序重新发号
        long idZ = backend.addEntry("z", 1, "zzz".getBytes(StandardCharsets.UTF_8));
        long idA = backend.addEntry("a", 1, "aaa".getBytes(StandardCharsets.UTF_8));
        backend.updateEntryData("a", 1, "a2".getBytes(StandardCharsets.UTF_8));

        backend.compact();

        assertEquals(idZ, backend.getIndexTable().findByName("z").getId());
        assertEquals(idA, backend.getIndexTable().findByName("a").getId());
        assertArrayEquals("zzz".getBytes(StandardCharsets.UTF_8),
                backend.getValueData(backend.getIndexTable().findByName("z")));
        assertArrayEquals("a2".getBytes(StandardCharsets.UTF_8),
                backend.getValueData(backend.getIndexTable().findByName("a")));

        backend.save();
        FileBackend loaded = FileBackend.open(NAME, access);
        assertEquals(idZ, loaded.getIndexTable().findByName("z").getId());
        assertEquals(idA, loaded.getIndexTable().findByName("a").getId());
        assertArrayEquals("a2".getBytes(StandardCharsets.UTF_8),
                loaded.getValueData(loaded.getIndexTable().findByName("a")));
    }

    // ---- P0-3 ----

    @Test
    public void save_uses_tmp_and_keeps_previous_version_as_bak() throws Exception {
        FileBackend backend = FileBackend.open(NAME, access);
        backend.addEntry("a", 1, "1".getBytes(StandardCharsets.UTF_8));
        backend.save();
        assertFalse(access.exists(NAME + ".tmp"));
        assertFalse(access.exists(NAME + ".bak"));

        backend.addEntry("b", 1, "2".getBytes(StandardCharsets.UTF_8));
        backend.save();
        assertFalse("临时文件必须被 rename 掉", access.exists(NAME + ".tmp"));
        assertTrue("上一版本应保留为 .bak", access.exists(NAME + ".bak"));

        FileBackend current = FileBackend.open(NAME, access);
        assertEquals(2, current.getIndexTable().count());

        FileBackend backup = FileBackend.open(NAME + ".bak", access);
        assertEquals("备份应是上一次成功写入的版本", 1, backup.getIndexTable().count());
        assertArrayEquals("1".getBytes(StandardCharsets.UTF_8),
                backup.getValueData(backup.getIndexTable().findByName("a")));
    }

    // ---- P1-8 ----

    @Test
    public void full_crc_detects_header_nextId_tampering() throws Exception {
        FileBackend backend = FileBackend.open(NAME, access);
        backend.addEntry("a", 1, "1".getBytes(StandardCharsets.UTF_8));
        backend.save();

        // V3 header 的 nextId 位于 offset 27..34；篡改后结构性校验不会报错，
        // 只能依赖整文件 CRC 检出（旧版 body-only CRC 会漏掉 header）。
        patch(FileBackend.OFFSET_NEXT_ID, new byte[]{(byte) 0x7F});

        try {
            FileBackend.open(NAME, access);
            fail("篡改 nextId 应被 CRC32 检出");
        } catch (FileCorruptedException e) {
            assertTrue("unexpected message: " + e.getMessage(),
                    e.getMessage().contains("CRC32 mismatch"));
        }
    }

    @Test
    public void legacy_body_only_crc_file_still_loads() throws Exception {
        FileBackend backend = FileBackend.open(NAME, access);
        backend.addEntry("a", 1, "1".getBytes(StandardCharsets.UTF_8));
        backend.save();

        byte[] raw = Files.readAllBytes(file(NAME).toPath());
        // 还原成旧版格式：清掉整文件 CRC 标记，并按 body-only 重算 CRC
        raw[6] = (byte) (raw[6] & ~FileBackend.FLAG_CRC_FULL);
        CRC32 legacy = new CRC32();
        legacy.update(raw, FileBackend.HEADER_SIZE_V3, raw.length - FileBackend.HEADER_SIZE_V3);
        ByteBuffer.wrap(raw, FileBackend.HEADER_SIZE_V3 - FileBackend.CRC_SIZE,
                FileBackend.CRC_SIZE).putInt((int) legacy.getValue());
        Files.write(file(NAME).toPath(), raw);

        FileBackend loaded = FileBackend.open(NAME, access);
        assertEquals(1, loaded.getIndexTable().count());
        assertArrayEquals("1".getBytes(StandardCharsets.UTF_8),
                loaded.getValueData(loaded.getIndexTable().findByName("a")));
    }
}
