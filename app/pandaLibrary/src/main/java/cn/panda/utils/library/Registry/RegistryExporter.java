package cn.panda.utils.library.Registry;

import cn.panda.utils.library.Registry.exceptions.RegistryException;

import java.io.IOException;
import java.io.OutputStream;
import java.io.OutputStreamWriter;
import java.io.StringWriter;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.util.List;

/**
 * P3-5: 把 Registry 导出为 JSON。
 *
 * <p>格式（formatVersion = 1）：
 * <pre>
 * {
 *   "format": "panda-utils/registry-export",
 *   "formatVersion": 1,
 *   "registry": "app",
 *   "exportedAt": 1730000000000,
 *   "storageVersion": 4,
 *   "keyCount": 2,
 *   "entries": [
 *     {"key":"name","type":"string","value":"panda"},
 *     {"key":"blob","type":"bytes","encoding":"base64","value":"AAEC"},
 *     {"key":"session","type":"dict","ttl":60000,"encoding":"base64","value":"..."}
 *   ],
 *   "relations": [
 *     {"source":"a","target":"b","type":"ref"}
 *   ]
 * }
 * </pre>
 *
 * <ul>
 *   <li>人类可读的标量（{@code null}/{@code bool}/{@code int}/{@code string}）直接输出为 JSON 值；
 *       其余类型（bytes/float/list/dict/set/tuple/multi/datetime/timestamp）的 MsgPack 负载原样
 *       以 Base64 输出，保证字节级无损。</li>
 *   <li>{@code ttl} 是<b>剩余毫秒</b>（相对导出时刻），导入端按「导入时刻 + ttl」重新计算；
 *       无 TTL 或已到期时不输出该字段。</li>
 *   <li>{@code storageVersion} 只用于诊断；导入端不依赖它。</li>
 *   <li>条目按 key 升序输出；导出先在读锁内取一份快照，然后逐条写入 {@link Writer}，
 *       因此不会把整份 JSON 字符串攒在内存里，也不会读到写了一半的数据。</li>
 * </ul>
 */
public final class RegistryExporter {

    static final String FORMAT = "panda-utils/registry-export";
    static final int FORMAT_VERSION = 1;

    private final Registry registry;

    public RegistryExporter(Registry registry) {
        if (registry == null) {
            throw new IllegalArgumentException("Registry must not be null");
        }
        this.registry = registry;
    }

    /** 导出全部 key 与关系。 */
    public String exportJson() {
        return exportJson((String) null);
    }

    /**
     * 导出指定前缀的 key，以及两端都在导出范围内的关系。
     *
     * @param prefix 为 {@code null} 或空串时导出全部
     */
    public String exportJson(String prefix) {
        StringWriter writer = new StringWriter(4096);
        try {
            exportJson(prefix, writer);
        } catch (IOException e) {
            throw new RegistryException("Failed to export registry JSON: " + e.getMessage());
        }
        return writer.toString();
    }

    /** 导出全部内容并写入 {@link Writer}（调用方负责 flush/close）。 */
    public void exportJson(Writer out) throws IOException {
        exportJson(null, out);
    }

    /** 导出指定前缀并写入 {@link Writer}（调用方负责 flush/close）。 */
    public void exportJson(String prefix, Writer out) throws IOException {
        if (out == null) {
            throw new IllegalArgumentException("Writer must not be null");
        }
        Snapshot snapshot = registry.snapshotForExport(prefix);
        write(snapshot, out);
    }

    /** 以 UTF-8 写入输出流（不关闭流）。 */
    public void exportJson(String prefix, OutputStream out) throws IOException {
        if (out == null) {
            throw new IllegalArgumentException("OutputStream must not be null");
        }
        Writer writer = new OutputStreamWriter(out, StandardCharsets.UTF_8);
        exportJson(prefix, writer);
        writer.flush();
    }

    private void write(Snapshot snapshot, Writer out) throws IOException {
        out.write("{\n");
        out.write("  \"format\": ");
        RegistryJson.writeString(out, FORMAT);
        out.write(",\n  \"formatVersion\": ");
        out.write(Integer.toString(FORMAT_VERSION));
        out.write(",\n  \"registry\": ");
        RegistryJson.writeString(out, snapshot.registryName);
        out.write(",\n  \"exportedAt\": ");
        out.write(Long.toString(snapshot.exportedAt));
        out.write(",\n  \"storageVersion\": ");
        out.write(Integer.toString(snapshot.storageVersion));
        out.write(",\n  \"keyCount\": ");
        out.write(Integer.toString(snapshot.entries.size()));
        out.write(",\n  \"entries\": [");

        boolean first = true;
        for (Entry entry : snapshot.entries) {
            out.write(first ? "\n    " : ",\n    ");
            first = false;
            writeEntry(entry, out);
        }
        out.write(first ? "]" : "\n  ]");

        out.write(",\n  \"relations\": [");
        first = true;
        for (RelationManager.Relation relation : snapshot.relations) {
            out.write(first ? "\n    " : ",\n    ");
            first = false;
            out.write("{\"source\": ");
            RegistryJson.writeString(out, relation.getSource());
            out.write(", \"target\": ");
            RegistryJson.writeString(out, relation.getTarget());
            out.write(", \"type\": ");
            RegistryJson.writeString(out, relation.getRelType());
            out.write('}');
        }
        out.write(first ? "]" : "\n  ]");
        out.write("\n}\n");
    }

    private void writeEntry(Entry entry, Writer out) throws IOException {
        out.write("{\"key\": ");
        RegistryJson.writeString(out, entry.key);
        out.write(", \"type\": ");
        RegistryJson.writeString(out, Serializer.getTypeName(entry.typeId));
        if (entry.ttlRemainingMs > 0) {
            out.write(", \"ttl\": ");
            out.write(Long.toString(entry.ttlRemainingMs));
        }
        switch (entry.typeId) {
            case Serializer.NULL:
                out.write(", \"value\": null");
                break;
            case Serializer.BOOL: {
                Object value = Serializer.deserialize(entry.typeId, entry.payload);
                out.write(", \"value\": ");
                out.write(Boolean.TRUE.equals(value) ? "true" : "false");
                break;
            }
            case Serializer.INT: {
                Object value = Serializer.deserialize(entry.typeId, entry.payload);
                out.write(", \"value\": ");
                out.write(Long.toString(((Number) value).longValue()));
                break;
            }
            case Serializer.STRING: {
                Object value = Serializer.deserialize(entry.typeId, entry.payload);
                out.write(", \"value\": ");
                RegistryJson.writeString(out, (String) value);
                break;
            }
            default:
                out.write(", \"encoding\": \"base64\", \"value\": ");
                RegistryJson.writeString(out, RegistryBase64.encode(entry.payload));
                break;
        }
        out.write('}');
    }

    /** 导出快照中的一个条目（payload 是索引指向的原始 MsgPack 字节）。 */
    static final class Entry {
        final String key;
        final int typeId;
        final byte[] payload;
        final long ttlRemainingMs;

        Entry(String key, int typeId, byte[] payload, long ttlRemainingMs) {
            this.key = key;
            this.typeId = typeId;
            this.payload = payload;
            this.ttlRemainingMs = ttlRemainingMs;
        }
    }

    /** 在读锁内生成的一致快照；导出线程随后慢慢写 JSON。 */
    static final class Snapshot {
        final String registryName;
        final int storageVersion;
        final long exportedAt;
        final List<Entry> entries;
        final List<RelationManager.Relation> relations;

        Snapshot(String registryName, int storageVersion, long exportedAt,
                 List<Entry> entries, List<RelationManager.Relation> relations) {
            this.registryName = registryName;
            this.storageVersion = storageVersion;
            this.exportedAt = exportedAt;
            this.entries = entries;
            this.relations = relations;
        }
    }
}
