package cn.panda.utils.library.Registry;

import android.content.Context;
import android.net.Uri;
import cn.panda.utils.library.Registry.exceptions.*;

import java.io.File;
import java.io.IOException;
import java.util.*;

/**
 * 多文件管理器，管理目录下的多个 .regbin 文件。
 * 每个"类名"对应一个独立的 .regbin 文件。
 */
public class RegistryManager {

    private final Context context;
    private final Uri dirUri;
    private final RegistrySettings defaultSettings;
    private final Map<String, Registry> cache;
    private boolean closed;

    /**
     * 打开或创建 RegistryManager
     *
     * @param context Android Context
     * @param dirUri  目录 URI（file:// 或 content://）
     */
    public static RegistryManager open(Context context, Uri dirUri) {
        return new RegistryManager(context, dirUri, RegistrySettings.defaults());
    }

    /**
     * 打开或创建 RegistryManager（自定义配置）
     */
    public static RegistryManager open(Context context, Uri dirUri, RegistrySettings settings) {
        return new RegistryManager(context, dirUri, settings);
    }

    private RegistryManager(Context context, Uri dirUri, RegistrySettings settings) {
        this.context = context;
        this.dirUri = dirUri;
        this.defaultSettings = settings;
        this.cache = new HashMap<>();
        this.closed = false;
    }

    /**
     * 获取指定类名的 Registry（自动打开/缓存）
     *
     * @param className 类名，如 "UserConfig"
     * @return Registry 实例
     */
    public Registry getRegistry(String className) {
        checkClosed();
        Registry reg = cache.get(className);
        if (reg == null) {
            Uri fileUri = buildFileUri(className);
            try {
                reg = Registry.open(context, fileUri, defaultSettings);
            } catch (IOException e) {
                throw new RuntimeException("Failed to open registry: " + className, e);
            }
            cache.put(className, reg);
        }
        return reg;
    }

    /**
     * 解析 key 并路由到对应的 Registry
     * 支持格式：
     *   "ClassName#ID"      → 按 ID 查找
     *   "ClassName.name"    → 按 name 查找
     *   "name"              → 当作当前类的 key
     */
    private String[] resolveKey(String key) {
        // 格式: ClassName#ID 或 ClassName.name
        int dotIdx = key.indexOf('.');
        int hashIdx = key.indexOf('#');

        if (dotIdx > 0 && (hashIdx < 0 || dotIdx < hashIdx)) {
            // ClassName.name 格式
            String className = key.substring(0, dotIdx);
            String fieldName = key.substring(dotIdx + 1);
            return new String[]{className, "name", fieldName};
        } else if (hashIdx > 0) {
            // ClassName#ID 格式
            String className = key.substring(0, hashIdx);
            String idStr = key.substring(hashIdx + 1);
            return new String[]{className, "id", idStr};
        }

        // 纯 name，需要指定默认类
        return null;
    }

    // ========== CRUD ==========

    /**
     * 读取值
     * 支持格式："ClassName#ID" 或 "ClassName.name"
     */
    public Object get(String key) {
        checkClosed();
        if (key == null || key.isEmpty()) {
            throw new IllegalArgumentException("Key must not be empty");
        }
        String[] resolved = resolveKey(key);
        if (resolved != null) {
            Registry reg = getRegistry(resolved[0]);
            if ("id".equals(resolved[1])) {
                long id = Long.parseLong(resolved[2]);
                return reg.get_by_id(id);
            } else {
                return reg.get(resolved[0] + "." + resolved[2]);
            }
        }
        throw new KeyNotFoundException("Invalid key format: " + key, key, "get");
    }

    /**
     * 写入值
     * 支持格式："ClassName.name"
     */
    public void set(String key, Object value) {
        checkClosed();
        if (key == null || key.isEmpty()) {
            throw new IllegalArgumentException("Key must not be empty");
        }
        if (value == null) {
            throw new IllegalArgumentException("Value must not be null");
        }
        String[] resolved = resolveKey(key);
        if (resolved != null && "name".equals(resolved[1])) {
            Registry reg = getRegistry(resolved[0]);
            reg.set(resolved[0] + "." + resolved[2], value);
            return;
        }
        throw new IllegalArgumentException("set() requires 'ClassName.name' format: " + key);
    }

    /**
     * 删除值
     * 支持格式："ClassName#ID" 或 "ClassName.name"
     */
    public void delete(String key) {
        checkClosed();
        if (key == null || key.isEmpty()) {
            throw new IllegalArgumentException("Key must not be empty");
        }
        String[] resolved = resolveKey(key);
        if (resolved != null) {
            Registry reg = getRegistry(resolved[0]);
            if ("id".equals(resolved[1])) {
                long id = Long.parseLong(resolved[2]);
                reg.delete_by_id(id, resolved[0]);
            } else {
                reg.delete(resolved[0] + "." + resolved[2]);
            }
            return;
        }
        throw new KeyNotFoundException("Invalid key format: " + key, key, "delete");
    }

    /**
     * 检查 key 是否存在
     */
    public boolean exists(String key) {
        checkClosed();
        String[] resolved = resolveKey(key);
        if (resolved != null) {
            Registry reg = getRegistry(resolved[0]);
            if ("id".equals(resolved[1])) {
                long id = Long.parseLong(resolved[2]);
                return reg.exists_by_id(id, resolved[0]);
            } else {
                return reg.exists(resolved[0] + "." + resolved[2]);
            }
        }
        return false;
    }

    /**
     * 添加配置项（类名 + 字段名 + 值）
     */
    public long add(String className, String name, Object value) {
        checkClosed();
        Registry reg = getRegistry(className);
        return reg.add(className, name, value);
    }

    /**
     * 创建空的类文件
     */
    public void create(String className) {
        checkClosed();
        Registry reg = getRegistry(className);
        reg.create(className);
    }

    // ========== 层级键 ==========

    /**
     * 列出 key 下的直接子键名
     * 例如 key="NetworkConfig.host" 返回 ["port", "timeout"]
     */
    public List<String> getChildren(String key) {
        checkClosed();
        String[] resolved = resolveKey(key);
        if (resolved != null) {
            Registry reg = getRegistry(resolved[0]);
            String fullKey = resolved[0] + "." + resolved[2];
            return reg.getChildren(fullKey);
        }
        return new ArrayList<>();
    }

    /**
     * 检查 key 下是否有子键
     */
    public boolean hasChildren(String key) {
        checkClosed();
        String[] resolved = resolveKey(key);
        if (resolved != null) {
            Registry reg = getRegistry(resolved[0]);
            String fullKey = resolved[0] + "." + resolved[2];
            return reg.hasChildren(fullKey);
        }
        return false;
    }

    // ========== 类型安全 Getter ==========

    public String getString(String key) {
        Object val = get(key);
        return val instanceof String ? (String) val : val != null ? val.toString() : "";
    }

    public int getInt(String key) {
        Object val = get(key);
        if (val instanceof Number) return ((Number) val).intValue();
        if (val instanceof String) return Integer.parseInt((String) val);
        return 0;
    }

    public float getFloat(String key) {
        Object val = get(key);
        if (val instanceof Number) return ((Number) val).floatValue();
        if (val instanceof String) return Float.parseFloat((String) val);
        return 0f;
    }

    public boolean getBoolean(String key) {
        Object val = get(key);
        if (val instanceof Boolean) return (Boolean) val;
        if (val instanceof String) return Boolean.parseBoolean((String) val);
        return false;
    }

    public byte[] getBytes(String key) {
        Object val = get(key);
        return val instanceof byte[] ? (byte[]) val : null;
    }

    public List<?> getList(String key) {
        Object val = get(key);
        return val instanceof List ? (List<?>) val : null;
    }

    public Map<?, ?> getMap(String key) {
        Object val = get(key);
        return val instanceof Map ? (Map<?, ?>) val : null;
    }

    public Set<?> getSet(String key) {
        Object val = get(key);
        return val instanceof Set ? (Set<?>) val : null;
    }

    // ========== 类型安全 Setter ==========

    /**
     * 写入 String 值。如果键已存在但类型不是 String，抛出 TypeMismatchException。
     * 支持格式："ClassName.name"
     */
    public void setString(String key, String value) {
        checkClosed();
        if (key == null || key.isEmpty()) throw new IllegalArgumentException("Key must not be empty");
        String[] resolved = resolveKey(key);
        if (resolved != null && "name".equals(resolved[1])) {
            Registry reg = getRegistry(resolved[0]);
            reg.setString(resolved[0] + "." + resolved[2], value);
            return;
        }
        throw new IllegalArgumentException("setString requires 'ClassName.name' format: " + key);
    }

    /**
     * 写入 int 值。如果键已存在但类型不是 INT，抛出 TypeMismatchException。
     */
    public void setInt(String key, int value) {
        checkClosed();
        if (key == null || key.isEmpty()) throw new IllegalArgumentException("Key must not be empty");
        String[] resolved = resolveKey(key);
        if (resolved != null && "name".equals(resolved[1])) {
            Registry reg = getRegistry(resolved[0]);
            reg.setInt(resolved[0] + "." + resolved[2], value);
            return;
        }
        throw new IllegalArgumentException("setInt requires 'ClassName.name' format: " + key);
    }

    /**
     * 写入 long 值。如果键已存在但类型不是 INT，抛出 TypeMismatchException。
     */
    public void setLong(String key, long value) {
        checkClosed();
        if (key == null || key.isEmpty()) throw new IllegalArgumentException("Key must not be empty");
        String[] resolved = resolveKey(key);
        if (resolved != null && "name".equals(resolved[1])) {
            Registry reg = getRegistry(resolved[0]);
            reg.setLong(resolved[0] + "." + resolved[2], value);
            return;
        }
        throw new IllegalArgumentException("setLong requires 'ClassName.name' format: " + key);
    }

    /**
     * 写入 float 值。如果键已存在但类型不是 FLOAT，抛出 TypeMismatchException。
     */
    public void setFloat(String key, float value) {
        checkClosed();
        if (key == null || key.isEmpty()) throw new IllegalArgumentException("Key must not be empty");
        String[] resolved = resolveKey(key);
        if (resolved != null && "name".equals(resolved[1])) {
            Registry reg = getRegistry(resolved[0]);
            reg.setFloat(resolved[0] + "." + resolved[2], value);
            return;
        }
        throw new IllegalArgumentException("setFloat requires 'ClassName.name' format: " + key);
    }

    /**
     * 写入 double 值。如果键已存在但类型不是 FLOAT，抛出 TypeMismatchException。
     */
    public void setDouble(String key, double value) {
        checkClosed();
        if (key == null || key.isEmpty()) throw new IllegalArgumentException("Key must not be empty");
        String[] resolved = resolveKey(key);
        if (resolved != null && "name".equals(resolved[1])) {
            Registry reg = getRegistry(resolved[0]);
            reg.setDouble(resolved[0] + "." + resolved[2], value);
            return;
        }
        throw new IllegalArgumentException("setDouble requires 'ClassName.name' format: " + key);
    }

    /**
     * 写入 boolean 值。如果键已存在但类型不是 BOOL，抛出 TypeMismatchException。
     */
    public void setBoolean(String key, boolean value) {
        checkClosed();
        if (key == null || key.isEmpty()) throw new IllegalArgumentException("Key must not be empty");
        String[] resolved = resolveKey(key);
        if (resolved != null && "name".equals(resolved[1])) {
            Registry reg = getRegistry(resolved[0]);
            reg.setBoolean(resolved[0] + "." + resolved[2], value);
            return;
        }
        throw new IllegalArgumentException("setBoolean requires 'ClassName.name' format: " + key);
    }

    /**
     * 写入 byte[] 值。如果键已存在但类型不是 BYTES，抛出 TypeMismatchException。
     */
    public void setBytes(String key, byte[] value) {
        checkClosed();
        if (key == null || key.isEmpty()) throw new IllegalArgumentException("Key must not be empty");
        String[] resolved = resolveKey(key);
        if (resolved != null && "name".equals(resolved[1])) {
            Registry reg = getRegistry(resolved[0]);
            reg.setBytes(resolved[0] + "." + resolved[2], value);
            return;
        }
        throw new IllegalArgumentException("setBytes requires 'ClassName.name' format: " + key);
    }

    /**
     * 写入 List 值。如果键已存在但类型不是 LIST，抛出 TypeMismatchException。
     */
    public void setList(String key, List<?> value) {
        checkClosed();
        if (key == null || key.isEmpty()) throw new IllegalArgumentException("Key must not be empty");
        String[] resolved = resolveKey(key);
        if (resolved != null && "name".equals(resolved[1])) {
            Registry reg = getRegistry(resolved[0]);
            reg.setList(resolved[0] + "." + resolved[2], value);
            return;
        }
        throw new IllegalArgumentException("setList requires 'ClassName.name' format: " + key);
    }

    /**
     * 写入 Map 值。如果键已存在但类型不是 DICT，抛出 TypeMismatchException。
     */
    public void setMap(String key, Map<?, ?> value) {
        checkClosed();
        if (key == null || key.isEmpty()) throw new IllegalArgumentException("Key must not be empty");
        String[] resolved = resolveKey(key);
        if (resolved != null && "name".equals(resolved[1])) {
            Registry reg = getRegistry(resolved[0]);
            reg.setMap(resolved[0] + "." + resolved[2], value);
            return;
        }
        throw new IllegalArgumentException("setMap requires 'ClassName.name' format: " + key);
    }

    /**
     * 写入 Set 值。如果键已存在但类型不是 SET，抛出 TypeMismatchException。
     */
    public void setSet(String key, Set<?> value) {
        checkClosed();
        if (key == null || key.isEmpty()) throw new IllegalArgumentException("Key must not be empty");
        String[] resolved = resolveKey(key);
        if (resolved != null && "name".equals(resolved[1])) {
            Registry reg = getRegistry(resolved[0]);
            reg.setSet(resolved[0] + "." + resolved[2], value);
            return;
        }
        throw new IllegalArgumentException("setSet requires 'ClassName.name' format: " + key);
    }

    // ========== 类型变更 ==========

    /**
     * 修改键的存储类型，丢弃旧值，填充默认值。
     * 支持格式："ClassName.name"
     */
    public void retype(String key, int newTypeId) {
        checkClosed();
        if (key == null || key.isEmpty()) throw new IllegalArgumentException("Key must not be empty");
        String[] resolved = resolveKey(key);
        if (resolved != null) {
            Registry reg = getRegistry(resolved[0]);
            if ("id".equals(resolved[1])) {
                throw new InvalidOperationException("retype by ID not supported", key, "retype");
            }
            reg.retype(resolved[0] + "." + resolved[2], newTypeId);
            return;
        }
        throw new KeyNotFoundException("Invalid key format: " + key, key, "retype");
    }

    /**
     * 修改键的存储类型，丢弃旧值，填充指定的默认值。
     * 支持格式："ClassName.name"
     */
    public void retype(String key, int newTypeId, Object defaultValue) {
        checkClosed();
        if (key == null || key.isEmpty()) throw new IllegalArgumentException("Key must not be empty");
        String[] resolved = resolveKey(key);
        if (resolved != null) {
            Registry reg = getRegistry(resolved[0]);
            if ("id".equals(resolved[1])) {
                throw new InvalidOperationException("retype by ID not supported", key, "retype");
            }
            reg.retype(resolved[0] + "." + resolved[2], newTypeId, defaultValue);
            return;
        }
        throw new KeyNotFoundException("Invalid key format: " + key, key, "retype");
    }

    // ========== 关系 ==========

    public void link(String sourceKey, String targetKey) {
        checkClosed();
        String[] src = resolveKey(sourceKey);
        String[] tgt = resolveKey(targetKey);
        if (src != null && tgt != null && src[0].equals(tgt[0])) {
            // 同文件内的引用
            Registry reg = getRegistry(src[0]);
            reg.link(sourceKey, targetKey);
        } else {
            // 跨文件引用暂不支持
            throw new InvalidOperationException(
                "Cross-file link not supported yet", sourceKey, "link",
                java.util.Map.of("targetClass", tgt[0]));
        }
    }

    public void associate(String sourceKey, String targetKey) {
        checkClosed();
        String[] src = resolveKey(sourceKey);
        String[] tgt = resolveKey(targetKey);
        if (src != null && tgt != null && src[0].equals(tgt[0])) {
            Registry reg = getRegistry(src[0]);
            reg.associate(sourceKey, targetKey);
        } else {
            throw new InvalidOperationException(
                "Cross-file associate not supported yet", sourceKey, "associate",
                java.util.Map.of("targetClass", tgt[0]));
        }
    }

    public void mutual(String key1, String key2) {
        checkClosed();
        String[] k1 = resolveKey(key1);
        String[] k2 = resolveKey(key2);
        if (k1 != null && k2 != null && k1[0].equals(k2[0])) {
            Registry reg = getRegistry(k1[0]);
            reg.mutual(key1, key2);
        } else {
            throw new InvalidOperationException(
                "Cross-file mutual not supported yet", key1, "mutual",
                java.util.Map.of("targetClass", k2[0]));
        }
    }

    /**
     * 解除 key 上的所有关系
     */
    public void dissociate(String key) {
        checkClosed();
        String[] resolved = resolveKey(key);
        if (resolved != null) {
            Registry reg = getRegistry(resolved[0]);
            reg.dissociate(key);
        }
    }

    /**
     * 解除指定 key 的 ref 关系
     */
    public void dissociateRef(String source) {
        checkClosed();
        String[] resolved = resolveKey(source);
        if (resolved != null) {
            Registry reg = getRegistry(resolved[0]);
            reg.dissociateRef(source);
        }
    }

    /**
     * 解除 source 到 target 的 ref（精确匹配）
     */
    public void dissociateRef(String source, String target) {
        checkClosed();
        String[] resolved = resolveKey(source);
        if (resolved != null) {
            Registry reg = getRegistry(resolved[0]);
            reg.dissociateRef(source, target);
        }
    }

    /**
     * 解除指定 key 的 oneway 关系
     */
    public void dissociateOneway(String source) {
        checkClosed();
        String[] resolved = resolveKey(source);
        if (resolved != null) {
            Registry reg = getRegistry(resolved[0]);
            reg.dissociateOneway(source);
        }
    }

    /**
     * 解除 source 到 target 的 oneway（精确匹配）
     */
    public void dissociateOneway(String source, String target) {
        checkClosed();
        String[] resolved = resolveKey(source);
        if (resolved != null) {
            Registry reg = getRegistry(resolved[0]);
            reg.dissociateOneway(source, target);
        }
    }

    /**
     * 解除两个 key 之间的 mutual 关系
     */
    public void dissociateMutual(String key1, String key2) {
        checkClosed();
        String[] resolved = resolveKey(key1);
        if (resolved != null) {
            Registry reg = getRegistry(resolved[0]);
            reg.dissociateMutual(key1, key2);
        }
    }

    // ========== Undo/Redo ==========

    public void undo() {
        checkClosed();
        for (Registry reg : cache.values()) {
            reg.undo();
        }
    }

    public void redo() {
        checkClosed();
        for (Registry reg : cache.values()) {
            reg.redo();
        }
    }

    // ========== 生命周期 ==========

    /**
     * 保存所有已打开的 Registry
     */
    public void save() {
        checkClosed();
        for (Registry reg : cache.values()) {
            reg.save();
        }
    }

    /**
     * 关闭所有 Registry
     */
    public void close() {
        if (closed) return;
        for (Registry reg : cache.values()) {
            reg.close();
        }
        cache.clear();
        closed = true;
    }

    /**
     * 获取所有已打开的类名
     */
    public Set<String> listRegistries() {
        return new HashSet<>(cache.keySet());
    }

    /**
     * 获取默认配置
     */
    public RegistrySettings getDefaultSettings() {
        return defaultSettings;
    }

    // ========== 内部方法 ==========

    private Uri buildFileUri(String className) {
        String path = dirUri.getPath();
        if (!path.endsWith("/")) {
            path += "/";
        }
        path += className + ".regbin";

        String scheme = dirUri.getScheme();
        if ("file".equals(scheme)) {
            return Uri.parse("file://" + path);
        } else {
            // content:// 需要构建子路径
            return Uri.withAppendedPath(dirUri, className + ".regbin");
        }
    }

    private void checkClosed() {
        if (closed) {
            throw new InvalidOperationException("RegistryManager is closed", null, "checkClosed");
        }
    }
}
