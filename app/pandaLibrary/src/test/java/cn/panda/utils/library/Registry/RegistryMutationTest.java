package cn.panda.utils.library.Registry;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

/**
 * P0-1 / P0-2 的 Registry 层回归：
 * 同一 key 多次 set 后必须仍能重新打开；compact 后 ID 与数据都不能错位。
 */
public class RegistryMutationTest {

    private static final String NAME = "mut.regbin";

    private File dir;
    private LocalFileAccess access;

    @Before
    public void setUp() throws IOException {
        dir = Files.createTempDirectory("reg-mut").toFile();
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

    private RegistrySettings testSettings() {
        // 关闭定时刷盘与 undo，避免测试依赖后台线程和 WAL 文件
        return RegistrySettings.defaults()
                .setFlushIntervalMs(0)
                .setUndoEnabled(false);
    }

    private Registry open() {
        return new Registry(NAME, access, testSettings());
    }

    @Test
    public void repeated_set_roundtrip_keeps_single_latest_value() {
        Registry first = open();
        try {
            first.setString("conf.theme", "dark");
            first.setString("conf.theme", "light");
            first.setString("conf.theme", "auto");
            first.save();
        } finally {
            first.close();
        }

        Registry reopened = open();
        try {
            assertEquals(1, reopened.list().size());
            assertEquals("auto", reopened.getString("conf.theme"));
        } finally {
            reopened.close();
        }
    }

    @Test
    public void compact_refreshes_index_and_preserves_ids() {
        Registry registry = open();
        try {
            long nameId = registry.add("User", "name", "Alice");
            registry.add("User", "age", 30);

            registry.compact();

            // compact 不能重新发号，否则按 ID 读取会拿到别的值
            assertEquals("Alice", registry.get_by_id(nameId));
            assertEquals("Alice", registry.getString("User.name"));
            assertEquals(30, registry.getInt("User.age"));

            // compact 后继续写入必须命中新索引（旧引用会导致读到错位数据）
            registry.setString("User.name", "Bob");
            assertEquals("Bob", registry.getString("User.name"));
            registry.save();
        } finally {
            registry.close();
        }

        Registry reopened = open();
        try {
            assertEquals("Bob", reopened.getString("User.name"));
            assertEquals(30, reopened.getInt("User.age"));
        } finally {
            reopened.close();
        }
    }

    @Test
    public void compact_keeps_deleted_id_unusable() {
        Registry registry = open();
        try {
            long deletedId = registry.add("Tmp", "value", "x");
            registry.add("Keep", "value", "y");
            registry.delete_by_id(deletedId, "Tmp");
            assertNull(registry.get_by_id(deletedId));

            registry.compact();

            assertNull("compact 后已删除的 ID 不能被复用给其他条目",
                    registry.get_by_id(deletedId));
            assertEquals("y", registry.getString("Keep.value"));
        } finally {
            registry.close();
        }
    }
}
