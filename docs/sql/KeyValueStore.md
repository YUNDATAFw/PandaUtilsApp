# KeyValueStore 使用指南

> 源码文件：`app/pandaLibrary/src/main/java/cn/panda/utils/library/Sql/KeyValueStore.java`
> 包名：`cn.panda.utils.library.Sql`
> 定位：基于 `SimpleSQLite` 的极简强类型键值存储，支持按表名隔离、自动建表、自定义错误码与单 key 原子覆盖写
> 适用场景：配置项、用户偏好、小型缓存、按唯一 key 读写的强类型数据、需要区分“键不存在 / 类型不匹配 / 值为 null / 解析失败 / 数据库错误”的场景
> 依赖：仅 Android SDK（`android.content.Context`、`org.json.JSONArray`、`org.json.JSONObject`、`java.util.*`、`java.util.concurrent.ConcurrentHashMap`），并复用同包的 `SimpleSQLite`，无需额外依赖
> 最低 API：24（Android 7.0）
> 最后更新：2026-12-28

[返回 Sql 模块总览](./README.md)

---

## 1. 快速开始

Java 示例：

```java
import android.content.Context;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.Arrays;
import java.util.List;
import java.util.Map;

import cn.panda.utils.library.Sql.KeyValueStore;

public final class KvDemoJava {

    // JSONObject.put 在 Android SDK 中声明抛出受检异常 JSONException
    public static void demo(Context context) throws JSONException {
        // 默认表 kv_store
        KeyValueStore store = KeyValueStore.get(context);
        // 自定义表，与默认表及其他自定义表互相隔离
        KeyValueStore profile = KeyValueStore.get(context, "kv_profile");

        store.put("username", "panda");
        store.put("age", 18);
        store.put("ratio", 0.75);
        store.put("enabled", true);
        store.put("tags", new JSONArray().put("android").put("sqlite"));
        store.put("meta", new JSONObject().put("city", "Shanghai").put("vip", true));
        store.putList("roles", Arrays.asList("admin", "user"));

        String name = store.getString("username");
        int age = store.getInt("age");
        int ageOrDefault = store.optInt("not_exist", 0);
        JSONObject meta = store.getJsonObject("meta");
        List<String> roles = store.getStringList("roles");
        List<String> tags = store.optStringList("not_exist"); // 键不存在，返回空列表

        try {
            store.getLong("age"); // 存储类型为 INT，读取 LONG 抛 TYPE_MISMATCH
        } catch (KeyValueStore.KVException e) {
            Log.w("KvDemo", "code=" + e.getCode()
                    + ", errorCode=" + e.getErrorCode()
                    + ", key=" + e.getKey()
                    + ", message=" + e.getMessage());
        }

        Object raw = store.get("ratio"); // 按存储类型返回 Double
        if (raw instanceof Double) {
            double ratio = (Double) raw;
            Log.d("KvDemo", "ratio=" + ratio);
        }

        boolean hasName = store.contains("username");
        KeyValueStore.Type type = store.getType("tags"); // JSON_ARRAY
        List<String> keys = store.keys();
        Map<String, Object> all = store.all();

        profile.put("username", "other"); // 只影响 kv_profile 表
        store.remove("enabled");
        profile.clear();

        Log.d("KvDemo", name + "/" + age + "/" + ageOrDefault
                + "/" + meta + "/" + roles + "/" + tags
                + "/" + hasName + "/" + type + "/" + keys + "/" + all);
    }
}
```

> 提示：`getJsonObject("meta")` 读取的是 `JSON_OBJECT` 类型；如果对 `"meta"` 调用 `getString("meta")`，会因类型不匹配抛出 `KVException`（`TYPE_MISMATCH`），详见第 6 节与第 8 节。

Kotlin 示例：

```kotlin
import android.content.Context
import android.util.Log
import cn.panda.utils.library.Sql.KeyValueStore
import org.json.JSONArray
import org.json.JSONObject

fun demo(context: Context) {
    val store = KeyValueStore.get(context)                 // 默认表 kv_store
    val profile = KeyValueStore.get(context, "kv_profile") // 独立表

    store.put("username", "panda")
    store.put("age", 18)
    store.put("ratio", 0.75)
    store.put("enabled", true)
    store.put("tags", JSONArray().put("android").put("sqlite"))
    store.put("meta", JSONObject().put("city", "Shanghai").put("vip", true))
    store.putList("roles", listOf("admin", "user"))

    val name: String = store.getString("username")
    val age: Int = store.getInt("age")
    val ageOrDefault: Int = store.optInt("not_exist", 0)
    val meta: JSONObject = store.getJsonObject("meta")
    val roles: List<String> = store.getStringList("roles")
    val tags: List<String> = store.optStringList("not_exist") // 键不存在，返回空列表

    try {
        store.getLong("age") // 存储类型为 INT，抛 TYPE_MISMATCH
    } catch (e: KeyValueStore.KVException) {
        Log.w(
            "KvDemo",
            "code=${e.code}, errorCode=${e.errorCode}, key=${e.key}, message=${e.message}"
        )
    }

    val raw: Any = store.get("ratio") // 返回 Double
    when (raw) {
        is Double -> Log.d("KvDemo", "ratio=$raw")
        is List<*> -> Log.d("KvDemo", "list=$raw")
        is JSONObject -> Log.d("KvDemo", "json=$raw")
    }

    val hasName: Boolean = store.contains("username")
    val type: KeyValueStore.Type = store.getType("tags") // JSON_ARRAY
    val keys: List<String> = store.keys()
    val all: Map<String, Any?> = store.all()

    profile.put("username", "other")
    store.remove("enabled")
    profile.clear()

    Log.d("KvDemo", "$name/$age/$ageOrDefault/$meta/$roles/$tags/$hasName/$type/$keys/$all")
}
```

---

## 2. 实例获取、表隔离与单例缓存

```java
public static KeyValueStore get(Context context);
public static KeyValueStore get(Context context, String tableName);
```

| 项目 | 说明 |
| --- | --- |
| 默认表名 | `get(context)` 等价于 `get(context, "kv_store")` |
| 表隔离 | 不同 `tableName` 对应 `easy_db` 数据库中不同的物理表，数据互不影响；每个表名对应一个 `KeyValueStore` 实例 |
| 实例缓存 | `private static final Map<String, KeyValueStore> sInstances = new ConcurrentHashMap<>()`；先无锁 `get`，为 `null` 时在 `synchronized (sInstances)` 中二次检查并创建实例、放入缓存 |
| 单例语义 | 同一进程内、相同 `tableName` 的多次调用返回同一个实例（`==` 相等）；即使传入不同的 `Context`，只要表名相同仍返回同一个缓存实例 |
| 表名校验 | `tableName == null` 或 `tableName.trim().isEmpty()` 时抛出 `KVException(ErrorCode.DB_ERROR, null, "表名不能为空")`，不创建实例 |
| 表名规范化 | 只做空/纯空白校验，**不会 `trim()` 后保存**；`" kv"` 与 `"kv"` 被视为两张不同的表 |
| Context 使用 | 构造方法把 `context` 传给 `SimpleSQLite.get(context)`，后者内部使用 `getApplicationContext()`；`KeyValueStore` 本身不保存 `Context` |
| 初始化时机 | 首次为某个表名创建实例时，构造方法立即调用 `ensureTableExist()`，可能触发数据库打开与建表 I/O，属于同步操作 |
| 生命周期 | 没有 `close()`、`removeInstance()` 或清空缓存的方法，实例随进程存活；不缓存键值数据，只缓存表名与 `SimpleSQLite` 引用 |

表隔离示例（Java）：

```java
KeyValueStore kvA = KeyValueStore.get(context, "kv_user_a");
KeyValueStore kvB = KeyValueStore.get(context, "kv_user_b");
KeyValueStore kvADefault = KeyValueStore.get(context); // 表 kv_store

kvA.put("name", "张三");
kvB.put("name", "李四");

Log.d("KvDemo", kvA.getString("name")); // 张三
Log.d("KvDemo", kvB.getString("name")); // 李四
Log.d("KvDemo", String.valueOf(KeyValueStore.get(context, "kv_user_a") == kvA)); // true
```

Kotlin 示例：

```kotlin
val kvA = KeyValueStore.get(context, "kv_user_a")
val kvB = KeyValueStore.get(context, "kv_user_b")

kvA.put("name", "张三")
kvB.put("name", "李四")

Log.d("KvDemo", kvA.getString("name")) // 张三
Log.d("KvDemo", kvB.getString("name")) // 李四
Log.d("KvDemo", (KeyValueStore.get(context, "kv_user_a") === kvA).toString()) // true
```

注意事项：

- 表名最终会直接用于 SQL（`initTable`、`query`、`insert`、`delete` 等），只支持固定的简单标识符（建议字母、数字、下划线，例如 `kv_profile`、`kv_cache`）。不要用用户输入拼接表名。
- 默认表名 `kv_store` 与同库中其他模块的表名可能冲突；使用自定义表名时建议加统一前缀（如 `kv_`）。
- 如果同名的物理表已经存在（例如业务方用 `SimpleSQLite` 建过同名表），`KeyValueStore` **不会校验其结构**，而是假定它包含 `k`/`v`/`t` 三列；结构不符会导致读写失败或运行时类型转换异常。

---

## 3. 自动建表与表结构

`KeyValueStore` 不需要手动初始化表。构造实例以及关键读写操作之前都会调用私有方法 `ensureTableExist()`：

```java
private void ensureTableExist() {
    if (!db.isTableExist(tableName)) {
        db.initTable(tableName, new String[][]{
            {"k", SimpleSQLite.TEXT},
            {"v", SimpleSQLite.TEXT},
            {"t", SimpleSQLite.INT}
        });
    }
}
```

自动创建的表结构（SQLite 类型）：

| 列名 | SQLite 类型 | 含义 | 内容格式 |
| --- | --- | --- | --- |
| `k` | `TEXT` | 键 | 调用方传入的 key，原样存储（写入前只校验非空/非空白，不做 `trim`） |
| `v` | `TEXT` | 值 | 值的文本编码，具体格式由类型 `t` 决定：原始字符串、`String.valueOf(...)` 的文本、JSON 文本等 |
| `t` | `INTEGER` | 值类型编码 | `Type.code()` 的整数值，例如 `STRING = 0`、`INT = 1`、`LIST = 8` |

结构特点与局限：

1. **没有主键、唯一约束和索引**：`k` 列没有 `PRIMARY KEY` 或 `UNIQUE` 约束，也没有为 `k` 建索引。因此按 key 查询（`k = ?`）在数据量大时是全表扫描。
2. **单 key 唯一性靠逻辑保证**：`put` 通过“同一事务内先 `DELETE k = ?` 再 `INSERT`”来替换旧值；如果绕过 `KeyValueStore` 直接用 SQL 往同一张表插入重复 `k`，`getRaw` 只读取查询结果的第一行，`keys()` 会返回重复 key。
3. **建表结果被忽略**：`ensureTableExist()` 不检查 `db.initTable(...)` 的返回值。若因表名非法、数据库异常等原因建表失败，不会在 `ensureTableExist` 处抛异常，而是在后续读写时表现为 `DB_ERROR`、`KEY_NOT_FOUND` 或其他数据库异常。
4. **不支持 schema 迁移**：表结构固定为 `k`/`v`/`t` 三列，无版本管理；修改列结构需要自行迁移数据。
5. **与 `SimpleSQLite` 共用数据库**：所有实例都操作同一个 `easy_db`（数据库版本 `1`），与 `SimpleSQLite` 创建的其他业务表位于同一数据库文件。
6. **仅存储文本和类型码**：值列 `v` 始终是 `TEXT`，没有单独的数值/布尔/JSON 列，类型语义完全由 `t` 列和读取时的解析决定。

---

## 4. 类型系统：`Type` 枚举与编码

```java
public enum Type {
    STRING(0), INT(1), LONG(2), FLOAT(3), DOUBLE(4),
    BOOLEAN(5), JSON_OBJECT(6), JSON_ARRAY(7), LIST(8),
    UNKNOWN(-1);

    public int code();
    public static Type fromCode(int code);
}
```

| 枚举值 | 编码 `code()` | 写入方法 | `v` 列存储形式 | 严格读取方法 | `get(String)` 返回类型 | `all()` 中值类型 |
| --- | --- | --- | --- | --- | --- | --- |
| `STRING` | `0` | `put(String, String)` | 原样字符串 | `getString` | `String` | `String` |
| `INT` | `1` | `put(String, int)` | `String.valueOf(int)` | `getInt` | `Integer` | `Integer` |
| `LONG` | `2` | `put(String, long)` | `String.valueOf(long)` | `getLong` | `Long` | `Long` |
| `FLOAT` | `3` | `put(String, float)` | `String.valueOf(float)` | `getFloat` | `Float` | `Float` |
| `DOUBLE` | `4` | `put(String, double)` | `String.valueOf(double)` | `getDouble` | `Double` | `Double` |
| `BOOLEAN` | `5` | `put(String, boolean)` | `"true"` 或 `"false"` | `getBoolean` | `Boolean` | `Boolean` |
| `JSON_OBJECT` | `6` | `put(String, JSONObject)` | `value.toString()` | `getJsonObject` | `JSONObject` | `JSONObject` |
| `JSON_ARRAY` | `7` | `put(String, JSONArray)` | `value.toString()` | `getJsonArray` | `JSONArray` | `JSONArray` |
| `LIST` | `8` | `putList(String, List<?>)` | `new JSONArray(value).toString()` | `getStringList` | `List<String>` | `JSONArray` |
| `UNKNOWN` | `-1` | 无写入方法 | 不会由本类写入 | 无对应严格 getter | 按 `default` 分支返回 `v` 的原始 `String` | `String`（`castValue` 默认分支） |

`Type.fromCode(int code)` 的实现：

```java
private static final Type[] BY_CODE = {STRING, INT, LONG, FLOAT, DOUBLE, BOOLEAN, JSON_OBJECT, JSON_ARRAY, LIST};

public static Type fromCode(int code) {
    if (code >= 0 && code < BY_CODE.length) return BY_CODE[code];
    return UNKNOWN;
}
```

- 编码 `0..8` 映射到对应枚举；其他整数（如 `-1`、`9`）返回 `UNKNOWN`。
- `UNKNOWN` 不会被任何 `put` 写入；只有外部直接改写数据库 `t` 列或数据损坏时才会读到。
- 类型校验是**严格相等**：存储为 `INT` 的值不能用 `getLong` 读取，存储为 `FLOAT` 的值不能用 `getDouble` 读取，也不会在 `String` 与数字之间自动转换（详见第 6 节与第 8 节）。

---

## 5. 写入 API

### 5.1 方法签名

```java
public void put(String key, String value);
public void put(String key, int value);
public void put(String key, long value);
public void put(String key, float value);
public void put(String key, double value);
public void put(String key, boolean value);
public void put(String key, JSONObject value);
public void put(String key, JSONArray value);
public void putList(String key, List<?> value);
```

| 重载 | 类型检查（写入前） | 写入的内部 `Type` | 值编码 |
| --- | --- | --- | --- |
| `put(String, String)` | `checkKey(key)`；`value == null` 抛 `VALUE_IS_NULL` | `STRING` | `value` 原样 |
| `put(String, int)` | `checkKey(key)` | `INT` | `String.valueOf(value)` |
| `put(String, long)` | `checkKey(key)` | `LONG` | `String.valueOf(value)` |
| `put(String, float)` | `checkKey(key)` | `FLOAT` | `String.valueOf(value)` |
| `put(String, double)` | `checkKey(key)` | `DOUBLE` | `String.valueOf(value)` |
| `put(String, boolean)` | `checkKey(key)` | `BOOLEAN` | `String.valueOf(value)`，即 `"true"` / `"false"` |
| `put(String, JSONObject)` | `checkKey(key)`；`value == null` 抛 `VALUE_IS_NULL` | `JSON_OBJECT` | `value.toString()` |
| `put(String, JSONArray)` | `checkKey(key)`；`value == null` 抛 `VALUE_IS_NULL` | `JSON_ARRAY` | `value.toString()` |
| `putList(String, List<?>)` | `checkKey(key)`；`value == null` 抛 `VALUE_IS_NULL` | `LIST` | `new JSONArray(value).toString()` |

所有写入方法返回 `void`。写入流程：参数校验 -> `putRaw(key, encodedValue, type)` -> `ensureTableExist()` -> `db.transactionBatch(...)` 在同一个事务里删除旧行并插入新行；事务失败抛出 `KVException(ErrorCode.DB_ERROR, key, "写入失败")`。

### 5.2 key 与 value 的规则

- **key 不能为 `null` 或空白**：`checkKey` 判断 `key == null || key.trim().isEmpty()`，不满足时抛 `KVException(ErrorCode.DB_ERROR, key, "键不能为空")`。注意错误码是 `DB_ERROR`（3001），不是 `VALUE_IS_NULL`。
- **key 不做 `trim`**：`" name "` 是合法 key，并会与 `"name"` 作为两个不同的键原样存储和查询。
- **key 可以为空字符串吗**：不可以，`""` 和纯空白字符串（如 `"   "`）都会被 `trim().isEmpty()` 判定为空并抛 `DB_ERROR`。
- **引用类型 value 不能为 `null`**：`put(String, String)`、`put(String, JSONObject)`、`put(String, JSONArray)`、`putList` 传入 `null` 时抛 `KVException(ErrorCode.VALUE_IS_NULL, key)`，且不会触发建表或写库。
- **空字符串 value 是合法值**：`put("k", "")` 可以写入并读取为空字符串。
- **特殊字符串 `"null"` 的坑**：读取侧用 `isNull(val)` 判断 `val == null || "null".equals(val)`。因此写入的字符串值恰好等于 `"null"` 时，它会被当作“值为 null”处理：`getString("k")` 抛 `VALUE_IS_NULL`，`get("k")` 抛 `VALUE_IS_NULL`，`contains("k")` 仍返回 `true`，`getType("k")` 仍返回 `STRING`，`all()` 中对应值为 `null`。不要用字符串 `"null"` 表示业务上的普通文本；需要表达空值时也不建议依赖该行为。
- **覆盖写**：同一个 key 重复 `put` 会替换旧值和旧类型，例如先 `put("v", 1)`（INT）再 `put("v", "one")`（STRING），之后 `getInt("v")` 会抛 `TYPE_MISMATCH`，`getString("v")` 返回 `"one"`。
- **覆盖写是原子的**：删除旧行与插入新行在同一个 `transactionBatch` 内完成，其他通过 `SimpleSQLite`/`KeyValueStore` 的读写不会看到“旧行已删、新行未插”的中间状态。

### 5.3 Java 传 `null` 的重载歧义

`put` 有多个引用类型重载，Java 中直接写 `store.put("k", null)` 会编译失败（`reference to put is ambiguous`，编译器无法在 `String`、`JSONObject`、`JSONArray` 之间选择）。Kotlin 中直接传 `null` 同样存在重载歧义。需要测试空值校验时必须显式转型：

```java
store.put("k", (String) null);   // 运行时抛 KVException: VALUE_IS_NULL
store.put("k", (JSONObject) null); // 运行时抛 KVException: VALUE_IS_NULL
```

```kotlin
store.put("k", null as String?)   // 运行时抛 KVException: VALUE_IS_NULL
```

### 5.4 写入示例

Java（`JSONObject.put` 声明抛出受检异常 `JSONException`，需要 `import org.json.JSONException` 并在方法上声明 `throws` 或用 `try/catch` 处理）：

```java
void writeExamples(Context context) throws JSONException {
    KeyValueStore store = KeyValueStore.get(context);

    store.put("username", "panda");                 // STRING
    store.put("age", 18);                           // INT
    store.put("timestamp", System.currentTimeMillis()); // LONG
    store.put("ratio", 0.75f);                      // FLOAT
    store.put("balance", 123.45);                   // DOUBLE
    store.put("enabled", true);                     // BOOLEAN
    store.put("meta", new JSONObject()
            .put("city", "Shanghai")
            .put("vip", true));                     // JSON_OBJECT
    store.put("tags", new JSONArray()
            .put("android")
            .put("sqlite"));                        // JSON_ARRAY
    store.putList("roles", Arrays.asList("admin", "user")); // LIST

    // 覆盖旧值并改变类型
    store.put("age", 19);
    store.put("age", "nineteen"); // 之后的 getInt("age") 会抛 TYPE_MISMATCH
}
```

Kotlin：

```kotlin
val store = KeyValueStore.get(context)

store.put("username", "panda")
store.put("age", 18)
store.put("timestamp", System.currentTimeMillis())
store.put("ratio", 0.75f)
store.put("balance", 123.45)
store.put("enabled", true)
store.put("meta", JSONObject().put("city", "Shanghai").put("vip", true))
store.put("tags", JSONArray().put("android").put("sqlite"))
store.putList("roles", listOf("admin", "user"))

// 覆盖旧值并改变类型
store.put("age", 19)
store.put("age", "nineteen")
```

注意 Kotlin 数值字面量类型：`0.75f` 对应 `Float` 重载，`123.45` 对应 `Double` 重载，`18` 对应 `Int`，`18L` 对应 `Long`。读取时必须使用与写入完全一致的类型 getter。

---

## 6. 读取 API

### 6.1 严格读取：`getXxx`（缺失或异常时抛 `KVException`）

```java
public String getString(String key);
public int getInt(String key);
public long getLong(String key);
public float getFloat(String key);
public double getDouble(String key);
public boolean getBoolean(String key);
public JSONObject getJsonObject(String key);
public JSONArray getJsonArray(String key);
public List<String> getStringList(String key);
```

除 `getString` 外，其余严格读取方法都先调用 `getStrict(key, Type.XXX)`，再对文本做解析：

| 方法 | 期望 `Type` | 解析逻辑 | 解析失败时的异常 |
| --- | --- | --- | --- |
| `getString` | `STRING` | 直接返回 `v` 文本 | 无解析步骤；类型不匹配、缺失、null 值由 `getStrict` 抛出 |
| `getInt` | `INT` | `Integer.parseInt(v)` | `NumberFormatException` -> `KVException(PARSE_ERROR, key, "INT 解析失败: " + v)` |
| `getLong` | `LONG` | `Long.parseLong(v)` | `NumberFormatException` -> `KVException(PARSE_ERROR, key, "LONG 解析失败: " + v)` |
| `getFloat` | `FLOAT` | `Float.parseFloat(v)` | `NumberFormatException` -> `KVException(PARSE_ERROR, key, "FLOAT 解析失败: " + v)` |
| `getDouble` | `DOUBLE` | `Double.parseDouble(v)` | `NumberFormatException` -> `KVException(PARSE_ERROR, key, "DOUBLE 解析失败: " + v)` |
| `getBoolean` | `BOOLEAN` | `Boolean.parseBoolean(v)` | 不会抛解析异常；仅忽略大小写等于 `"true"` 时返回 `true`，其他任何文本都返回 `false` |
| `getJsonObject` | `JSON_OBJECT` | `new JSONObject(v)` | `JSONException` -> `KVException(PARSE_ERROR, key, "JSON_OBJECT 解析失败")` |
| `getJsonArray` | `JSON_ARRAY` | `new JSONArray(v)` | `JSONException` -> `KVException(PARSE_ERROR, key, "JSON_ARRAY 解析失败")` |
| `getStringList` | `LIST` | `new JSONArray(v)` 后逐项 `arr.getString(i)` 放入 `ArrayList<String>` | `JSONException` -> `KVException(PARSE_ERROR, key, "LIST 解析失败")` |

`getStrict(key, expected)` 的检查顺序（非常重要）：

```java
private String getStrict(String key, Type expected) {
    RawValue raw = getRaw(key);
    if (raw == null) throw new KVException(ErrorCode.KEY_NOT_FOUND, key);
    if (raw.type != expected) throw new KVException(ErrorCode.TYPE_MISMATCH, key,
        "期望 " + expected + "，实际 " + raw.type);
    if (isNull(raw.value)) throw new KVException(ErrorCode.VALUE_IS_NULL, key);
    return raw.value;
}
```

1. **`KEY_NOT_FOUND`（1001）**：key 不存在（查询无结果）。不区分是 key 从未写入、已被删除，还是 key 为 `null`/空白（读取方法不做 key 校验，`null` 或空 key 绑定后匹配不到任何行）。注意：如果表名建表失败或表结构异常导致查询返回空结果，也可能表现为 `KEY_NOT_FOUND`。
2. **`TYPE_MISMATCH`（1002）**：记录存在，但 `t` 列记录的类型与期望类型不一致。异常 detail 形如 `期望 LONG，实际 INT`。检查发生在空值判断之前，所以即使存储的值是 `"null"`，用错误类型读取也会先得到 `TYPE_MISMATCH`。
3. **`VALUE_IS_NULL`（1003）**：类型匹配，但 `v` 列为 `NULL` 或文本恰好为 `"null"`。正常 `put` 不会写入 `null` 值，通常只在外部直接改库或写入字符串 `"null"` 时出现。
4. 通过以上检查后才进行文本解析；解析失败抛 **`PARSE_ERROR`（4001）**。由于 `put` 负责编码，正常读写流程中除非数据库内容被外部篡改/损坏，否则不会触发解析失败。

补充说明：

- `getStringList` 返回的是新建的可变 `ArrayList<String>`。元素通过 `JSONArray.getString(i)` 逐个读取；非字符串元素遵循 `org.json.JSONArray.getString` 的转换规则（嵌套对象/数组/数字按其字符串表示返回），若元素无法按字符串处理（例如 JSON `null` 等异常情况）会抛出 `JSONException` 并包装为 `PARSE_ERROR`。需要保留复杂元素结构时，请改用 `put(String, JSONArray)` + `getJsonArray`，或 `put(String, JSONObject)` + `getJsonObject`。
- `getInt`/`getLong`/`getFloat`/`getDouble` 不做跨类型兼容：`put("x", 1)` 写入的是 `INT`，`getLong("x")` 直接抛 `TYPE_MISMATCH`，不会把 `1` 转成 `long`。

严格读取示例（Java）：

```java
try {
    int age = store.getInt("age");
    long count = store.getLong("count");
    boolean enabled = store.getBoolean("enabled");
    JSONObject meta = store.getJsonObject("meta");
    JSONArray tags = store.getJsonArray("tags");
    List<String> roles = store.getStringList("roles");
} catch (KeyValueStore.KVException e) {
    if (e.getErrorCode() == KeyValueStore.ErrorCode.TYPE_MISMATCH) {
        Log.w("KvDemo", "类型不匹配: " + e.getKey() + " -> " + e.getMessage());
    } else if (e.getErrorCode() == KeyValueStore.ErrorCode.KEY_NOT_FOUND) {
        Log.w("KvDemo", "键不存在: " + e.getKey());
    } else {
        throw e;
    }
}
```

严格读取示例（Kotlin）：

```kotlin
try {
    val age: Int = store.getInt("age")
    val count: Long = store.getLong("count")
    val enabled: Boolean = store.getBoolean("enabled")
    val meta: JSONObject = store.getJsonObject("meta")
    val tags: JSONArray = store.getJsonArray("tags")
    val roles: List<String> = store.getStringList("roles")
} catch (e: KeyValueStore.KVException) {
    when (e.errorCode) {
        KeyValueStore.ErrorCode.TYPE_MISMATCH ->
            Log.w("KvDemo", "类型不匹配: ${e.key} -> ${e.message}")
        KeyValueStore.ErrorCode.KEY_NOT_FOUND ->
            Log.w("KvDemo", "键不存在: ${e.key}")
        else -> throw e
    }
}
```

### 6.2 宽松读取：`optXxx`（异常时返回默认值）

```java
public String optString(String key, String def);
public int optInt(String key, int def);
public long optLong(String key, long def);
public float optFloat(String key, float def);
public double optDouble(String key, double def);
public boolean optBoolean(String key, boolean def);
public JSONObject optJsonObject(String key, JSONObject def);
public JSONArray optJsonArray(String key, JSONArray def);
public List<String> optStringList(String key);
```

实现模式统一为：

```java
try {
    return getXxx(key);
} catch (KVException e) {
    return def;
}
```

| 方法 | 默认值来源 | 失败时返回 |
| --- | --- | --- |
| `optString(key, def)` | 调用方传入 `def`（可为 `null`） | `def` |
| `optInt(key, def)` | 调用方传入 `def` | `def` |
| `optLong(key, def)` | 调用方传入 `def` | `def` |
| `optFloat(key, def)` | 调用方传入 `def` | `def` |
| `optDouble(key, def)` | 调用方传入 `def` | `def` |
| `optBoolean(key, def)` | 调用方传入 `def` | `def` |
| `optJsonObject(key, def)` | 调用方传入 `def`（可为 `null`） | `def` |
| `optJsonArray(key, def)` | 调用方传入 `def`（可为 `null`） | `def` |
| `optStringList(key)` | 无默认值参数 | 新建的空 `ArrayList<String>`（非 `null`，可变） |

`optXxx` 捕获的是所有 `KVException`，因此以下情况都会返回默认值：

- 键不存在（`KEY_NOT_FOUND`）；
- 类型不匹配（`TYPE_MISMATCH`）；
- 值为 `null` 或字符串 `"null"`（`VALUE_IS_NULL`）；
- 存储内容解析失败（`PARSE_ERROR`）；
- `getRaw` 查询时抛出的 `KVException(DB_ERROR)`（如查询异常被包装的情况）。

注意：`optXxx` 只捕获 `KVException`。如果遇到非 `KVException` 的运行时异常（例如同名表结构不符导致的 `ClassCastException`），不会被转换为默认值，仍会向外抛出。

示例（Java）：

```java
String nickname = store.optString("nickname", "匿名用户");
int age = store.optInt("age", 0);
long count = store.optLong("count", 0L);
boolean enabled = store.optBoolean("enabled", false);
JSONObject meta = store.optJsonObject("meta", null);
List<String> roles = store.optStringList("roles"); // 不存在时返回空列表

// 即使 "age" 实际是 String 类型，optInt 也返回默认值 0，不抛异常
int safeAge = store.optInt("age", 0);
```

示例（Kotlin）：

```kotlin
val nickname: String = store.optString("nickname", "匿名用户")
val age: Int = store.optInt("age", 0)
val count: Long = store.optLong("count", 0L)
val enabled: Boolean = store.optBoolean("enabled", false)
val meta: JSONObject? = store.optJsonObject("meta", null)
val roles: List<String> = store.optStringList("roles") // 不存在时返回空列表
val safeAge: Int = store.optInt("age", 0)
```

### 6.3 按存储类型动态读取：`Object get(String key)`

```java
public Object get(String key);
```

`get(String key)` 不做调用方指定类型，而是先读取原始记录，再按 `t` 列记录的类型调用对应严格 getter，返回强类型对象：

| 存储 `Type` | `get(key)` 实际动作 | 返回类型 |
| --- | --- | --- |
| `STRING` | 直接返回原始文本 `raw.value` | `String` |
| `INT` | 调用 `getInt(key)` | `Integer` |
| `LONG` | 调用 `getLong(key)` | `Long` |
| `FLOAT` | 调用 `getFloat(key)` | `Float` |
| `DOUBLE` | 调用 `getDouble(key)` | `Double` |
| `BOOLEAN` | 调用 `getBoolean(key)` | `Boolean` |
| `JSON_OBJECT` | 调用 `getJsonObject(key)` | `JSONObject` |
| `JSON_ARRAY` | 调用 `getJsonArray(key)` | `JSONArray` |
| `LIST` | 调用 `getStringList(key)` | `List<String>` |
| `UNKNOWN` 或其他 | `default` 分支返回 `raw.value` | `String` |

异常与行为：

- 原始记录不存在 -> `KVException(KEY_NOT_FOUND, key)`。
- 原始记录的值为 `null` 或 `"null"` -> `KVException(VALUE_IS_NULL, key)`（在进入类型分派前检查）。
- 后续委托给严格 getter 时，理论上可能出现解析失败 `PARSE_ERROR`。
- `get(String)` 内部是先 `getRaw(key)` 再按类型调用一次 `getInt/getLong/...`（后者会再次调用 `getRaw`），因此**一次 `get(key)` 会执行两次数据库查询**，且两次查询之间不是原子快照：如果期间有其他线程覆盖或删除了同一个 key，可能出现 `TYPE_MISMATCH`/`KEY_NOT_FOUND`，或返回更新后的值。对并发覆盖敏感的读取应使用明确类型的 `getXxx` 并处理异常。
- `getRaw` 是私有方法，模块没有公开暴露原始行结构的 API；需要批量查看原始键值请使用 `all()`、`keys()` 与 `getType()`。

示例（Java）：

```java
try {
    Object value = store.get("age");
    if (value instanceof Integer) {
        int age = (Integer) value;
        Log.d("KvDemo", "age=" + age);
    } else if (value instanceof List) {
        List<?> list = (List<?>) value;
        Log.d("KvDemo", "list=" + list);
    } else if (value instanceof JSONObject) {
        JSONObject obj = (JSONObject) value;
        Log.d("KvDemo", "json=" + obj);
    }
} catch (KeyValueStore.KVException e) {
    Log.w("KvDemo", "读取失败: code=" + e.getCode() + ", key=" + e.getKey());
}
```

示例（Kotlin）：

```kotlin
try {
    val value: Any = store.get("age")
    when (value) {
        is Int -> Log.d("KvDemo", "age=$value")
        is Long -> Log.d("KvDemo", "long=$value")
        is Float -> Log.d("KvDemo", "float=$value")
        is Double -> Log.d("KvDemo", "double=$value")
        is Boolean -> Log.d("KvDemo", "boolean=$value")
        is String -> Log.d("KvDemo", "string=$value")
        is JSONObject -> Log.d("KvDemo", "jsonObject=$value")
        is JSONArray -> Log.d("KvDemo", "jsonArray=$value")
        is List<*> -> Log.d("KvDemo", "list=$value")
    }
} catch (e: KeyValueStore.KVException) {
    Log.w("KvDemo", "读取失败: code=${e.code}, key=${e.key}")
}
```

### 6.4 List 与 JSON 处理说明

| 场景 | 推荐写入 | 推荐读取 | 备注 |
| --- | --- | --- | --- |
| JSON 对象 | `put(key, JSONObject)` | `getJsonObject` / `optJsonObject` | 存储为 `JSONObject.toString()` 文本，读取时重新解析 |
| JSON 数组 | `put(key, JSONArray)` | `getJsonArray` / `optJsonArray` | 存储为 `JSONArray.toString()` 文本，读取时重新解析 |
| 字符串列表 | `putList(key, List<?>)` | `getStringList` / `optStringList` | 存储为 JSON 数组文本；读取逐项 `getString(i)`，返回 `ArrayList<String>` |
| 含嵌套对象/数字的列表 | `put(key, new JSONArray(list))` | `getJsonArray` 并按元素类型自行取值 | 不要用 `getStringList` 保留结构 |
| `all()` 中的 `LIST` | `putList` 写入 | `all()` 返回 `JSONArray` 而不是 `List<String>` | 与 `get(key)`/`getStringList` 的返回类型不同 |

JSON 注意点：

- `put(key, JSONObject/JSONArray)` 只检查对象非 `null`，不会预先校验内部结构；`value.toString()` 的结果原样存储。
- 解析使用 Android SDK 自带的 `org.json`（`JSONObject`、`JSONArray`），无需引入第三方 JSON 库。
- `JSONObject`/`JSONArray` 中的 `null` 会被组织成 JSON 的 `null` 文本，读取 `getJsonObject`/`getJsonArray` 时通常可正常解析（`JSONObject.NULL`）；而 `getStringList` 逐个调用 `arr.getString(i)`，遇到 JSON `null` 等无法按字符串处理的元素时可能抛出 `JSONException` 并包装为 `PARSE_ERROR`。
- `getStringList` 中的元素若原本是数字/对象，读取结果取决于 `JSONArray.getString(i)` 的字符串转换；需要强类型元素请用 JSON 数组 API 自行遍历。

---

## 7. 管理操作与其他读取

### 7.1 `contains(String key)`

```java
public boolean contains(String key);
```

- `key == null` 或 `key.trim().isEmpty()` 时直接返回 `false`（不抛异常、不查询）。
- 否则调用 `getRaw(key)`，记录存在（`getRaw(key) != null`）返回 `true`，不存在返回 `false`。
- 捕获所有 `KVException` 并返回 `false`（例如查询包装为 `DB_ERROR` 时也返回 `false`）。
- 存储值为字符串 `"null"` 时，`getRaw` 仍返回非空 `RawValue`，因此 `contains` 返回 `true`；即使如此，读取该值会抛 `VALUE_IS_NULL`。
- 内部会先 `ensureTableExist()`。

### 7.2 `remove(String key)`

```java
public void remove(String key);
```

- 先 `checkKey(key)`：`key` 为 `null` 或空白时抛 `KVException(ErrorCode.DB_ERROR, key, "键不能为空")`。
- 调用 `ensureTableExist()`，再执行 `db.transaction(tableName, "delete", null, "k = ?", key)`。
- 事务返回 `false` 时抛 `KVException(ErrorCode.DB_ERROR, key, "删除失败")`。
- **删除不存在的 key 不会报错**：SQL `DELETE WHERE k = ?` 删除 0 行仍返回成功，方法正常返回，不抛 `KEY_NOT_FOUND`。若需区分可先调用 `contains(key)`（注意两步之间不是原子的）。

### 7.3 `clear()`

```java
public void clear();
```

- 调用 `ensureTableExist()`，然后执行 `db.transaction(tableName, "delete", null, null, (String[]) null)`，即不带 `WHERE` 条件删除表中所有行。
- `whereClause == null` 在这里表示清空整表；空表执行同样成功。
- 事务返回 `false` 时抛 `KVException(ErrorCode.DB_ERROR, null, "清空表失败: " + tableName)`，此时 `getKey()` 为 `null`。
- 只删除当前实例对应表的数据，不影响同库其他表。

### 7.4 `keys()`

```java
public List<String> keys();
```

- 先 `ensureTableExist()`，再调用 `db.query(tableName, null)`（已废弃的两参数原始查询重载，`where == null` 时等价于 `SELECT * FROM <tableName>`，没有拼接外部输入）。
- 遍历所有行，将每行 `k` 列转为 `String` 加入新 `ArrayList` 返回。
- 返回的 key 顺序**没有保证**（SQL 没有 `ORDER BY`，通常是 SQLite 的自然行顺序）。
- 正常情况下每个 key 唯一；若外部直接写入重复 `k`，返回列表也会包含重复 key。
- 如果底层查询异常，`SimpleSQLite.query` 会吞掉异常并返回空列表，所以此时 `keys()` 返回空列表（不是 `null`），不会抛 `KVException`。

### 7.5 `all()`

```java
public Map<String, Object> all();
```

- 先 `ensureTableExist()`，再调用 `db.query(tableName, null)` 读取全部行。
- 对每行：读取 `k` 为 key；用 `Type.fromCode(((Long) row.get("t")).intValue())` 还原类型；读取 `v` 文本；调用 `castValue(val, type)` 转换后放进 `HashMap<String, Object>` 返回。
- 返回的 `HashMap` 不保证 key 顺序。
- 单个值转换失败不会抛 `PARSE_ERROR`：`castValue` 内部捕获所有 `Exception` 并返回原始字符串 `val`。但若表结构不是预期的 `k`/`v`/`t` 三列（例如同名冲突表导致 `k` 不是 `String` 或 `t` 不是 `Long`），`all()` 中的强制转换可能抛出 `ClassCastException`（未被包装为 `KVException`）。

`castValue` 的转换规则：

| 存储 `Type` | 正常转换结果 | `v` 为 `null`/`"null"` 时 | 解析失败时 |
| --- | --- | --- | --- |
| `STRING` | `String`（原文本） | `null` | 不适用 |
| `INT` | `Integer.parseInt(val)` -> `Integer` | `null` | 返回原始 `String` |
| `LONG` | `Long.parseLong(val)` -> `Long` | `null` | 返回原始 `String` |
| `FLOAT` | `Float.parseFloat(val)` -> `Float` | `null` | 返回原始 `String` |
| `DOUBLE` | `Double.parseDouble(val)` -> `Double` | `null` | 返回原始 `String` |
| `BOOLEAN` | `Boolean.parseBoolean(val)` -> `Boolean` | `null` | 不会失败 |
| `JSON_OBJECT` | `new JSONObject(val)` -> `JSONObject` | `null` | 返回原始 `String` |
| `JSON_ARRAY` | `new JSONArray(val)` -> `JSONArray` | `null` | 返回原始 `String` |
| `LIST` | `new JSONArray(val)` -> **`JSONArray`** | `null` | 返回原始 `String` |
| `UNKNOWN` 或非法编码 | 原始 `String` | `null` | 不适用 |

注意 `all()` 中 `LIST` 类型返回的是 `JSONArray`，与 `getStringList(key)`/`get(key)` 返回 `List<String>` 不一致。

### 7.6 `getType(String key)`

```java
public Type getType(String key);
```

- 调用 `getRaw(key)`：key 不存在（包括 `key` 为 `null`/空白）时返回 `Type.UNKNOWN`，**不抛 `KEY_NOT_FOUND`**。
- key 存在时返回记录中的类型（由 `t` 列 `Type.fromCode` 得到）。
- 若 `t` 列编码不在 `0..8` 范围内，返回 `Type.UNKNOWN`。
- 若 `getRaw` 因查询异常抛出 `KVException(DB_ERROR)`，`getType` 不会捕获，会向外抛出；但由于 `SimpleSQLite.query` 通常会吞掉 SQL 异常返回空列表，这种情形较少见，常表现为 `UNKNOWN`。
- 不会触发解析，存储的文本是否合法不影响 `getType` 结果。

### 7.7 管理操作示例

```java
KeyValueStore store = KeyValueStore.get(context);

store.put("k1", "v1");
store.put("k2", 2);

boolean hasK1 = store.contains("k1");        // true
boolean hasBlank = store.contains("  ");     // false
KeyValueStore.Type t1 = store.getType("k1"); // STRING
KeyValueStore.Type tMissing = store.getType("missing"); // UNKNOWN

List<String> keys = store.keys();            // 包含 k1、k2，顺序不保证
Map<String, Object> all = store.all();       // k1 -> "v1"，k2 -> Integer(2)

store.remove("k1");                          // 删除 k1
store.remove("not_exists");                  // 不报错
store.clear();                               // 清空当前表

// JSONObject.put 抛出受检异常 JSONException，需要 import org.json.JSONException
JSONObject backup = new JSONObject();
try {
    for (Map.Entry<String, Object> entry : all.entrySet()) {
        backup.put(entry.getKey(), entry.getValue());
    }
} catch (JSONException e) {
    Log.w("KvDemo", "构建备份 JSON 失败", e);
}
```

```kotlin
val store = KeyValueStore.get(context)

store.put("k1", "v1")
store.put("k2", 2)

val hasK1: Boolean = store.contains("k1")        // true
val hasBlank: Boolean = store.contains("  ")     // false
val t1: KeyValueStore.Type = store.getType("k1") // STRING
val tMissing: KeyValueStore.Type = store.getType("missing") // UNKNOWN

val keys: List<String> = store.keys()
val all: Map<String, Any?> = store.all()

store.remove("k1")
store.remove("not_exists") // 不报错
store.clear()
```

---

## 8. 错误码与 `KVException`

### 8.1 `ErrorCode` 枚举

```java
public enum ErrorCode {
    KEY_NOT_FOUND(1001, "键不存在"),
    TYPE_MISMATCH(1002, "类型不匹配"),
    VALUE_IS_NULL(1003, "值为 null"),
    DB_ERROR(3001, "数据库操作失败"),
    PARSE_ERROR(4001, "解析失败");

    public int getCode();
    public String getMessage();
}
```

| 枚举值 | 数值 `getCode()` | 默认消息 `getMessage()` | 含义 |
| --- | --- | --- | --- |
| `KEY_NOT_FOUND` | `1001` | `键不存在` | 严格读取或 `get(String)` 时 key 不存在 |
| `TYPE_MISMATCH` | `1002` | `类型不匹配` | 存储类型与读取方法期望的类型不一致 |
| `VALUE_IS_NULL` | `1003` | `值为 null` | 写入引用类型传 `null`，或读取到 null/`"null"` 值 |
| `DB_ERROR` | `3001` | `数据库操作失败` | 表名为空、key 为空、写/删/清空事务失败、查询包装异常等 |
| `PARSE_ERROR` | `4001` | `解析失败` | 数字、JSON、JSON 数组或列表文本解析失败 |

### 8.2 `KVException` 异常类

```java
public static class KVException extends RuntimeException {
    public KVException(ErrorCode errorCode, String key);
    public KVException(ErrorCode errorCode, String key, String detail);
    public ErrorCode getErrorCode();
    public String getKey();
    public int getCode();
}
```

- 继承自 `RuntimeException`，属于**非受检异常**，方法签名不声明 `throws`；调用方可以选择捕获，也可以让其向上传播。
- 两个构造方法均为 `public`，但通常只需捕获，不需要自行构造。
- 消息格式：
  - `KVException(ErrorCode errorCode, String key)`：`"[" + errorCode.getCode() + "] " + errorCode.getMessage() + (key != null ? " (key=" + key + ")" : "")`，例如 `[1001] 键不存在 (key=username)`。
  - `KVException(ErrorCode errorCode, String key, String detail)`：`"[" + errorCode.getCode() + "] " + errorCode.getMessage() + " - " + detail + (key != null ? " (key=" + key + ")" : "")`，例如 `[1002] 类型不匹配 - 期望 LONG，实际 INT (key=age)`。
  - 当 `key == null` 时消息中不追加 `(key=...)` 部分，例如 `[3001] 数据库操作失败 - 表名不能为空`。
- 访问器：
  - `getErrorCode()`：返回 `ErrorCode` 枚举；
  - `getCode()`：等价于 `errorCode.getCode()`，返回数字错误码（如 `1002`）；
  - `getKey()`：返回出错相关的 key，可能为 `null`（例如 `get(context, tableName)` 表名为空、`clear()` 失败）。

### 8.3 各错误码的触发场景（以源码为准）

| 错误码 | 触发点与条件 | 典型 detail / key |
| --- | --- | --- |
| `KEY_NOT_FOUND` | `getStrict` 中 `getRaw(key)` 返回 `null`；`get(String)` 中 `getRaw` 返回 `null`。覆盖所有严格读取 `getString`/`getInt`/`getLong`/`getFloat`/`getDouble`/`getBoolean`/`getJsonObject`/`getJsonArray`/`getStringList` 以及 `get(String)`。读取方法不校验 key 是否为空，`key` 为 `null`/空白时因查不到记录同样抛此错误 | key 为传入值 |
| `TYPE_MISMATCH` | `getStrict` 中记录存在但 `raw.type != expected`。任何严格读取方法使用与写入类型不一致的 getter 时触发（如 `put("k", 1)` 后调用 `getLong("k")`、`put("k", "a")` 后调用 `getString` 以外的方法、对 JSON 对象调用 `getString` 等） | detail `期望 X，实际 Y` |
| `VALUE_IS_NULL` | 1) `put(String, String)`/`put(String, JSONObject)`/`put(String, JSONArray)`/`putList` 传入 `null` 时由 `checkNull` 抛出；2) 严格读取或 `get(String)` 中类型匹配但 `v` 为 `NULL` 文本或恰好等于 `"null"` 时由 `getStrict`/`get` 抛出（包括 `put(key, "null")` 后读取） | key 为传入值 |
| `DB_ERROR` | 1) `get(context, tableName)` 中 `tableName` 为 `null` 或纯空白：detail `表名不能为空`，key 为 `null`；2) `put`/`putList`/`remove` 中 `key` 为 `null` 或纯空白：detail `键不能为空`；3) `putRaw` 中 `db.transactionBatch` 返回 `false`：detail `写入失败`；4) `remove` 中 `db.transaction` 返回 `false`：detail `删除失败`；5) `clear` 中 `db.transaction` 返回 `false`：detail `清空表失败: <tableName>`，key 为 `null`；6) `getRaw` 中 `db.query` 抛出异常：detail `查询异常: <e.getMessage()>`（由于 `SimpleSQLite.query` 内部会捕获查询异常并返回空列表，此分支较少触发，多数 SQL 异常会表现为空结果，即读取得到 `KEY_NOT_FOUND`） | 见左列 |
| `PARSE_ERROR` | 仅由严格读取的二次解析触发：`getInt`/`getLong`/`getFloat`/`getDouble` 的 `NumberFormatException`（detail 如 `INT 解析失败: abc`）；`getJsonObject`/`getJsonArray`/`getStringList` 的 `JSONException`（detail 如 `JSON_OBJECT 解析失败`、`LIST 解析失败`）。正常 `put` 后不会触发，通常意味着数据库内容被外部改写或损坏 | key 为传入值 |

不抛 `KVException` 的 API 与场景：

- `contains(key)`：不抛异常，key 为空或内部任何 `KVException` 都返回 `false`。
- `optString`/`optInt`/`optLong`/`optFloat`/`optDouble`/`optBoolean`/`optJsonObject`/`optJsonArray`/`optStringList`：捕获 `KVException` 并返回默认值/空列表。
- `getType(key)`：key 不存在返回 `UNKNOWN`，不抛 `KEY_NOT_FOUND`。
- `remove(key)`：删除不存在的 key 正常返回，不抛 `KEY_NOT_FOUND`（但 key 为 `null`/空白会抛 `DB_ERROR`）。
- `clear()`：空表正常返回。
- `keys()`：底层查询失败时返回空列表，不抛 `KVException`。
- `all()`：单个值解析失败时回退为原始字符串，不抛 `PARSE_ERROR`；但表结构冲突等导致的 `ClassCastException` 不是 `KVException`，会直接抛出。
- `put` 的 key 为空抛的是 `DB_ERROR`（detail `键不能为空`），不是 `VALUE_IS_NULL`；只有引用类型 value 为 `null` 才是 `VALUE_IS_NULL`。

### 8.4 异常捕获示例

Java：

```java
import cn.panda.utils.library.Sql.KeyValueStore;

try {
    int age = store.getInt("age");
    Log.d("KvDemo", "age=" + age);
} catch (KeyValueStore.KVException e) {
    switch (e.getErrorCode()) {
        case KEY_NOT_FOUND:
            Log.w("KvDemo", "键不存在: " + e.getKey());
            break;
        case TYPE_MISMATCH:
            Log.w("KvDemo", "类型不匹配: " + e.getMessage());
            break;
        case VALUE_IS_NULL:
            Log.w("KvDemo", "值为空: " + e.getKey());
            break;
        case PARSE_ERROR:
            Log.w("KvDemo", "解析失败: " + e.getMessage());
            break;
        case DB_ERROR:
        default:
            Log.e("KvDemo", "数据库错误: code=" + e.getCode() + ", msg=" + e.getMessage());
            break;
    }
}
```

Kotlin：

```kotlin
import cn.panda.utils.library.Sql.KeyValueStore

try {
    val age: Int = store.getInt("age")
    Log.d("KvDemo", "age=$age")
} catch (e: KeyValueStore.KVException) {
    when (e.errorCode) {
        KeyValueStore.ErrorCode.KEY_NOT_FOUND ->
            Log.w("KvDemo", "键不存在: ${e.key}")
        KeyValueStore.ErrorCode.TYPE_MISMATCH ->
            Log.w("KvDemo", "类型不匹配: ${e.message}")
        KeyValueStore.ErrorCode.VALUE_IS_NULL ->
            Log.w("KvDemo", "值为空: ${e.key}")
        KeyValueStore.ErrorCode.PARSE_ERROR ->
            Log.w("KvDemo", "解析失败: ${e.message}")
        KeyValueStore.ErrorCode.DB_ERROR ->
            Log.e("KvDemo", "数据库错误: code=${e.code}, msg=${e.message}")
    }
}
```

---

## 9. 并发与线程安全

- `KeyValueStore` **自身没有锁**，也没有 `volatile`/`synchronized` 保护的成员状态；它通过内部持有的 `SimpleSQLite` 单例完成所有数据库操作。
- 每次 `put`/`putList`/`getXxx`/`get(String)`/`contains`/`remove`/`clear`/`keys`/`all`/`getType` 最终都调用 `SimpleSQLite` 的方法，这些方法持有同一把 `ReentrantLock`，所以**单次数据库调用层面是线程安全的**，不会出现同一连接上并发执行游标/语句的竞态。
- 所有表实例共享同一个 `SimpleSQLite` 单例和同一把全局锁：对 `kv_profile` 的操作与对 `kv_store`、甚至 `SimpleSQLite` 业务表的操作之间会互相串行化等待。好处是跨表写入不会并发交错，代价是所有表的吞吐受同一把锁限制，长事务或大批量查询会阻塞其他线程的读写。
- **单次写入/删除/清空是原子的**：
  - `put`/`putList`：`putRaw` 内使用 `SimpleSQLite.transactionBatch`，将 `opDelete("k = ?", key)` 与 `opInsert(k/v/t)` 放在同一个事务中，删除与插入要么都成功，要么都回滚；事务执行期间 `SimpleSQLite` 的锁一直持有，所以其他线程不会看到中间状态。
  - `remove`：单条 `delete` 事务，本身即单条 SQL 原子操作。
  - `clear`：单条不带条件的 `delete` 事务。
- **多个 key 的复合操作不是原子的**：没有 `putAll`、`transaction` 或批量 API。先 `contains` 再 `get`、先读后写、连续多次 `put` 都可能被其他线程的操作穿插；需要跨 key 原子更新时应使用 `SimpleSQLite.transactionBatch` 直接操作对应表（同时承担绕过 `KeyValueStore` 类型约定的风险）。
- **`get(String)` 不是原子快照**：如第 6.3 节所述，它先 `getRaw` 再调用对应严格 getter（严格 getter 内再次 `getRaw`），两次查询之间其他线程可以覆盖或删除该 key，可能造成 `TYPE_MISMATCH`、`KEY_NOT_FOUND` 或返回较新的值。需要单次读取快照语义时，请使用指定类型的 `getXxx`。
- **实例缓存线程安全**：`sInstances` 为 `ConcurrentHashMap`，首次创建实例时用 `synchronized (sInstances)` 双重检查，多线程并发调用 `get(context, tableName)` 不会创建两个实例。构造实例时会执行 `ensureTableExist()`（I/O），但同一表名的构造只发生一次。
- **读写均为同步阻塞调用**：没有异步回调、后台线程或队列；数据库 I/O 在调用线程执行。建议在后台线程调用 `get(context, tableName)`（首次可能建表）及所有读写，避免主线程卡顿。
- **不要绕过锁直接改表**：若其他代码通过 `SimpleSQLite.getWritableDatabase()` 绕过 `SimpleSQLite` 的内置锁直接对同一张 KV 表执行 SQL，锁与事务保护不再成立，可能读到中间状态、写入重复 key 或破坏 `t`/`v` 编码约定。
- 没有 `close()`/`release()`：无法主动释放连接或清空静态实例缓存；进程结束前实例一直存在。

---

## 10. `putRaw` 原子事务实现与流程图

`putRaw` 是私有的统一写入实现，所有 `put` 重载和 `putList` 最终都调用它：

```java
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
```

实现要点：

1. 先 `ensureTableExist()` 确保表存在；随后依赖 `SimpleSQLite.transactionBatch` 开启一个事务，并持有 `SimpleSQLite` 的 `ReentrantLock` 直到事务结束。
2. 事务内的第一个操作 `opDelete("k = ?", key)` 删除该 key 的旧行（如果 key 不存在则删除 0 行），第二个操作 `opInsert(db.cv("k", key, "v", value, "t", type.code()))` 插入新行。`cv` 传入了 `key`、`value`、`type.code()` 三个键值对：`key` 为 `String`、`value` 为 `String`、`type.code()` 为 `Integer`，都在 `cv` 支持的类型范围内。
3. 两个操作在同一事务内，若其中一个抛出异常，`transactionBatch` 捕获后返回 `false` 并整体回滚，旧值保持不变；`putRaw` 收到 `false` 后抛出 `KVException(ErrorCode.DB_ERROR, key, "写入失败")`。
4. `transactionBatch` 成功时返回 `true`，`putRaw` 正常返回。
5. 继承自 `SimpleSQLite.transactionBatch` 的注意点：`transactionBatch` 不检查 `db.insert` 的返回值。KV 表没有唯一约束或非空约束，正常路径下插入不易以“返回 -1 但不抛异常”的方式失败；但在磁盘异常、表结构被外部改坏等极端情况下，可能存在事务返回 `true` 但数据未按预期写入的可能。它也不检查 `UPDATE` 返回值，不过 `putRaw` 未使用 `UPDATE`。
6. `opInsert` 与 `opDelete` 均使用参数绑定（`k = ?` 与 `ContentValues`），key 和 value 不直接拼接进 SQL，避免 SQL 注入；表名仍然直接用于 SQL，需由调用方保证是安全标识符。

符号对应：Java 中 `opDelete("k = ?", key)` 将 `key` 作为可变参数传入，SQL 条件为 `k = ?`，绑定参数为 `key`；`cv("k", key, "v", value, "t", type.code())` 中 `t` 列存入 `type.code()` 的整数值，对应第 4 节编码表。

```mermaid
flowchart TD
    P["调用 put 或 putList"] --> CK{"key 是否为 null 或空白"}
    CK -->|"是"| ERR1["抛出 KVException DB_ERROR 键不能为空"]
    CK -->|"否"| CN{"引用类型值是否为 null"}
    CN -->|"是"| ERR2["抛出 KVException VALUE_IS_NULL"]
    CN -->|"否"| RAW["调用 putRaw 并 ensureTableExist"]
    RAW --> TX["SimpleSQLite transactionBatch 开启事务并持锁"]
    TX --> DEL["opDelete 条件 k = ? 删除旧行"]
    DEL --> INS["opInsert 写入 k v t 三列"]
    INS --> OK{"事务是否成功"}
    OK -->|"是"| DONE["提交事务 返回 void"]
    OK -->|"否"| ERR3["回滚事务 抛出 KVException DB_ERROR 写入失败"]
```

读取流程：

```mermaid
flowchart TD
    R["调用严格读取 getXxx"] --> RAW["getRaw 调用 ensureTableExist 并按 k = ? 查询"]
    RAW --> N1{"是否查到记录"}
    N1 -->|"否"| E1["抛出 KEY_NOT_FOUND"]
    N1 -->|"是"| N2{"t 类型与期望类型是否一致"}
    N2 -->|"否"| E2["抛出 TYPE_MISMATCH"]
    N2 -->|"是"| N3{"v 是否为 null 或字符串 null"}
    N3 -->|"是"| E3["抛出 VALUE_IS_NULL"]
    N3 -->|"否"| PARSE["按类型解析文本"]
    PARSE --> POK{"解析是否成功"}
    POK -->|"否"| E4["抛出 PARSE_ERROR"]
    POK -->|"是"| VAL["返回强类型值"]
    E1 --> OPT["optXxx 捕获任意 KVException 后返回默认值"]
    E2 --> OPT
    E3 --> OPT
    E4 --> OPT
```

---

## 11. 使用注意与已知局限

### 11.1 key 与 value 规则

- **key 不能为 `null`、空字符串 `""` 或纯空白字符串**（`trim().isEmpty()` 为真）：写入类操作（`put`、`putList`、`remove`）会抛 `KVException(ErrorCode.DB_ERROR, key, "键不能为空")`。
- **key 不会被 `trim`**：前后带空格的 key（如 `" name "`）合法且与 `"name"` 视为不同的键；建议业务上统一规范 key，避免误用。
- **读取 API 不校验 key**：`getXxx(null)`、`get(null)`、`getType(null)` 会因查不到记录抛 `KEY_NOT_FOUND`（`getType` 返回 `UNKNOWN`），`contains(null)` 返回 `false`；不会抛“键不能为空”的 `DB_ERROR`。由于写入时禁止空 key，正常数据中不会出现空 key。
- **引用类型 value 不能为 `null`**：`put(String, String)`、`put(String, JSONObject)`、`put(String, JSONArray)`、`putList` 传 `null` 抛 `VALUE_IS_NULL`；基本类型重载不存在 `null` 问题。
- **Java/Kotlin 中直接传字面量 `null` 调用 `put` 会因重载歧义编译失败**，需要显式转型，如 `(String) null`。
- **字符串 `"null"` 被当作空值**：不要用 `"null"` 作为正常文本值；写入后严格读取抛 `VALUE_IS_NULL`，`all()` 中变为 `null`，但 `contains` 返回 `true`、`getType` 仍返回原类型。
- **空字符串 `""` 是合法 value**，可以正常写入和读取。
- **类型必须严格匹配**：`INT` 不能用 `getLong`，`FLOAT` 不能用 `getDouble`，数字与字符串之间不会自动转换；write 与 read 必须使用同一类型语义。`getBoolean` 对任何非 `"true"`（忽略大小写）的文本都返回 `false`。

### 11.2 表结构与数据库

- 自动建表只包含 `k TEXT`、`v TEXT`、`t INTEGER` 三列，没有主键、唯一约束和索引；按 key 查询在数据量增大后是全表扫描，不适合大规模数据或高频查询。
- 自动建表使用 `initTable`，如果建表失败（表名非法、SQL 错误等），异常被 `initTable` 捕获并返回 `false`，而 `ensureTableExist()` 忽略返回值；失败会在后续操作中以 `DB_ERROR`、`KEY_NOT_FOUND` 或空结果的形式出现。
- 同名表已存在但结构不是 `k`/`v`/`t` 时，不会重新建表或报错提示；可能导致 `DB_ERROR`、`KEY_NOT_FOUND`、`ClassCastException` 或 `all()` 结果异常。表名应专用于 `KeyValueStore`。
- 所有实例共享 `easy_db`（`SimpleSQLite` 单例）和全局锁；没有独立数据库文件、独立版本号、迁移、TTL 过期、加密、压缩、分页/排序/范围查询。
- 没有 `close()` 或释放方法；静态实例缓存不可清理。
- 所有操作同步执行，无异步 API；首次创建某表实例可能触发建表和数据库打开 I/O，请在后台线程调用。

### 11.3 行为细节与坑点汇总

1. `get(String)` 返回的类型依存储而定：`LIST` 返回 `List<String>`，`UNKNOWN` 返回原始 `String`；`all()` 中 `LIST` 返回 `JSONArray`，与 `get`/`getStringList` 不同。
2. `get(String)` 内部执行两次查询且非原子，并发覆盖时可能读到不一致的类型或得到 `TYPE_MISMATCH`/`KEY_NOT_FOUND`。
3. `optXxx` 只捕获 `KVException`，不捕获 `ClassCastException` 等非 `KVException` 运行时异常。
4. `optStringList` 没有默认值参数，失败时返回新的空 `ArrayList`；其他 `optXxx` 返回调用方传入的默认值（可以是 `null`）。
5. `contains` 对 `"null"` 值返回 `true`，但读取该值会抛 `VALUE_IS_NULL`；`contains` 捕获所有 `KVException` 并返回 `false`，不区分“不存在”和“查询出错”。
6. `remove` 删除不存在的 key 静默成功；`clear` 清空空表也成功；两者失败时抛 `DB_ERROR`（`clear` 的 `getKey()` 为 `null`）。
7. `keys()` 与 `all()` 不保证顺序；`keys()`/`all()` 在底层查询异常时会得到空结果（`SimpleSQLite.query` 吞异常），不会抛 `KVException`。
8. `all()` 对单个值的解析失败会回退为原始字符串而不抛 `PARSE_ERROR`；`getXxx` 则会抛 `PARSE_ERROR`。
9. `KVException` 是非受检异常，未捕获时会沿调用栈向上传播并可能使应用崩溃；对不可信数据或可能缺失的 key 优先使用 `optXxx` 或显式 `try/catch`。
10. `get(context, tableName)` 只做非空白校验，不校验 SQL 标识符合法性；`tableName` 建议使用硬编码常量，不要拼接用户输入，前后不要带多余空格。
11. `put(String, String)` 等只支持列出的类型；不支持 `byte[]`、`Date`、`Serializable`、任意 `Object`。需要存复杂数据时请序列化为字符串或 JSON 后使用 `String`/`JSONObject`/`JSONArray` 存取。
12. 数值以文本保存：`float`/`double` 经 `String.valueOf` 编码、`Float.parseFloat`/`Double.parseDouble` 解码，正常读写往返一致；不要绕过 `KeyValueStore` 直接修改 `v` 内容，否则可能触发 `PARSE_ERROR` 或读取到与 `t` 不符的结果。

---

## 12. 完整使用示例

Java：

```java
import android.content.Context;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.Arrays;
import java.util.List;
import java.util.Map;

import cn.panda.utils.library.Sql.KeyValueStore;

public final class KvFullDemoJava {

    public static void run(Context context) throws JSONException {
        KeyValueStore store = KeyValueStore.get(context); // 表 kv_store
        KeyValueStore user = KeyValueStore.get(context, "kv_user"); // 表 kv_user

        // 写入
        store.put("username", "panda");
        store.put("age", 18);
        store.put("ratio", 0.75);
        store.put("enabled", true);
        store.put("meta", new JSONObject().put("city", "Shanghai").put("vip", true));
        store.put("tags", new JSONArray().put("android").put("sqlite"));
        store.putList("roles", Arrays.asList("admin", "user"));

        // 读取
        String username = store.getString("username");
        int age = store.getInt("age");
        JSONObject meta = store.getJsonObject("meta");
        List<String> roles = store.getStringList("roles");
        int missingOrDefault = store.optInt("missing", -1);
        String usernameOrNull = store.optString("missing", null);
        List<String> missingList = store.optStringList("missing"); // 空列表
        boolean hasAge = store.contains("age");
        KeyValueStore.Type metaType = store.getType("meta");
        List<String> keys = store.keys();
        Map<String, Object> all = store.all();

        // 严格读取异常处理
        try {
            // "age" 存储类型为 INT，读取 LONG 会抛 TYPE_MISMATCH
            long wrong = store.getLong("age");
            Log.d("KvFullDemo", "unexpected=" + wrong);
        } catch (KeyValueStore.KVException e) {
            Log.w("KvFullDemo", "code=" + e.getCode()
                    + ", errorCode=" + e.getErrorCode()
                    + ", key=" + e.getKey()
                    + ", msg=" + e.getMessage());
        }

        // 写入空值会被拦截
        try {
            store.put("empty", (String) null);
        } catch (KeyValueStore.KVException e) {
            Log.w("KvFullDemo", "put null -> " + e.getErrorCode() + ": " + e.getMessage());
        }

        // 表隔离
        user.put("username", "another");
        String anotherName = user.getString("username"); // another

        // 删除与清空
        store.remove("enabled");
        store.put("temp", "x");
        user.clear();

        Log.d("KvFullDemo", username + "," + age + "," + meta + "," + roles
                + "," + missingOrDefault + "," + usernameOrNull + "," + missingList
                + "," + hasAge + "," + metaType + "," + keys + "," + all
                + "," + anotherName);
    }
}
```

Kotlin：

```kotlin
import android.content.Context
import android.util.Log
import cn.panda.utils.library.Sql.KeyValueStore
import org.json.JSONArray
import org.json.JSONObject

object KvFullDemoKt {
    fun run(context: Context) {
        val store = KeyValueStore.get(context)
        val user = KeyValueStore.get(context, "kv_user")

        store.put("username", "panda")
        store.put("age", 18)
        store.put("ratio", 0.75)
        store.put("enabled", true)
        store.put("meta", JSONObject().put("city", "Shanghai").put("vip", true))
        store.put("tags", JSONArray().put("android").put("sqlite"))
        store.putList("roles", listOf("admin", "user"))

        val username: String = store.getString("username")
        val age: Int = store.getInt("age")
        val meta: JSONObject = store.getJsonObject("meta")
        val roles: List<String> = store.getStringList("roles")
        val missingOrDefault: Int = store.optInt("missing", -1)
        val usernameOrNull: String? = store.optString("missing", null)
        val missingList: List<String> = store.optStringList("missing")
        val hasAge: Boolean = store.contains("age")
        val metaType: KeyValueStore.Type = store.getType("meta")
        val keys: List<String> = store.keys()
        val all: Map<String, Any?> = store.all()

        try {
            val wrong: Long = store.getLong("age") // TYPE_MISMATCH
            Log.d("KvFullDemo", "unexpected=$wrong")
        } catch (e: KeyValueStore.KVException) {
            Log.w(
                "KvFullDemo",
                "code=${e.code}, errorCode=${e.errorCode}, key=${e.key}, msg=${e.message}"
            )
        }

        try {
            store.put("empty", null as String?)
        } catch (e: KeyValueStore.KVException) {
            Log.w("KvFullDemo", "put null -> ${e.errorCode}: ${e.message}")
        }

        user.put("username", "another")
        val anotherName: String = user.getString("username")

        store.remove("enabled")
        store.put("temp", "x")
        user.clear()

        Log.d(
            "KvFullDemo",
            "$username,$age,$meta,$roles,$missingOrDefault,$usernameOrNull,$missingList," +
                "$hasAge,$metaType,$keys,$all,$anotherName"
        )
    }
}
```
