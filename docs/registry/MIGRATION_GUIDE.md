# Registry 迁移指南（V1/V2 → V3/V4）

> 适用版本：v3.0（磁盘格式 V3/V4）
> 最后更新：2026-10-29
> 相关文档：[FORMAT_V3.md](FORMAT_V3.md)、[API.md](API.md)、[DESIGN_DOC.md](DESIGN_DOC.md)

---

## 1. 结论先行

- **V1/V2 只作为迁移输入**：写 V1/V2 的 API 已删除，打开旧文件时自动升级并覆盖为 V3。
- **默认保留原始字节**：迁移前写 `<name>.regbin.legacy.bak`，由 `RegistrySettings.setKeepLegacyBackup(false)` 关闭。
- **迁移失败即抛异常**：不会带着半迁移状态继续运行；原文件仍可由 `.legacy.bak` / `.bak` 恢复。
- **V3 可读可写，V4 由 TTL 触发**：首次 `setTtl()` 后升级 V4；之后不回退。
- **旧 redo/WAL 会被丢弃**：迁移发生在恢复日志加载之前，旧格式日志不能与新关系段混用。

---

## 2. 兼容矩阵

### 2.1 读取

| 磁盘版本 | v2.x（Phase 2） | v3.0 当前 |
|----------|------------------|-----------|
| V1 | ✅（旧解析） | ✅ 只读 + 自动迁移 |
| V2 | ✅ | ✅ 只读 + 自动迁移 |
| V3 | ❌ | ✅ |
| V4 | ❌ | ✅ |

### 2.2 写入

| 目标版本 | v2.x | v3.0 |
|----------|------|------|
| V1 | ✅ | ❌ 不支持 |
| V2 | ✅ | ❌ 不支持 |
| V3 | ❌ | ✅ 默认 |
| V4 | ❌ | ✅ 有 TTL 时 |

### 2.3 运行时/API 兼容

| 项目 | v2.x | v3.0 | 迁移影响 |
|------|------|------|----------|
| 未知类型 `set` | 静默写 `NULL` | 抛 `InvalidTypeError` | **需要排查调用方** |
| `DATETIME/TIMESTAMP/TUPLE/MULTI` | 常量存在但不可用 | 完整支持 | 可直接使用 |
| 关系存储 | 数据条目 `REF/ASSOC_*` | 独立关系段 | 自动迁移 |
| `getRelations()` | 可变内部对象 | 仍返回内部对象 | **不得作为变更入口** |
| Schema | 无 | 可选，默认 `OFF` | 无影响 |
| TTL | 无 | 可选，触发 V4 | 需要新版本客户端 |
| redo/WAL | V2 格式 | 新格式 | 迁移时清空 |
| `.bak` 恢复 | 有 | 保留 | 无影响 |
| 加密 | 未实现 | 未实现 | 无影响 |

---

## 3. 自动迁移流程

打开 Registry 时：

```text
Registry.open(context, uri, settings)
  └─ FileBackend.open()
       ├─ 读取 header，识别 version
       ├─ version == 1/2 → 设置 loadedVersion，返回旧数据
       └─ version == 3/4 → 正常加载

Registry 构造器
  ├─ 若 loadedVersion ∈ {1,2}
  │    ├─ upgradeLegacyOnOpen == false → 抛 VersionMismatchException
  │    └─ upgradeLegacyOnOpen == true
  │         ├─ 写 .legacy.bak（可选）
  │         ├─ 删除旧 .redo/.wal/.tmp
  │         ├─ 关系条目 → 关系段；源条目 value 改写 NULL
  │         ├─ 未知类型 → BYTES 保留
  │         ├─ 保存为 V3（覆盖主文件）
  │         └─ 记录 MigrationReport
  └─ 之后才加载 redo/WAL
```

关键点：

1. **先迁移、后恢复日志**。旧 redo/WAL 中的记录使用旧关系表示，不能在新格式上重放，因此被安全删除。
2. **迁移是一次性写操作**。成功后 `getMigratedFromVersion()` 返回旧版本；后续打开返回 0。
3. **迁移结果立即落盘**。即使随后进程崩溃，主文件已经是 V3。
4. **迁移不会自动 compact**。主文件按迁移后的索引/数据区重写，空洞在后续 compact 中回收。

---

## 4. 迁移映射规则

### 4.1 数据条目

| 旧类型 | 新表示 | 说明 |
|--------|--------|------|
| `NULL/BOOL/INT/FLOAT/STRING/BYTES/LIST/DICT/SET` | 原类型 | 字节不变 |
| `REF` | `ref` 关系 + 源条目 `NULL` | 目标 key 从旧 value 的 UTF-8 字节解析 |
| `ASSOC_ONEWAY` | `oneway` 关系 + 源条目 `NULL` | 同上 |
| `ASSOC_MUTUAL` | `mutual` 关系 + 源条目 `NULL` | 无向对，按字典序规范化 |
| `MULTI` | `BYTES` | 旧 MULTI 语义不可靠，原字节保留 |
| `TOMBSTONE` | `BYTES` | 原字节保留 |
| `DELETED` | `BYTES` | 原字节保留 |

为什么把关系源条目改成 `NULL`：

- 新格式要求关系端点必须是真实存在的 key；
- 旧 value 是“目标 key 的 UTF-8 字节”，不是合法 MsgPack，直接读会得到错误值；
- 保留 key 并写 `NULL`，既满足“source 存在”，又消除误解码风险。

### 4.2 关系丢弃

以下关系会被丢弃，并计入报告：

| 原因 | 报告字段 |
|------|----------|
| 目标 key 不存在 / 目标字节为空 | `getDanglingDropped()` |
| 同 source 已有不同的 REF/ONEWAY | `getConflictingDropped()` |
| 自引用 / 成环 | `getCycleDropped()` |
| 未知旧类型 | `getUnknownTypeEntries()` + `getUnknownTypeKeys()` |

被丢弃关系的可读描述在 `getDroppedRelations()`，形如 `a -> b (ref)`。

### 4.3 迁移报告

```java
MigrationReport report = registry.getMigrationReport();
if (report != null) {
    int from = report.getFromVersion();          // 1 或 2
    int to = report.getToVersion();              // 3
    int data = report.getDataEntries();

    int refs = report.getRefsConverted();
    int oneways = report.getOnewaysConverted();
    int mutuals = report.getMutualsConverted();

    int dangling = report.getDanglingDropped();
    int conflicts = report.getConflictingDropped();
    int cycles = report.getCycleDropped();

    int unknown = report.getUnknownTypeEntries();
    List<String> unknownKeys = report.getUnknownTypeKeys();
    List<String> dropped = report.getDroppedRelations();

    String backup = report.getBackupName();
    boolean loss = report.hasLoss();             // 任一条目被丢弃/降级
}
```

`hasLoss()` 为 true 表示：

- 有悬空/冲突/成环关系被丢弃，或
- 有未知类型被降级为 `BYTES`。

这不代表迁移失败，但意味着 **不是 100% 语义无损**。建议在发版前记录并人工确认。

---

## 5. 迁移前检查清单

1. **备份整个目录**：至少复制 `.regbin`、`.redo`、`.wal`。自动迁移会覆盖主文件并删除旧日志。
2. **确认没有其他进程/实例正在写同一文件**。
3. **确认磁盘空间**足够容纳一份新主文件 + `.legacy.bak` + 旧 `.bak`。
4. **在测试环境先跑一遍**，检查 `MigrationReport`。
5. **升级前创建一次快照**（如果已能打开 v2.x，可先用旧版本导出 JSON 或复制文件）。
6. **确认客户端版本**：V4 文件不能给仍只认 V3 的旧客户端使用。

---

## 6. 配置迁移行为

```java
RegistrySettings settings = RegistrySettings.defaults()
        .setUpgradeLegacyOnOpen(true)    // 默认 true
        .setKeepLegacyBackup(true);      // 默认 true

Registry registry = Registry.open(context, uri, settings);
```

### 6.1 禁止迁移

```java
RegistrySettings strict = RegistrySettings.defaults()
        .setUpgradeLegacyOnOpen(false);

try {
    Registry.open(context, uri, strict);
} catch (VersionMismatchException e) {
    // 旧文件不会被修改
}
```

适用场景：只读审计、需要先用外部工具备份、或希望由升级脚本显式控制。

### 6.2 不保留备份

```java
RegistrySettings compact = RegistrySettings.defaults()
        .setKeepLegacyBackup(false);
```

只在确认可丢弃旧字节时使用。关闭后无法从 `.legacy.bak` 回滚语义，只能依赖外部备份。

---

## 7. 迁移失败与回滚

### 7.1 失败行为

迁移过程中任何一步失败 → 抛 `RegistryException`（或底层 `IOException` 包装），**不会返回半迁移的 Registry**。可能留下：

- `<name>.regbin.legacy.bak`（如果备份成功）；
- `<name>.regbin.tmp`（保存中断）；
- 原主文件可能已被 `.bak` 轮转。

### 7.2 回滚步骤

1. 关闭所有 Registry 实例。
2. 删除新生成的主文件 `.regbin`、`.redo`、`.wal`、`.tmp`。
3. 将 `<name>.regbin.legacy.bak` 复制回 `<name>.regbin`。
4. 如果 `.legacy.bak` 不存在，尝试 `<name>.regbin.bak`。
5. 用旧版本客户端打开验证。

> `.legacy.bak` 只保存迁移前的主文件，**不包含**旧 redo/WAL。旧日志已在迁移开始时删除；如果旧版本依赖这些日志恢复未 checkpoint 的写入，需要在迁移前自行备份。

### 7.3 迁移成功后删除备份

```java
registry.discardLegacyBackup();
```

建议在以下条件全部满足后调用：

- 线上运行至少一个完整发布周期；
- `MigrationReport.hasLoss() == false`，或已确认丢弃项可接受；
- 已有独立快照/导出。

---

## 8. V3 → V4（TTL）迁移

### 8.1 触发条件

- 调用 `setTtl(key, durationMs)`；
- 下一次 `save()` / `saveAsync()` / `close()` 落盘。

无 TTL 的文件始终保持 V3。清空所有 TTL 也不会回退 V3。

### 8.2 升级前后

| 阶段 | 文件版本 | 兼容性 |
|------|----------|--------|
| 无 TTL | V3 | 旧 V3 客户端可读 |
| 首次 TTL 落盘 | V4 | 旧 V3 客户端不可读 |
| 清空 TTL 后 | V4 | 仍不可被旧客户端读 |

### 8.3 建议

- 在首次写 TTL 前创建快照或导出 JSON。
- 确认所有可能打开该文件的客户端都升级到 v3.0。
- 如果必须回退到 V3：恢复升级前备份，或导出数据后用无 TTL 的新 Registry 重新导入。**不要**手工截断 V4 扩展段。

---

## 9. 破坏性变化清单

升级到 v3.0 时，调用方需要检查：

1. **未知类型不再静默变 NULL**
   - 旧行为：`set(key, customObject)` 写入 `NULL`。
   - 新行为：抛 `InvalidTypeError`。
   - 处理：改为 `String/byte[]/Map/List` 等受支持类型，或自行序列化后存 `byte[]`。

2. **`getRelations()` 不是变更入口**
   - 旧代码可能直接 `registry.getRelations().addRef(...)`。
   - 新代码必须用 `registry.link/associate/mutual/...`。
   - 直接改内部对象不会写 redo/WAL、不触发事件、不持久化。

3. **V4 不可降级**
   - 旧客户端无法读取带 TTL 的文件。
   - 需要多版本共存时，避免在共享文件上使用 TTL。

4. **旧 redo/WAL 不保留**
   - 迁移会删除旧日志。
   - 迁移前确保主文件已包含需要的数据。

5. **关系源条目 value 变为 NULL**
   - 旧代码若把关系源 key 当普通值读取，会得到 `null`。
   - 应改用关系 API 查询。

6. **Schema `STRICT` 会拒绝写入**
   - 默认 `OFF`，但显式开启后需保证数据符合规则。
   - 建议先在 `LENIENT` 下观察 `getLastSchemaViolations()`。

7. **`set(key, null)` 不允许**
   - 旧代码如依赖写 null，需要改为 `delete` 或业务哨兵。

---

## 10. 调优建议（迁移场景）

| 场景 | 建议 |
|------|------|
| 首次升级大量旧文件 | 逐个打开迁移，避免并发写同一目录；迁移后检查报告 |
| 磁盘空间紧张 | 迁移前清理旧 `.bak`/`.corrupt`；迁移后 `compact()` 回收空洞 |
| 迁移后启动慢 | 关闭 `autoCompact` 先完成首轮加载，再手动 `compact()` 一次 |
| 写入量大 | 提高 `walMaxEntries`、`redoCompactThreshold`；必要时关闭 undo |
| 希望降低丢失窗口 | 降低 `flushIntervalMs`，或在关键写入后同步 `save()` |
| 关系复杂 | 迁移后检查 `getDroppedRelations()`，必要时人工修复 |
| 需要回滚能力 | 保持 `keepLegacyBackup=true`，并在升级前做目录级备份 |

redo / WAL / flush 的关系：

- **redo** 决定崩溃恢复能力。关闭 `redoLogEnabled` 会失去“已确认写入但未 checkpoint”的恢复能力，不建议生产关闭。
- **WAL** 决定 undo/redo 历史。`walMaxEntries` 越大历史越深，文件越大；设为很小会快速丢失撤销能力。
- **flush** 决定内存修改何时进入主文件。`flushIntervalMs` 越小越安全但 IO 越多；`flushDirtyThreshold` 控制批量写入的刷盘频率。

---

## 11. 常见问题

### Q1：打开旧文件后，为什么关系源 key 的值变成 null？

这是预期行为。旧格式把关系编码在数据条目里，新格式要求关系端点真实存在，因此源条目保留 key、value 写 `NULL`。请通过关系 API 查询目标。

### Q2：迁移报告显示 `unknownTypeEntries > 0`，数据丢了吗？

没有丢字节。旧 `MULTI/TOMBSTONE/DELETED` 条目被降级为 `BYTES` 原样保留，但语义不再被解释。需要人工判断这些 key 的用途。

### Q3：升级后还能回退到旧版本吗？

可以，但只能用迁移前备份恢复。升级后的 V3/V4 文件旧客户端无法读取；V4 尤其不能手工降级。

### Q4：为什么迁移后 `.redo` 和 `.wal` 消失了？

迁移在恢复日志加载之前执行，旧日志格式与新关系段不兼容，继续保留会在下次启动时污染数据，因此被主动删除。

### Q5：`getRelations()` 看起来能改，为什么文档说不能？

它返回内部可变对象，直接修改只改内存，不经过 redo/WAL、不触发事件、不更新版本号。崩溃或重启后修改丢失，并可能与磁盘关系段不一致。统一使用 `link/associate/mutual/dissociate*`。

### Q6：V3 文件什么时候变成 V4？

第一次 `setTtl()` 后的下一次落盘。没有 TTL 就不会写 V4。

### Q7：迁移失败后原文件还在吗？

通常在：`.legacy.bak`、`.bak` 或原 `.regbin` 之一。按第 7.2 节步骤恢复。若三者都损坏，只能依赖外部备份或快照。

### Q8：可以多进程同时打开同一个 Registry 吗？

不可以。当前模型是单进程单实例写；多实例会绕过锁并破坏 redo/WAL。需要多进程请使用文件锁或独立存储。

---

## 12. 迁移验收清单

- [ ] `MigrationReport.getFromVersion()` 符合预期。
- [ ] `getToVersion() == 3`（或首次 TTL 后 `getStorageVersion() == 4`）。
- [ ] `hasLoss() == false`，或丢弃项已确认。
- [ ] 关系数量与旧数据抽样一致。
- [ ] 关键 key 的值/类型抽样一致。
- [ ] `undo/redo` 在新实例中可用（历史从迁移后开始）。
- [ ] `registry.save()` 后重启，数据仍在。
- [ ] 旧客户端已全部升级（尤其涉及 V4）。
- [ ] `.legacy.bak` 已按策略保留或删除。
