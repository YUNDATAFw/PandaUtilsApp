package cn.panda.utils.library.Registry;

import cn.panda.utils.library.Registry.exceptions.InvalidTypeError;

import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

public class Serializer {

    public static final int NULL = 0x00;
    public static final int BOOL = 0x01;
    public static final int INT = 0x02;
    public static final int FLOAT = 0x03;
    public static final int STRING = 0x04;
    public static final int BYTES = 0x05;
    public static final int LIST = 0x06;
    public static final int DICT = 0x07;
    public static final int TUPLE = 0x08;
    public static final int SET = 0x09;
    public static final int DATETIME = 0x10;
    public static final int TIMESTAMP = 0x11;
    public static final int REF = 0x12;
    public static final int MULTI = 0x13;
    public static final int ASSOC_ONEWAY = 0x14;
    public static final int ASSOC_MUTUAL = 0x15;
    public static final int TOMBSTONE = 0xFE;
    public static final int DELETED = 0xFF;

    /**
     * 返回运行时值的类型 ID。
     *
     * <p>P3-1 起不再把未知类型静默降级为 {@link #NULL}：那会让
     * {@code set(key, someUnsupportedObject)} 写入一个「假 NULL」并丢失类型信息。
     * 未知类型直接抛 {@link InvalidTypeError}，由调用方决定如何处理。
     */
    public static int getTypeId(Object value) {
        if (value == null) return NULL;
        if (value instanceof RegistryDateTime) return DATETIME;
        if (value instanceof RegistryTimestamp) return TIMESTAMP;
        if (value instanceof RegistryTuple) return TUPLE;
        if (value instanceof RegistryMulti) return MULTI;
        if (value instanceof Boolean) return BOOL;
        if (value instanceof Integer || value instanceof Long
                || value instanceof Short || value instanceof Byte) return INT;
        if (value instanceof Float || value instanceof Double) return FLOAT;
        if (value instanceof String) return STRING;
        if (value instanceof byte[]) return BYTES;
        if (value instanceof Set) return SET;
        if (value instanceof List) return LIST;
        if (value instanceof Map) return DICT;
        if (value.getClass().isArray()) return TUPLE;
        throw new InvalidTypeError(
                "Unsupported value type: " + value.getClass().getName());
    }

    /**
     * 按声明的 Java 类型推断类型 ID（用于 {@link RegistryScanner#scanTypes} 等静态扫描场景）。
     *
     * <p>注意：这与 {@link #getTypeId(Object)} 是不同语义——这里看到的是 {@code Class}，
     * 看不到运行时的具体值，因此只接受能明确映射到 MsgPack 表示的类型。
     *
     * @throws InvalidTypeError 该字段类型无法持久化
     */
    public static int getTypeId(Class<?> type) {
        if (type == null) return NULL;
        if (type == boolean.class || type == Boolean.class) return BOOL;
        if (type == int.class || type == Integer.class
                || type == long.class || type == Long.class
                || type == short.class || type == Short.class
                || type == byte.class || type == Byte.class) return INT;
        if (type == float.class || type == Float.class
                || type == double.class || type == Double.class) return FLOAT;
        if (type == String.class) return STRING;
        if (type == RegistryDateTime.class) return DATETIME;
        if (type == RegistryTimestamp.class) return TIMESTAMP;
        if (type == RegistryTuple.class) return TUPLE;
        if (type == RegistryMulti.class) return MULTI;
        if (type.isArray()) {
            return type == byte[].class ? BYTES : TUPLE;
        }
        if (Set.class.isAssignableFrom(type)) return SET;
        if (List.class.isAssignableFrom(type)) return LIST;
        if (Map.class.isAssignableFrom(type)) return DICT;
        throw new InvalidTypeError("Unsupported field type: " + type.getName());
    }

    /**
     * V1/V2 时代用「数据条目的类型」表示关系，最新格式改用文件末尾的关系段。
     * <p>这些类型 ID 只允许在旧格式迁移时被读取，不允许再写入新文件。
     * <p>注意 {@link #MULTI} 不在此列：P3-1 起它是可写的正式类型；
     * 旧格式里的 MULTI 条目仍由 {@link LegacyFormatMigrator} 保守降级为 BYTES。
     */
    public static boolean isLegacyType(int typeId) {
        switch (typeId) {
            case REF:
            case ASSOC_ONEWAY:
            case ASSOC_MUTUAL:
            case TOMBSTONE:
            case DELETED:
                return true;
            default:
                return false;
        }
    }

    public static byte[] serialize(Object value) {
        Object payload = value;
        if (value instanceof RegistryDateTime) {
            payload = ((RegistryDateTime) value).toMap();
        } else if (value instanceof RegistryTimestamp) {
            payload = ((RegistryTimestamp) value).getEpochMillis();
        } else if (value instanceof RegistryTuple) {
            payload = ((RegistryTuple) value).asList();
        } else if (value instanceof RegistryMulti) {
            payload = ((RegistryMulti) value).asList();
        }
        try {
            return MsgPackCodec.pack(payload);
        } catch (Exception e) {
            throw new RuntimeException("Serialization failed: " + e.getMessage(), e);
        }
    }

    /**
     * 无类型信息解码：只按 MsgPack 内容还原。
     * <p>新代码应优先使用 {@link #deserialize(int, byte[])}，否则 SET/TUPLE/MULTI/DATETIME/TIMESTAMP
     * 这类「需要索引 typeId 才能还原」的类型会退化成 List/Map/Long。
     */
    public static Object deserialize(byte[] data) {
        try {
            return MsgPackCodec.unpack(data);
        } catch (Exception e) {
            throw new RuntimeException("Deserialization failed: " + e.getMessage(), e);
        }
    }

    /**
     * 按索引里的 typeId 解码，确保 P3-1 新增类型与 SET 能还原成原始 Java 类型。
     *
     * @param typeId 条目在索引区记录的类型 ID
     * @param data   MsgPack 负载
     */
    public static Object deserialize(int typeId, byte[] data) {
        Object raw = deserialize(data);
        switch (typeId) {
            case NULL:
                return null;
            case SET:
                return raw instanceof Set ? raw : new LinkedHashSet<>(asCollection(raw, typeId));
            case TUPLE:
                return RegistryTuple.fromRaw(raw);
            case MULTI:
                return RegistryMulti.fromRaw(raw);
            case DATETIME:
                return RegistryDateTime.fromRaw(raw);
            case TIMESTAMP:
                return RegistryTimestamp.fromRaw(raw);
            case REF:
            case ASSOC_ONEWAY:
            case ASSOC_MUTUAL:
            case TOMBSTONE:
            case DELETED:
                throw new InvalidTypeError(
                        "Type " + getTypeName(typeId)
                                + " is a V1/V2 legacy encoding and has no V3 value representation");
            default:
                return raw;
        }
    }

    private static Collection<?> asCollection(Object raw, int typeId) {
        if (raw instanceof Collection) {
            return (Collection<?>) raw;
        }
        throw new InvalidTypeError(
                "Cannot decode " + getTypeName(typeId) + " from "
                        + (raw == null ? "null" : raw.getClass().getName()));
    }

    /**
     * P3-5: 把 {@link #getTypeName(int)} 输出的名字还原为类型 ID。
     * <p>只接受可写入最新格式的类型；V1/V2 关系类型（ref/assoc_*）不再是可写类型，
     * 因此不在此映射中。
     *
     * @throws InvalidTypeError 名字未知
     */
    public static int typeIdFromName(String typeName) {
        if (typeName == null) {
            throw new InvalidTypeError("Type name must not be null");
        }
        switch (typeName) {
            case "null": return NULL;
            case "bool": return BOOL;
            case "int": return INT;
            case "float": return FLOAT;
            case "string": return STRING;
            case "bytes": return BYTES;
            case "list": return LIST;
            case "dict": return DICT;
            case "tuple": return TUPLE;
            case "set": return SET;
            case "datetime": return DATETIME;
            case "timestamp": return TIMESTAMP;
            case "multi": return MULTI;
            default:
                throw new InvalidTypeError("Unknown type name: " + typeName);
        }
    }

    public static String getTypeName(int typeId) {
        switch (typeId) {
            case NULL: return "null";
            case BOOL: return "bool";
            case INT: return "int";
            case FLOAT: return "float";
            case STRING: return "string";
            case BYTES: return "bytes";
            case LIST: return "list";
            case DICT: return "dict";
            case TUPLE: return "tuple";
            case SET: return "set";
            case DATETIME: return "datetime";
            case TIMESTAMP: return "timestamp";
            case REF: return "ref";
            case MULTI: return "multi";
            case ASSOC_ONEWAY: return "assoc_oneway";
            case ASSOC_MUTUAL: return "assoc_mutual";
            case TOMBSTONE: return "tombstone";
            case DELETED: return "deleted";
            default: return "unknown(" + typeId + ")";
        }
    }
}
