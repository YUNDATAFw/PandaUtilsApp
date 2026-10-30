package cn.panda.utils.library.Registry;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.io.File;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * P2: 关系正式持久化到 V3 关系段，并覆盖：
 * <ul>
 *   <li>link / associate / mutual 在重新打开后仍然存在</li>
 *   <li>dissociate 后不会因为旧的 REF 数据条目「复活」</li>
 *   <li>删除 key 级联删除关系</li>
 *   <li>加载时清理悬空关系，并在下次落盘时持久化清理结果</li>
 *   <li>V1 旧文件（REF 数据条目）可以升级到 V3</li>
 * </ul>
 */
public class RegistryRelationPersistenceTest {

    private static final String NAME = "rel.regbin";

    private File dir;
    private LocalFileAccess access;

    @Before
    public void setUp() throws IOException {
        dir = Files.createTempDirectory("reg-rel").toFile();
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

    private RegistrySettings settings() {
        // 关闭定时刷盘与按阈值触发的异步写，保证断言针对显式 save()
        return RegistrySettings.defaults()
                .setFlushIntervalMs(0)
                .setFlushDirtyThreshold(0)
                .setUndoEnabled(false);
    }

    private Registry open() {
        return new Registry(NAME, access, settings());
    }

    private int versionOnDisk() throws IOException {
        byte[] raw = Files.readAllBytes(new File(dir, NAME + ".regbin").toPath());
        return ByteBuffer.wrap(raw, 4, 2).getShort();
    }

    @Test
    public void ref_oneway_and_mutual_survive_reopen() {
        Registry first = open();
        try {
            first.setString("a", "1");
            first.setString("b", "2");
            first.setString("c", "3");
            first.setString("d", "4");
            first.setString("e", "5");
            first.setString("f", "6");
            first.link("a", "b");
            first.associate("c", "d");
            first.mutual("e", "f");
            assertTrue(first.isDirty());
            first.save();
            assertFalse(first.isDirty());
        } finally {
            first.close();
        }

        Registry reopened = open();
        try {
            assertEquals("b", reopened.getRelations().getRefTarget("a"));
            assertEquals("c", reopened.getRelations().getOnewaySource("d"));
            assertTrue(reopened.getRelations().getMutualPartners("e").contains("f"));
            assertTrue(reopened.getRelations().getMutualPartners("f").contains("e"));
        } finally {
            reopened.close();
        }
    }

    @Test
    public void dissociate_is_persisted_and_not_resurrected() {
        Registry first = open();
        try {
            first.setString("a", "1");
            first.setString("b", "2");
            first.link("a", "b");
            first.save();
            first.dissociateRef("a");
            first.save();
            assertNull(first.getRelations().getRefTarget("a"));
        } finally {
            first.close();
        }

        Registry reopened = open();
        try {
            assertNull("dissociate 后重新打开不能恢复旧关系",
                    reopened.getRelations().getRefTarget("a"));
            assertTrue(reopened.getRelations().getRefIndex().isEmpty());
        } finally {
            reopened.close();
        }
    }

    @Test
    public void deleting_key_cascades_relations_and_persists() {
        Registry first = open();
        try {
            first.setString("a", "1");
            first.setString("b", "2");
            first.link("a", "b");
            first.save();

            first.delete("b");
            assertNull(first.getRelations().getRefTarget("a"));
            first.save();
        } finally {
            first.close();
        }

        Registry reopened = open();
        try {
            assertNull(reopened.getRelations().getRefTarget("a"));
            assertTrue(reopened.getRelations().getRefIndex().isEmpty());
            assertEquals(1, reopened.list().size());
        } finally {
            reopened.close();
        }
    }

    @Test
    public void dangling_relation_is_cleaned_on_load_and_cleanup_is_persisted() throws Exception {
        Registry first = open();
        try {
            first.setString("a", "1");
            first.setString("b", "2");
            first.link("a", "b");
            first.save();
        } finally {
            first.close();
        }

        // 模拟外部/异常情况下 target 被删除但关系仍在
        FileBackend raw = FileBackend.open(NAME + ".regbin", access);
        raw.deleteEntry("b");
        raw.save();

        Registry reopened = open();
        try {
            assertNull("悬空关系应在加载时清理", reopened.getRelations().getRefTarget("a"));
            assertTrue(reopened.isDirty());
            reopened.save();
        } finally {
            reopened.close();
        }

        Registry third = open();
        try {
            assertNull(third.getRelations().getRefTarget("a"));
            assertFalse("清理结果应已落盘，无需再次标脏", third.isDirty());
        } finally {
            third.close();
        }
    }

    @Test
    public void v1_ref_entries_upgrade_to_v3_relations() throws Exception {
        // Phase 3A: V1/V2 只作为迁移输入，用冻结字节夹具构造（生产代码已不能写旧格式）
        LegacyFixture.write(dir.toPath(), NAME + ".regbin", LegacyFixture.v1(
                LegacyFixture.relation("a", Serializer.REF, "b"),
                LegacyFixture.entry("b", "x")));
        assertEquals(1, versionOnDisk());

        Registry upgraded = open();
        try {
            assertEquals("旧文件的关系要能读出来", "b", upgraded.getRelations().getRefTarget("a"));
            assertNull("旧 REF 条目的 value 不应被当 MsgPack 解码", upgraded.get("a"));
            assertTrue("关系 source 的 key 要保留", upgraded.list().contains("a"));
            assertEquals("x", upgraded.get("b"));
        } finally {
            upgraded.close();
        }
        assertEquals("打开时即升级为 V3", 3, versionOnDisk());

        Registry reopened = open();
        try {
            assertEquals("b", reopened.getRelations().getRefTarget("a"));
            reopened.dissociateRef("a");
            reopened.save();
        } finally {
            reopened.close();
        }

        Registry afterDissociate = open();
        try {
            assertNull("升级后 dissociate 不应被 STALE REF 条目复活",
                    afterDissociate.getRelations().getRefTarget("a"));
        } finally {
            afterDissociate.close();
        }
    }

    @Test
    public void encryption_key_fails_fast() {
        try {
            RegistrySettings.defaults().setEncryptionKey(new byte[]{1, 2, 3});
            org.junit.Assert.fail("encryptionKey 未实现时必须 fail-fast");
        } catch (UnsupportedOperationException expected) {
            assertTrue(expected.getMessage().contains("encryption"));
        }
    }
}
