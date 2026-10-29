package cn.panda.utils.library.Registry;

import cn.panda.utils.library.Registry.exceptions.FileCorruptedException;

import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * V3 关系段的编码/解码。
 *
 * <p>布局：{@code count(4) + count * [type(1) + sourceLen(2) + source + targetLen(2) + target]}，
 * 字符串为 UTF-8，长度上限 {@link #MAX_NAME_BYTES}。条目按 (type, source, target) 排序，
 * 保证同一份关系集合每次写出的字节完全一致，便于 diff / 校验。
 */
public final class RelationCodec {

    public static final int TYPE_REF = 1;
    public static final int TYPE_ONEWAY = 2;
    public static final int TYPE_MUTUAL = 3;

    public static final int MAX_NAME_BYTES = 0xFFFF;
    private static final int HEADER_SIZE = 4;
    private static final int MIN_ENTRY_SIZE = 1 + 2 + 2;

    private static final Comparator<RelationManager.Relation> ORDER =
            (a, b) -> {
                int cmp = Integer.compare(typeOf(a.getRelType()), typeOf(b.getRelType()));
                if (cmp != 0) {
                    return cmp;
                }
                cmp = a.getSource().compareTo(b.getSource());
                return cmp != 0 ? cmp : a.getTarget().compareTo(b.getTarget());
            };

    private RelationCodec() {
    }

    /**
     * 编码关系集合。
     *
     * @throws IllegalArgumentException 关系类型未知，或 key 的 UTF-8 长度超过 65535 字节
     */
    public static byte[] encode(List<RelationManager.Relation> relations) {
        List<RelationManager.Relation> sorted = new ArrayList<>();
        if (relations != null) {
            for (RelationManager.Relation relation : relations) {
                if (relation == null) {
                    continue;
                }
                if (typeOf(relation.getRelType()) == 0) {
                    throw new IllegalArgumentException(
                            "Unknown relation type: " + relation.getRelType());
                }
                requireEncodable(relation.getSource());
                requireEncodable(relation.getTarget());
                sorted.add(relation);
            }
        }
        sorted.sort(ORDER);

        ByteArrayOutputStream out = new ByteArrayOutputStream(HEADER_SIZE + sorted.size() * MIN_ENTRY_SIZE);
        writeInt(out, sorted.size());
        for (RelationManager.Relation relation : sorted) {
            out.write(typeOf(relation.getRelType()));
            writeString(out, relation.getSource());
            writeString(out, relation.getTarget());
        }
        return out.toByteArray();
    }

    /**
     * 解码关系段。
     *
     * @throws FileCorruptedException 长度/类型/UTF-8 边界不合法
     */
    public static List<RelationManager.Relation> decode(byte[] data) {
        return decode(data, "relations");
    }

    public static List<RelationManager.Relation> decode(byte[] data, String sourceName) {
        if (data == null || data.length == 0) {
            return new ArrayList<>();
        }
        if (data.length < HEADER_SIZE) {
            throw corrupt(sourceName, "relation section too short: " + data.length);
        }

        ByteBuffer buf = ByteBuffer.wrap(data);
        long count = buf.getInt() & 0xFFFFFFFFL;
        int maxPossible = (data.length - HEADER_SIZE) / MIN_ENTRY_SIZE;
        if (count > maxPossible) {
            throw corrupt(sourceName, "relation count " + count + " exceeds section capacity " + maxPossible);
        }

        List<RelationManager.Relation> relations = new ArrayList<>((int) count);
        for (long i = 0; i < count; i++) {
            if (buf.remaining() < 1 + 2) {
                throw corrupt(sourceName, "truncated relation entry at index " + i);
            }
            int type = buf.get() & 0xFF;
            String relType = relationTypeName(type);
            if (relType == null) {
                throw corrupt(sourceName, "unknown relation type " + type + " at index " + i);
            }
            String source = readString(buf, sourceName, i);
            String target = readString(buf, sourceName, i);
            relations.add(new RelationManager.Relation(source, target, relType));
        }
        if (buf.hasRemaining()) {
            throw corrupt(sourceName, "trailing bytes in relation section: " + buf.remaining());
        }
        return relations;
    }

    private static String readString(ByteBuffer buf, String sourceName, long index) {
        if (buf.remaining() < 2) {
            throw corrupt(sourceName, "truncated string length at relation index " + index);
        }
        int len = buf.getShort() & 0xFFFF;
        if (buf.remaining() < len) {
            throw corrupt(sourceName, "truncated string at relation index " + index
                    + ": need " + len + ", have " + buf.remaining());
        }
        byte[] bytes = new byte[len];
        buf.get(bytes);
        return new String(bytes, StandardCharsets.UTF_8);
    }

    private static void writeString(ByteArrayOutputStream out, String value) {
        byte[] bytes = value.getBytes(StandardCharsets.UTF_8);
        out.write((bytes.length >> 8) & 0xFF);
        out.write(bytes.length & 0xFF);
        out.write(bytes, 0, bytes.length);
    }

    private static void writeInt(ByteArrayOutputStream out, int value) {
        out.write((value >> 24) & 0xFF);
        out.write((value >> 16) & 0xFF);
        out.write((value >> 8) & 0xFF);
        out.write(value & 0xFF);
    }

    private static void requireEncodable(String key) {
        if (key == null) {
            throw new IllegalArgumentException("Relation key must not be null");
        }
        int len = key.getBytes(StandardCharsets.UTF_8).length;
        if (len > MAX_NAME_BYTES) {
            throw new IllegalArgumentException(
                    "Relation key too long for V3 format: " + len + " bytes (max " + MAX_NAME_BYTES + ")");
        }
    }

    private static String relationTypeName(int type) {
        switch (type) {
            case TYPE_REF:
                return RelationManager.REL_REF;
            case TYPE_ONEWAY:
                return RelationManager.REL_ONEWAY;
            case TYPE_MUTUAL:
                return RelationManager.REL_MUTUAL;
            default:
                return null;
        }
    }

    private static int typeOf(String relType) {
        if (RelationManager.REL_REF.equals(relType)) {
            return TYPE_REF;
        }
        if (RelationManager.REL_ONEWAY.equals(relType)) {
            return TYPE_ONEWAY;
        }
        if (RelationManager.REL_MUTUAL.equals(relType)) {
            return TYPE_MUTUAL;
        }
        return 0;
    }

    private static FileCorruptedException corrupt(String sourceName, String message) {
        return new FileCorruptedException(
                "Corrupt relations in " + sourceName + ": " + message,
                sourceName, "valid relations", message, "load");
    }
}
