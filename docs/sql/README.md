# Sql 模块使用文档

> 模块路径：`app/pandaLibrary/src/main/java/cn/panda/utils/library/Sql/`
> 包名：`cn.panda.utils.library.Sql`
> 最低 API：24（Android 7.0）
> 依赖：仅 Android SDK（`android.database.*`、`android.content.*`、`android.util.Log`、`org.json.*`），无需额外依赖
> 最后更新：2026-12-28

---

## 1. 模块定位

`Sql` 模块提供两个轻量级本地存储工具，二者共用同一个 SQLite 数据库文件 `easy_db`（版本 `1`，位于应用私有 `databases/` 目录）：

| 工具 | 源码文件 | 定位 |
| --- | --- | --- |
| `SimpleSQLite` | `SimpleSQLite.java` | 面向关系表的极简 SQLite 封装：动态建表、`ContentValues` 写入、单方法事务、多操作原子批量、参数化查询 |
| `KeyValueStore` | `KeyValueStore.java` | 基于 `SimpleSQLite` 的强类型键值存储：按表名隔离、自动建表、类型编码、严格/宽松读取、统一错误码与原子覆盖写 |

两个类都采用同步 API，调用线程直接执行数据库 I/O，不提供异步回调、线程池或关闭/释放方法。

---

## 2. 文档快速入口

| 文档 | 覆盖内容 |
| --- | --- |
| [SimpleSQLite 使用指南](./SimpleSQLite.md) | 单例与数据库信息、字段类型常量、建表与表存在性判断、`cv` 快捷构建、`transaction`、`transactionBatch`（`OpType`/`Operation`/`opInsert`/`opUpdate`/`opDelete`）、`query` 两种重载与防注入、`getWritableDatabase`、线程安全与异常行为、Java/Kotlin 示例 |
| [KeyValueStore 使用指南](./KeyValueStore.md) | `get(context)` 与 `get(context, tableName)`、单例缓存与表隔离、`k/v/t` 表结构、`Type` 枚举与编码、`put`/`putList` 全部重载、`getXxx`/`optXxx`、JSON 与 List、`contains`/`remove`/`clear`/`keys`/`all`/`getType`/`get(String)`、`ErrorCode`/`KVException`、并发与原子写入、Java/Kotlin 示例 |

---

## 3. 功能对比

| 对比维度 | SimpleSQLite | KeyValueStore |
| --- | --- | --- |
| 数据模型 | 自定义关系表（任意列名、列数、类型） | 键值表，固定三列 `k TEXT`、`v TEXT`、`t INT` |
| 表管理 | `initTable(tableName, fields)` 手动建表；`isTableExist` 查询 | 首次获取实例时自动建表；支持默认表 `kv_store` 与自定义表名 |
| 数据写入 | 传入 `ContentValues`，由 `transaction("insert"/"update"/"delete", ...)` 或 `transactionBatch` 执行 | `put` 重载（String/int/long/float/double/boolean/JSONObject/JSONArray）与 `putList` |
| 更新语义 | 原生 `insert`/`update`/`delete`，按 `whereClause` 匹配 | 按 key 覆盖：同一事务内先删除 `k = ?` 再插入新行 |
| 数据读取 | `query` 返回 `List<Map<String, Object>>`，列值按 Cursor 类型映射为 `Long`/`Double`/`String`/`null` | 严格读取 `getXxx` 返回强类型或抛 `KVException`；`optXxx` 失败返回默认值；`get(String)` 按存储类型动态返回 |
| 事务能力 | `transaction` 单类操作事务；`transactionBatch` 多种操作原子批量 | 单 key 写入/删除/清空内部使用简单事务；没有跨 key 批量事务 API |
| 查询能力 | 条件查询；参数化版本防注入；无排序、分页、指定列、聚合 API | 仅按 key 精确查询、遍历 `keys()`/`all()`；无范围查询、排序、分页 |
| 错误处理 | 大多数异常在内部捕获并记录日志，通过 `boolean` 或空列表体现 | 抛出非受检异常 `KVException`，携带 `ErrorCode`、错误码数字与 key |
| 类型系统 | SQLite 动态类型，读取时按值映射 | 写入时记录 `Type` 枚举编码，读取时校验类型；不做隐式数值转换 |
| 实例模型 | 全局单例（`SimpleSQLite.get(context)`） | 按 `tableName` 做静态缓存的实例（`ConcurrentHashMap`），每种表名一个实例 |
| 线程安全 | 内置 `ReentrantLock` 串行化所有内置方法；`getWritableDatabase()` 不持锁 | 自身无锁，依赖 `SimpleSQLite` 的锁与事务保证单次操作线程安全 |
| 异步支持 | 无，全部同步调用 | 无，全部同步调用 |
| 数据库迁移 | `DB_VERSION = 1`，`onUpgrade` 为空实现，无迁移能力 | 无独立版本管理，复用 `easy_db` 版本 1 |
| 适用场景 | 结构化业务表、多字段记录、条件查询、需要把多条操作放在同一事务 | 配置项、用户偏好、小型缓存、按 key 读写的强类型数据、需要明确错误码的场景 |

---

## 4. 选型建议

- 数据具有多列结构、需要按非主键字段筛选、需要一次事务批量增删改：选 `SimpleSQLite`。
- 只是按唯一 key 存取少量强类型值（字符串、数字、布尔、JSON、字符串列表），希望自动建表并区分“键不存在 / 类型不匹配 / 值为空 / 解析失败”：选 `KeyValueStore`。
- 需要把多个 key 的更新合并为一个原子事务：`KeyValueStore` 没有该 API，可改用 `SimpleSQLite` 对同一张 KV 表使用 `transactionBatch`，或直接使用下层 SQLite 并自行控制。
- 需要排序、分页、指定列、聚合统计或大数据量遍历：两个工具都没有直接封装，应通过 `SimpleSQLite.getWritableDatabase()` 手写 SQL（注意并发与事务管理），或考虑其他专用组件。
- 需要数据库结构升级迁移：两个工具当前都没有迁移实现（`DB_VERSION` 固定为 `1`，`onUpgrade` 为空）。升级表结构需要自行通过 `getWritableDatabase()` 执行 DDL，并评估对已有数据的影响。
- 需要 TTL 过期、加密、跨进程访问、异步写入：模块当前均不支持。

---

## 5. 架构与关系图

```mermaid
flowchart TD
    App["业务代码"] --> SS["SimpleSQLite 单例"]
    App --> KV["KeyValueStore 实例"]
    KV --> Cache["sInstances 缓存 每个表名一个实例"]
    KV -->|"内部持有并复用"| SS
    KV -->|"自动创建 k v t 三列表"| SS
    SS --> Helper["DBHelper 继承 SQLiteOpenHelper"]
    Helper --> DB["应用私有数据库 easy_db 版本 1"]
    SS --> Lock["ReentrantLock 串行化内置数据库操作"]
```

关系说明：

- `KeyValueStore.get(context, tableName)` 内部调用 `SimpleSQLite.get(context)`，所以两个工具读写的是同一个 `easy_db` 数据库，并共享同一把 `ReentrantLock`。
- `KeyValueStore` 的每个表名对应一个进程级实例，实例只缓存表名与 `SimpleSQLite` 引用，不缓存数据。
- `KeyValueStore` 自动创建的表没有主键、唯一约束和索引，依赖 `SimpleSQLite` 的事务串行化来保证单 key 覆盖写的原子性。

---

## 6. 共同约束与注意事项

1. **数据库信息固定**：数据库名 `easy_db`、版本 `1`，没有修改数据库名、版本或路径的公开 API；卸载应用或清除应用数据会删除数据库。
2. **同步执行**：所有读写都在调用线程同步执行。主线程调用可能触发磁盘 I/O，建议在后台线程执行；模块不提供异步封装。
3. **表名校验有限**：两个工具都会把表名直接用于 SQL（`SimpleSQLite` 的 `initTable`、`KeyValueStore` 的查询与写入）。表名只适合字母、数字、下划线组成的固定标识符，不要拼接用户输入。
4. **异常与返回值风格不同**：`SimpleSQLite` 以 `boolean` 返回和日志为主，`KeyValueStore` 以 `KVException` 为主；混用时注意 `SimpleSQLite.query` 会吞掉查询异常并返回空列表。
5. **表名冲突**：不要用 `SimpleSQLite` 给 `kv_store` 或其他 `KeyValueStore` 表名创建结构不同的表；`KeyValueStore` 假定目标表已有 `k`/`v`/`t` 三列。
6. **无生命周期管理**：两个工具都缓存静态实例，未提供 `close()`/`release()`，进程存活期间持续复用。
7. **无加密、无 TTL、无迁移**：数据以明文 SQLite 文件保存在应用私有目录，依赖系统沙箱隔离；未实现过期清理和版本升级逻辑。

---

## 7. 最小示例入口

Kotlin 快速体验两个工具：

```kotlin
// SimpleSQLite：结构化表
val db = SimpleSQLite.get(context)
db.initTable("users", arrayOf(
    arrayOf("id", SimpleSQLite.ID),
    arrayOf("name", SimpleSQLite.TEXT),
    arrayOf("age", SimpleSQLite.INT)
))
db.transaction("users", "insert", listOf(db.cv("name", "张三", "age", 25)), null)
val rows = db.query("users", "age > ?", "18")

// KeyValueStore：键值表
val store = KeyValueStore.get(context)
store.put("username", "panda")
store.put("age", 18)
val name = store.optString("username", "匿名")
val age = store.optInt("age", 0)
```

完整方法签名、行为细节与 Java 示例见 [SimpleSQLite.md](./SimpleSQLite.md) 和 [KeyValueStore.md](./KeyValueStore.md)。
