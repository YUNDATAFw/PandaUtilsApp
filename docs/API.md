# Registry API 使用指南

> 适用版本：v3.0（磁盘格式 V3/V4）
> 包名：`cn.panda.utils.library.Registry`
> 最低 API：24（Android 7.0）
> 最后更新：2026-10-29

---

## 1. 快速开始

```java
import android.net.Uri;

import cn.panda.utils.library.Registry.Registry;
import cn.panda.utils.library.Registry.RegistrySettings;

RegistrySettings settings = RegistrySettings.defaults()
        .setFlushIntervalMs(5_000)
        .setFlushDirtyThreshold(1)
        .setAutoCompact(true);

Registry registry = Registry.open(
        context,
        Uri.parse("file:///data/data/com.example/files/app.regbin"),
        settings);

try {
    registry.set("user.name", "panda");
    registry.setInt("user.age", 18);

    String name = registry.getString("user.name");
    int age = registry.getInt("user.age");
} finally {
    registry.close();   // save() + 关闭后台线程
}
```

`Registry` 是 **线程安全** 的：读走共享读锁，写走独占写锁。一个进程内建议只打开一个实例指向同一个文件；多实例并发写同一文件不受支持。

---

## 2. 打开与生命周期

```java
public static Registry open(Context context, Uri uri) throws IOException;
public static Registry open(Context context, Uri uri, RegistrySettings settings) throws IOException;
public RegistrySettings settings();
public void save() throws IOException;
public void saveAsync();
public void close();
public boolean isClosed();
public boolean isDirty();
public String getRegistryName();
public int getStorageVersion();
public boolean isRecoveredFromBackup();
public int getMigratedFromVersion();
public MigrationReport getMigrationReport();
public void discardLegacyBackup();
```

| 方法 | 说明 |
|------|------|
| `open` | `file://` 使用 `LocalFileAccess`；`content://` 使用 `ContentFileAccess`（整文件读写，不支持随机访问） |
| `save` | 同步落盘：主文件 + 关系段 + TTL 段 + WAL，并清理 redo；返回时数据已 `fsync` |
| `saveAsync` | 后台单线程保存；不阻塞写锁。关闭或再次保存会等待在途保存 |
| `close` | 先 `save()`，再停止刷盘/compact/TTL 线程并置关闭状态；**关闭后所有读写抛异常** |
| `isDirty` | 是否存在未落盘修改 |
| `getStorageVersion` | 当前主文件版本（3 或 4） |
| `isRecoveredFromBackup` | 本次打开是否从 `.bak` 自动恢复 |
| `getMigratedFromVersion` | 本次打开是否由旧格式迁移；无迁移返回 0 |
| `getMigrationReport` | 迁移统计；无迁移返回 `null` |
| `discardLegacyBackup` | 删除 `<name>.regbin.legacy.bak`（确认迁移无误后再调用） |

自动刷盘由以下设置控制：

| 设置 | 默认值 | 说明 |
|------|--------|------|
| `flushIntervalMs` | `5000` | 定时刷盘间隔；`<= 0` 关闭定时刷盘 |
| `flushDirtyThreshold` | `1` | 脏修改达到阈值触发异步保存；`<= 0` 关闭阈值触发 |
| `autoCompact` | `true` | 数据区膨胀到阈值时自动 compact |
| `compactThreshold` | `0.3f` | 可回收空间比例阈值 |

> `close()` 是必须的。仅依赖后台刷盘仍可能在进程被杀时丢失最近的写入；需要强持久化语义时在关键写入后显式 `save()`。

---

## 3. 基本键值 API

```java
public Object get(String key);
public void set(String key, Object value);
public void delete(String key);
public boolean exists(String key);
public List<String> list();
public List<String> getChildren(String parentKey);
public boolean hasChildren(String parentKey);

public String getString(String key);
public int getInt(String key);
public float getFloat(String key);
public boolean getBoolean(String key);
public byte[] getBytes(String key);
public List<?> getList(String key);
public Map<?, ?> getMap(String key);
public Set<?> getSet(String key);

public void setString(String key, String value);
public void setInt(String key, int value);
public void setLong(String key, long value);
public void setFloat(String key, float value);
public void setDouble(String key, double value);
public void setBoolean(String key, boolean value);
public void setBytes(String key, byte[] value);
public void setList(String key, List<?> value);
public void setMap(String key, Map<?, ?> value);
public void setSet(String key, Set<?> value);
```

行为约定：

- `set(key, null)` 抛 `IllegalArgumentException`。需要“空值”时使用业务哨兵值或删除键。
- `get` 对不存在的 key 返回 `null`；`delete` 对不存在的 key 是 no-op。
- `getInt/getFloat/getBoolean` 对缺失/不可转换值返回 `0/0f/false`，需要区分“缺失”时先用 `exists()`。
- `getLong` 不存在；读取 `long` 用 `((Number) get(key)).longValue()`。
- `list()` 返回当前所有 key 的快照（按名称排序）；修改它不会影响 Registry。
- `getChildren(parentKey)` 返回 `parentKey` 下的 **直接子级名称**（只返回下一段，不返回完整 key）；父级为空时返回空列表。
- `add(className, name, value)` 等价于 `set(className + "." + name, value)`，返回条目 ID。
- `get_by_id` / `exists_by_id` / `delete_by_id` 为兼容旧 API 保留；新代码优先使用 key。

---

## 4. 类型系统

`set` 支持以下运行时类型：

| Java 类型 | 类型 ID | 读回类型 |
|-----------|---------|----------|
| `null` | `NULL` | ⚠️ `set` 不接受 null |
| `Boolean` | `BOOL` | `Boolean` |
| `Byte/Short/Integer` | `INT` | `Integer` |
| `Long` | `INT` | `Long` |
| `Float` | `FLOAT` | `Float` |
| `Double` | `FLOAT` | `Double` |
| `String` | `STRING` | `String` |
| `byte[]` | `BYTES` | `byte[]` |
| `List` | `LIST` | `ArrayList` |
| `Map` | `DICT` | `LinkedHashMap` 或实现内部 map |
| `Set` | `SET` | `LinkedHashSet` |
| `RegistryTuple` / 非 `byte[]` 数组 | `TUPLE` | `RegistryTuple` |
| `RegistryMulti` | `MULTI` | `RegistryMulti` |
| `RegistryDateTime` | `DATETIME` | `RegistryDateTime` |
| `RegistryTimestamp` | `TIMESTAMP` | `RegistryTimestamp` |

未知类型不再静默写成 `NULL`，而是抛 `InvalidTypeError`。这是 v3.0 的破坏性变化之一，见 [MIGRATION_GUIDE.md](MIGRATION_GUIDE.md)。

### 4.1 新增类型

```java
import cn.panda.utils.library.Registry.RegistryDateTime;
import cn.panda.utils.library.Registry.RegistryTimestamp;
import cn.panda.utils.library.Registry.RegistryTuple;
import cn.panda.utils.library.Registry.RegistryMulti;

// DATETIME：内部保存 epoch millis + ISO-8601，不依赖 java.time
registry.set("createdAt", RegistryDateTime.now());
RegistryDateTime created = (RegistryDateTime) registry.get("createdAt");
long millis = created.getEpochMillis();
String iso = created.getIso8601();

// TIMESTAMP：轻量的 int64 epoch millis
registry.set("updatedAt", RegistryTimestamp.now());

// TUPLE：定长异构序列
registry.set("point", RegistryTuple.of(10, 20.5, "label"));

// MULTI：有序、允许重复的多值
registry.set("tags", RegistryMulti.of("a", "b", "a"));
```

`RegistryDateTime.ofEpochMillis(long)` / `ofIso8601(String)` 提供显式构造。模块内 **禁止** 使用 `java.time.*`（`minSdk=24` 且未开启 core library desugaring）。

### 4.2 元组/多值便捷方法

```java
registry.setTuple("point", 10, 20.5, "label");
registry.setMulti("tags", "a", "b", "a");
registry.setMulti("tags2", List.of("x", "y"));
```

---

## 5. 关系 API

```java
public void link(String sourceKey, String targetKey);        // REF，一对一
public void associate(String sourceKey, String targetKey);   // ONEWAY，一对多
public void mutual(String key1, String key2);                // MUTUAL，双向
public void dissociate(String key);                          // 删除该 key 的全部关系
public void dissociateRef(String source);
public void dissociateRef(String source, String target);
public void dissociateOneway(String source);
public void dissociateOneway(String source, String target);
public void dissociateMutual(String key1, String key2);
public RelationManager getRelations();
```

```java
registry.set("order.1001", "created");
registry.set("user.alice", "Alice");

registry.link("order.1001", "user.alice");   // order.1001 -> user.alice
registry.associate("user.alice", "order.1001");
registry.mutual("user.alice", "user.bob");
```

关系语义：

| 类型 | 约束 |
|------|------|
| `REF` | 一个 source 只能指向一个 target；成环/自引用被拒绝 |
| `ONEWAY` | source 可指向多个 target；成环/自引用被拒绝 |
| `MUTUAL` | 无向对；重复添加幂等 |

### ⚠️ `getRelations()` 不是公开变更入口

`getRelations()` 返回 **Registry 内部使用的可变关系对象**，不经过写锁、不产生 redo/WAL、不触发变更事件、不写版本号。仅可用于内部实现或诊断读取。

所有关系变更必须走 `link/associate/mutual/dissociate*`。直接操作 `getRelations()` 会导致：

- 崩溃后关系无法恢复；
- `undo/redo` 与磁盘状态不一致；
- 监听器收不到事件；
- 并发遍历时可能看到中间状态。

如果只需要诊断读取，可在业务层调用 `getRelations().getAllRelations()` 获取一份列表副本；该副本不持有写锁，并发写入时可能只反映某一瞬间的部分状态，不保证强一致。

---

## 6. 事务

```java
public Transaction beginTransaction();

// Transaction
public void set(String key, Object value);
public void delete(String key);
public void add(String className, String name, Object value);
public void commit();
public void rollback();
public void close();          // 未提交则回滚
public boolean isActive();
public List<Op> getOperations();
public Set<String> getTouchedKeys();
```

```java
try (Transaction tx = registry.beginTransaction()) {
    tx.set("account.a", 100);
    tx.set("account.b", 200);
    tx.commit();
}
```

语义：

- 事务内 `set/delete/add` 只写入缓冲区，不立即修改 Registry。
- `commit()` 在写锁内做冲突检测：若某个被触碰的 key 在事务开始后被其他写者修改，抛 `TransactionConflictException`。
- 提交过程中任一写入失败 → 恢复数据、版本号、undo/redo 历史，**整体回滚**。
- 提交成功后，变更事件作为 **一个批次** 在释放写锁后投递一次。
- `rollback()` / `close()` 直接丢弃缓冲区，不会删除事务开始前已存在的 key。
- 事务只覆盖数据写入，不覆盖关系操作；关系变更请单独调用关系 API。

---

## 7. Undo / Redo

```java
public void undo();
public void redo();
public int getUndoCount();
public int getRedoCount();
```

```java
registry.set("name", "v1");
registry.set("name", "v2");
registry.undo();   // name == "v1"
registry.redo();   // name == "v2"
```

- 历史由 `<name>.regbin.wal` 持久化，跨进程保留。
- `undoEnabled=false` 时不记录历史，`undo/redo` 为空操作。
- `maxUndoDepth` 限制历史深度（默认 1000）。
- 到达 `walMaxEntries` 时自动轮转，裁剪最旧历史。
- 事务提交整体作为一个 undo 批次。
- 关系变更同样进入 undo/redo。

---

## 8. TTL

```java
public void setTtl(String key, long durationMs);
public long getTtl(String key);              // 剩余毫秒；无 TTL=-1，已过期=0
public long getTtlExpireAt(String key);      // 绝对 epoch millis；无 TTL=-1
public boolean hasTtl(String key);
public boolean clearTtl(String key);
public int purgeExpiredTtl();
public int getTtlCount();
```

```java
registry.set("session.token", "abc");
registry.setTtl("session.token", 30 * 60 * 1000L);

long remaining = registry.getTtl("session.token");
```

行为：

- `durationMs` 必须 `> 0`，且 key 必须已存在。
- 后台单线程最小堆调度，到期调用正常 `delete()`：级联关系、redo、TTL 元数据、变更事件都会生效。
- 关闭后台清理（`setTtlCleanupEnabled(false)`）后，过期键不会自动删除，可手动调用 `purgeExpiredTtl()`。
- 首次写 TTL 时文件升级为 V4；此后即使清空 TTL 也不会回退 V3。
- TTL 元数据持久化在 V4 扩展段；V3 文件仍可正常读写。
- `delete(key)` 会同步移除该 key 的 TTL。

---

## 9. Schema 校验（可选）

```java
public SchemaRegistry.Mode getSchemaMode();
public void setSchemaMode(SchemaRegistry.Mode mode);
public SchemaRegistry getSchemaRegistry();
public void setSchemaRegistry(SchemaRegistry schemaRegistry);
public List<SchemaRegistry.Violation> getLastSchemaViolations();
public List<SchemaRegistry.Violation> checkSchema();
```

```java
@Schema("user.")
public class UserSchema {
    @Schema.Field(type = Serializer.INT, required = true, min = 0, max = 150)
    int age;

    @Schema.Field(type = Serializer.STRING, allowed = {"admin", "user"})
    String role;
}

SchemaRegistry schema = new SchemaRegistry().register(UserSchema.class);

RegistrySettings settings = RegistrySettings.defaults()
        .setSchemaRegistry(schema)
        .setSchemaMode(SchemaRegistry.Mode.STRICT);

Registry registry = Registry.open(context, uri, settings);
```

模式：

| 模式 | 行为 |
|------|------|
| `OFF`（默认） | 不校验，行为与升级前完全一致 |
| `LENIENT` | 写入成功，违规记录到 `getLastSchemaViolations()` |
| `STRICT` | 写入前抛 `SchemaViolationException`，数据/redo/undo 均不变 |

支持的规则：类型、必填、枚举、数值区间。Schema 只拦截写入路径（`set/add/事务提交/retype`）；undo/redo、快照恢复和旧格式迁移不校验，以保证历史数据可回放。

---

## 10. 变更监听

```java
public void addChangeListener(ChangeListener listener);
public void addChangeListener(String keyPrefix, ChangeListener listener);
public boolean removeChangeListener(ChangeListener listener);
public int getChangeListenerCount();

public interface ChangeListener {
    void onChange(RegistryEvent event);
    default void onBatch(List<RegistryEvent> events) { ... }
}
```

```java
registry.addChangeListener("user.", new ChangeListener() {
    @Override
    public void onChange(RegistryEvent event) {
        // event.getType(): SET / DELETE / LINK / ASSOCIATE / MUTUAL / UNLINK
        // event.getKey() / getOldValue() / getNewValue()
        // event.getSeq() / getTxId() / getTimestamp()
    }

    @Override
    public void onBatch(List<RegistryEvent> events) {
        runOnUiThread(() -> refresh(events));
    }
});
```

投递规则：

- 写锁内收集，**释放写锁后** 回调，回调里可以安全调用 Registry 读写 API。
- 单次写操作内的事件合并成一次 `onBatch`；默认 `onBatch` 转调 `onChange`。
- 事务提交只投递一次批次；失败回滚丢弃整批。
- 回调抛异常只记录日志，不影响已完成的写入。
- 事件中的 `oldValue/newValue` 是解码后的 Java 值；关系事件中 `key` 是 source，`newValue` 是 target。
- 回调在写线程上同步执行，避免在回调里做重 IO；需要异步时自行切线程。

---

## 11. 指标

```java
public RegistryMetrics.Snapshot getMetrics();
public void resetMetrics();
```

`RegistryMetrics` 零第三方依赖，只统计 **最外层操作**：

- 读/写次数、memtable 命中/磁盘读/未命中、命中率；
- 读/写 P50/P99/max（固定桶直方图，微秒）；
- compact 次数/总耗时/max/最近耗时；
- 主文件/redo/WAL 大小、key 数、undo/redo 深度、存储版本。

```java
RegistryMetrics.Snapshot m = registry.getMetrics();
long p99 = m.getReadLatencyP99Micros();
double hitRate = m.getHitRate();
long fileBytes = m.getFileSizeBytes();
```

`getMetrics()` 自身不计数；失败的写入不计数。

Micrometer 适配层为 `compileOnly`，接入方需要自行提供 `micrometer-core`：

```java
import io.micrometer.core.instrument.MeterRegistry;

RegistryMetricsMicrometer.bind(meterRegistry, registry);
// 默认前缀 panda.registry，tag: registry=<name>
```

共注册 23 个 gauge：`reads`、`reads.memtable.hit`、`reads.disk`、`reads.not.found`、`reads.hit.rate`、`writes`、读写 P50/P99/max、`compact.count/total/max/last`、`file.size`、`redo.size`、`wal.size`、`keys`、`undo.depth`、`redo.depth`、`storage.version`。

---

## 12. 导入 / 导出

### 12.1 导出

```java
public RegistryExporter(Registry registry);
public String exportJson();
public String exportJson(String prefix);
public void exportJson(Writer out) throws IOException;
public void exportJson(String prefix, Writer out) throws IOException;
public void exportJson(String prefix, OutputStream out) throws IOException;
```

```java
RegistryExporter exporter = new RegistryExporter(registry);

String all = exporter.exportJson();
String users = exporter.exportJson("user.");

try (OutputStream out = new FileOutputStream(file)) {
    exporter.exportJson(null, out);   // UTF-8
}
```

JSON 结构：

```json
{
  "format": "panda-utils/registry-export",
  "formatVersion": 1,
  "registry": "app",
  "exportedAt": 1730000000000,
  "storageVersion": 4,
  "keyCount": 3,
  "entries": [
    {"key": "name", "type": "string", "value": "panda"},
    {"key": "blob", "type": "bytes", "encoding": "base64", "value": "AAEC"},
    {"key": "session", "type": "dict", "ttl": 60000, "encoding": "base64", "value": "..."}
  ],
  "relations": [
    {"source": "a", "target": "b", "type": "ref"}
  ]
}
```

- 标量 `null/bool/int/string` 直接输出为 JSON 值；其他类型输出原始 MsgPack payload 的 Base64，保证字节级可逆。
- `ttl` 是 **剩余毫秒**，导入时按当前时间重新计算绝对过期时间。
- 前缀导出只包含匹配 key，以及两端都在导出集合内的关系。
- `storageVersion` 仅作提示，导入端不依赖它。
- 导出是某个时刻的一致性快照，不会阻塞普通读写。

### 12.2 导入

```java
public RegistryImporter(Registry registry);
public Result importJson(String json, Mode mode);
public Result importJson(Reader reader, Mode mode) throws IOException;
public Result importJson(InputStream input, Mode mode) throws IOException;

public enum Mode { REPLACE, SKIP, MERGE }
```

| 模式 | 同 key 行为 | 未出现在文件中的 key |
|------|-------------|----------------------|
| `REPLACE` | 覆盖为新值，允许类型变化 | 保留 |
| `SKIP` | 保留原值与原 TTL，只写新 key | 保留 |
| `MERGE` | 同类型集合合并：LIST/TUPLE/MULTI 追加、SET 并集、DICT 浅合并；类型不同则按 REPLACE | 保留 |

```java
RegistryImporter importer = new RegistryImporter(registry);
RegistryImporter.Result result = importer.importJson(json, RegistryImporter.Mode.MERGE);

int inserted = result.getInserted();
int updated = result.getUpdated();
int merged = result.getMerged();
int skipped = result.getSkipped();
```

导入语义：

- 整个导入在一个事务/写锁临界区内完成，失败 **全部回滚**（数据、TTL、关系、undo/redo 历史）。
- 关系采用 best-effort：端点缺失或冲突的关系会被丢弃并计数，不影响其余数据。
- `Result` 提供 `inserted/updated/merged/skipped/written/ttlApplied/ttlCleared/relationsImported/relationsDropped`。
- 格式错误抛 `ImportFormatException`；值无法解码抛 `InvalidTypeError`。

---

## 13. 快照

```java
public SnapshotManager(Registry registry);
public SnapshotInfo createSnapshot(String tag);              // 默认保留 5 份
public SnapshotInfo createSnapshot(String tag, int keepN);
public SnapshotInfo restoreSnapshot(String tag);
public List<SnapshotInfo> listSnapshots();
public int pruneSnapshots(int keepN);
public boolean deleteSnapshot(String tag);
```

```java
SnapshotManager snapshots = new SnapshotManager(registry);
SnapshotManager.SnapshotInfo info = snapshots.createSnapshot("before-upgrade");

// 恢复前必须关闭 Registry
registry.close();
snapshots.restoreSnapshot("before-upgrade");

// 重新打开
registry = Registry.open(context, uri, settings);
```

命名与位置：快照与主文件位于 **同一目录**，采用平铺命名（`ContentFileAccess` 不支持嵌套目录 URI）：

```text
<registryName>.snapshot.<tag>.regbin
<registryName>.snapshot.<tag>.redo
<registryName>.snapshot.<tag>.wal
<registryName>.snapshot.<tag>.manifest.json
```

- `tag` 只允许 `[A-Za-z0-9._-]`，长度 1–64，不能包含路径分隔符或 `..`。
- `createSnapshot` 会在写锁临界区先 `save()`，再复制主文件/redo/WAL，最后写 manifest（含每个文件的 size + CRC32）。
- 恢复要求 Registry 已关闭；先复制到 `.restore.tmp` 并校验 CRC，再原子替换，旧文件保留为 `.restore.bak`。
- 快照中不存在的 redo/WAL 会在恢复时移除，避免旧日志污染。
- `keepN <= 0` 不自动轮转；默认保留最新 5 份。
- 失败抛 `SnapshotException`，包含 `tag` 和操作名。

---

## 14. 设置项一览

`RegistrySettings` 使用链式 setter：

```java
RegistrySettings settings = RegistrySettings.defaults()
        .setUndoEnabled(true)
        .setMaxUndoDepth(1000)
        .setAutoCompact(true)
        .setCompactThreshold(0.3f)
        .setWalMaxEntries(1000)
        .setCompressThreshold(64)
        .setMaxRefDepth(10)
        .setFlushIntervalMs(5000)
        .setFlushDirtyThreshold(1)
        .setRedoLogEnabled(true)
        .setRedoCompactThreshold(4096)
        .setSchemaMode(SchemaRegistry.Mode.OFF)
        .setTtlCleanupEnabled(true)
        .setUpgradeLegacyOnOpen(true)
        .setKeepLegacyBackup(true);
```

| 设置 | 默认值 | 说明 |
|------|--------|------|
| `undoEnabled` | `true` | 是否记录 undo 历史 |
| `maxUndoDepth` | `1000` | undo 最大深度 |
| `autoCompact` | `true` | 自动 compact |
| `compactThreshold` | `0.3f` | 可回收比例阈值 |
| `walMaxEntries` | `1000` | WAL 条目上限，超过后轮转 |
| `compressThreshold` | `64` | 数据段压缩阈值（字节），`<=0` 表示不压缩 |
| `maxRefDepth` | `10` | REF 链最大深度 |
| `flushIntervalMs` | `5000` | 定时刷盘间隔 |
| `flushDirtyThreshold` | `1` | 脏修改触发异步保存的阈值 |
| `redoLogEnabled` | `true` | 是否启用 redo 崩溃恢复 |
| `redoCompactThreshold` | `4096` | redo 记录数超过后去重压缩 |
| `schemaMode` | `OFF` | Schema 校验模式 |
| `ttlCleanupEnabled` | `true` | 后台 TTL 清理 |
| `upgradeLegacyOnOpen` | `true` | 打开 V1/V2 时自动迁移 |
| `keepLegacyBackup` | `true` | 迁移前保留 `.legacy.bak` |
| `encryptionKey` | `null` | 未实现；非 null 直接抛 `UnsupportedOperationException` |

---

## 15. 异常

所有 Registry 异常继承 `RegistryException`（运行时异常）：

| 异常 | 场景 |
|------|------|
| `KeyNotFoundException` | 内部按 key 查找失败；公开 API 多数转换为 `null`/no-op |
| `IdNotFoundException` | 按 ID 查找失败 |
| `InvalidTypeError` | 不支持的类型 / 序列化失败 |
| `TypeMismatchException` | 访问器类型不匹配 |
| `FileCorruptedException` | 文件结构、CRC、截断 |
| `MagicMismatchException` | magic 不匹配 |
| `VersionMismatchException` | 版本不支持或禁止迁移 |
| `RelationConflictException` | 关系冲突 |
| `CircularReferenceException` | 关系成环/自引用 |
| `DanglingReferenceException` | 关系端点缺失 |
| `MaxDepthExceededException` | REF 链过深 |
| `InvalidOperationException` | 非法操作（如直接写 ref target） |
| `TransactionConflictException` | 事务提交冲突 |
| `TransactionNotActiveException` | 事务已结束仍操作 |
| `NothingToUndoException` / `NothingToRedoException` | 历史为空（`undo/redo` 内部吞掉） |
| `SchemaViolationException` | STRICT Schema 拒绝写入 |
| `ImportFormatException` | 导入 JSON 格式错误 |
| `SnapshotException` | 快照创建/恢复失败 |
| `MaxUndoDepthExceededException` | 历史超过限制 |

`IOException` 用于底层文件读写。

---

## 16. 调优建议

| 场景 | 建议 |
|------|------|
| 普通配置/缓存 | 默认设置即可；关键写入后 `save()` |
| 高频写、可容忍秒级丢失 | 保持 `flushIntervalMs=5000`、`flushDirtyThreshold=1` |
| 极高写入吞吐 | 增大 `flushDirtyThreshold` 与 `walMaxEntries`，关闭 `undoEnabled` |
| 磁盘紧张 | 降低 `walMaxEntries`、`maxUndoDepth`；定期 `compact()`；用 `SnapshotManager` 轮转 |
| 大 value | 提高 `compressThreshold` 或设为 `0` 关闭压缩；压缩对随机小值收益低 |
| TTL 大量键 | 保持 `ttlCleanupEnabled=true`；避免极短 TTL 造成频繁删除事件 |
| 关系密集 | 避免深层 REF 链；用 `ONEWAY` 替代可减少冲突 |
| 需要崩溃恢复 | 不要关闭 `redoLogEnabled`；`save()` 会 checkpoint 并清理 redo |

更多迁移与兼容性说明见 [MIGRATION_GUIDE.md](MIGRATION_GUIDE.md)，磁盘字节布局见 [FORMAT_V3.md](FORMAT_V3.md)。
