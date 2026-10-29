package cn.panda.utils.library.Registry;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.io.File;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;

/**
 * 文件版本兼容：V1/V2 显式写入仍可用，默认写 V3（4 字节 keyCount + 关系段）。
 */
public class FileBackendV2FormatTest {

    private static final String NAME = "v2.regbin";

    private File dir;
    private LocalFileAccess access;

    @Before
    public void setUp() throws Exception {
        dir = Files.createTempDirectory("fbk-v2").toFile();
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

    private int versionOnDisk() throws Exception {
        byte[] raw = Files.readAllBytes(new File(dir, NAME).toPath());
        return ByteBuffer.wrap(raw, 4, 2).getShort();
    }

    @Test
    public void v2_roundtrip_small() throws Exception {
        FileBackend backend = FileBackend.open(NAME, access).enableV2Format();
        backend.addEntry("a", 1, "hello".getBytes(StandardCharsets.UTF_8));
        backend.save();

        assertEquals(2, versionOnDisk());
        FileBackend loaded = FileBackend.open(NAME, access);
        assertEquals(1, loaded.getIndexTable().count());
        assertArrayEquals("hello".getBytes(StandardCharsets.UTF_8),
                loaded.getValueData(loaded.getIndexTable().findByName("a")));
    }

    @Test
    public void v2_supports_more_than_255_keys() throws Exception {
        FileBackend backend = FileBackend.open(NAME, access).enableV2Format();
        for (int i = 0; i < 300; i++) {
            backend.addEntry("k" + i, 1, new byte[]{(byte) i});
        }
        backend.save();

        FileBackend loaded = FileBackend.open(NAME, access);
        assertEquals(300, loaded.getIndexTable().count());
        assertNotNull(loaded.getIndexTable().findByName("k299"));
        assertArrayEquals(new byte[]{(byte) 42},
                loaded.getValueData(loaded.getIndexTable().findByName("k42")));
    }

    @Test
    public void default_save_writes_v3_and_reloads() throws Exception {
        FileBackend backend = FileBackend.open(NAME, access);
        backend.addEntry("x", 1, "1".getBytes(StandardCharsets.UTF_8));
        backend.save();

        byte[] raw = Files.readAllBytes(new File(dir, NAME).toPath());
        assertEquals(3, versionOnDisk());
        assertEquals(1, ByteBuffer.wrap(raw, FileBackend.OFFSET_KEY_COUNT, 4).getInt());

        FileBackend loaded = FileBackend.open(NAME, access);
        assertEquals(1, loaded.getIndexTable().count());
        assertEquals(3, loaded.getLoadedVersion());
    }

    @Test
    public void explicit_v1_mode_writes_version_1() throws Exception {
        FileBackend backend = FileBackend.open(NAME, access).enableCompatibilityMode();
        backend.addEntry("a", 1, "one".getBytes(StandardCharsets.UTF_8));
        backend.save();

        assertEquals(1, versionOnDisk());
        byte[] raw = Files.readAllBytes(new File(dir, NAME).toPath());
        assertEquals(1, raw[7] & 0xFF);

        FileBackend loaded = FileBackend.open(NAME, access);
        assertEquals(1, loaded.getLoadedVersion());
        assertEquals(1, loaded.getIndexTable().count());
    }

    @Test
    public void relations_require_v3_format() throws Exception {
        FileBackend backend = FileBackend.open(NAME, access).enableV2Format();
        backend.addEntry("a", 1, new byte[]{1});
        backend.setRelationsData(new byte[]{0, 0, 0, 0});
        try {
            backend.save();
            org.junit.Assert.fail("V1/V2 must not silently drop relations");
        } catch (IllegalStateException expected) {
            // 显式拒绝，避免关系静默丢失
        }
    }
}
