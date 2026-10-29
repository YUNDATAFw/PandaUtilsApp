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

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/**
 * P2-5 / minSdk=24 兼容性：{@link LocalFileAccess#rename} 不能依赖 {@code java.nio.file}（API 26+）。
 * <ul>
 *   <li>普通 rename：内容搬移且源文件消失</li>
 *   <li>目标已存在：被覆盖（Windows 上会先删目标再 rename）</li>
 *   <li>源不存在：抛 {@link IOException}，不能静默成功</li>
 * </ul>
 */
public class LocalFileAccessRenameTest {

    private File dir;
    private LocalFileAccess access;

    @Before
    public void setUp() throws IOException {
        dir = Files.createTempDirectory("reg-local-rename").toFile();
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

    private static byte[] bytes(String s) {
        return s.getBytes(StandardCharsets.UTF_8);
    }

    private byte[] read(String name) throws IOException {
        try (InputStream is = access.openRead(name)) {
            byte[] buf = new byte[64];
            int n = is.read(buf);
            byte[] out = new byte[Math.max(n, 0)];
            if (n > 0) {
                System.arraycopy(buf, 0, out, 0, n);
            }
            return out;
        }
    }

    private void write(String name, byte[] data) throws IOException {
        try (OutputStream os = access.openWrite(name)) {
            os.write(data);
            os.flush();
        }
    }

    @Test
    public void rename_moves_content_and_removes_source() throws Exception {
        write("a.tmp", bytes("hello"));
        access.rename("a.tmp", "a.regbin");

        assertTrue(access.exists("a.regbin"));
        assertFalse("源文件必须被删除", access.exists("a.tmp"));
        assertArrayEquals(bytes("hello"), read("a.regbin"));
    }

    @Test
    public void rename_replaces_existing_target() throws Exception {
        write("a.tmp", bytes("new"));
        write("a.regbin", bytes("old-and-longer"));

        access.rename("a.tmp", "a.regbin");

        assertArrayEquals(bytes("new"), read("a.regbin"));
        assertFalse(access.exists("a.tmp"));
    }

    @Test
    public void rename_missing_source_throws() {
        try {
            access.rename("missing.tmp", "target.regbin");
            fail("源文件不存在时应抛 IOException");
        } catch (IOException expected) {
            assertTrue(expected.getMessage().contains("missing.tmp"));
        }
        assertFalse(access.exists("target.regbin"));
    }
}
