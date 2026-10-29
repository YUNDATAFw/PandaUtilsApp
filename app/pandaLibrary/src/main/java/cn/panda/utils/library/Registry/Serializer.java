package cn.panda.utils.library.Registry;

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

    public static int getTypeId(Object value) {
        if (value == null) return NULL;
        if (value instanceof Boolean) return BOOL;
        if (value instanceof Integer || value instanceof Long) return INT;
        if (value instanceof Float || value instanceof Double) return FLOAT;
        if (value instanceof String) return STRING;
        if (value instanceof byte[]) return BYTES;
        if (value instanceof List) return LIST;
        if (value instanceof Map) return DICT;
        if (value instanceof Set) return SET;
        return NULL;
    }

    public static byte[] serialize(Object value) {
        try {
            return MsgPackCodec.pack(value);
        } catch (Exception e) {
            throw new RuntimeException("Serialization failed: " + e.getMessage(), e);
        }
    }

    public static Object deserialize(byte[] data) {
        try {
            return MsgPackCodec.unpack(data);
        } catch (Exception e) {
            throw new RuntimeException("Deserialization failed: " + e.getMessage(), e);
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
