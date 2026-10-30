package cn.panda.utils.library.Registry;

import cn.panda.utils.library.Registry.exceptions.ImportFormatException;
import cn.panda.utils.library.Registry.exceptions.InvalidTypeError;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * P3-5: 从 {@link RegistryExporter} 生成的 JSON 导入数据。
 *
 * <p>冲突模式（{@link Mode}）：
 * <ul>
 *   <li>{@link Mode#REPLACE}：同名 key 用导入值整体覆盖（类型可以变化）；文件中没有的 key 保留。</li>
 *   <li>{@link Mode#SKIP}：同名 key 保持原样（值与 TTL 都不动），只写入新的 key。</li>
 *   <li>{@link Mode#MERGE}：同类型的集合类值合并——LIST/TUPLE/MULTI 追加、SET 取并集、
 *       DICT 浅合并（导入值覆盖同名子键）；其它类型仍按覆盖处理。类型不一致时按覆盖处理。</li>
 * </ul>
 *
 * <p><b>原子性</b>：整个文档先被完整解析和校验（不接触 Registry），随后在 Registry 的一次写事务中
 * 应用；任意一条写入失败（例如 STRICT Schema 拒绝）会回滚<b>全部</b>已写入的条目、关系与 TTL，
 * 并丢弃本次导入的全部变更事件。任一时刻其他线程都看不到半导入状态。
 *
 * <p>关系在条目全部写入后按 best-effort 应用：两端 key 都存在且不冲突才写入，
 * 悬空/冲突关系会被丢弃并计入 {@link Result#getRelationsDropped()}。
 */
public final class RegistryImporter {

    /** 同名 key 的冲突处理方式。 */
    public enum Mode {
        REPLACE,
        SKIP,
        MERGE
    }

    private final Registry registry;

    public RegistryImporter(Registry registry) {
        if (registry == null) {
            throw new IllegalArgumentException("Registry must not be null");
        }
        this.registry = registry;
    }

    public Result importJson(String json, Mode mode) {
        return importJson(RegistryJson.parse(json), mode);
    }

    public Result importJson(Reader reader, Mode mode) throws IOException {
        return importJson(RegistryJson.parse(reader), mode);
    }

    /** 以 UTF-8 读取输入流（不关闭流）。 */
    public Result importJson(InputStream input, Mode mode) throws IOException {
        if (input == null) {
            throw new ImportFormatException("Import input stream must not be null");
        }
        return importJson(new InputStreamReader(input, StandardCharsets.UTF_8), mode);
    }

    // ---------------------------------------------------------------- validation

    @SuppressWarnings("unchecked")
    private Result importJson(Object rootValue, Mode mode) {
        if (mode == null) {
            throw new IllegalArgumentException("Import mode must not be null");
        }
        if (!(rootValue instanceof Map)) {
            throw new ImportFormatException("Import JSON root must be an object");
        }
        Map<String, Object> root = (Map<String, Object>) rootValue;

        String format = optionalString(root, "format");
        if (!RegistryExporter.FORMAT.equals(format)) {
            throw new ImportFormatException(
                    "Unsupported import format: " + format
                            + " (expected " + RegistryExporter.FORMAT + ")");
        }
        long formatVersion = optionalLong(root, "formatVersion", -1L);
        if (formatVersion != RegistryExporter.FORMAT_VERSION) {
            throw new ImportFormatException(
                    "Unsupported import formatVersion: " + formatVersion
                            + " (expected " + RegistryExporter.FORMAT_VERSION + ")");
        }

        Object entriesValue = root.get("entries");
        if (!(entriesValue instanceof List)) {
            throw new ImportFormatException("Import JSON must contain an 'entries' array");
        }
        List<Object> rawEntries = (List<Object>) entriesValue;
        List<Entry> entries = new ArrayList<>(rawEntries.size());
        Set<String> seenKeys = new HashSet<>();
        for (int i = 0; i < rawEntries.size(); i++) {
            Entry entry = parseEntry(rawEntries.get(i), i);
            if (!seenKeys.add(entry.key)) {
                throw new ImportFormatException(
                        "Duplicate key in import file: '" + entry.key + "'", entry.key);
            }
            entries.add(entry);
        }

        List<RelationManager.Relation> relations = new ArrayList<>();
        Object relationsValue = root.get("relations");
        if (relationsValue != null) {
            if (!(relationsValue instanceof List)) {
                throw new ImportFormatException("'relations' must be an array");
            }
            List<Object> rawRelations = (List<Object>) relationsValue;
            for (int i = 0; i < rawRelations.size(); i++) {
                relations.add(parseRelation(rawRelations.get(i), i));
            }
        }

        return registry.applyImport(entries, relations, mode);
    }

    @SuppressWarnings("unchecked")
    private Entry parseEntry(Object raw, int index) {
        String where = "entries[" + index + "]";
        if (!(raw instanceof Map)) {
            throw new ImportFormatException(where + " must be an object");
        }
        Map<String, Object> map = (Map<String, Object>) raw;

        String key = optionalString(map, "key");
        if (key == null) {
            throw new ImportFormatException(where + " is missing string field 'key'");
        }
        Registry.validateKey(key);

        String typeName = optionalString(map, "type");
        if (typeName == null) {
            throw new ImportFormatException(where + " is missing string field 'type'", key);
        }
        int typeId;
        try {
            typeId = Serializer.typeIdFromName(typeName);
        } catch (InvalidTypeError e) {
            throw new ImportFormatException(
                    where + " has unsupported type '" + typeName + "': " + e.getMessage(), e);
        }

        long ttl = optionalLong(map, "ttl", 0L);
        if (ttl < 0) {
            throw new ImportFormatException(where + " has negative ttl: " + ttl, key);
        }

        Object value;
        byte[] payload;
        switch (typeId) {
            case Serializer.NULL: {
                if (map.get("value") != null) {
                    throw new ImportFormatException(where + " type null must have null value", key);
                }
                value = null;
                payload = Serializer.serialize(null);
                break;
            }
            case Serializer.BOOL: {
                if (!(map.get("value") instanceof Boolean)) {
                    throw new ImportFormatException(where + " type bool requires a boolean value", key);
                }
                value = map.get("value");
                payload = Serializer.serialize(value);
                break;
            }
            case Serializer.INT: {
                if (!(map.get("value") instanceof Long)) {
                    throw new ImportFormatException(where + " type int requires an integer value", key);
                }
                value = map.get("value");
                payload = Serializer.serialize(value);
                break;
            }
            case Serializer.STRING: {
                if (!(map.get("value") instanceof String)) {
                    throw new ImportFormatException(where + " type string requires a string value", key);
                }
                value = map.get("value");
                payload = Serializer.serialize(value);
                break;
            }
            default: {
                String encoding = optionalString(map, "encoding");
                if (!"base64".equals(encoding)) {
                    throw new ImportFormatException(
                            where + " type " + typeName
                                    + " requires \"encoding\": \"base64\"", key);
                }
                Object encoded = map.get("value");
                if (!(encoded instanceof String)) {
                    throw new ImportFormatException(
                            where + " is missing string field 'value'", key);
                }
                payload = RegistryBase64.decode((String) encoded);
                try {
                    value = Serializer.deserialize(typeId, payload);
                } catch (RuntimeException e) {
                    throw new ImportFormatException(
                            where + " has invalid base64 payload for type " + typeName
                                    + ": " + e.getMessage(), key);
                }
                break;
            }
        }
        return new Entry(key, typeId, payload, value, ttl);
    }

    @SuppressWarnings("unchecked")
    private RelationManager.Relation parseRelation(Object raw, int index) {
        String where = "relations[" + index + "]";
        if (!(raw instanceof Map)) {
            throw new ImportFormatException(where + " must be an object");
        }
        Map<String, Object> map = (Map<String, Object>) raw;
        String source = optionalString(map, "source");
        String target = optionalString(map, "target");
        String type = optionalString(map, "type");
        if (source == null || target == null) {
            throw new ImportFormatException(where + " requires string fields 'source' and 'target'");
        }
        if (type == null) {
            throw new ImportFormatException(where + " requires string field 'type'");
        }
        Registry.validateKey(source);
        Registry.validateKey(target);
        switch (type) {
            case RelationManager.REL_REF:
            case RelationManager.REL_ONEWAY:
            case RelationManager.REL_MUTUAL:
                return new RelationManager.Relation(source, target, type);
            default:
                throw new ImportFormatException(
                        where + " has unsupported relation type '" + type + "'");
        }
    }

    private static String optionalString(Map<String, Object> map, String field) {
        Object value = map.get(field);
        if (value == null) {
            return null;
        }
        if (!(value instanceof String)) {
            throw new ImportFormatException("Field '" + field + "' must be a string");
        }
        return (String) value;
    }

    private static long optionalLong(Map<String, Object> map, String field, long defaultValue) {
        Object value = map.get(field);
        if (value == null) {
            return defaultValue;
        }
        if (!(value instanceof Long)) {
            throw new ImportFormatException("Field '" + field + "' must be an integer");
        }
        return (Long) value;
    }

    // -------------------------------------------------------------------- types

    /** 解析后的导入条目：payload 是 MsgPack 原始字节，value 是按 typeId 解码的 Java 值。 */
    static final class Entry {
        final String key;
        final int typeId;
        final byte[] payload;
        final Object value;
        final long ttlRemainingMs;

        Entry(String key, int typeId, byte[] payload, Object value, long ttlRemainingMs) {
            this.key = key;
            this.typeId = typeId;
            this.payload = payload;
            this.value = value;
            this.ttlRemainingMs = ttlRemainingMs;
        }
    }

    /** 导入结果统计。 */
    public static final class Result {
        private final int inserted;
        private final int updated;
        private final int merged;
        private final int skipped;
        private final int ttlApplied;
        private final int ttlCleared;
        private final int relationsImported;
        private final int relationsDropped;

        Result(int inserted, int updated, int merged, int skipped,
               int ttlApplied, int ttlCleared,
               int relationsImported, int relationsDropped) {
            this.inserted = inserted;
            this.updated = updated;
            this.merged = merged;
            this.skipped = skipped;
            this.ttlApplied = ttlApplied;
            this.ttlCleared = ttlCleared;
            this.relationsImported = relationsImported;
            this.relationsDropped = relationsDropped;
        }

        /** 新插入的 key 数。 */
        public int getInserted() {
            return inserted;
        }

        /** 被覆盖的已有 key 数（含 MERGE 合并的）。 */
        public int getUpdated() {
            return updated;
        }

        /** 其中通过 MERGE 合并集合类值的 key 数。 */
        public int getMerged() {
            return merged;
        }

        /** SKIP 模式跳过的已有 key 数。 */
        public int getSkipped() {
            return skipped;
        }

        /** 实际写入的 key 总数（inserted + updated）。 */
        public int getWritten() {
            return inserted + updated;
        }

        /** 导入带来的 TTL 条数。 */
        public int getTtlApplied() {
            return ttlApplied;
        }

        /** 因导入条目没有 TTL 而被清除的已有 TTL 条数。 */
        public int getTtlCleared() {
            return ttlCleared;
        }

        public int getRelationsImported() {
            return relationsImported;
        }

        /** 悬空（端点不存在）或与现有关系冲突而被丢弃的关系数。 */
        public int getRelationsDropped() {
            return relationsDropped;
        }

        @Override
        public String toString() {
            return "ImportResult{inserted=" + inserted + ", updated=" + updated
                    + ", merged=" + merged + ", skipped=" + skipped
                    + ", ttlApplied=" + ttlApplied + ", ttlCleared=" + ttlCleared
                    + ", relationsImported=" + relationsImported
                    + ", relationsDropped=" + relationsDropped + '}';
        }
    }
}
