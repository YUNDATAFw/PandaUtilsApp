# Registry 设计文档

> 模块：`app/pandaLibrary/src/main/java/cn/panda/utils/library/Registry/`
> 版本：v3.0（Phase 3 完成）
> 最后更新：2026-10-29

---

## 1. 目标与非目标

### 1.1 目标

- **不丢数据**：写入先落 redo，异常/崩溃后可重放；保存使用临时文件 + `fsync` + 原子替换。
- **可检测损坏**：magic、版本、偏移、长度、关系/TTL 段结构、整文件 CRC32。
- **ACID 事务**：冲突检测、提交内失败整体回滚、事务级事件批次。
- **并发安全**：读写锁保护内存与文件状态；事件锁外投递。
- **完整类型**：`DATETIME/TIMESTAMP/TUPLE/MULTI` 可往返；未知类型 fail-fast。
- **可选能力**：Schema、TTL、变更监听、指标、导入导出、快照。
- **嵌入式友好**：零第三方运行时依赖，`minSdk=24`，模块内不使用 `java.time` / `java.nio.file`。

### 1.2 非目标

- 多进程/多实例同时写同一文件。
- 分布式复制、Raft、集群。
- 内置加密（保留 `FileAccess` 装饰器扩展点）。
- 随机访问 SAF 文件（`ContentFileAccess` 仅支持整文件读写）。
- JSON Schema 全量支持（仅类型/必填/枚举/区间）。

---

## 2. 模块分层

```text
+-----------------------------------------------------------+
| 应用层：get/set/add/关系/事务/TTL/Schema/监听/导入导出/快照 |
+-----------------------------------------------------------+
| Registry（门面）                                           |
|  - ReentrantReadWriteLock                                 |
|  - memtable / keyVersions / 事件作用域                     |
|  - undo/redo、TTL 调度、Schema 校验、指标                   |
+-----------------------------------------------------------+
| 存储与编码层                                               |
|  FileBackend | RedoLog | WALBackend | IndexTable | IdManager|
|  RelationCodec | TtlManager | Compressor | LegacyMigrator  |
+-----------------------------------------------------------+
| 文件抽象层                                                 |
|  FileAccess                                                |
|   ├─ LocalFileAccess（随机/整文件、fsync、rename）          |
|   └─ ContentFileAccess（SAF，整文件 + tmp/rename）          |
+-----------------------------------------------------------+
```

对外主要类型：

| 类型 | 职责 |
|------|------|
| `Registry` | 唯一门面；所有公开读写与生命周期 |
| `RegistrySettings` | 全部可调参数，链式配置 |
| `FileBackend` | V3/V4 主文件读写、索引、数据区、compact、CRC |
| `RedoLog` | 写前日志、重放、checkpoint/去重 |
| `WALBackend` | undo/redo 历史持久化 |
| `UndoManager` | 内存历史栈 + WAL 同步 |
| `IndexTable` | key ↔ ID ↔ (offset,length,type) 索引 |
| `IdManager` | ID 分配/回收位图 |
| `RelationManager` | 内存关系索引 |
| `RelationCodec` | 关系段字节编码 |
| `TtlManager` | 最小堆 + 后台调度 + V4 元数据 |
| `SchemaRegistry` | 注解规则 + 校验 |
| `RegistryMetrics` | 零依赖指标快照 |
| `RegistryExporter/Importer` | JSON 导入导出 |
| `SnapshotManager` | 主文件/redo/WAL 快照与恢复 |
| `LegacyFormatMigrator` | V1/V2 → V3 一次性迁移 |

---

## 3. 内存模型

```text
memtable:   ConcurrentHashMap<String, Object>   最近读取/写入的值缓存
indexTable: 有序索引（name -> IndexEntry(id,typeId,offset,length)）
dataBuffer: 追加写的数据区（内存映射磁盘布局）
idManager:  位图 + nextId
relations:  refIndex / onewayIndex / mutualIndex
ttl:        key -> expireAt(epoch millis) + 最小堆
undo/redo:  旧值/新值快照栈（与 WAL 同步）
keyVersions: key -> 最近修改版本，用于事务冲突检测
```

设计要点：

- 数据区采用 **追加写**：`set` 覆盖已有 key 时写入新 value，索引指向新位置；旧位置成为可回收空洞。
- compact 重建数据区并丢弃空洞，但 **保留 ID**，因此 `get_by_id` 在 compact 前后稳定。
- `memtable` 只缓存非 null 值；迁移产生的 NULL 占位条目每次读都回落到索引。
- 索引与数据区在 `FileBackend` 的锁内维护；Registry 的读写锁负责更高层的原子性与事件顺序。

---

## 4. 并发模型

### 4.1 锁

- 每个 `Registry` 实例持有一把 `ReentrantReadWriteLock`。
- 读路径：`readValue()` 获取读锁，查 memtable → 索引 → 数据区 → 解码。
- 写路径：`writeOp()` 获取写锁，完成 redo → 内存/索引 → WAL → 事件收集。
- `FileBackend` 内部另有对象锁，保护数据区扩容、索引替换与 compact 切换。
- 后台保存/compact/TTL 线程通过 `FileBackend` 的稳定文件机制与主写路径协调。

### 4.2 为什么事件锁外投递

如果监听器在写锁内被调用：

- 监听器读取 Registry → 读锁与写锁重入/升级，可能死锁；
- 监听器做耗时操作 → 阻塞所有写入；
- 监听器抛异常 → 可能中断已提交的写入。

因此采用：

```text
写锁内：修改数据 + 收集 RegistryEvent 到线程本地作用域
释放写锁
锁外：按批次调用 ChangeListener.onBatch(events)
```

事件作用域支持嵌套：

- 单次 `set/delete/link/...` 产生一个批次。
- 事务提交把所有内层事件合并为一个批次，提交成功才投递。
- 失败回滚调用 `endEventScope()` 并丢弃整批。
- 关系级联（如删除 key）产生的事件合并到同一批次。

### 4.3 保存与快照的互斥

- `save()` 在写锁内序列化主文件，避免读到半更新状态。
- `saveAsync()` 在后台线程执行，但通过“稳定文件”机制阻止快照复制期间的新保存。
- `SnapshotManager.createSnapshot()` 调用 `runExclusiveSnapshotTask`：先 `save()`，再复制主文件/redo/WAL；期间异步保存被阻塞，保证快照文件彼此一致。

---

## 5. 写路径

以 `set(key, value)` 为例：

```text
1. checkClosed()
2. validateKey(key)
3. 拒绝 null / 未知类型
4. 拒绝直接写 ref target（关系目标由关系 API 管理）
5. Schema 校验（STRICT 失败在此终止，不产生副作用）
6. Serializer.serialize(value)
7. RedoLog.appendUpsert(key, typeId, payload) + fsync
8. UndoManager 记录旧值（undo 历史）
9. 更新索引/数据区（新增或覆盖）
10. 更新 memtable、keyVersions
11. 生成 RegistryEvent.SET
12. 必要时 compact / WAL 轮转
13. 达到刷盘条件则 saveAsync()
14. 释放写锁后投递事件
```

关键顺序：**redo 先于内存修改**。如果 redo 写入失败，内存不变；如果 redo 成功但后续失败，重启时重放仍能恢复该写入。覆盖写时，旧值在 WAL 中保留，用于 undo。

删除路径额外执行：

- 级联移除该 key 作为 source/target 的所有关系；
- 移除 TTL 元数据；
- 追加 redo delete；
- 生成 `DELETE` 事件。

### 5.1 读路径

```text
1. checkClosed()
2. memtable 命中 → 直接返回（记 hit）
3. 索引查找 → 未命中返回 null（记 not found）
4. 读取数据区（按索引 offset/length，必要时解压）
5. 按 typeId 解码（SET/TUPLE/MULTI/DATETIME/TIMESTAMP 还原）
6. 写入 memtable（非 null）
```

读操作在最外层 `readValue()` 记录延迟与计数；内部嵌套调用不重复计数。

---

## 6. 持久化

### 6.1 主文件保存

```text
1. 写锁内生成完整字节数组 serializeToBytes()
   - header + id section + index + data(+压缩) + relations + [TTL]
   - CRC32 全文件（CRC 字段按 0）
2. 写 <name>.regbin.tmp 并 fsync
3. 若存在旧主文件：先复制/重命名为 <name>.regbin.bak
4. rename(.tmp -> .regbin)，必要时 copy+delete 兜底
5. 通知 RedoLog clearUpTo(seq) → 重写 redo
6. 持久化 WAL（undo 历史）
```

保存是 **全量生成**，不做原地 patch；因此保存期间的崩溃最多留下 `.tmp`/`.bak`，不会产生半新半旧的主文件。

### 6.2 自动保存

- `flushIntervalMs` 定时触发 `saveAsync()`。
- `flushDirtyThreshold` 控制脏修改累计达到多少条触发异步保存。
- `close()` 会等待在途保存并做最后一次同步保存。

### 6.3 加载与恢复

```text
1. 读取主文件
2. 校验 magic/version/header/偏移/索引/关系/TTL/CRC
3. 若失败：尝试 <name>.regbin.bak
   - 备份可用 → 恢复并标记 isRecoveredFromBackup()
   - 备份不可用 → 损坏文件隔离为 .corrupt，抛原异常
4. 打开 RedoLog，重放未 checkpoint 的记录
5. 重建关系、TTL 与 undo/redo
```

redo 重放是幂等的：UPsert/Delete/Relations/TTL 元数据均可用当前状态覆盖。尾部半条记录会被截断并重写有效前缀。

---

## 7. redo 与 WAL 的分工

| 维度 | redo（`.redo`） | WAL（`.wal`） |
|------|------------------|----------------|
| 目的 | 崩溃恢复 | undo/redo 历史 |
| 内容 | 新值/删除/关系/TTL + 事务批次 | 旧值/旧关系 |
| 写入时机 | 修改内存前 | 修改内存时 |
| 清理 | `save()` checkpoint 后 `clearUpTo` | 轮转/深度限制 |
| 重放 | 启动时顺序应用 | 用户 `undo/redo` |
| CRC | 每条记录 | 无逐条 CRC，整文件重写 |

redo 事务记录：

- 事务内所有数据操作缓冲，提交时写一条 `TX` 记录。
- 重放时整批应用，保证事务原子性。
- 去重压缩按 key 保留最后一条，关系/TTL 各保留最后一条；`TX` 先摊平再压缩。

WAL 轮转：

- 条目数达到 `walMaxEntries` 时裁剪最旧历史。
- `redo` 栈也受限制，避免无限增长。
- `compactWal()` 在文档中标注为内部维护操作，不建议业务直接调用。

---

## 8. Compact

触发条件：

- 数据区可回收空间比例 ≥ `compactThreshold` 且 `autoCompact=true`；
- 显式 `registry.compact()`；
- 快照创建时主文件尚未落盘。

流程：

```text
1. 在写锁/FileBackend 锁内确定存活索引项
2. 新建数据区，只复制存活 value
3. 重建索引 offset/length（保留 ID/type/name）
4. 追加关系段/TTL 段
5. 写临时文件 + fsync + 原子替换
6. 清理 redo checkpoint
```

后台 compact：

- 单线程执行器，避免并发 compact。
- compact 期间的新写入继续追加到旧数据区；切换时按 generation 校验目标是否已变化。
- `saveAsync` 与后台 compact 不会同时写主文件。

---

## 9. 关系设计

关系不存进数据段，而是独立关系段：

- `REF`：`source -> target`，一对一。
- `ONEWAY`：`source -> target`，一对多。
- `MUTUAL`：无向对，内部按字典序规范化为 `(min,max)`。

约束：

- 端点必须存在；
- 拒绝自引用；
- 拒绝成环（`CycleDetector`，REF/ONEWAY/MUTUAL 分别检查）；
- 同一 source 的 REF 只能有一个目标；
- 删除 key 级联删除相关关系；
- 关系段按 `(type,source,target)` 排序，保证编码稳定。

`RelationManager` 是 **内部可变对象**。公开的 `Registry.getRelations()` 仅为兼容/诊断保留，不作为变更入口；所有变更必须走 `link/associate/mutual/dissociate*`，否则 redo/WAL/事件/版本号都会失配。

---

## 10. TTL 设计

- 元数据：`key -> expireAt`，绝对 epoch millis。
- 内存：HashMap + 最小堆，按到期时间排序。
- 调度：全局单线程 `ScheduledExecutorService`，每个 Registry 只挂一个最近到期任务，不轮询。
- 过期：回调 `Registry.purgeExpiredTtl()`，走正常 `delete()`，因此级联关系、redo、TTL 清理、事件全部生效。
- 持久化：V4 文件末尾扩展段；无 TTL 保持 V3。
- 时钟：`System.currentTimeMillis()`，不使用 `java.time`。
- 并发：`TtlManager` 内部锁保护 map/heap；过期任务与用户删除通过 Registry 写锁串行化。

边界：

- `setTtl` 要求 key 已存在且 duration > 0。
- 运行时修改 TTL 会覆盖旧值并重排堆。
- 后台清理关闭时，只能手动 `purgeExpiredTtl()`。
- 首次写 TTL 后文件永久为 V4，不回退。

---

## 11. Schema 设计

- 注解 `@Schema(prefix)` 标记规则类；`@Schema.Field` 描述字段。
- `SchemaRegistry` 以“key 前缀 → 字段规则”组织，注册时 copy-on-write 替换快照。
- 校验点：`set`、`add`、事务提交、`retype` 等写路径。
- 模式：
  - `OFF`：完全不校验；
  - `LENIENT`：写入成功，记录 `Violation`；
  - `STRICT`：抛 `SchemaViolationException`，写路径在持久化前终止。
- 历史回放（undo/redo、迁移、快照恢复）不校验，保证旧数据可恢复。

规则只覆盖 PLAN 要求：类型、必填、枚举、数值区间。不引入 JSON Schema。

---

## 12. 导入 / 导出设计

导出：

1. 在读锁内生成 `Snapshot`：key、typeId、原始 payload、剩余 TTL、关系。
2. 释放锁后流式写 JSON。
3. 标量直接写 JSON；其他类型写原始 MsgPack 的 Base64，保证字节级可逆。
4. 前缀导出会过滤两端不在集合内的关系。

导入：

1. 解析并校验 `format/formatVersion/entries/relations`。
2. 在单个写锁临界区内：
   - 备份数据、TTL、关系、版本号、undo/redo；
   - 按 `REPLACE/SKIP/MERGE` 写入；
   - 重建关系（best-effort）；
   - 失败则整体恢复。
3. 导入允许写 NULL 占位与 ref target 值，便于先写值再重建关系。
4. 导入不触发逐条用户事件风暴；整体作为一个写操作处理。

---

## 13. 快照设计

约束：`ContentFileAccess` 只支持扁平 URI，不能创建子目录，因此快照与主文件同目录、以 tag 平铺命名。

```text
<registryName>.snapshot.<tag>.regbin
<registryName>.snapshot.<tag>.redo
<registryName>.snapshot.<tag>.wal
<registryName>.snapshot.<tag>.manifest.json
```

创建：

1. `runExclusiveSnapshotTask` 阻止异步保存/compact。
2. `save()` 确保主文件是最新 checkpoint。
3. 逐个复制文件到 `.tmp`，计算 size/CRC32，再 rename 到最终名。
4. 写 manifest（含 format、tag、时间、版本、key 数、文件记录）。
5. 失败清理本次已写文件。
6. 按 `keepN` 轮转最旧快照。

恢复：

1. 要求 Registry 已 `close()`。
2. 读取并校验 manifest。
3. 复制快照文件到 `.restore.tmp` 并校验 CRC。
4. 现有目标文件改名为 `.restore.bak`。
5. `.restore.tmp` 原子替换目标。
6. 删除快照中不存在的 redo/WAL，避免旧日志污染。
7. 失败回滚已替换文件。

---

## 14. 指标设计

`RegistryMetrics` 零依赖，固定桶直方图：

- 17 个固定延迟桶 + 1 个溢出桶（`OVERFLOW_MICROS = -1`）；
- P50/P99 通过桶边界估算，避免排序；
- 只统计最外层操作，内部嵌套不重复；
- 失败写入不计数；
- `getMetrics()` 本身不计数；
- `Snapshot` 为不可变值对象。

Micrometer 适配：

- `compileOnly` 依赖，不污染核心；
- 默认前缀 `panda.registry`，tag `registry=<name>`；
- 23 个 gauge 覆盖读写、延迟、compact、文件大小、key 数、undo/redo 深度、存储版本。

---

## 15. 版本演进

| 版本 | 变更 | 写 | 读 |
|------|------|----|----|
| V1 | 1 字节 keyCount；关系存在数据条目 | ❌ | ✅ 迁移输入 |
| V2 | 4 字节 keyCount；仍无关系段 | ❌ | ✅ 迁移输入 |
| V3 | 独立关系段、ID 段、全文件 CRC | ✅ 默认 | ✅ |
| V4 | 末尾 TTL 扩展段 + header 两个偏移 | ✅ 有 TTL 时 | ✅ |

升级策略：

- 打开 V1/V2 → 自动迁移为 V3，原文件保留 `.legacy.bak`。
- 打开 V3 → 正常读写；首次 TTL → 写 V4。
- 打开 V4 → 正常读写；不回退 V3。
- 未来 V5 应遵循“读旧写新、显式迁移、保留备份”的原则。

---

## 16. 失败与恢复矩阵

| 故障点 | 结果 | 恢复方式 |
|--------|------|----------|
| 写 redo 前崩溃 | 无变化 | 无 |
| 写 redo 后、改内存前崩溃 | redo 有记录 | 启动重放 |
| 改内存后、写主文件前崩溃 | redo 有记录 | 启动重放 |
| 主文件写 `.tmp` 时崩溃 | 旧主文件完好 | 忽略 `.tmp` |
| rename 前崩溃 | 旧主文件 + `.bak` | 正常加载 |
| rename 后、清 redo 前崩溃 | 新主文件 + redo | 幂等重放 |
| 主文件 CRC 失败 | `.bak` 可用则恢复 | 自动回退并标记 |
| 主文件与备份都损坏 | 抛 `FileCorruptedException` | 人工介入/快照恢复 |
| redo 尾部截断 | 丢弃尾部记录 | 重写有效前缀 |
| 快照复制中崩溃 | `.tmp` 残留 | 不影响主文件 |
| 快照恢复中崩溃 | `.restore.tmp/.restore.bak` | 重新恢复或人工回滚 |

---

## 17. 关键设计决策

| # | 决策 | 结论 |
|---|------|------|
| D1 | WAL 模式 | 纯 redo + `save()` checkpoint |
| D2 | 并发模型 | `ReentrantReadWriteLock`，MVCC 留待实测 |
| D3/D9 | Schema 默认 | `OFF`，显式开启 |
| D4 | SAF | 明确不支持随机读写，`ContentFileAccess` 整文件 |
| D5 | LSM | Phase 4 按需 |
| D6 | 加密 | 交给 `FileAccess` 装饰器；当前 fail-fast |
| D7 | TTL 存储 | V4 文件末尾扩展段 |
| D8 | MULTI 语义 | 有序、允许重复 |
| D10 | 快照范围 | 主文件 + redo + WAL |
| D11 | 指标依赖 | 核心零依赖，Micrometer `compileOnly` |
| D12 | `java.time` | 模块内禁用，使用 epoch millis / ISO 字符串 |

---

## 18. 约束与已知限制

- `minSdk=24`，未开启 core library desugaring：禁止 `java.time.*`、`java.nio.file.*`（测试除外）、`java.util.Base64`。
- 单文件全量加载：大文件启动时内存占用与文件大小同阶；Phase 4 再评估分段/LSM。
- 单实例写：同一文件不要并发打开多个 Registry。
- `ContentFileAccess` 依赖临时文件与 rename，性能低于 `LocalFileAccess`。
- 加密未实现，`setEncryptionKey(non-null)` 直接抛异常。
- compact 是阻塞式全量重写；后台 compact 只避免阻塞主写线程，不降低总 IO。
- `getRelations()` 不是公开变更入口；直接修改会破坏 redo/WAL/事件一致性。

---

## 19. 相关文档

- [FORMAT_V3.md](FORMAT_V3.md)：V3/V4 字节布局、redo/WAL 记录格式。
- [API.md](API.md)：公开 API、示例、调优建议。
- [MIGRATION_GUIDE.md](MIGRATION_GUIDE.md)：V1/V2 → V3/V4 迁移与兼容矩阵。
