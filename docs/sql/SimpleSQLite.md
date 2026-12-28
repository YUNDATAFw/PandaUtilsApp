# SimpleSQLite 使用指南

> 源码文件：`app/pandaLibrary/src/main/java/cn/panda/utils/library/Sql/SimpleSQLite.java`
> 包名：`cn.panda.utils.library.Sql`
> 定位：SQLite 极简管理类，支持动态建表、`ContentValues` 快捷构建、单方法事务、多操作原子批量事务与参数化查询
> 适用场景：结构化业务表、多字段记录、按条件查询、需要把一组增删改放入同一事务
> 依赖：仅 Android SDK（`android.content.ContentValues`、`android.content.Context`、`android.database.Cursor`、`android.database.sqlite.SQLiteDatabase`、`android.database.sqlite.SQLiteOpenHelper`、`android.util.Log`），无需额外依赖
> 最低 API：24（Android 7.0）
> 最后更新：2026-12-28

[返回 Sql 模块总览](./README.md)

---

## 1. 快速开始

Java 示例（可在 `Activity`、`Application` 或后台线程中调用，参数 `Context` 最终会取 `getApplicationContext()`）：

```java
import android.content.Context;
import android.database.sqlite.SQLiteDatabase;
import android.util.Log;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;

import cn.panda.utils.library.Sql.SimpleSQLite;

public final class SqlDemoJava {

    public static void demo(Context context) {
        SimpleSQLite db = SimpleSQLite.get(context);

        // 1. 动态建表（已存在则直接返回 true，不会重复创建）
        boolean created = db.initTable("users", new String[][]{
                {"id", SimpleSQLite.ID},
                {"name", SimpleSQLite.TEXT},
                {"age", SimpleSQLite.INT},
                {"score", SimpleSQLite.FLOAT}
        });
        if (!created) {
            Log.e("SqlDemo", "建表失败");
            return;
        }

        // 2. 插入（单条/批量，内部自动开启事务）
        boolean inserted = db.transaction("users", "insert",
                Collections.singletonList(db.cv("name", "张三", "age", 25, "score", 95.5)),
                null);

        // 3. 更新（dataList 只取第一个 ContentValues）
        boolean updated = db.transaction("users", "update",
                Collections.singletonList(db.cv("age", 26)),
                "name = ?", "张三");

        // 4. 原子批量：删除 + 插入 + 更新在同一事务内
        boolean batched = db.transactionBatch("users", Arrays.asList(
                SimpleSQLite.opDelete("name = ?", "张三"),
                SimpleSQLite.opInsert(db.cv("name", "李四", "age", 30, "score", 88.5)),
                SimpleSQLite.opUpdate(db.cv("age", 31), "name = ?", "李四")
        ));

        // 5. 参数化查询（防 SQL 注入）
        List<Map<String, Object>> rows = db.query(
                "users", "age > ? AND name <> ?", "18", "李四");
        for (Map<String, Object> row : rows) {
            long id = ((Number) row.get("id")).longValue();       // INTEGER 列映射为 Long
            String name = (String) row.get("name");
            long age = ((Number) row.get("age")).longValue();     // INTEGER 列映射为 Long
            double score = ((Number) row.get("score")).doubleValue(); // REAL 列映射为 Double
            Log.d("SqlDemo", id + " " + name + " " + age + " " + score);
        }

        Log.d("SqlDemo", "inserted=" + inserted + ", updated=" + updated + ", batched=" + batched);
    }
}
```

Kotlin 示例：

```kotlin
import android.content.Context
import android.util.Log
import cn.panda.utils.library.Sql.SimpleSQLite

fun demo(context: Context) {
    val db = SimpleSQLite.get(context)

    val created = db.initTable("users", arrayOf(
        arrayOf("id", SimpleSQLite.ID),
        arrayOf("name", SimpleSQLite.TEXT),
        arrayOf("age", SimpleSQLite.INT),
        arrayOf("score", SimpleSQLite.FLOAT)
    ))
    if (!created) {
        Log.e("SqlDemo", "建表失败")
        return
    }

    val inserted = db.transaction(
        "users", "insert",
        listOf(db.cv("name", "张三", "age", 25, "score", 95.5)),
        null
    )
    val updated = db.transaction(
        "users", "update",
        listOf(db.cv("age", 26)),
        "name = ?", "张三"
    )
    val batched = db.transactionBatch("users", listOf(
        SimpleSQLite.opDelete("name = ?", "张三"),
        SimpleSQLite.opInsert(db.cv("name", "李四", "age", 30, "score", 88.5)),
        SimpleSQLite.opUpdate(db.cv("age", 31), "name = ?", "李四")
    ))

    val rows = db.query("users", "age > ? AND name <> ?", "18", "李四")
    rows.forEach { row ->
        val id = (row["id"] as Number).toLong()       // INTEGER -> Long
        val name = row["name"] as String
        val age = (row["age"] as Number).toLong()     // INTEGER -> Long
        val score = (row["score"] as Number).toDouble() // REAL -> Double
        Log.d("SqlDemo", "$id $name $age $score")
    }
    Log.d("SqlDemo", "inserted=$inserted, updated=$updated, batched=$batched")
}
```

---

## 2. 单例与数据库信息

```java
public static SimpleSQLite get(Context context);
```

| 项目 | 值/行为 |
| --- | --- |
| 数据库名称 | `easy_db`（`private static final String DB_NAME = "easy_db"`） |
| 数据库版本 | `1`（`private static final int DB_VERSION = 1`） |
| 存储位置 | 应用私有数据库目录下的 `easy_db` 文件（由 `SQLiteOpenHelper` 使用数据库名创建） |
| 内部辅助类 | `private static class DBHelper extends SQLiteOpenHelper`，构造时传入 `DB_NAME`、`null` CursorFactory、`DB_VERSION` |
| `onCreate` | 空实现，不创建任何默认表；表由 `initTable` 动态创建 |
| `onUpgrade` | 空实现，没有版本迁移逻辑 |
| 实例模型 | 进程内全局单例，`sInstance` 静态字段 + `synchronized (SimpleSQLite.class)` 双重检查锁懒加载 |
| Context 处理 | 构造方法内部调用 `context.getApplicationContext()`，不持有传入的 Activity 引用 |
| 数据库打开时机 | `get(context)` 只创建 `DBHelper`，不打开数据库；首次调用 `initTable`、`isTableExist`、`transaction`、`transactionBatch` 或 `query` 时才通过 `SQLiteOpenHelper` 打开/创建数据库 |
| 关闭/释放 | 没有 `close()` 或重置单例的公开方法 |

注意事项：

- 不要传入 `null` 作为 `context`，首次创建单例时会在 `context.getApplicationContext()` 处抛出 `NullPointerException`。
- 没有修改数据库名、路径、版本号的 API；也没有 schema 迁移 API。`onUpgrade` 为空，未来若直接修改 `DB_VERSION`，需要自行补充迁移逻辑。
- 单例的 `sInstance` 字段没有声明 `volatile`，首次并发初始化依赖类锁同步；常规使用不受影响，但应了解该实现细节。
- 首次调用 `SimpleSQLite.get(context)` 之后的任意数据库操作都会在主调线程同步打开数据库，建议在后台线程完成初始化与读写。

---

## 3. 字段类型常量

`SimpleSQLite` 提供四个 `public static final String` 字段类型常量，直接拼接进 `CREATE TABLE` 语句：

| 常量 | 实际 SQL 类型字符串 | 说明 | 使用示例 |
| --- | --- | --- | --- |
| `SimpleSQLite.ID` | `INTEGER PRIMARY KEY AUTOINCREMENT` | 自增整数主键 | `{"id", SimpleSQLite.ID}` |
| `SimpleSQLite.TEXT` | `TEXT` | 文本 | `{"name", SimpleSQLite.TEXT}` |
| `SimpleSQLite.INT` | `INTEGER` | 整数 | `{"age", SimpleSQLite.INT}` |
| `SimpleSQLite.FLOAT` | `REAL` | 浮点数 | `{"price", SimpleSQLite.FLOAT}` |

说明：

- 这四个常量本身只是 SQL 片段字符串，`initTable` 并不做类型校验，也可以传入其他 SQLite 列定义字符串，但建议只使用预定义常量以保证可读性和一致性。
- `ID` 必须作为独立列定义使用，它同时包含主键与自增约束。
- 常量是 `String`，在 Kotlin 中通过 `SimpleSQLite.ID` 等访问即可。

---

## 4. 表管理

### 4.1 `initTable`：动态建表

```java
public boolean initTable(String tableName, String[][] fields);
```

| 参数/返回值 | 说明 |
| --- | --- |
| `tableName` | 目标表名，直接拼接到 `CREATE TABLE` 语句中，不做引号转义 |
| `fields` | 二维数组，每个元素格式为 `{"字段名", "字段类型"}`，例如 `new String[][]{{"id", ID}, {"name", TEXT}}` |
| 返回值 | 已存在或建表成功返回 `true`；建表过程抛出异常返回 `false` |

行为细节（以实现为准）：

1. 方法先调用 `isTableExist(tableName)`；如果表已存在，立即返回 `true`，**不会校验已有表结构是否与 `fields` 一致**，也不会执行 `ALTER TABLE`。
2. 如果表不存在，获取 `mLock` 后按 `fields` 顺序拼接 SQL：`CREATE TABLE <tableName> (<字段1> <类型1>,<字段2> <类型2>,...)`，再调用 `mDbHelper.getWritableDatabase().execSQL(sql)`。
3. 建表过程中的任何异常都会被 `catch (Exception e)` 捕获，记录 `Log.e("SimpleSQLite", "建表失败：" + tableName, e)`，并返回 `false`。
4. 虽然 Javadoc 标注了 `@throws IllegalArgumentException 如果 tableName 为空或 fields 格式错误`，但**实际实现不会向调用方抛出该异常**：`tableName` 为空、`fields` 为 `null`、字段行长度不足、SQL 语法错误等都会进入异常分支并返回 `false`。请以返回值判断建表结果。
5. `isTableExist` 的检查位于加锁之前，多线程同时对同一张新表调用 `initTable` 时，可能出现两个线程都判断“不存在”，随后一个建表成功、另一个建表失败并返回 `false`（日志中记录“建表失败”）。多线程初始化建议由单线程统一完成。

Java 示例：

```java
boolean ok = db.initTable("orders", new String[][]{
        {"id", SimpleSQLite.ID},
        {"user_name", SimpleSQLite.TEXT},
        {"amount", SimpleSQLite.FLOAT},
        {"count", SimpleSQLite.INT}
});
if (!ok) {
    Log.e("SqlDemo", "orders 表初始化失败");
}
```

Kotlin 示例：

```kotlin
val ok = db.initTable("orders", arrayOf(
    arrayOf("id", SimpleSQLite.ID),
    arrayOf("user_name", SimpleSQLite.TEXT),
    arrayOf("amount", SimpleSQLite.FLOAT),
    arrayOf("count", SimpleSQLite.INT)
))
if (!ok) {
    Log.e("SqlDemo", "orders 表初始化失败")
}
```

标识符安全注意：

- `tableName`、字段名、字段类型字符串都是直接拼接进 SQL 的，SQLite 无法对标识符使用 `?` 占位符。
- 表名和字段名应使用固定的简单标识符（字母、数字、下划线，且不以数字开头），不要使用来自用户输入或外部数据的表名/列名，否则存在 SQL 注入或语法错误风险。
- 已存在的表如果来自其他模块（例如同名的 `KeyValueStore` 表），`initTable` 会直接返回 `true`，调用方需自行避免表名冲突。

### 4.2 `isTableExist`：判断表是否存在

```java
public boolean isTableExist(String tableName);
```

| 项目 | 说明 |
| --- | --- |
| 实现 | 持有 `mLock`，通过 `getReadableDatabase().rawQuery("SELECT 1 FROM sqlite_master WHERE type='table' AND name=?", new String[]{tableName})` 查询系统表 |
| 参数绑定 | 表名通过 `?` 参数绑定，不直接拼接，避免注入 |
| 返回值 | 游标能移动到第一行返回 `true`；否则（表不存在、查询异常等）返回 `false` |
| 异常处理 | 任何异常在内部捕获并返回 `false`，不记录日志，不向外抛出 |
| 资源释放 | `finally` 中关闭 `Cursor` 并释放 `mLock` |
| 线程安全 | 是，整个查询过程持锁（`ReentrantLock` 可重入） |

示例：

```java
if (!db.isTableExist("orders")) {
    db.initTable("orders", new String[][]{
            {"id", SimpleSQLite.ID},
            {"amount", SimpleSQLite.FLOAT}
    });
}
```

```kotlin
if (!db.isTableExist("orders")) {
    db.initTable("orders", arrayOf(
        arrayOf("id", SimpleSQLite.ID),
        arrayOf("amount", SimpleSQLite.FLOAT)
    ))
}
```

---

## 5. `cv` 快捷构建 ContentValues

```java
public ContentValues cv(Object... kv);
```

参数为偶数个的键值对序列：`key1, value1, key2, value2, ...`，返回构建好的 `ContentValues`。

| 项目 | 行为 |
| --- | --- |
| 参数个数 | 必须为偶数；奇数个会抛出 `IllegalArgumentException("参数数量必须为偶数（键值对格式）")` |
| key 处理 | 调用 `kv[i].toString()` 作为键名；key 为 `null` 会抛出 `NullPointerException` |
| 支持的 value 类型 | `String`、`Integer`、`Long`、`Float`、`Double`，分别调用 `ContentValues.put` 对应重载 |
| 不支持的类型 | `Boolean`、`Short`、`Byte`、`Character`、`null`、`JSONObject`、`JSONArray`、数组等任何其他类型**会被静默忽略**，不会写入 `ContentValues` |
| 返回值 | 非 `null` 的 `ContentValues`；即使所有键值对都被忽略也会返回空对象 |
| 线程安全 | 方法无状态、无锁，每次调用创建新的 `ContentValues`，可自由调用 |

重要坑点：

- `db.cv("flag", true)` 编译可以通过（`Object...` 接收 `Boolean`），但 `Boolean` 不在支持列表中，结果 `flag` 列会被**静默丢弃**，不会报错。
- `db.cv("name", null)` 同样会被静默丢弃，而不是写入 SQL `NULL`。需要写入 `NULL` 或布尔值时，请自行创建 `ContentValues` 并调用对应的 `put` 重载，例如 `cv.putNull("name")`、`cv.put("flag", true)`。
- Kotlin 中 `true` 会被装箱为 `java.lang.Boolean`，同样会被忽略；不要用 `cv` 写布尔字段。

Java 示例：

```java
import android.content.ContentValues;

ContentValues values = db.cv(
        "name", "王五",
        "age", 28,
        "price", 12.5f,
        "total", 100L
);
// 需要布尔字段或 SQL NULL 时，补充使用原生 ContentValues 能力：
ContentValues extra = new ContentValues();
extra.put("enabled", true);
extra.putNull("remark");
```

Kotlin 示例：

```kotlin
import android.content.ContentValues

val values = db.cv(
    "name", "王五",
    "age", 28,
    "price", 12.5f,
    "total", 100L
)
val extra = ContentValues().apply {
    put("enabled", true)
    putNull("remark")
}
```

---

## 6. `transaction`：单操作事务

```java
public boolean transaction(
        String tableName,
        String operation,
        List<ContentValues> dataList,
        String whereClause,
        String... whereArgs);
```

| 参数 | 说明 |
| --- | --- |
| `tableName` | 目标表名 |
| `operation` | 操作类型字符串，不区分大小写：`"insert"`、`"update"`、`"delete"` |
| `dataList` | `ContentValues` 列表。`insert` 时遍历全部元素；`update` 时只取第一个元素；`delete` 时可传 `null` |
| `whereClause` | 条件子句（不含 `WHERE`），`update`/`delete` 使用，例如 `"id = ?"`；传 `null` 表示更新/删除全表 |
| `whereArgs` | 可变参数，按顺序替换 `whereClause` 中的 `?`；可省略 |
| 返回值 | 事务执行成功返回 `true`；未知操作类型、操作类型为 `null` 或执行过程抛异常返回 `false` |

各操作实现行为：

| 操作 | 实现 | 空数据行为 | 备注 |
| --- | --- | --- | --- |
| `"insert"` | 对 `dataList` 中每个 `ContentValues` 调用 `db.insert(tableName, null, cv)` | `dataList == null` 时不执行任何写入，事务仍视为成功并返回 `true` | **不检查 `db.insert` 的返回值** |
| `"update"` | 若 `dataList` 非空，对 `dataList.get(0)` 调用 `db.update(tableName, cv, whereClause, whereArgs)` | `dataList == null` 或为空时不执行更新，事务仍成功返回 `true` | 列表中的第 2 个及之后的元素会被忽略；`whereClause == null` 会更新全表 |
| `"delete"` | 调用 `db.delete(tableName, whereClause, whereArgs)` | 即使 `whereClause == null` 也会执行，即删除全表 | `dataList` 参数被忽略，可传 `null` |

事务与异常语义：

- 每次调用都会 `mLock.lock()`，获取可写数据库后调用 `db.beginTransaction()`。
- 正常执行完所有操作后调用 `db.setTransactionSuccessful()`，返回 `true`；随后在 `finally` 中 `db.endTransaction()` 提交事务并释放锁。
- 操作类型替换为 `operation.toLowerCase()` 后判断；如果 `operation` 为 `null`，会抛出 `NullPointerException`，被 `catch (Exception)` 捕获，记录日志“事务失败：null”并返回 `false`。
- 未知操作类型（例如 `"replace"`）记录 `Log.w("SimpleSQLite", "未知的操作类型：" + operation)` 并返回 `false`；由于未调用 `setTransactionSuccessful()`，`finally` 中的 `endTransaction()` 会回滚（虽然此时尚未执行任何操作）。
- 任意 SQL 异常（表不存在、参数个数不匹配、约束错误导致抛出异常等）被捕获后记录 `Log.e("SimpleSQLite", "事务失败：" + operation, e)`，返回 `false`，`endTransaction()` 时回滚本次事务内已执行的操作。
- **重要局限**：`insert` 使用 `db.insert(...)` 但忽略返回值。Android 的 `SQLiteDatabase.insert` 在发生约束冲突等错误时通常返回 `-1` 而不是抛出异常，此时 `transaction` 仍可能返回 `true`（该条插入实际上失败）。如果依赖插入必成功，请在写入前校验数据或通过 `getWritableDatabase()` 使用 `insertOrThrow` 等原生 API。
- 返回值 `true` 只代表本次事务范围内没有捕获到异常且未提前返回，不代表每一行插入都受影响。

Java 示例：

```java
// 批量插入
List<ContentValues> newUsers = Arrays.asList(
        db.cv("name", "赵六", "age", 20),
        db.cv("name", "钱七", "age", 22)
);
boolean insertOk = db.transaction("users", "insert", newUsers, null);

// 按条件更新（只使用列表第一个 ContentValues）
boolean updateOk = db.transaction(
        "users", "update",
        Collections.singletonList(db.cv("age", 23)),
        "name = ?", "赵六"
);

// 按条件删除（dataList 传 null）
boolean deleteOk = db.transaction("users", "delete", null, "age < ?", "18");

// 清空整表（whereClause 传 null）
boolean clearOk = db.transaction("users", "delete", null, null);
```

Kotlin 示例：

```kotlin
// 批量插入
val newUsers = listOf(
    db.cv("name", "赵六", "age", 20),
    db.cv("name", "钱七", "age", 22)
)
val insertOk = db.transaction("users", "insert", newUsers, null)

// 按条件更新
val updateOk = db.transaction(
    "users", "update",
    listOf(db.cv("age", 23)),
    "name = ?", "赵六"
)

// 按条件删除
val deleteOk = db.transaction("users", "delete", null, "age < ?", "18")

// 清空整表
val clearOk = db.transaction("users", "delete", null, null)
```

`whereArgs` 传参说明：

- 可变参数直接追加在 `whereClause` 之后：`db.transaction("users", "delete", null, "age < ? AND name = ?", "18", "张三")`。
- 需要传递 `String[]` 数组时可直接传入数组变量：`String[] args = {"18", "张三"}; db.transaction("users", "delete", null, "age < ? AND name = ?", args);`。
- 需要显式表示“无参数”时可传 `new String[0]`；`whereClause` 为 `null` 时 `whereArgs` 会被忽略。
- `whereArgs` 元素为 `null` 时，SQLite 会绑定 SQL `NULL`，但注意 `age < ?` 与 `NULL` 比较不会匹配任何行。

---

## 7. `transactionBatch`：多操作原子批量

```java
public boolean transactionBatch(String tableName, List<Operation> operations);
```

### 7.1 相关类型与工厂方法

```java
public enum OpType {
    INSERT, UPDATE, DELETE
}

public static class Operation {
    final OpType type;
    final ContentValues contentValues;
    final String whereClause;
    final String[] whereArgs;
    // 构造方法为 private，只能通过下面的静态工厂方法创建
}

public static Operation opInsert(ContentValues cv);
public static Operation opUpdate(ContentValues cv, String whereClause, String... whereArgs);
public static Operation opDelete(String whereClause, String... whereArgs);
```

| 工厂方法 | 参数含义 | 生成的 `Operation` |
| --- | --- | --- |
| `opInsert(cv)` | `cv` 为要插入的行数据 | `type = INSERT`，`contentValues = cv`，`whereClause = null`，`whereArgs = null` |
| `opUpdate(cv, whereClause, whereArgs...)` | `cv` 为更新数据；`whereClause` 为条件模板；`whereArgs` 为条件参数可变参数 | `type = UPDATE`，`contentValues = cv`，保存 `whereClause` 与 `whereArgs` |
| `opDelete(whereClause, whereArgs...)` | `whereClause` 为条件模板；`whereArgs` 为条件参数可变参数 | `type = DELETE`，`contentValues = null`，保存 `whereClause` 与 `whereArgs` |

说明：

- `Operation` 的字段都是包级私有（无 `public` 修饰），且没有公开 getter；创建后只应通过 `transactionBatch` 使用，不要依赖其内部字段。
- `opDelete` 与 `opUpdate` 的可变参数可以直接写多个字符串：`opDelete("id = ?", "1")`、`opUpdate(cv, "age > ? AND name = ?", "18", "张三")`。
- 需要传入 `String[]` 数组或显式 `null` 参数时可写：`opDelete("id = ?", new String[]{"1"})`、`opDelete(null)`（删除全表）。
- 如果直接把字面量 `null` 作为唯一可变参数使用（例如 `opDelete("k = ?", null)`），Java 会给出可变参数歧义/空指针警告，建议显式写成 `(String[]) null` 或 `new String[]{}`。

### 7.2 执行规则与行为

1. 如果 `operations == null` 或 `operations.isEmpty()`，**不开启事务、不加锁，直接返回 `true`**。
2. 否则加锁、获取可写数据库并 `beginTransaction()`，按列表顺序逐个执行操作，全部使用同一个 `tableName`（不支持跨表批量）。
3. 各操作类型处理：
   - `INSERT`：仅当 `op.contentValues != null` 时调用 `db.insert(tableName, null, op.contentValues)`；`contentValues == null` 时静默跳过该操作，不报错。
   - `UPDATE`：仅当 `op.contentValues != null` 时调用 `db.update(tableName, op.contentValues, op.whereClause, op.whereArgs)`；`contentValues == null` 时静默跳过。
   - `DELETE`：直接调用 `db.delete(tableName, op.whereClause, op.whereArgs)`；`whereClause == null` 会删除全表。
4. 全部操作执行完毕调用 `db.setTransactionSuccessful()` 并返回 `true`；`finally` 中 `db.endTransaction()` 提交事务、释放锁。
5. 执行过程中任何未捕获异常（包括 `operations` 列表中出现 `null` 元素导致的 `NullPointerException`、SQL 错误、参数不匹配等）都会被 `catch (Exception)` 捕获，记录 `Log.e("SimpleSQLite", "批量事务失败：" + tableName, e)`，返回 `false`；因为未调用 `setTransactionSuccessful()`，事务在 `endTransaction()` 时整体回滚。
6. **与 `transaction` 相同的局限**：`INSERT` 与 `UPDATE` 都不检查 `db.insert`/`db.update` 的返回值。`db.insert` 在约束冲突等场景可能只返回 `-1` 而不抛异常，导致批量事务仍返回 `true`。事务的“原子性”只覆盖抛出异常的回滚；若需要严格校验每次写入结果，请使用 `getWritableDatabase()` 配合 `insertOrThrow()` 等原生方法自行管理事务。

### 7.3 Java 示例

```java
// 场景 1：先删除旧记录，再插入两条新记录，最后按条件更新
List<SimpleSQLite.Operation> ops = Arrays.asList(
        SimpleSQLite.opDelete("name = ?", "张三"),
        SimpleSQLite.opInsert(db.cv("name", "李四", "age", 30)),
        SimpleSQLite.opInsert(db.cv("name", "王五", "age", 28)),
        SimpleSQLite.opUpdate(db.cv("age", 31), "name = ? AND age = ?", "李四", "30")
);
boolean ok = db.transactionBatch("users", ops);
if (!ok) {
    Log.e("SqlDemo", "批量事务失败，已回滚");
}

// 场景 2：按数组传入 whereArgs
String[] args = {"18", "张三"};
db.transactionBatch("users", Collections.singletonList(
        SimpleSQLite.opDelete("age < ? AND name = ?", args)
));

// 场景 3：清空整表（whereClause 为 null）
db.transactionBatch("users", Collections.singletonList(
        SimpleSQLite.opDelete(null)
));
```

### 7.4 Kotlin 示例

```kotlin
val ops = listOf(
    SimpleSQLite.opDelete("name = ?", "张三"),
    SimpleSQLite.opInsert(db.cv("name", "李四", "age", 30)),
    SimpleSQLite.opInsert(db.cv("name", "王五", "age", 28)),
    SimpleSQLite.opUpdate(db.cv("age", 31), "name = ? AND age = ?", "李四", "30")
)
val ok = db.transactionBatch("users", ops)
if (!ok) {
    Log.e("SqlDemo", "批量事务失败，已回滚")
}

val args = arrayOf("18", "张三")
db.transactionBatch("users", listOf(
    SimpleSQLite.opDelete("age < ? AND name = ?", *args)
))

// 清空整表
db.transactionBatch("users", listOf(SimpleSQLite.opDelete(null)))
```

---

## 8. 查询：两种重载

```java
@Deprecated
public List<Map<String, Object>> query(String tableName, String where);

public List<Map<String, Object>> query(String tableName, String whereClause, String... whereArgs);
```

两种重载返回结构相同：`List<Map<String, Object>>`，每个 `Map` 代表一行，key 为列名，value 为该列值；没有结果或查询异常时返回空的 `ArrayList`（或异常前已收集到的部分结果）。两者都会在内部加 `mLock`、使用 `getReadableDatabase()`、在 `finally` 中关闭 `Cursor` 并释放锁。

### 8.1 已废弃重载：`query(tableName, where)`（原始 SQL 拼接）

| 项目 | 说明 |
| --- | --- |
| 状态 | `@Deprecated`，存在 SQL 注入风险，仅用于兼容旧代码 |
| 实现 | 拼接 `"SELECT * FROM " + tableName + (where == null ? "" : " WHERE " + where)`，然后调用 `db.rawQuery(sql, null)` |
| `where` 参数 | 条件字符串（不含 `WHERE` 关键字），例如 `"age > 18 AND name = '张三'"`；传 `null` 时查询全表 |
| 安全风险 | `where` 内容原样拼入 SQL，若包含用户输入可能导致 SQL 注入；`tableName` 同样直接拼接 |
| 异常处理 | 捕获所有异常，记录 `Log.e("SimpleSQLite", "查询失败：" + tableName, e)`，返回已收集结果（通常为空列表），不向外抛出 |

不建议在新代码中使用；确实需要传条件常量且无参数时，也建议改用参数化重载并显式传入空参数数组。

### 8.2 参数化重载：`query(tableName, whereClause, whereArgs...)`（推荐，防注入）

| 参数 | 说明 |
| --- | --- |
| `tableName` | 目标表名，直接传给 `SQLiteDatabase.query` |
| `whereClause` | 条件模板（不含 `WHERE` 关键字），使用 `?` 占位，例如 `"age > ? AND name = ?"`；传 `null` 查询全表 |
| `whereArgs` | 可变参数，按顺序替换 `whereClause` 中的 `?`；不传参数时需注意下文的“重载陷阱” |
| 实现 | 调用 `db.query(tableName, null, whereClause, whereArgs, null, null, null)`，即查询所有列，无 `GROUP BY`、`HAVING`、`ORDER BY`、`LIMIT` |
| 异常处理 | 捕获所有异常，记录日志并返回已收集结果（通常为空列表），不向外抛出 |

> **重载陷阱（非常重要）**
>
> 类中同时存在 `query(String tableName, String where)`（已废弃）和 `query(String tableName, String whereClause, String... whereArgs)`。Java 与 Kotlin 在只传两个参数时都会优先选择非可变参数的重载，因此：
>
> - `db.query("users", "age > 18")` 实际调用的是**已废弃的字符串拼接版本**，不是参数化版本。
> - `db.query("users", null)` 实际也调用已废弃版本；由于 `null` 条件不拼接 `WHERE`，结果等价于查询全表。
> - 要确保走参数化版本，必须至少传第三个参数。无参数时请显式传入空数组：Java 写 `db.query("users", null, new String[0])` 或 `db.query("users", "age > 18", new String[0])`；Kotlin 写 `db.query("users", null, *emptyArray<String>())` 或 `db.query("users", "age > 18", *emptyArray<String>())`。
> - 带参数的调用如 `db.query("users", "age > ?", "18")` 会正常选择参数化重载。

参数化查询示例（Java）：

```java
// 推荐：条件使用 ? 占位，参数通过可变参数传入
List<Map<String, Object>> adults = db.query("users", "age > ?", "18");
List<Map<String, Object>> matched = db.query(
        "users", "name = ? AND age > ?", "张三", "18");

// 无参数时显式传空数组，强制调用参数化重载
List<Map<String, Object>> all = db.query("users", null, new String[0]);

// 数组形式的参数
String[] args = {"18", "张三"};
List<Map<String, Object>> viaArray = db.query(
        "users", "age > ? AND name <> ?", args);

// 错误用法：用户输入直接拼进条件，存在 SQL 注入风险
String userInput = "1' OR '1'='1";
// 不要这样做：db.query("users", "name = '" + userInput + "'");
// 应这样做：db.query("users", "name = ?", userInput);

// 旧接口（已废弃，仅兼容展示）
@SuppressWarnings("deprecation")
List<Map<String, Object>> legacy = db.query("users", "age > 18");
```

参数化查询示例（Kotlin）：

```kotlin
val adults = db.query("users", "age > ?", "18")
val matched = db.query("users", "name = ? AND age > ?", "张三", "18")

// 无参数时显式展开空数组，强制调用参数化重载
val all = db.query("users", null, *emptyArray<String>())

// 数组形式参数
val args = arrayOf("18", "张三")
val viaArray = db.query("users", "age > ? AND name <> ?", *args)

// 旧接口（已废弃）
@Suppress("DEPRECATION")
val legacy = db.query("users", "age > 18")
```

### 8.3 返回值的列类型映射

两种 `query` 重载的列映射逻辑完全一致，遍历 `Cursor` 的每一列并按 `cursor.getType(i)` 转换：

| Cursor 字段类型 | 放入 `Map` 的 Java 类型 | 说明 |
| --- | --- | --- |
| `Cursor.FIELD_TYPE_INTEGER` | `Long`（`cursor.getLong(i)`） | 包括 `ID`、`INT` 列，即使声明为 `INTEGER` 也统一返回 `Long`，不是 `Integer` |
| `Cursor.FIELD_TYPE_FLOAT` | `Double`（`cursor.getDouble(i)`） | `REAL`/`FLOAT` 列统一返回 `Double` |
| `Cursor.FIELD_TYPE_STRING` | `String`（`cursor.getString(i)`） | 文本列 |
| 其他（包括 `FIELD_TYPE_NULL`、`FIELD_TYPE_BLOB`） | `cursor.getString(i)` 的结果（`NULL` 列为 `null`） | 走 `default` 分支；`NULL` 存入 `null` |

使用提示：

- 查询结果中的整数都是 `Long`（Kotlin 中为 `Long`），读取时不要直接强转 `Integer`，否则会抛 `ClassCastException`；建议用 `((Number) row.get("age")).intValue()` 或先转 `Long` 再取值。
- 查询失败的区分：`query` 捕获异常后返回空列表，与“表为空”或“没有匹配行”无法通过返回值区分。例如表不存在、列名错误、`whereClause` 的 `?` 数量与 `whereArgs` 数量不匹配、SQL 语法错误等都会得到空列表（或异常前已读取的部分结果），日志中会有 `查询失败：<tableName>`。需要确认表存在时可先调用 `isTableExist`，或检查日志。
- `whereClause` 为 `null` 但 `whereArgs` 非空时，`SQLiteDatabase.query` 可能抛出 `IllegalArgumentException`，会被捕获并返回空列表。
- 两种查询都不支持指定返回列、排序、分页、`LIMIT`、`GROUP BY`、聚合函数等；如有需要请通过 `getWritableDatabase()` 自行查询。

---

## 9. `getWritableDatabase` 注意事项

```java
public SQLiteDatabase getWritableDatabase();
```

返回 `mDbHelper.getWritableDatabase()`，即同一个 `easy_db` 的可写 `SQLiteDatabase` 实例，用于需要原生 SQL、排序分页、指定列、聚合查询或精细事务控制的场景。

Java 高级查询示例：

```java
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;

SQLiteDatabase rawDb = db.getWritableDatabase();
try (Cursor cursor = rawDb.rawQuery(
        "SELECT id, name, age FROM users WHERE age > ? ORDER BY age DESC LIMIT ?",
        new String[]{"18", "10"})) {
    while (cursor.moveToNext()) {
        long id = cursor.getLong(0);
        String name = cursor.getString(1);
        int age = cursor.getInt(2);
        Log.d("SqlDemo", id + " " + name + " " + age);
    }
}
```

Kotlin 高级查询示例：

```kotlin
val rawDb = db.getWritableDatabase()
rawDb.rawQuery(
    "SELECT id, name, age FROM users WHERE age > ? ORDER BY age DESC LIMIT ?",
    arrayOf("18", "10")
).use { cursor ->
    while (cursor.moveToNext()) {
        val id = cursor.getLong(0)
        val name = cursor.getString(1)
        val age = cursor.getInt(2)
        Log.d("SqlDemo", "$id $name $age")
    }
}
```

注意事项：

1. **不持锁、不自动加事务**：`getWritableDatabase()` 直接返回数据库对象，不获取 `mLock`，也不开启事务。通过它执行的 SQL 不会受到 `SimpleSQLite` 内置锁的串行保护；如果同时有其他线程调用 `transaction`、`transactionBatch` 或 `KeyValueStore` 的方法，可能出现事务边界交叉、锁等待或数据竞争。需要与内置 API 并发使用时，应用层应自行统一同步策略（例如所有访问都走同一个外部锁，或只在明确无并发时使用）。
2. **不要关闭返回的数据库**：`SQLiteDatabase` 由单例内部的 `DBHelper` 管理，关闭后会影响所有通过 `SimpleSQLite` 与 `KeyValueStore` 进行的操作。只关闭自己创建的 `Cursor`，不要调用 `db.close()`。
3. **自己管理事务**：需要原子执行多条原生 SQL 时，按 Android 标准模式使用 `beginTransaction()`、`setTransactionSuccessful()`、`endTransaction()`，并确保 `endTransaction()` 在 `finally` 中执行；不要和 `SimpleSQLite.transaction`/`transactionBatch` 嵌套混用。
4. **自己处理异常**：原生 API 的 SQL 错误会抛出 `SQLiteException` 等异常，不再像 `query` 那样被吞掉。
5. **不要通过它随意修改 `KeyValueStore` 表**：`KeyValueStore` 依赖 `k`/`v`/`t` 列的约定和 `t` 中的类型编码，绕过它直接改写这些表可能破坏读取逻辑。
6. **优先使用封装方法**：仅当 `query`/`transaction`/`transactionBatch` 确实无法满足需求（排序、分页、指定列、聚合、原生约束等）时再使用此方法。

---

## 10. 线程安全、事务回滚与异常行为汇总

### 10.1 线程安全

- `SimpleSQLite` 内部使用 `ReentrantLock mLock` 保护除 `getWritableDatabase()` 之外的所有数据库方法：`initTable`、`isTableExist`、`transaction`、`transactionBatch` 以及两个 `query` 重载。
- 锁是实例级（单例即进程级）的，并且 `ReentrantLock` 可重入；同一时刻只有一个线程能执行内置数据库操作。`KeyValueStore` 内部复用同一个 `SimpleSQLite` 实例，因此也共享这把锁。
- 所有方法都是同步阻塞的，没有异步线程或回调；读写都应在工作线程执行，避免阻塞主线程。
- `initTable` 的表存在性检查在加锁前执行，多线程同时初始化新表可能出现竞争。
- `getWritableDatabase()` 完全绕过锁，调用方需自行保证并发安全。
- `cv` 方法无共享状态，可任意并发调用；`get(context)` 使用双重检查锁，线程安全地返回单例。

### 10.2 事务回滚语义

- `transaction` 与 `transactionBatch` 都使用 `db.beginTransaction()` + `db.setTransactionSuccessful()` + `finally { db.endTransaction(); }` 模式。
- 只有执行到 `db.setTransactionSuccessful()` 时事务才会在 `endTransaction()` 中提交。
- 抛出异常进入 `catch` 分支时不会调用 `setTransactionSuccessful()`，`endTransaction()` 会自动回滚事务内已经执行的操作，随后方法返回 `false`。
- 未知操作类型或 `operation == null` 也会提前返回 `false`，事务回滚。
- 非事务方法（`initTable` 只有单条 `CREATE TABLE`；`transaction`/`transactionBatch` 内的单条语句）由 SQLite 自身保证单条语句的原子性。
- 再次强调：事务回滚只在“抛出异常/提前返回”时触发；`db.insert` 返回 `-1` 等不抛异常的失败不会触发回滚，也不会改变 `true` 返回值。

### 10.3 异常与返回值行为汇总

| 方法/场景 | 是否抛异常 | 返回值/行为 |
| --- | --- | --- |
| `get(null)` | 是（首次创建时 `NullPointerException`） | 不会返回有效实例 |
| `cv` 参数个数为奇数 | 是，`IllegalArgumentException` | 不返回 |
| `cv` 的 key 为 `null` | 是，`NullPointerException`（`kv[i].toString()`） | 不返回 |
| `cv` 的 value 为 `Boolean`/`null`/其他不支持类型 | 否 | 静默忽略该键值对 |
| `initTable` 表已存在 | 否 | 直接返回 `true`，不校验结构 |
| `initTable` 任意异常（表名/SQL/字段非法等） | 否 | 记录 `Log.e`，返回 `false`（与 Javadoc 的 `@throws` 描述不一致） |
| `isTableExist` 查询异常 | 否 | 返回 `false` |
| `transaction` 执行成功（含空操作数据） | 否 | 返回 `true`，提交事务 |
| `transaction` 未知 `operation` / `operation` 为 `null` | 否 | 记录日志，返回 `false`，事务回滚 |
| `transaction` 执行中抛出异常 | 否（内部捕获） | 记录 `Log.e`，返回 `false`，事务回滚 |
| `transaction` 中 `db.insert` 返回 `-1` | 否 | 不感知单条失败，仍可能返回 `true` |
| `transactionBatch` `operations` 为 `null` 或空 | 否 | 不开启事务，直接返回 `true` |
| `transactionBatch` 执行成功 | 否 | 返回 `true`，提交事务 |
| `transactionBatch` 列表含 `null`、SQL 异常等 | 否（内部捕获） | 记录 `Log.e`，返回 `false`，事务整体回滚 |
| `transactionBatch` 中 `opInsert(null)` / `opUpdate(null, ...)` | 否 | 该操作被静默跳过，其他操作继续，事务仍可返回 `true` |
| `query` 任一种重载查询异常/ SQL 错误 | 否（内部捕获） | 记录 `Log.e`，返回已收集到的结果（通常为空列表） |
| `getWritableDatabase` 本身不抛业务异常 | 可能抛系统异常 | 返回底层 `SQLiteDatabase`，SQL 异常由调用方处理 |

---

## 11. 操作与事务流程图

```mermaid
flowchart TD
    A["调用 transaction 或 transactionBatch"] --> B["mLock.lock 获取可重入锁"]
    B --> C["getWritableDatabase 并 beginTransaction"]
    C --> D{"操作类型或数据是否合法"}
    D -->|"否 或 执行抛异常"| E["记录日志 返回 false"]
    E --> F["endTransaction 回滚未提交事务"]
    F --> G["mLock.unlock"]
    D -->|"是"| H["逐条执行 insert update delete"]
    H --> I{"全部执行是否无异常"}
    I -->|"否"| E
    I -->|"是"| J["setTransactionSuccessful"]
    J --> K["endTransaction 提交 返回 true"]
    K --> L["mLock.unlock"]
```

```mermaid
flowchart TD
    Q["调用 query 参数化重载"] --> L1["mLock.lock"]
    L1 --> Q1["getReadableDatabase"]
    Q1 --> Q2["db.query 绑定 whereArgs 中的 ? 参数"]
    Q2 --> Q3["遍历 Cursor 按列类型转换"]
    Q3 --> Q4["INTEGER 转 Long / FLOAT 转 Double / STRING 转 String / 其他转 String 或 null"]
    Q4 --> Q5["关闭 Cursor 并 mLock.unlock"]
    Q5 --> Q6["返回 List 结果"]
    Q2 -->|"抛出异常"| E1["Log.e 记录查询失败"]
    E1 --> E2["关闭 Cursor 并 mLock.unlock"]
    E2 --> E3["返回已收集结果 通常为空列表"]
```

---

## 12. 已知局限与使用建议

- 没有 `ORDER BY`、`LIMIT`、`OFFSET`、指定列、聚合、分页 API；复杂查询请使用 `getWritableDatabase()`。
- 没有表结构迁移能力，`DB_VERSION` 固定为 `1`，`onUpgrade` 为空；`initTable` 只判断表是否存在，不会新增列或修改列。
- `initTable`、`query(tableName, where)` 直接拼接 SQL 标识符/条件；表名、列名、旧版 `where` 条件不能来自不可信输入；条件值一律使用参数化重载。
- `query` 会吞掉 SQL 异常并返回空列表，排查问题需结合 Logcat 中 `SimpleSQLite` 标签的日志（“建表失败”“事务失败”“批量事务失败”“查询失败”）。
- `transaction` 的 `update` 只使用 `dataList` 第一个元素；`insert` 允许 `dataList` 为 `null` 并返回 `true`；`delete` 的 `dataList` 被忽略。
- `transaction`/`transactionBatch` 忽略 `db.insert`/`db.update` 的返回值，不能检测不抛异常的约束失败。
- `cv` 不支持 `Boolean`、`null` 等类型且静默丢弃；不要用 `cv` 构造包含布尔列或 NULL 值的行。
- `getWritableDatabase()` 不参与内部锁与事务协调，并发使用需自行同步，且不要关闭返回的数据库实例。
- 所有操作同步执行，无异步/线程池封装；读写请放在工作线程，避免主线程 I/O。
- 数据未加密，位于应用私有数据库目录；没有备份、恢复、清理或 TTL 功能。
