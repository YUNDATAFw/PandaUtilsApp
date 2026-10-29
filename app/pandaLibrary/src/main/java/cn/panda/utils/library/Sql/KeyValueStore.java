package cn.panda.utils.library.Sql;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 极简键值存储工具 - 支持多表隔离、自定义异常枚举、原子事务
 * <p>
 * 表不存在时自动创建，无需手动初始化。
 */
public class KeyValueStore {

    private static final Map<String, KeyValueStore> sInstances = new ConcurrentHashMap<>();

    private final String tableName;
    private final SimpleSQLite db;

    // ==================== 错误码枚举 ====================

    /**
     * 存储操作错误码
     */
    public enum ErrorCode {
        /** 键不存在 */
        KEY_NOT_FOUND(1001, "键不存在"),
        /** 类型不匹配 */
        TYPE_MISMATCH(1002, "类型不匹配"),
        /** 值为 null */
        VALUE_IS_NULL(1003, "值为 null"),
        /** 数据库操作失败 */
        DB_ERROR(3001, "数据库操作失败"),
        /** 解析失败 */
        PARSE_ERROR(4001, "解析失败");

        private final int code;
        private final String message;

        ErrorCode(int code, String message) {
            this.code = code;
            this.message = message;
        }

        public int getCode() { return code; }
        public String getMessage() { return message; }
    }

    // ==================== 自定义异常 ====================

    /**
     * KV 存储统一异常
     */
    public static class KVException extends RuntimeException {
        private final ErrorCode errorCode;
        private final String key;

        public KVException(ErrorCode errorCode, String key) {
            super("[" + errorCode.getCode() + "] " + errorCode.getMessage() +
                  (key != null ? " (key=" + key + ")" : ""));
            this.errorCode = errorCode;
            this.key = key;
        }

        public KVException(ErrorCode errorCode, String key, String detail) {
            super("[" + errorCode.getCode() + "] " + errorCode.getMessage() +
                  " - " + detail + (key != null ? " (key=" + key + ")" : ""));
            this.errorCode = errorCode;
            this.key = key;
        }

        public ErrorCode getErrorCode() { return errorCode; }
        public String getKey() { return key; }
        public int getCode() { return errorCode.getCode(); }
    }

    // ==================== 类型枚举 ====================

    public enum Type {
        STRING(0), INT(1), LONG(2), FLOAT(3), DOUBLE(4),
        BOOLEAN(5), JSON_OBJECT(6), JSON_ARRAY(7), LIST(8),
        UNKNOWN(-1);

        private final int code;
        Type(int code) { this.code = code; }
        public int code() { return code; }

        private static final Type[] BY_CODE = {STRING, INT, LONG, FLOAT, DOUBLE, BOOLEAN, JSON_OBJECT, JSON_ARRAY, LIST};

        public static Type fromCode(int code) {
            if (code >= 0 && code < BY_CODE.length) return BY_CODE[code];
            return UNKNOWN;
        }
    }

    // ==================== 获取实例 ====================

    public static KeyValueStore get(Context context) {
        return get(context, "kv_store");
    }

    public static KeyValueStore get(Context context, String tableName) {
        if (tableName == null || tableName.trim().isEmpty()) {
            throw new KVException(ErrorCode.DB_ERROR, null, "表名不能为空");
        }
        KeyValueStore instance = sInstances.get(tableName);
        if (instance == null) {
            synchronized (sInstances) {
                instance = sInstances.get(tableName);
                if (instance == null) {
                    instance = new KeyValueStore(context, tableName);
                    sInstances.put(tableName, instance);
                }
            }
        }
        return instance;
    }

    private KeyValueStore(Context context, String tableName) {
        this.tableName = tableName;
        this.db = SimpleSQLite.get(context);
        ensureTableExist();
    }

    // ==================== 表管理（自动创建） ====================

    /**
     * 确保表存在，不存在则自动创建
     */
    private void ensureTableExist() {
        if (!db.isTableExist(tableName)) {
            db.initTable(tableName, new String[][]{
                {"k", SimpleSQLite.TEXT},
                {"v", SimpleSQLite.TEXT},
                {"t", SimpleSQLite.INT}
            });
        }
    }

    // ==================== 存储（空值拦截 + 原子事务） ====================

    public void put(String key, String value) {
        checkKey(key);
        checkNull(value, key);
        putRaw(key, value, Type.STRING);
    }

    public void put(String key, int value) {
        checkKey(key);
        putRaw(key, String.valueOf(value), Type.INT);
    }

    public void put(String key, long value) {
        checkKey(key);
        putRaw(key, String.valueOf(value), Type.LONG);
    }

    public void put(String key, float value) {
        checkKey(key);
        putRaw(key, String.valueOf(value), Type.FLOAT);
    }

    public void put(String key, double value) {
        checkKey(key);
        putRaw(key, String.valueOf(value), Type.DOUBLE);
    }

    public void put(String key, boolean value) {
        checkKey(key);
        putRaw(key, String.valueOf(value), Type.BOOLEAN);
    }

    public void put(String key, JSONObject value) {
        checkKey(key);
        checkNull(value, key);
        putRaw(key, value.toString(), Type.JSON_OBJECT);
    }

    public void put(String key, JSONArray value) {
        checkKey(key);
        checkNull(value, key);
        putRaw(key, value.toString(), Type.JSON_ARRAY);
    }

    public void putList(String key, List<?> value) {
        checkKey(key);
        checkNull(value, key);
        putRaw(key, new JSONArray(value).toString(), Type.LIST);
    }

    // ==================== 严格读取（抛异常） ====================

    public String getString(String key) {
        return getStrict(key, Type.STRING);
    }

    public int getInt(String key) {
        String v = getStrict(key, Type.INT);
        try { return Integer.parseInt(v); }
        catch (NumberFormatException e) {
            throw new KVException(ErrorCode.PARSE_ERROR, key, "INT 解析失败: " + v);
        }
    }

    public long getLong(String key) {
        String v = getStrict(key, Type.LONG);
        try { return Long.parseLong(v); }
        catch (NumberFormatException e) {
            throw new KVException(ErrorCode.PARSE_ERROR, key, "LONG 解析失败: " + v);
        }
    }

    public float getFloat(String key) {
        String v = getStrict(key, Type.FLOAT);
        try { return Float.parseFloat(v); }
        catch (NumberFormatException e) {
            throw new KVException(ErrorCode.PARSE_ERROR, key, "FLOAT 解析失败: " + v);
        }
    }

    public double getDouble(String key) {
        String v = getStrict(key, Type.DOUBLE);
        try { return Double.parseDouble(v); }
        catch (NumberFormatException e) {
            throw new KVException(ErrorCode.PARSE_ERROR, key, "DOUBLE 解析失败: " + v);
        }
    }

    public boolean getBoolean(String key) {
        String v = getStrict(key, Type.BOOLEAN);
        return Boolean.parseBoolean(v);
    }

    public JSONObject getJsonObject(String key) {
        String v = getStrict(key, Type.JSON_OBJECT);
        try { return new JSONObject(v); }
        catch (JSONException e) {
            throw new KVException(ErrorCode.PARSE_ERROR, key, "JSON_OBJECT 解析失败");
        }
    }

    public JSONArray getJsonArray(String key) {
        String v = getStrict(key, Type.JSON_ARRAY);
        try { return new JSONArray(v); }
        catch (JSONException e) {
            throw new KVException(ErrorCode.PARSE_ERROR, key, "JSON_ARRAY 解析失败");
        }
    }

    public List<String> getStringList(String key) {
        String v = getStrict(key, Type.LIST);
        try {
            JSONArray arr = new JSONArray(v);
            List<String> list = new ArrayList<>();
            for (int i = 0; i < arr.length(); i++) {
                list.add(arr.getString(i));
            }
            return list;
        } catch (JSONException e) {
            throw new KVException(ErrorCode.PARSE_ERROR, key, "LIST 解析失败");
        }
    }

    // ==================== 宽松读取（不抛异常，返回默认值） ====================

    public String optString(String key, String def) {
        try { return getString(key); } catch (KVException e) { return def; }
    }

    public int optInt(String key, int def) {
        try { return getInt(key); } catch (KVException e) { return def; }
    }

    public long optLong(String key, long def) {
        try { return getLong(key); } catch (KVException e) { return def; }
    }

    public float optFloat(String key, float def) {
        try { return getFloat(key); } catch (KVException e) { return def; }
    }

    public double optDouble(String key, double def) {
        try { return getDouble(key); } catch (KVException e) { return def; }
    }

    public boolean optBoolean(String key, boolean def) {
        try { return getBoolean(key); } catch (KVException e) { return def; }
    }

    public JSONObject optJsonObject(String key, JSONObject def) {
        try { return getJsonObject(key); } catch (KVException e) { return def; }
    }

    public JSONArray optJsonArray(String key, JSONArray def) {
        try { return getJsonArray(key); } catch (KVException e) { return def; }
    }

    public List<String> optStringList(String key) {
        try { return getStringList(key); } catch (KVException e) { return new ArrayList<>(); }
    }

    // ==================== 智能获取 ====================

    public Object get(String key) {
        RawValue raw = getRaw(key);
        if (raw == null) throw new KVException(ErrorCode.KEY_NOT_FOUND, key);
        if (isNull(raw.value)) throw new KVException(ErrorCode.VALUE_IS_NULL, key);
        switch (raw.type) {
            case STRING: return raw.value;
            case INT: return getInt(key);
            case LONG: return getLong(key);
            case FLOAT: return getFloat(key);
            case DOUBLE: return getDouble(key);
            case BOOLEAN: return getBoolean(key);
            case JSON_OBJECT: return getJsonObject(key);
            case JSON_ARRAY: return getJsonArray(key);
            case LIST: return getStringList(key);
            default: return raw.value;
        }
    }

    // ==================== 管理操作 ====================

    /**
     * 判断键是否存在 —— 表不存在自动创建后返回 false
     */
    public boolean contains(String key) {
        if (key == null || key.trim().isEmpty()) return false;
        try {
            return getRaw(key) != null;
        } catch (KVException e) {
            return false;
        }
    }

    public void remove(String key) {
        checkKey(key);
        ensureTableExist();
        boolean success = db.transaction(tableName, "delete", null, "k = ?", key);
        if (!success) {
            throw new KVException(ErrorCode.DB_ERROR, key, "删除失败");
        }
    }

    public void clear() {
        ensureTableExist();
        boolean success = db.transaction(tableName, "delete", null, null, (String[]) null);
        if (!success) {
            throw new KVException(ErrorCode.DB_ERROR, null, "清空表失败: " + tableName);
        }
    }

    public List<String> keys() {
        ensureTableExist();
        List<String> list = new ArrayList<>();
        for (Map<String, Object> row : db.query(tableName, null)) {
            list.add((String) row.get("k"));
        }
        return list;
    }

    public Map<String, Object> all() {
        ensureTableExist();
        Map<String, Object> map = new HashMap<>();
        for (Map<String, Object> row : db.query(tableName, null)) {
            String key = (String) row.get("k");
            Type type = Type.fromCode(((Long) row.get("t")).intValue());
            String val = (String) row.get("v");
            map.put(key, castValue(val, type));
        }
        return map;
    }

    public Type getType(String key) {
        RawValue raw = getRaw(key);
        return raw != null ? raw.type : Type.UNKNOWN;
    }

    // ==================== 内部方法（原子事务） ====================

    /**
     * 原子写入：删除旧值 + 插入新值在一个事务中完成
     */
    private void putRaw(String key, String value, Type type) {
        ensureTableExist();
        boolean success = db.transactionBatch(tableName, Arrays.asList(
            SimpleSQLite.opDelete("k = ?", key),
            SimpleSQLite.opInsert(db.cv("k", key, "v", value, "t", type.code()))
        ));
        if (!success) {
            throw new KVException(ErrorCode.DB_ERROR, key, "写入失败");
        }
    }

    private String getStrict(String key, Type expected) {
        RawValue raw = getRaw(key);
        if (raw == null) throw new KVException(ErrorCode.KEY_NOT_FOUND, key);
        if (raw.type != expected) throw new KVException(ErrorCode.TYPE_MISMATCH, key,
            "期望 " + expected + "，实际 " + raw.type);
        if (isNull(raw.value)) throw new KVException(ErrorCode.VALUE_IS_NULL, key);
        return raw.value;
    }

    private RawValue getRaw(String key) {
        ensureTableExist();
        List<Map<String, Object>> rows;
        try {
            rows = db.query(tableName, "k = ?", key);
        } catch (Exception e) {
            throw new KVException(ErrorCode.DB_ERROR, key, "查询异常: " + e.getMessage());
        }
        if (rows == null || rows.isEmpty()) return null;
        String val = (String) rows.get(0).get("v");
        Type type = Type.fromCode(((Long) rows.get(0).get("t")).intValue());
        return new RawValue(isNull(val) ? null : val, type);
    }

    private void checkKey(String key) {
        if (key == null || key.trim().isEmpty()) {
            throw new KVException(ErrorCode.DB_ERROR, key, "键不能为空");
        }
    }

    private void checkNull(Object value, String key) {
        if (value == null) {
            throw new KVException(ErrorCode.VALUE_IS_NULL, key);
        }
    }

    private boolean isNull(String val) {
        return val == null || "null".equals(val);
    }

    private Object castValue(String val, Type type) {
        if (isNull(val)) return null;
        try {
            switch (type) {
                case INT: return Integer.parseInt(val);
                case LONG: return Long.parseLong(val);
                case FLOAT: return Float.parseFloat(val);
                case DOUBLE: return Double.parseDouble(val);
                case BOOLEAN: return Boolean.parseBoolean(val);
                case JSON_OBJECT: return new JSONObject(val);
                case JSON_ARRAY: return new JSONArray(val);
                case LIST: return new JSONArray(val);
                default: return val;
            }
        } catch (Exception e) {
            return val;
        }
    }

    private static class RawValue {
        final String value;
        final Type type;
        RawValue(String value, Type type) { this.value = value; this.type = type; }
    }
}
