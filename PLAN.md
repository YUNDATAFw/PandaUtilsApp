# PandaUtilsApp Registry 模块重构计划

> **文档版本**：v1.3  
> **创建日期**：2026-10-24  
> **最近更新**：2026-10-30（Phase 3 收尾：四份文档定稿、PLAN 回写完成；代码测试基线为 2026-10-29 的 258 用例 × debug+release 全绿）  
> **负责模块**：`app/pandaLibrary/src/main/java/cn/panda/utils/library/Registry/` 及相关序列化/存储组件  
> **目标**：解决数据丢失/损毁风险、修复核心 Bug、补全缺失功能、建立可靠的嵌入式键值存储引擎

---

## 1. 项目现状速览

> 下表为 **2026-10-24 初次审计时的状态**，仅作历史对照。截至 2026-10-29，标 🔴/🟠 的 P0/P1 项已全部修复，Phase 0-3 已完成；后续进阶优化见 Phase 4。

| 维度 | 审计时现状（已修复） | 原风险等级 |
|------|------|----------|
| **持久化触发** | 仅显式 `save()`/`saveAsync()`/`close()` | 🔴 **P0** 进程崩溃=全量丢失 |
| **WAL 角色** | 仅记录旧值供 undo/redo，**非重做日志** | 🔴 **P0** 崩溃不可恢复 |
| **数据校验** | 无 CRC32/Checksum，仅 Magic/Version/偏移范围校验 | 🔴 **P0** 位翻转/撕裂写不可感知 |
| **并发写入** | `saveAsync()` 竞态，锁外序列化内存快照 | 🔴 **P0** 落盘快照不一致 |
| **MsgPack 编码** | Double/Long/Set/Map key 编码错误，**数据静默损毁** | 🔴 **P0** 精度丢失/类型错乱 |
| **索引结构** | 单文件全量加载，`keyCount` 1 字节回绕 | 🟠 **P1** >255 键校验失效 |
| **ID 管理** | `ArrayList` + 位图，并发不安全、无上界增长 | 🟠 **P1** ID 重复/泄漏/内存涨 |
| **事务模型** | `TransactionManager` 仅收集操作，无原子性/隔离 | 🟠 **P1** 事务名不副实 |
| **SAF 支持** | `ContentFileAccess` 不支持随机读写，**必失败** | 🟠 **P1** 文档未声明不支持 |
| **版本迁移** | 无，版本号不匹配直接抛异常 | 🟡 **P2** 升级无路径 |
| **缺失类型** | `DATETIME`/`TIMESTAMP`/`TUPLE`/`MULTI` 仅定义常量 | 🟡 **P2** 调用即崩 |

---

## 2. 重构分阶段计划

### Phase 1：已完成

| Task ID | 任务 | 核心文件 | 验收标准 | 状态 |
|---------|------|----------|----------|------|
| **P1-1** | **定时刷盘 + ShutdownHook 兜底** | `Registry.java`, `RegistrySettings.java` | 杀进程不丢数据；新增配置 `flushIntervalMs` / `flushDirtyThreshold` | ✅ 完成 |
| **P1-2** | **全链路 CRC32 校验和** | `FileBackend.java` | CRC32 校验和落盘 + 加载时校验；损坏文件抛 `FileCorruptedException` | ✅ 完成 |
| **P1-3** | **修复 MsgPack 核心编码 Bug** | `MsgPackCodec.java`, `Serializer.java` | Double 用 `0xCB`、Long 分支修正、Set 数组化、Map key 限 String、单测覆盖所有类型往返 | ✅ 完成 |
| **P1-4** | **`saveAsync()` 单写线程队列 + 快照隔离** | `Registry.java`, `FileBackend.java` | 锁内 `serializeToBytes()` 生成快照、锁外写文件；`saveAsync()` 单线程队列合并重复请求 | ✅ 完成 |
| **P1-5** | **`keyCount` 扩为 4 字节 + 兼容旧文件** | `FileBackend.java` | 当时：默认写 V1、`enableV2Format()` 写 V2，旧文件按版本号识别；**v3.0 起 V1/V2 仅作迁移输入，写入 API 已删除**，打开时自动升级为 V3（见 `MIGRATION_GUIDE.md`） | ✅ 完成 |
| **P1-6** | **`IdManager` 并发安全重构** | `IdManager.java` | `ConcurrentLinkedQueue` + `AtomicLong` + `synchronized` bitmap；并发安全 | ✅ 完成 |

---

### Phase 0：紧急修复（2026-10-28 代码审计新增）🔴 **先于一切**

> 本轮审计发现：**三条确定性损坏路径无需掉电即可复现**，其中「同一 key 写第二次」必然导致文件无法再次加载。
> 优先修 P0，再处理 WAL/CRC 等 P1 项。

| Task ID | 任务 | 核心文件 | 问题描述 | 验收标准 | 状态 |
|---------|------|----------|----------|----------|------|
| **P0-1** | **索引重复条目导致 `keyCount` 不一致** | `IndexTable.java`, `FileBackend.java` | `IndexTable.add()` 不判重，`updateEntryData()` 走 `add()` → 同名条目重复且 `keyCount` 不增 → `save()` 写出的 `keyCount` 小于索引区实际条目数 → 下次 `load()` 抛 `keyCount mismatch`，注册表无法打开 | 同一 key 连续 `set` 3 次 → `save` → 重开 → `count()==1` 且读到最新值；`serializeToBytes()` 内 `keyCount` 自愈 | ✅ 完成 |
| **P0-2** | **`compact()` 后 Registry 索引引用过期 / ID 重排** | `FileBackend.java`, `Registry.java` | `FileBackend.compact()` 替换了内部 `IndexTable` / `dataArea`，但 `Registry.indexTable` 是 `final` 旧引用 → 用旧 `offset` 切新 `dataArea`，静默读到错位数据；同时 compact 重新发号使 WAL `targetId` 失效 | `compact()` 保持条目 ID 不变；`Registry` 在 compact 后刷新引用；compact → 读回 → 数据一致 | ✅ 完成 |
| **P0-3** | **主文件写入改为 `tmp + fsync + rename`** | `FileBackend.java`, `FileAccess.java` | `writeFile()` 先 `delete` 再直写，无 fsync / 无 rename → 掉电、进程被杀、磁盘满会直接摧毁唯一副本；SAF 下 delete 后再 open 同一 URI 通常失败 | 写入先落 `*.tmp` 并 fsync，成功后才 rename 覆盖；上一版本保留为 `*.bak` | ✅ 完成 |
| **P1-7** | **WAL 损坏降级 + 边界校验** | `WALBackend.java` | `open()` 只 catch `IOException`，`FileCorruptedException`（RuntimeException）直接冒泡 → WAL 坏了整个 Registry 打不开；`WALEntry.deserialize()` 对 `nameLen/valLen` 无边界检查 → 可负数组/ OOM | 损坏 WAL 自动改名隔离并降级为空 WAL；越界条目抛 `FileCorruptedException`；条目数溢出 `short` 时拒绝写入 | ✅ 完成 |
| **P1-8** | **CRC32 覆盖 header + 兼容旧文件** | `FileBackend.java` | 原 CRC 只覆盖 header 之后，`nextId` 损坏无任何校验 → ID 复用 → `idMap` 覆盖造成静默索引错乱 | 新文件打 `FLAG_CRC_FULL` 标记，CRC 覆盖整文件（CRC 字段置零参与计算）；无标记的旧文件仍按「body-only CRC」校验；篡改 `nextId` 可被检出 | ✅ 完成 |
| **P1-9** | **定时刷盘调度器共享化** | `Registry.java` | 每个 Registry 实例一条 `Registry-Flush` 线程，且 `close()` 调 `shutdownNow()` 作用于**所有**实例共享语义混乱；不 `close()` 即线程泄漏 | 静态共享调度器 + 每实例 `ScheduledFuture`，`close()` 只 cancel 自己的任务 | ✅ 完成 |
| **P2-7** | **死配置接线** | `Registry.java`, `RegistrySettings.java`, `Compressor.java` | `flushDirtyThreshold`、`autoCompact`、`compactThreshold`、`compressThreshold`、`encryptionKey` 均从未被读取 | 阈值全部生效；`encryptionKey` 未实现时 fail-fast | ✅ 完成 |
| **P2-8** | **`writeValueData()` 写放大 / 自动 compact** | `FileBackend.java` | 每次更新全量复制 `dataArea`（O(n)），旧值永不回收，只有手动 `compact()` | `dataBuffer` 倍增扩容；落盘前按垃圾比自动 compact | ✅ 完成 |
| **P2-9** | **`*.bak` 回退加载** | `FileBackend.java` | 主文件损坏时不会尝试上一条版本 | `load()` 失败后回退 `*.bak`，损坏文件隔离为 `*.corrupt` | ✅ 完成 |
| **P2-10** | **双份 dirty / 双份序列化合并** | `Registry.java`, `FileBackend.java` | `Registry.save()` 自己维护 dirty 并直接调 `serializeToBytes()`，`FileBackend.dirty` 在 Registry 路径下永远为 true | 统一由 `FileBackend.save()` 负责脏标记与落盘 | ✅ 完成 |

**本轮实施范围**：P0-1、P0-2、P0-3、P1-7、P1-8、P1-9、P2-7、P2-8、P2-9、P2-10，以及 V3 关系段持久化。

#### P2 决策与实现记录

| 主题 | 决策 |
|------|------|
| **`flushDirtyThreshold` 默认值** | 默认 `1`：每次数据/关系变更后立即异步落盘。属配置级低频（每次写入一次保存），开发者可自行调大或设为 `<=0` 关闭 |
| **`encryptionKey`** | 加密尚未实现，`RegistrySettings.setEncryptionKey(non-null)` 与 `Registry` 构造器都抛 `UnsupportedOperationException`（fail-fast，避免误以为已加密而明文落盘） |
| **关系持久化** | 正式持久化到主文件 V3 关系段（`RelationCodec`），不再依赖 REF/ASSOC 数据条目；V1/V2 旧文件仍从数据条目重建关系，首次保存升级为 V3 |
| **格式升级策略** | 读到 V1/V2 时自动迁移为 V3 并覆盖主文件（保留 `.legacy.bak`），不再提供写 V1/V2 的 API；V3 保持 V3；首次写 TTL 升 V4 且不回退 |
| **删除被引用 key** | 级联删除该 key 作为 source/target 的所有关系（`RelationManager.removeAllFor`） |
| **悬空关系** | 加载时自动清理 source/target 已不存在的悬空关系及冲突关系，并 `markDirty` 使清理结果落盘 |
| **autoCompact 归属** | 从 `FileBackend.save()` 移到 `Registry.prepareForSave()`（Registry 锁内），compact 后刷新 `indexTable/idManager`，避免异步保存线程替换索引导致 Registry 缓存 offset 失效 |
| **保存代次保护** | `FileBackend.save()` 使用 `writeLock + saveGeneration/lastWrittenGeneration`，较旧快照不会覆盖较新快照 |
| **关闭语义** | `Registry.close()` 先同步 `save()`，再由 `FileBackend.close()` 拒绝新请求并等待已序列化快照落盘（`pendingWrites + wait/notify`），消除「dirty 已清零、数据未写」的丢失窗口 |
| **定时刷盘时序** | 构造器先 `rebuildRelations()` 再启动定时刷盘/ShutdownHook，避免首轮 flush 在关系表为空时把关系段覆盖为空 |
| **异步保存语义** | `saveAsync()` 只写主文件，不写 WAL；WAL（undo 历史）仅由同步 `save()`/`close()` 落盘 |

#### V3 / V4 文件格式

```text
V3: header(39B) | idSection(nextId 8B + bitmap) | index | data | relations
V4: header(47B) | idSection | index | data | relations | ttlMetadata
```

- V3 头偏移：`keyCount=7`、`indexOffset=11`、`dataOffset=15`、`relationsOffset=19`、`relationsLength=23`、`nextId=27`、`crc=35`
- V4 在 `nextId` 后追加 `metaOffset=35`、`metaLength=39`，`crc=43`
- 约束：`relationsOffset + relationsLength == fileSize`（V3）或 `== metaOffset`（V4）
- 关系段：`count(4) + [type(1) + srcLen(2) + src + tgtLen(2) + tgt]`，按 `(type, source, target)` 排序保证确定性；编码/解码都做边界校验
- TTL 扩展段：`version(4) + count(4) + [nameLen(4) + name + expireAt(8)]`，按 key 升序；无 TTL 时保持 V3
- 完整字节布局见 `docs/registry/FORMAT_V3.md`

**本轮验证（2026-10-28）**：
- `:app:pandaLibrary:test` BUILD SUCCESSFUL：`testDebugUnitTest` 79 / `testReleaseUnitTest` 79，0 failures / 0 errors / 0 skipped
- `:app:assembleDebug` BUILD SUCCESSFUL（主模块编译无破坏）
- `Registry` / `RegistrySettings` 在 `:app` 及其他模块无外部调用点（仅 `InstrumentationRegistry` 同名误匹配）
- 新增/更新回归用例：
  - `FileBackendSafetyTest`（6）：重复 update 单条目/最新值、update+delete、compact 保持 ID、tmp/bak 落盘、整文件 CRC 检出 header 篡改、旧版 body-only CRC 兼容
  - `RegistryMutationTest`（3）：`set` 三次后重开 count==1、compact 后按 ID 读取与继续写入、compact 不复用已删除 ID
  - `WALBackendSanitizeTest`（6）：损坏/截断 WAL 隔离后主文件仍可打开、WALEntry 越界校验、连续两次 save、short 上限、失败不破坏旧 WAL
  - `FileBackendCorruptionTest`（V3 偏移 + V1 300 键独立用例）：越界/负值/倒置偏移、索引区撕裂、keyCount 不匹配、解压长度炸弹
  - `FileBackendRecoveryTest`（4）：`.bak` 自动恢复 + 损坏隔离、无 bak 仍失败、主备双损保留现场、恢复后可继续写
  - `RegistryRelationPersistenceTest`（6）：ref/oneway/mutual 重开保留、dissociate 不复活、删 key 级联、悬空关系加载清理并落盘、V1 升级 V3、encryptionKey fail-fast
  - `FileBackendAutoCompactTest`（6）：dataLength 不含扩容容量、autoCompact 回收死值、关闭后保留垃圾、compressThreshold 生效/禁用/高阈值
  - `RelationCodecTest`（6）：空集合、确定性排序与往返、截断/超大 count/未知类型/尾部多余字节拒绝
  - `LegacyFormatReadTest`（7）+ `LegacyMigrationTest`（16）：V1/V2 只读解析、自动迁移覆盖、`.legacy.bak`、关系改写 NULL、丢弃项统计、失败不返回半迁移实例
  - `RegistryAsyncSaveTest`（3）：`flushDirtyThreshold=1` 自动落盘数据+关系、4 线程并发写 + 异步保存后无丢更新、异步保存挂起时同步 save 保留最新值

---

### Phase 2：架构强化 ✅ **全部完成**（2026-10-29）

| Task ID | 任务 | 核心文件 | 验收标准 | 状态 |
|---------|------|----------|----------|------|
| **P2-1** | **WAL 改为 Redo Log + 启动回放** | `RedoLog.java`（新增）, `Registry.java`, `FileBackend.java` | 每次写入先追加 WAL+fsync → 应用内存；启动时自动回放未落盘操作；`save()` 充当 Checkpoint | ✅ 完成 |
| **P2-2** | **读写锁 / MVCC 索引** | `Registry.java` | 并发读吞吐提升；写不阻塞读（采用方案 A：`ReentrantReadWriteLock`） | ✅ 完成 |
| **P2-3** | **真正的事务实现** | `Transaction.java`, `TransactionManager.java`, `Registry.java` | 事务内多键原子提交；冲突检测（乐观锁版本号）；异常自动回滚 | ✅ 完成 |
| **P2-4** | **自动 Compact 策略** | `FileBackend.java`, `Registry.java` | 空洞率 > 阈值 → 后台自动 compact；不阻塞读写 | ✅ 完成 |
| **P2-5** | **跨文件系统 `rename` 兜底** | `FileBackend.java`, `WALBackend.java`, `LocalFileAccess.java`, `ContentFileAccess.java` | `Files.move(ATOMIC_MOVE)` 失败 → 回退 `copy + fsync + delete` | ✅ 完成 |
| **P2-6** | **WAL 自动轮转/压缩** | `WALBackend.java`, `UndoManager.java`, `Registry.java` | 达 `maxEntries` 自动轮转；不丢失未 checkpoint 操作 | ✅ 完成 |

#### P2-1 ~ P2-6 实现记录

| 任务 | 实现要点 |
|------|----------|
| **P2-1 Redo Log** | 新增 `RedoLog`，文件 `<name>.regbin.redo`。header 16B：`magic("RGD\0",4) + version(2) + headerSize(2) + reserved(8)`；记录：`seq(8) + type(1) + payloadLen(4) + payload + CRC32(4)`。类型：`REC_UPSERT(1)`/`REC_DELETE(2)`/`REC_RELATIONS(3)`/`REC_TX(4)` 批。`Registry` 构造时回放，`save()` 在锁内捕获 `lastSeq` → 落盘成功 → `clearUpTo(seq)` 充当 Checkpoint；`saveAsync()` 不写 redo。尾部半条记录只截断丢弃（不牵连前面记录），TX 批被截断则整批不生效。记录数超 `redoCompactThreshold`（默认 4096）按 key 去重压缩 |
| **P2-2 并发** | `Registry` 改为 `ReentrantReadWriteLock` + `readOp/readValue/writeOp/writeValue`；`memtable` 改 `ConcurrentHashMap`。读路径共享锁、写路径独占锁；未引入完整 MVCC 快照（D2 选 A，改动小、行为可预期） |
| **P2-3 事务** | `Transaction` 只缓冲 `Op` + `touchedKeys`，`rollback/close` 直接丢弃。`commit()` 在 Registry 写锁内：冲突检测（`versionOfLocked(key) > beginVersion` → `TransactionConflictException`）→ 快照 → 应用（抑制单条 redo/中途刷盘）→ 任一步失败则恢复数据/版本/undo/redo → 成功后追加一条 TX 批。`commit()` 失败即结束、不可重试；`TransactionManager` 用 `begin(callback, beginVersion)/finish()` 保证异常路径也清理 |
| **P2-4 后台 Compact** | `FileBackend.compactAsync()`：锁内拷贝快照（索引 + 数据缓冲 + `dataGeneration`）→ 锁外重建 → 锁内按代次校验后整体交换；`compactQueued` 防重复排队。`Registry.prepareForAsyncSave()` 只在 `shouldCompactAsync()` 为真时排队。同步 `save()` 仍走 `autoCompactIfNeeded()`（锁内完成） |
| **P2-5 rename 兜底** | `LocalFileAccess.rename` 先 `Files.move(ATOMIC_MOVE, REPLACE_EXISTING)`，捕获 `AtomicMoveNotSupportedException`/`IOException` 后退化为普通 move；`FileBackend.renameWithFallback` 与 `ContentFileAccess.rename` 走 `copy + fsync + delete`；`WALBackend`/`RedoLog` 的 tmp→正式文件都复用该路径 |
| **P2-6 WAL 轮转** | `WALBackend.append` 达 `maxEntries`（或 `short` 上限 65535）时轮转丢弃最旧；新增 `compact()`（保留最近一半）/`dropOldest()`/`truncateTo()`。`UndoManager.record` 达 `maxDepth` 由「清空」改为「轮转」。`Registry.maybeCompactWal()` 在 undo 深度接近上限时压缩；注意 `compactWal()` 会清空 redo 栈（已在文档标注） |

#### 本轮修复的一致性 / 耐久性缺陷（回归测试覆盖）

| # | 缺陷 | 修复 |
|---|------|------|
| 1 | 后台 compact 会替换 `IndexTable`，而 `Registry` 缓存了旧引用 → 旧 offset 切新数据区，静默读到错位值 | `Registry` 不再缓存索引，`indexTable()` 每次委托 `fileBackend.getIndexTable()`；`FileBackend.indexTable` 改 `volatile` |
| 2 | 调用方可能持有 compact 之前的旧 `IndexEntry` | `FileBackend.getValueData()` 按 name 重新解析到当前条目，key 已不存在时返回空数组 |
| 3 | `dirty` 已被异步保存清零、快照尚未写盘时，同步 `save()` 直接返回 → 调用方立刻打开文件看到旧文件（首次保存甚至不存在） | `FileBackend.save()` 在 `!dirty` 时先 `awaitPendingWritesLocked()` 再返回；`close()` 复用同一辅助方法 |
| 4 | `RedoLog.rewrite(list)` 传入 `entries` 自身时，`clear()` 先把源列表清空 → 记录全丢 | `rewrite` 内先复制 `kept = new ArrayList<>(keep)` 再清空/回填 |
| 5 | 新文件 + redo 关系段回放后，`rebuildRelations()` 仍按 V1/V2 legacy 条目重建 → 回放的关系全部丢失 | 新增 `replayedRelations` 标志，`rebuildRelations()` 条件改为 `loadedVersion >= 3 \|\| replayedRelations` |
| 6 | **minSdk=24 兼容性**：P2-5 引入的 `java.nio.file.Files`（API 26+）会让 `LocalFileAccess` 在 API 24/25 上 `NoClassDefFoundError`；`Serializer` 还残留一个未使用的 `java.time` 静态字段，会在类初始化时直接崩溃 | `LocalFileAccess.rename` 改为 `File.renameTo`（Android 上即原子 `rename(2)`）+ copy/fsync/delete 兜底；删除 `Serializer` 的 `java.time` 字段与 import |

#### Phase 2 验证（2026-10-29）

- `.\gradlew.bat :app:pandaLibrary:test --console=plain --rerun-tasks` **BUILD SUCCESSFUL**
  - `testDebugUnitTest`：110 tests / 0 failures / 0 errors / 0 skipped
  - `testReleaseUnitTest`：110 tests / 0 failures / 0 errors / 0 skipped
- `.\gradlew.bat :app:assembleDebug --console=plain` **BUILD SUCCESSFUL**
- 本轮新增回归用例（共 30 个）：

| 测试类 | 数量 | 覆盖点 |
|--------|------|--------|
| `RedoLogTest` | 6 | 追加/回放往返、去重压缩、TX 批展平、checkpoint 清理、尾部截断只丢坏记录、TX 批截断整批丢弃 |
| `RegistryRedoRecoveryTest` | 4 | 未落盘值+关系崩溃回放、删除保持删除、多次崩溃叠加、`save()` checkpoint 后跳过回放 |
| `RegistryTransactionTest` | 7 | 多键原子提交并可重开、rollback/close 只丢缓冲、rollback 不误删已存在 key、冲突检测且保留胜者、中途失败完整回滚（含 undo 历史）、TX 批崩溃整批回放、回滚不写 redo |
| `FileBackendCompactAsyncTest` | 4 | 后台回收死值并落盘、关闭/低阈值不动作、compact 期间写入不丢、`saveAsync` 触发后台 compact |
| `FileBackendRenameFallbackTest` | 2 | 原子 rename 不支持时退化 copy+delete、目标已存在时正确覆盖 |
| `WALRotationTest` | 3 | 达上限轮转保留最新、undo 深度轮转、轮转后仍可 undo/redo |
| `FileBackendSaveDurabilityTest` | 1 | 同步 `save()` 必须等待在途异步快照（阻塞 `FileAccess` 确定性复现） |
| `LocalFileAccessRenameTest` | 3 | 普通 rename 搬移+删源、目标已存在时覆盖、源缺失抛 `IOException`（覆盖 API 24 可用路径） |


---

### Phase 3：v3.0 功能补全 ✅ **已完成（2026-10-29，258 用例 × debug+release 全绿）**

> **v3.0 定位**：Phase 0-2 已把 Registry 从「会静默丢数据的键值文件」变成「有 redo、有 CRC、有事务、有自动回收的嵌入式存储引擎」。
> v3.0 补齐**可用性缺口**：类型不全、无约束、无变更通知、无过期、无导入导出、无观测能力。
> **v3.0 默认仍写 V3**，只在存在 TTL 元数据时写 V4 扩展段；所有新能力默认关闭或零开销，已有调用方行为不变（未知类型由静默 NULL 改为 fail-fast 属有意破坏性修复）。

#### 实施原则

1. **默认零影响**：新 API 全部 opt-in；未注册 Schema / 未设置 TTL / 未注册监听时，热路径不增加分支开销。
2. **单一写入入口**：新能力统一挂在 `Registry.writeValue()` / `applyTransaction()` 上，避免每个 `setXxx` 重复实现。
3. **可崩溃**：任何新持久化状态（TTL、Schema 注册、快照 manifest）都必须能通过 redo 或文件校验恢复。
4. **不引第三方依赖**：保持纯 JDK/Android API；Micrometer 仅 `compileOnly` 可选。
5. **每项交付 = 实现 + 单测 + 文档 + `:app:pandaLibrary:test`（debug+release）+ `:app:assembleDebug`**。

#### 任务清单与顺序

| 顺序 | Task ID | 任务 | 新增/核心文件 | 关键设计 | 状态 |
|------|---------|------|---------------|----------|------|
| 0 | **P3-0** | **基线固化与格式文档** | `docs/registry/FORMAT_V3.md`, `docs/registry/DESIGN_DOC.md` | git 基线 `8717415` + tag `v2-phase2-complete`；V3/V4 header、索引/关系/TTL 段、redo/WAL 记录逐字段文档化；`LegacyFixture` 冻结 V1/V2 字节，`FileBackendCorruptionTest` 按 header 偏移验伤，`RelationCodecTest` 锁定关系段字节序 | ✅ 完成 |
| 1 | **P3-1** | **缺失类型编解码** | `MsgPackCodec.java`, `Serializer.java`, `RegistryDateTime/Timestamp/Tuple/Multi.java` | `DATETIME`=epoch millis + ISO-8601、`TIMESTAMP`=int64 epoch ms、`TUPLE`=定长异构、`MULTI`=有序可重复；`getTypeId()` 对未知类型抛 `InvalidTypeError`，不再静默落 `NULL`；模块内禁用 `java.time.*`（D12） | ✅ 完成 |
| 2 | **P3-2** | **可选 Schema 校验** | `SchemaRegistry.java`, `Schema.java`, `SchemaViolationException.java` | `OFF/LENIENT/STRICT`，默认 `OFF`；类型/必填/枚举/数值区间；校验点在写路径持久化之前，历史回放不校验 | ✅ 完成 |
| 3 | **P3-3** | **变更监听/订阅** | `ChangeListener.java`, `RegistryEvent.java` | 事件含 `type/key/oldValue/newValue/seq/txId/timestamp`；写锁内收集、锁外回调；前缀过滤 + 批次合并；事务提交只投递一次，回滚丢弃整批 | ✅ 完成 |
| 4 | **P3-4** | **TTL 过期清理** | `TtlManager.java`, `FileBackend.java`(V4 扩展段) | 绝对 `expireAt` 持久化到 V4 末尾扩展段（`metaOffset/metaLength`）；最小堆 + 单线程调度；过期走正常 `delete()`（级联关系 + redo）；V3 仍可读写，首次写 TTL 升 V4 且不回退 | ✅ 完成 |
| 5 | **P3-5** | **导入/导出** | `RegistryExporter.java`, `RegistryImporter.java` | JSON `format=panda-utils/registry-export`、`formatVersion=1`；标量原生 JSON，其余类型原始 MsgPack payload Base64；TTL 导出剩余毫秒；`REPLACE/SKIP/MERGE`；导入整体原子回滚，关系 best-effort | ✅ 完成 |
| 6 | **P3-6** | **指标暴露** | `RegistryMetrics.java`, `RegistryMetricsMicrometer.java` | 零依赖固定桶直方图（P50/P99/max）、命中率、文件/redo/WAL 大小、compact 次数/耗时、key/undo/redo/版本；`Snapshot` 不可变；Micrometer `compileOnly`，23 个 gauge | ✅ 完成 |
| 7 | **P3-7** | **备份/快照 API** | `SnapshotManager.java`, `SnapshotException.java` | 受 `ContentFileAccess` 扁平 URI 限制，同目录平铺 `<name>.snapshot.<tag>.regbin/.redo/.wal/.manifest.json`；manifest 含 size+CRC32；恢复需先 `close()`，校验后 `.restore.tmp`/`.restore.bak` 原子替换并移除快照外日志；默认保留 5 份 | ✅ 完成 |
| 8 | **P3-8** | **文档与迁移指南** | `docs/registry/API.md`, `docs/registry/MIGRATION_GUIDE.md` | V1/V2/V3/V4 兼容矩阵；自动迁移/`.legacy.bak`/`MigrationReport`/失败回滚；`autoCompact/redo/flush` 调参建议；明确 `getRelations()` 不是公开变更入口 | ✅ 完成 |

#### 依赖关系

```text
P3-0 ──► P3-1 ──► P3-2 ──► P3-3
                     │
                     └──► P3-4（唯一改磁盘格式项，需评审后再动手）
P3-1 ──► P3-5 ──► P3-7
P3-3 ──► P3-6
```

- P3-1 必须最先：`getTypeId()` 落 `NULL` 是现存静默丢失点，导入导出也依赖类型完整。
- P3-4 唯一会动磁盘布局，放在 Schema/监听稳定之后，避免格式返工。
- P3-5/P3-7 可并行，但都依赖 P3-1。

#### v3.0 决策点（已确认）

| # | 决策点 | 选项 | 结论 |
|---|--------|------|------|
| **D7** | TTL 元数据存哪 | A) V4 新增扩展段（`metaOffset/metaLength`）<br>B) 复用保留 key（`@ttl/<key>`） | **A**：B 会污染 key 空间、污染 `list()`，且删除语义混乱 |
| **D8** | `MULTI` 语义 | A) 有序 List、允许重复<br>B) 去重 Set | **A**：与 `LIST` 区分靠「同 key 多次 `add`」，去重可由业务层做 |
| **D9** | Schema 模式默认 | A) `OFF`<br>B) `LENIENT` | **A**：升级后行为完全不变，由调用方显式开启 |
| **D10** | 快照是否含 redo/WAL | A) 只快照主文件<br>B) 主文件 + redo + WAL | **B**：`createSnapshot` 前已 `save()`，redo 为空；带上 WAL 可保留 undo 历史，代价小 |
| **D11** | 指标是否引 Micrometer | A) 纯自研<br>B) `compileOnly` 适配 | **B**：核心零依赖，接入方按需加 |
| **D12** | `java.time` 与 minSdk 24 | A) 模块内不用 `java.time`，DATETIME 存 `epochMillis + ISO 字符串`<br>B) 给模块加 `coreLibraryDesugaring`（`desugar_jdk_libs`，约 +200KB） | **A**：零体积代价、无构建配置变更；`DATETIME` 的语义仍用 ISO-8601 字符串表达。若上层明确需要 `LocalDateTime`，再加 B |

#### Phase 3 验证（2026-10-29）

- `.\gradlew.bat :app:pandaLibrary:test --console=plain --rerun-tasks` **BUILD SUCCESSFUL**
  - `testDebugUnitTest`：258 tests / 0 failures / 0 errors / 0 skipped
  - `testReleaseUnitTest`：258 tests / 0 failures / 0 errors / 0 skipped
- `.\gradlew.bat :app:assembleDebug --console=plain` **BUILD SUCCESSFUL**
- Phase 3 新增/扩展用例：

| 测试类 | 数量 | 覆盖点 |
|--------|------|--------|
| `RegistryTypesTest` | 19 | DATETIME/TIMESTAMP/TUPLE/MULTI 往返、未知类型 fail-fast、数组降级 |
| `MsgPackCodecTest` | 14 | 新增类型负载编码、整数宽度、边界值 |
| `SchemaValidationTest` | 18 | OFF/LENIENT/STRICT、类型/必填/枚举/区间、事务与 retype 校验点 |
| `ChangeListenerTest` | 17 | 前缀过滤、批次合并、锁外回调、事务单次投递、异常隔离 |
| `TtlTest` | 23 | 设置/读取/清除、V3→V4 升级不回退、后台过期、purge、级联删除 |
| `ImportExportTest` | 28 | JSON 结构、Base64 往返、REPLACE/SKIP/MERGE、前缀过滤、原子回滚、关系 best-effort |
| `RegistryMetricsTest` | 11 | 计数/命中率/直方图桶、失败写不计数、snapshot 不可变 |
| `SnapshotManagerTest` | 14 | 创建/恢复/轮转、manifest CRC、关闭校验、缺失日志清理、失败清理 |
| `LegacyFormatReadTest` | 7 | V1/V2 只读解析、版本识别、损坏 header 拒绝 |
| `LegacyMigrationTest` | 16 | 自动迁移覆盖、`.legacy.bak`、关系改写 NULL、丢弃统计、失败不返回半迁移实例 |

> 其余测试类为 Phase 1/2 既有回归，合计 27 个 Registry 测试类（257 用例）+ `ExampleUnitTest`（1）= 258。


---

### Phase 4：进阶优化（视业务量决定）🟢 **大数据场景**

| Task ID | 任务 | 设计方向 |
|---------|------|----------|
| **P4-1** | **分段数据文件 + LSM-Tree** | 单文件 → 分段 `regbin_0001`、`regbin_0002`...；MemTable + SSTable 分层压缩 |
| **P4-2** | **前缀 Trie 索引** | 辅助内存 Trie 加速 `searchByPrefix` / `getChildren` 至 O(前缀长度) |
| **P4-3** | **零拷贝反序列化** | `ByteBuffer.slice()` 视图 + `Unsafe`/ `VarHandle` 直接读取，减少 GC |
| **P4-4** | **加密存储装饰器** | `EncryptedFileAccess` 包装任意 `FileAccess`，AES-GCM + Keystore 派生密钥 |
| **P4-5** | **多进程/分布式同步** | 基于文件锁或 Raft 协议的 `RegistryCluster` |

---

## 3. 关键决策点

| # | 决策点 | 选项 | 推荐 | 已定 |
|---|--------|------|------|------|
| **D1** | **WAL 模式** | A) 纯 Redo Log（写前追加）<br>B) 混合：Redo + 定期 Checkpoint | **A** | ✅ **A**（P2-1 落地，`save()` 即 Checkpoint） |
| **D2** | **并发模型** | A) `ReentrantReadWriteLock`（改动小）<br>B) MVCC + Copy-on-Write（高性能、无锁读） | **B** 长期收益大 | ✅ **A**（P2-2 落地；MVCC 留待有实测瓶颈再评估） |
| **D3** | **Schema 强制性** | A) 可选（默认关，注册后生效）<br>B) 强制（注册后必须符合） | **A** | ✅ **A**（P3-2 落地，默认 `OFF`，见 D9） |
| **D4** | **SAF/ContentProvider 支持** | A) 全量缓存到临时文件<br>B) 明确不支持，文档标注 | **B** | ✅ **B**（`ContentFileAccess` 仅支持整文件读 + tmp/rename，随机读写不承诺） |
| **D5** | **分段文件/LSM 引入时机** | A) Phase 4 按需<br>B) Phase 2 同步重构 | **A** | ✅ **A** |
| **D6** | **加密存储** | A) 内置 AES-GCM<br>B) 交给 `FileAccess` 装饰器 | **B** | ✅ **B**（`setEncryptionKey(non-null)` 直接 fail-fast） |

> v3.0 新增决策点 D7-D12（TTL 存储位置、`MULTI` 语义、Schema 默认模式、快照范围、指标依赖、`java.time` 兼容策略）见 Phase 3 章节。

---

## 4. 交付物清单

| 产出 | 路径 | 说明 | 状态 |
|------|------|------|------|
| **设计文档** | `docs/registry/DESIGN_DOC.md` | 分层架构、内存模型、锁/事件、redo/WAL、compact、TTL、导入导出、快照、版本演进、D1-D12 | ✅ P3-0/P3-8 |
| **格式文档** | `docs/registry/FORMAT_V3.md` | V3/V4 字节级布局、索引/关系/TTL 段、redo/WAL 记录、CRC、V1/V2 差异 | ✅ P3-0 |
| **API 文档** | `docs/registry/API.md` | 读写/类型/关系/事务/Schema/TTL/监听/指标/导入导出/快照 API 与示例、调优建议 | ✅ P3-8 |
| **迁移指南** | `docs/registry/MIGRATION_GUIDE.md` | V1/V2/V3/V4 兼容矩阵、自动迁移、`.legacy.bak`、`MigrationReport`、失败回滚、破坏性变化 | ✅ P3-8 |
| **单测套件** | `app/pandaLibrary/src/test/.../Registry/` | 27 个 Registry 测试类（257 用例）+ `ExampleUnitTest`（1）= 258；debug+release 各跑一遍 | ✅ 已达标 |
| **压测套件** | `app/pandaLibrary/src/androidTest/...` | 10k ops/s 持续 5 分钟无错误 | ⏳ Phase 4 |
| **崩溃恢复测试** | `RegistryRedoRecoveryTest` / `FileBackendSaveDurabilityTest` | 裸 JVM 模拟未落盘 + 在途快照，已覆盖 | ✅ 已达标（真机断电仍建议补） |
| **基准报告** | `docs/BENCHMARK_REPORT.md` | 修复前后启动耗时、P50/P99、内存、文件大小 | ⏳ Phase 4 |

---

## 5. 里程碑与验收

| 里程碑 | 时间节点 | 交付标准 | 状态 |
|--------|----------|----------|------|
| **M1: 生存性就绪** | Week 2 末 | Phase 1 全部通过；杀进程不丢数据、文件损坏可检测、MsgPack 往返零损耗 | ✅ 达成 |
| **M2: 核心可靠** | Week 5 末 | Phase 2 全部通过；WAL 回放零丢失、事务 ACID、并发读写无竞态、Compact 自动化 | ✅ 达成（2026-10-29，110×2 用例全绿） |
| **M3: 功能完整** | Week 8 末 | Phase 3 全部通过；Schema/监听/TTL/导入导出/指标/快照可用、文档完善 | ✅ 达成（2026-10-29，258×2 用例全绿） |
| **M4: 生产就绪** | Week 10 末 | 全套测试通过、基准报告达标、无 P0/P1 残留、文档齐全 | 🟡 部分达成：单测/文档已就绪；压测与基准报告转 Phase 4 |

---

## 6. 依赖与约束

- **最低 API**：24 (Android 7.0) —— 现有 `minSdk=24` 兼容
- **Kotlin 版本**：项目现用版本（建议 ≥ 1.9）
- **无第三方新增依赖**（除测试框架），纯 JDK/Android API 实现
- **现有模块不受影响**：`StringUtils`、`HttpUtils`、`MusicPlayer`、`WatchDialog` 等完全隔离

---

## 7. 风险与应对

| 风险 | 可能性 | 影响 | 应对策略 |
|------|--------|------|----------|
| WAL 回放逻辑复杂，引入新 Bug | 中 | 高 | 已用 `RedoLogTest` / `RegistryRedoRecoveryTest` 覆盖截断、TX 批、checkpoint；v3.0 若新增 redo 类型必须补同类状态机测试 |
| MVCC 索引内存占用增长 | 低 | 中 | 当前选 A（读写锁），无此风险；若后续改 B，需引入快照引用计数与定期合并 |
| Schema 校验性能开销 | 低 | 低 | 默认 `OFF`；仅在注册 Schema 的键路径上拦截；热路径无 Schema 则零开销 |
| TTL 引入 V4 格式导致兼容回退 | 中 | 高 | V3 仍可读可写；首次写 TTL 才升 V4；升级前后各留一组「格式黄金样本」测试；升级前 `createSnapshot` |
| 变更监听在写锁内回调导致死锁 | 中 | 高 | 强制「锁内收集事件、锁外回调」；回调异常吞掉并记录；补并发用例 |
| 旧版本数据无法迁移 | 低 | 高 | 已实现 `LegacyFormatMigrator` + `MigrationReport`，V1/V2 打开即迁移并保留 `.legacy.bak`；详见 `MIGRATION_GUIDE.md` |
| 无回滚点导致无法回退 | 低 | 高 | ✅ 已建立基线：commit `8717415` + tag `v2-phase2-complete`；Phase 3 完成后打 `v3.0` tag |

---

## 8. 下一步行动

Phase 3（v3.0）已完成，`docs/` 四份文档与 258 个用例（debug+release）均已就绪。后续工作：

1. **固化 v3.0 基线**：提交 Phase 3 全部改动（源码 + 测试 + `docs/` + `PLAN.md`），打 tag `v3.0`。
2. **Phase 4：性能与规模化**
   - 补 `androidTest` 压测（10k ops/s 持续 5 分钟无错误）。
   - 产出 `docs/BENCHMARK_REPORT.md`：启动耗时、读写 P50/P99、内存占用、文件大小。
   - 评估大文件启动策略（分段加载/LSM），仅在基准证明必要时启动。
3. **真机可靠性验证**：在 API 24/25 与主流 ROM 上验证杀进程后 redo 回放、`.bak` 自动回退、快照创建/恢复。
4. **技术债清单（不阻塞 v3.0，但需记录）**：
   - `Registry.getRelations()` 返回内部可变对象，外部读写绕过锁 → 建议后续返回只读视图或快照。
   - `compactWal()` 会清空 redo 栈 → 已文档化，但调用方需知晓。
   - `maxEntries`/`maxDepth` 轮转后最旧 undo 历史不可撤销。
   - 事务 `commit()` 失败即结束，不支持重试。
   - `ContentFileAccess` 无随机读写，纯 SAF 场景性能取决于整文件读写。
   - 加密仍未实现，`setEncryptionKey(non-null)` 直接抛异常；如需加密应实现 `FileAccess` 装饰器。
   - Micrometer 适配为 `compileOnly`，接入方需自行提供 `micrometer-core`。

---

> **备注**：本计划基于当前代码库全量阅读制定，若后续发现隐性依赖或业务场景变更，将在周例会上滚动调整。