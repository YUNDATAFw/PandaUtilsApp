package cn.panda.utils.library.Registry;

import cn.panda.utils.library.Registry.exceptions.VersionMismatchException;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.io.File;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.fail;

/**
 * Phase 3A: 旧格式只读兼容（迁移输入）。
 * <p>生产代码不再写 V1/V2，因此这里全部用 {@link LegacyFixture} 冻结字节构造文件。
 */
public class LegacyFormatReadTest {

    private static final String NAME = "legacy.regbin";

    private File dir;
    private LocalFileAccess access;

    @Before
    public void setUp() throws Exception {
        dir = Files.createTempDirectory("fbk-legacy-read").toFile();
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

    @Test
    public void v1_is_readable() throws Exception {
        LegacyFixture.write(dir.toPath(), NAME, LegacyFixture.v1(
                LegacyFixture.entry("a", "hello"),
                LegacyFixture.entry("n", 42L)));

        FileBackend loaded = FileBackend.open(NAME, access);
        assertEquals(1, loaded.getLoadedVersion());
        assertEquals(2, loaded.getIndexTable().count());
        assertEquals("hello", Serializer.deserialize(
                loaded.getValueData(loaded.getIndexTable().findByName("a"))));
    }

    @Test
    public void v2_is_readable() throws Exception {
        LegacyFixture.write(dir.toPath(), NAME, LegacyFixture.v2(
                LegacyFixture.entry("x", "1")));

        FileBackend loaded = FileBackend.open(NAME, access);
        assertEquals(2, loaded.getLoadedVersion());
        assertEquals(1, loaded.getIndexTable().count());
    }

    @Test
    public void v1_supports_more_than_255_keys() throws Exception {
        List<LegacyFixture.Entry> entries = new ArrayList<>();
        for (int i = 0; i < 300; i++) {
            entries.add(LegacyFixture.entry("k" + i, (long) i));
        }
        LegacyFixture.write(dir.toPath(), NAME, LegacyFixture.v1(entries));

        // V1 header 只有 1 字节 keyCount：300 -> 44，加载端必须按索引区扫描还原真实数量
        byte[] raw = Files.readAllBytes(new File(dir, NAME).toPath());
        assertEquals(1, raw[5]);
        assertEquals(300 & 0xFF, raw[7] & 0xFF);

        FileBackend loaded = FileBackend.open(NAME, access);
        assertEquals(300, loaded.getIndexTable().count());
        assertNotNull(loaded.getIndexTable().findByName("k299"));
    }

    @Test
    public void v2_compressed_data_is_readable() throws Exception {
        byte[] repetitive = new byte[8192];
        for (int i = 0; i < repetitive.length; i++) {
            repetitive[i] = (byte) ('a' + (i % 4));
        }
        LegacyFixture.write(dir.toPath(), NAME, LegacyFixture.v2Compressed(
                LegacyFixture.entry("blob", repetitive)));

        FileBackend loaded = FileBackend.open(NAME, access);
        assertEquals(2, loaded.getLoadedVersion());
        assertArrayEquals(repetitive, (byte[]) Serializer.deserialize(
                loaded.getValueData(loaded.getIndexTable().findByName("blob"))));
    }

    @Test
    public void unknown_version_is_rejected() throws Exception {
        byte[] raw = LegacyFixture.v2(LegacyFixture.entry("a", "x"));
        ByteBuffer.wrap(raw, 4, 2).putShort((short) 9);
        LegacyFixture.write(dir.toPath(), NAME, raw);

        try {
            FileBackend.open(NAME, access);
            fail("Expected VersionMismatchException");
        } catch (VersionMismatchException expected) {
            // 版本领先于本实现，拒绝读取而不是猜格式
        }
    }

    @Test
    public void default_save_always_writes_latest_version() throws Exception {
        FileBackend backend = FileBackend.open(NAME, access);
        backend.addEntry("x", Serializer.STRING, Serializer.serialize("1"));
        backend.save();

        byte[] raw = Files.readAllBytes(new File(dir, NAME).toPath());
        assertEquals(FileBackend.VERSION, ByteBuffer.wrap(raw, 4, 2).getShort());
        assertEquals(1, ByteBuffer.wrap(raw, FileBackend.OFFSET_KEY_COUNT, 4).getInt());
    }

    @Test
    public void legacy_relation_value_is_raw_utf8_not_msgpack() throws Exception {
        // 迁移器依赖这个事实：旧 REF 条目的 value 是裸 UTF-8 key
        LegacyFixture.write(dir.toPath(), NAME, LegacyFixture.v2(
                LegacyFixture.relation("a", Serializer.REF, "b"),
                LegacyFixture.entry("b", "x")));

        FileBackend loaded = FileBackend.open(NAME, access);
        byte[] rawTarget = loaded.getValueData(loaded.getIndexTable().findByName("a"));
        assertEquals("b", new String(rawTarget, StandardCharsets.UTF_8));
    }
}
