package cn.panda.utils.library.Registry;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.CRC32;

/**
 * 测试用旧格式（V1/V2）文件构造器。
 *
 * <p>Phase 3A 之后生产代码不再具备写 V1/V2 的能力，因此迁移测试必须依赖「冻结的字节夹具」，
 * 而不是用生产代码写一个旧文件再读回来——否则读写两头一起改，测试无法发现兼容性破坏。
 */
final class LegacyFixture {

    static final class Entry {
        final String name;
        final int typeId;
        final byte[] data;

        Entry(String name, int typeId, byte[] data) {
            this.name = name;
            this.typeId = typeId;
            this.data = data;
        }
    }

    static Entry entry(String name, Object value) {
        return new Entry(name, Serializer.getTypeId(value), Serializer.serialize(value));
    }

    static Entry entry(String name, int typeId, byte[] data) {
        return new Entry(name, typeId, data);
    }

    /** 旧版关系条目：值是不带 MsgPack 包装的目标 key（UTF-8）。 */
    static Entry relation(String source, int legacyTypeId, String target) {
        return new Entry(source, legacyTypeId, target.getBytes(StandardCharsets.UTF_8));
    }

    static byte[] v1(Entry... entries) {
        return build(1, false, entries);
    }

    static byte[] v2(Entry... entries) {
        return build(2, false, entries);
    }

    static byte[] v2Compressed(Entry... entries) {
        return build(2, true, entries);
    }

    static byte[] v1(List<Entry> entries) {
        return build(1, false, entries.toArray(new Entry[0]));
    }

    static byte[] v2(List<Entry> entries) {
        return build(2, false, entries.toArray(new Entry[0]));
    }

    static void write(Path dir, String fileName, byte[] content) throws IOException {
        Files.write(dir.resolve(fileName), content);
    }

    private static byte[] build(int version, boolean compress, Entry[] entries) {
        ByteArrayOutputStream data = new ByteArrayOutputStream();
        List<Integer> offsets = new ArrayList<>(entries.length);
        List<Integer> lengths = new ArrayList<>(entries.length);
        for (Entry entry : entries) {
            offsets.add(data.size());
            lengths.add(entry.data.length);
            data.write(entry.data, 0, entry.data.length);
        }
        byte[] rawData = data.toByteArray();

        byte[] index = buildIndex(entries, offsets, lengths);
        int headerSize = version == 1 ? FileBackend.HEADER_SIZE_V1 : FileBackend.HEADER_SIZE_V2;
        int indexOffset = headerSize + 8; // idSection = nextId(8) + 空 bitmap
        int dataOffset = indexOffset + index.length;

        byte[] writeData = rawData;
        byte flags = 0; // 旧文件不带 FLAG_CRC_FULL，CRC 按 body-only 计算
        if (compress && Compressor.shouldCompress(rawData)) {
            byte[] compressed = Compressor.compress(rawData);
            if (compressed.length < rawData.length) {
                writeData = compressed;
                flags |= FileBackend.FLAG_COMPRESSED;
            }
        }

        int total = dataOffset + writeData.length;
        ByteBuffer buf = ByteBuffer.allocate(total);
        buf.put(FileBackend.MAGIC);
        buf.putShort((short) version);
        buf.put(flags);
        if (version == 1) {
            buf.put((byte) entries.length);
        } else {
            buf.putInt(entries.length);
        }
        buf.putInt(indexOffset);
        buf.putInt(dataOffset);
        buf.putLong(entries.length + 1L); // nextId
        buf.putInt(0); // CRC 占位

        buf.putLong(entries.length + 1L); // idSection: nextId
        // 空 bitmap：所有 id 都视为占用，迁移时按原 id 保留
        buf.put(index);
        buf.put(writeData);

        CRC32 crc = new CRC32();
        if (total > headerSize) {
            crc.update(buf.array(), headerSize, total - headerSize);
        }
        ByteBuffer.wrap(buf.array(), headerSize - 4, 4).putInt((int) crc.getValue());
        return buf.array();
    }

    private static byte[] buildIndex(Entry[] entries, List<Integer> offsets, List<Integer> lengths) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        for (int i = 0; i < entries.length; i++) {
            Entry entry = entries[i];
            byte[] name = entry.name.getBytes(StandardCharsets.UTF_8);
            ByteBuffer buf = ByteBuffer.allocate(8 + 2 + name.length + 1 + 4 + 4);
            buf.putLong(i + 1L);
            buf.putShort((short) name.length);
            buf.put(name);
            buf.put((byte) entry.typeId);
            buf.putInt(offsets.get(i));
            buf.putInt(lengths.get(i));
            out.write(buf.array(), 0, buf.capacity());
        }
        return out.toByteArray();
    }

    private LegacyFixture() {
    }
}
