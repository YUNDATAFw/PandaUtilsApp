package cn.panda.utils.library.Registry;

import cn.panda.utils.library.Registry.exceptions.FileCorruptedException;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/**
 * V3 关系段的编码格式：确定性排序、边界校验。
 */
public class RelationCodecTest {

    private static RelationManager.Relation rel(String source, String target, String type) {
        return new RelationManager.Relation(source, target, type);
    }

    @Test
    public void empty_relations_encode_to_zero_count() {
        byte[] encoded = RelationCodec.encode(new ArrayList<>());
        assertEquals(4, encoded.length);
        assertTrue(RelationCodec.decode(encoded).isEmpty());
        assertTrue(RelationCodec.decode(null).isEmpty());
        assertTrue(RelationCodec.decode(new byte[0]).isEmpty());
    }

    @Test
    public void encode_is_deterministic_and_decode_roundtrips() {
        List<RelationManager.Relation> relations = Arrays.asList(
                rel("z", "a", RelationManager.REL_MUTUAL),
                rel("b", "c", RelationManager.REL_ONEWAY),
                rel("c", "d", RelationManager.REL_REF),
                rel("b", "a", RelationManager.REL_REF));

        byte[] first = RelationCodec.encode(relations);
        List<RelationManager.Relation> reversed = new ArrayList<>(relations);
        java.util.Collections.reverse(reversed);
        byte[] second = RelationCodec.encode(reversed);
        assertTrue("同一关系集合必须产生完全一致的字节", Arrays.equals(first, second));

        List<RelationManager.Relation> decoded = RelationCodec.decode(first);
        assertEquals(4, decoded.size());
        // 排序顺序：ref -> oneway -> mutual，同类型按 source/target
        assertEquals("b", decoded.get(0).getSource());
        assertEquals("a", decoded.get(0).getTarget());
        assertEquals(RelationManager.REL_REF, decoded.get(0).getRelType());
        assertEquals("c", decoded.get(1).getSource());
        assertEquals(RelationManager.REL_ONEWAY, decoded.get(2).getRelType());
        assertEquals(RelationManager.REL_MUTUAL, decoded.get(3).getRelType());
    }

    @Test
    public void truncated_section_throws_corrupted() {
        byte[] valid = RelationCodec.encode(Arrays.asList(rel("a", "b", RelationManager.REL_REF)));
        for (int cut = 1; cut < valid.length; cut++) {
            byte[] truncated = Arrays.copyOf(valid, valid.length - cut);
            try {
                RelationCodec.decode(truncated);
                fail("截断到 " + truncated.length + " 字节仍被接受");
            } catch (FileCorruptedException expected) {
                assertTrue(expected.getMessage().contains("Corrupt relations"));
            }
        }
    }

    @Test
    public void bogus_count_does_not_allocate_huge_list() {
        byte[] raw = new byte[]{0x7F, (byte) 0xFF, (byte) 0xFF, (byte) 0xFF};
        try {
            RelationCodec.decode(raw);
            fail("超大 count 必须被拒绝");
        } catch (FileCorruptedException expected) {
            assertTrue(expected.getMessage().contains("exceeds section capacity"));
        }
    }

    @Test
    public void unknown_type_is_rejected() {
        byte[] raw = new byte[]{0, 0, 0, 1, 9, 0, 1, 'a', 0, 1, 'b'};
        try {
            RelationCodec.decode(raw);
            fail("未知关系类型必须被拒绝");
        } catch (FileCorruptedException expected) {
            assertTrue(expected.getMessage().contains("unknown relation type"));
        }
    }

    @Test
    public void trailing_bytes_are_rejected() {
        byte[] valid = RelationCodec.encode(Arrays.asList(rel("a", "b", RelationManager.REL_REF)));
        byte[] padded = Arrays.copyOf(valid, valid.length + 3);
        try {
            RelationCodec.decode(padded);
            fail("关系段尾部多余字节必须被拒绝");
        } catch (FileCorruptedException expected) {
            assertTrue(expected.getMessage().contains("trailing bytes"));
        }
    }
}
