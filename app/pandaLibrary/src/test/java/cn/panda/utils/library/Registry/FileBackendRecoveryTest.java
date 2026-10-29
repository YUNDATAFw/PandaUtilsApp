package cn.panda.utils.library.Registry;

import cn.panda.utils.library.Registry.exceptions.FileCorruptedException;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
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
 * P2-9: 主文件损坏时自动回退 {@code *.bak}，并把损坏文件隔离为 {@code *.corrupt}。
 */
public class FileBackendRecoveryTest {

    private static final String NAME = "recover.regbin";

    private File dir;
    private LocalFileAccess access;

    @Before
    public void setUp() throws IOException {
        dir = Files.createTempDirectory("fbk-recover").toFile();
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

    private void corruptMain() throws IOException {
        // 截断成不合法的头部，确保 load 一定失败
        try (FileOutputStream fos = new FileOutputStream(file(NAME))) {
            fos.write(new byte[]{'R', 'G', 'B', 0x00, 0x00, 0x03});
        }
    }

    private void prepareBackup() throws Exception {
        FileBackend backend = FileBackend.open(NAME, access);
        backend.addEntry("a", 1, "first".getBytes(StandardCharsets.UTF_8));
        backend.save();
        // 第二次写入后 .bak 里是 "只有 a" 的版本
        backend.addEntry("b", 1, "second".getBytes(StandardCharsets.UTF_8));
        backend.save();
        assertTrue(access.exists(NAME + ".bak"));
    }

    @Test
    public void corrupt_main_recovers_from_bak_and_quarantines_damage() throws Exception {
        prepareBackup();
        corruptMain();

        FileBackend recovered = FileBackend.open(NAME, access);
        assertTrue("应标记为从备份恢复", recovered.isRecoveredFromBackup());
        assertEquals(1, recovered.getIndexTable().count());
        assertArrayEquals("first".getBytes(StandardCharsets.UTF_8),
                recovered.getValueData(recovered.getIndexTable().findByName("a")));

        assertTrue("损坏的主文件必须被隔离", access.exists(NAME + ".corrupt"));
        assertTrue("主文件应已被备份内容修复", access.exists(NAME));

        // 修复后的主文件本身必须是可加载的（否则下一次 save 会覆盖成坏文件）
        FileBackend reopened = FileBackend.open(NAME, access);
        assertFalse(reopened.isRecoveredFromBackup());
        assertEquals(1, reopened.getIndexTable().count());
    }

    @Test
    public void corrupt_main_without_bak_still_fails() throws Exception {
        FileBackend backend = FileBackend.open(NAME, access);
        backend.addEntry("a", 1, "x".getBytes(StandardCharsets.UTF_8));
        backend.save();
        corruptMain();

        try {
            FileBackend.open(NAME, access);
            fail("没有 .bak 时必须抛 FileCorruptedException");
        } catch (FileCorruptedException expected) {
            assertFalse(expected.getMessage().isEmpty());
        }
    }

    @Test
    public void corrupt_main_and_corrupt_bak_fails_without_data_loss() throws Exception {
        prepareBackup();
        corruptMain();
        byte[] junk = new byte[]{1, 2, 3};
        Files.write(file(NAME + ".bak").toPath(), junk);

        try {
            FileBackend.open(NAME, access);
            fail("主文件与备份都损坏时必须失败");
        } catch (FileCorruptedException expected) {
            assertNotNull(expected.getMessage());
        }

        // 损坏现场保留，便于人工抢救
        assertTrue(access.exists(NAME));
        assertArrayEquals(junk, Files.readAllBytes(file(NAME + ".bak").toPath()));
    }

    @Test
    public void recover_then_save_rotates_bak_from_recovered_content() throws Exception {
        prepareBackup();
        corruptMain();

        FileBackend recovered = FileBackend.open(NAME, access);
        recovered.addEntry("c", 1, "third".getBytes(StandardCharsets.UTF_8));
        recovered.save();

        byte[] refreshed = Files.readAllBytes(file(NAME).toPath());
        assertFalse("修复后的文件不应是旧的损坏内容", refreshed.length <= 6);
        assertTrue("旧 corrupted 文件仍应保留", access.exists(NAME + ".corrupt"));

        FileBackend current = FileBackend.open(NAME, access);
        assertEquals(2, current.getIndexTable().count());
        assertEquals(Arrays.asList("a", "c"), current.getIndexTable().listNames());
        assertArrayEquals("third".getBytes(StandardCharsets.UTF_8),
                current.getValueData(current.getIndexTable().findByName("c")));
    }
}
