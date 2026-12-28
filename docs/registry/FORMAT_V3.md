# Registry 磁盘格式规范（V3 / V4）

> 适用代码：`app/pandaLibrary/src/main/java/cn/panda/utils/library/Registry/`
> 对应任务：P3-0、P3-4
> 最后更新：2026-10-29
>
> 本文描述 **落盘字节格式**。导入/导出的 JSON 不是存储格式，见 [API.md](API.md) 的导入导出章节。

---

## 1. 范围与术语

| 术语 | 含义 |
|------|------|
| 主文件 | `<registryName>.regbin`，键值、索引、关系、TTL 元数据的唯一权威副本 |
| redo | `<registryName>.regbin.redo`，写前日志，用于崩溃后重放已确认写入 |
| WAL | `<registryName>.regbin.wal`，undo/redo **历史**，不是崩溃恢复日志 |
| `.bak` | 上一次成功保存的主文件备份，主文件损坏时自动回退 |
| `.legacy.bak` | V1/V2 自动迁移前保留的原始字节，不会被普通 `save()` 覆盖 |
| `.corrupt` | 被隔离的损坏文件或损坏 redo 文件 |
| `.tmp` | 原子替换过程中的临时文件 |

所有多字节整数均为 **大端序（big-endian）**。`u8/u16/u32` 表示无符号语义，但读取时按 Java 的 `byte/short/int` 承载，需要时用 `& 0xFF` / `& 0xFFFFL` / `& 0xFFFFFFFFL` 扩展。字符串统一为 **UTF-8**，长度单位均为字节数。

支持读写的版本：

| 版本 | header 大小 | 写支持 | 说明 |
|------|-------------|--------|------|
| V1 | 28 | ❌ 只读 | 仅作为迁移输入 |
| V2 | 31 | ❌ 只读 | 仅作为迁移输入 |
| V3 | 39 | ✅ | 默认写入格式 |
| V4 | 47 | ✅ | 存在 TTL 元数据时写入；一旦写 V4 不回退 |

> 写入端只产出 V3/V4。V1/V2 的写入 API 已删除，打开时自动迁移并覆盖主文件（见 [MIGRATION_GUIDE.md](MIGRATION_GUIDE.md)）。

---

## 2. 主文件整体布局

### 2.1 V3

```text
+-------------------------------+
| header (39 bytes)             |
+-------------------------------+
| id section                    |  nextId(8) + id bitmap(N)
+-------------------------------+
| index section                 |  count 条索引项，连续排列
+-------------------------------+
| data section                  |  各 value 的 MsgPack 负载（可整体压缩）
+-------------------------------+
| relations section             |  count(4) + N 条关系
+-------------------------------+
```

### 2.2 V4

```text
+-------------------------------+
| header (47 bytes)             |
+-------------------------------+
| id section                    |
+-------------------------------+
| index section                 |
+-------------------------------+
| data section                  |
+-------------------------------+
| relations section             |
+-------------------------------+
| TTL metadata section          |  version(4) + count(4) + N 条
+-------------------------------+
```

V4 只是在 V3 末尾追加 TTL 扩展段，并扩展 header 的两个偏移字段；前四段的语义与 V3 完全相同。

---

## 3. Header

### 3.1 字段表

| 偏移 | 大小 | 字段 | 类型 | 说明 |
|------|------|------|------|------|
| 0 | 4 | `magic` | bytes | 固定 `52 47 42 00`，即 `"RGB\0"` |
| 4 | 2 | `version` | u16 | 1/2/3/4 |
| 6 | 1 | `flags` | u8 | 见 3.2 |
| 7 | 1 或 4 | `keyCount` | V1: u8；V2+：i32 | 索引项数量 |
| 11 | 4 | `indexOffset` | i32 | 索引段起始绝对偏移 |
| 15 | 4 | `dataOffset` | i32 | 数据段起始绝对偏移 |
| 19 | 4 | `relationsOffset` | i32 | V3+：关系段起始绝对偏移 |
| 23 | 4 | `relationsLength` | i32 | V3+：关系段字节数 |
| 27 | 8 | `nextId` | i64 | 下一个可分配的条目 ID |
| 35 | 4 | `metaOffset` | i32 | **V4 only**：TTL 扩展段起始绝对偏移 |
| 39 | 4 | `metaLength` | i32 | **V4 only**：TTL 扩展段字节数 |
| 35（V3）/ 43（V4） | 4 | `crc32` | u32 | 全文件 CRC32；计算时本字段按 0 处理 |

> V1/V2 没有 `relationsOffset/relationsLength`，数据段一直延伸到文件末尾，旧格式中的关系以数据条目形式存在。
>
> V1 的 `keyCount` 只有 1 字节，因此后续字段整体前移 3 字节：`indexOffset=8`、`dataOffset=12`、`nextId=16`、`crc32=24`。V2 起为 `indexOffset=11`、`dataOffset=15`、`nextId=19`、`crc32=27`，V3/V4 再在 `nextId` 后插入关系段字段（V4 还有 TTL 段字段）。
>
> V1 文件可以超过 255 个 key：读取端不信任 1 字节的 `keyCount`，最终以索引区实际扫描出的条目数为准。

### 3.2 flags

| bit | 常量 | 含义 |
|-----|------|------|
| 0 | `FLAG_COMPRESSED` | data section 使用 DEFLATE 压缩 |
| 1 | `FLAG_ENCRYPTED` | 预留；当前实现不支持加密 |
| 2 | `FLAG_CRC_FULL` | CRC 覆盖整个文件；未设置时按旧版 body-only 算法校验 |

当前写入端总是设置 `FLAG_CRC_FULL`。读取端兼容两种 CRC 算法：

- **全文件 CRC**：`CRC32(file[0 .. crcOffset))` + `CRC32(0x00000000)` + `CRC32(file[crcOffset+4 .. EOF))`。
- **旧版 body-only CRC**：`CRC32(file[headerSize .. EOF))`。

结构性校验（magic、版本、偏移范围、`keyCount` 一致性、关系段、TTL 段）在 CRC 之前执行，以便给出更精确的异常信息。

---

## 4. ID 段

位于 header 之后、索引段之前：

```text
nextId   i64         与 header.nextId 相同
bitmap   byte[...]   IdManager 序列化后的位图负载
```

长度由 `indexOffset - headerSize - 8` 决定。位图记录已分配/已释放的 ID；`nextId` 是分配上界。compact 不重排 ID，因此外部保存的 ID 在 compact 后仍然有效。

---

## 5. 索引段

从 `indexOffset` 到 `dataOffset`，连续存放 `keyCount` 条索引项，无分隔符：

```text
id        i64        条目 ID
nameLen   u16        key 的 UTF-8 字节数
name      byte[nameLen]
typeId    u8         类型 ID，见第 7 节
offset    i32        value 在“解压后的 data section”中的逻辑偏移
length    i32        value 负载字节数
```

单个索引项最小 19 字节（空 key + 0 长度值）。索引项按 key 名称排序。`offset + length` 必须落在逻辑数据区内，否则抛出 `FileCorruptedException`。

> 压缩只作用于 data section 整体。索引中的 `offset/length` 始终指向 **解压后的逻辑数据**，与文件中的物理偏移无关。

---

## 6. 数据段

从 `dataOffset` 到 `relationsOffset`（V1/V2 到 EOF）。每个 value 是 `Serializer.serialize()` 产出的 MsgPack 负载，按写入顺序拼接；条目之间没有长度前缀，长度来自索引。

若 `flags & FLAG_COMPRESSED != 0`，整个数据段是一个 DEFLATE 流，读取时先整体解压，再按索引切分。压缩阈值由 `RegistrySettings.setCompressThreshold(int)` 控制（默认 64 字节）；压缩后不变小则不设置压缩标志。

---

## 7. 类型 ID 与负载

| ID | 常量 | Java 值 | MsgPack/负载表示 |
|----|------|---------|------------------|
| `0x00` | `NULL` | `null` | nil |
| `0x01` | `BOOL` | `Boolean` | bool |
| `0x02` | `INT` | `Byte/Short/Integer/Long` | 整数；按 MsgPack 宽度还原为 `Integer` 或 `Long`，推荐用 `getInt()` 或 `get()` + `Number` 转换 |
| `0x03` | `FLOAT` | `Float/Double` | 浮点；`float` 与 `double` 共用 ID，按 MsgPack 精度还原 |
| `0x04` | `STRING` | `String` | UTF-8 字符串 |
| `0x05` | `BYTES` | `byte[]` | bin |
| `0x06` | `LIST` | `List<?>` | array |
| `0x07` | `DICT` | `Map<?,?>` | map |
| `0x08` | `TUPLE` | `RegistryTuple` 或非 `byte[]` 数组 | array；读取还原为 `RegistryTuple` |
| `0x09` | `SET` | `Set<?>` | array；读取还原为 `LinkedHashSet` |
| `0x10` | `DATETIME` | `RegistryDateTime` | map：ISO-8601 字符串 + epoch millis |
| `0x11` | `TIMESTAMP` | `RegistryTimestamp` | int64 epoch millis |
| `0x12` | `REF` | 旧格式关系 | 仅迁移读取 |
| `0x13` | `MULTI` | `RegistryMulti` | array，有序、允许重复 |
| `0x14` | `ASSOC_ONEWAY` | 旧格式关系 | 仅迁移读取 |
| `0x15` | `ASSOC_MUTUAL` | 旧格式关系 | 仅迁移读取 |
| `0xFE` | `TOMBSTONE` | 旧格式墓碑 | 仅迁移读取 |
| `0xFF` | `DELETED` | 旧格式删除标记 | 仅迁移读取 |

`Serializer.getTypeId(Object)` 对未知 Java 类型抛出 `InvalidTypeError`，不再静默降级为 `NULL`。

`DATETIME` 的具体负载是一个 MsgPack map，至少包含：

```text
"iso8601" -> String   ISO-8601 文本（UTC，含毫秒）
"epochMillis" -> long  UTC epoch 毫秒
```

读取时以 `epochMillis` 为准，`iso8601` 用于可读性与跨语言展示。

---

## 8. 关系段（V3+）

格式：

```text
count       u32
entry*count:
  type      u8      1=REF, 2=ONEWAY, 3=MUTUAL
  srcLen    u16
  source    byte[srcLen]   UTF-8
  tgtLen    u16
  target    byte[tgtLen]   UTF-8
```

约束：

- 所有 `(type, source, target)` 按 `type -> source -> target` 升序排列，因此相同关系集合的编码字节唯一。
- 单个 key 的 UTF-8 长度不得超过 65535 字节。
- 同一 source 最多一个 `REF` 目标；`MUTUAL` 以无向对存储；`ONEWAY` 允许一个 source 指向多个 target。
- 解码时校验 count 上界、截断、未知类型、UTF-8 边界和尾部多余字节。

关系段与数据段中的 key 相互独立：关系只引用 key 名称，不引用 ID。删除 key 时由 Registry 负责级联移除关系。

---

## 9. TTL 扩展段（V4）

只有存在 TTL 元数据时才写 V4。段格式：

```text
version   i32       固定 1
count     i32       <= 1,000,000
entry*count:
  nameLen i32
  name    byte[nameLen]   UTF-8
  expire  i64             UTC epoch millis
```

条目按 key 升序排列，保证同一 TTL 集合编码稳定。`expire` 是绝对时间，不是剩余时间；导出 JSON 时才转换为剩余毫秒。

升级规则：

1. 无 TTL 的文件保持 V3。
2. 首次 `setTtl()` 后，下一次保存写 V4。
3. 一旦当前实例写入过 V4，即使 TTL 全部清空，也不会回退到 V3（`loadedVersion >= 4`）。
4. V3 读取端忽略 V4 扩展段是不允许的；本实现不做「降级写」，旧版本客户端不应打开 V4 文件。

---

## 10. redo 日志格式

文件：`<registryName>.regbin.redo`。

```text
header (16 bytes):
  magic      4    "RGD\0" = 52 47 44 00
  version    u16  1
  headerSize u16  16
  reserved   i64  0

record:
  seq        i64   单调递增
  type       u8    1=UPSERT 2=DELETE 3=RELATIONS 4=TX 5=TTL_METADATA
  payloadLen i32
  payload    byte[payloadLen]
  crc32      u32   覆盖 seq + type + payloadLen + payload
```

记录按追加方式写入并 `fsync`。加载时遇到截断/CRC 失败的 **尾部记录** 会停止并重写有效前缀；不会因为尾部半条记录丢弃前面的记录。

### 10.1 payload

| type | payload |
|------|---------|
| `UPSERT` | `typeId u8` + `keyLen u16` + `key` + `dataLen i32` + `data` |
| `DELETE` | `keyLen u16` + `key` |
| `RELATIONS` | `len i32` + 关系段的完整编码 |
| `TTL_METADATA` | `len i32` + TTL 扩展段的完整编码 |
| `TX` | `count i32` + `count * (innerType u8 + innerLen i32 + innerPayload)` |

`TX` 内部只允许 UPSERT/DELETE/RELATIONS/TTL_METADATA 等非 TX 记录。事务的所有内层记录作为一个外层 TX 记录追加，CRC 覆盖整个批次；重放时按顺序应用，因此事务在 redo 层也是原子的。

### 10.2 checkpoint

`save()` 成功后，Registry 调用 `clearUpTo(lastSeq)` 重写 redo 文件，丢弃已进入主文件的记录。若重写过程中崩溃，主文件与 redo 至少有一份完整数据；最坏情况是重复应用幂等 upsert/delete。

---

## 11. WAL（undo 历史）格式

文件：`<registryName>.regbin.wal`。

```text
header (16 bytes):
  magic   4    "RGW\0" = 52 47 57 00
  version u16  1
  count   u16  条目数（上限 65535）
  reserved i32 0

entry:
  timestamp i64
  txId      i32
  opType    i32   1=SET 2=DELETE 3=ADD 4=LINK 5=ASSOCIATE 6=DISSOCIATE
  targetId  i64
  nameLen   u16
  oldName   byte[nameLen]
  oldType   i32
  valueLen  i32
  oldValue  byte[valueLen]
```

WAL 保存的是 **旧值**，用于 undo/redo 和关系回滚，不参与崩溃恢复。每次写操作后整文件重写（先写 `.tmp`、`fsync`、再 rename/覆盖），因此条目数超过 `walMaxEntries` 时由轮转策略裁剪最旧历史。

redo 与 WAL 职责严格分离：

- 崩溃后：重放 `.redo`。
- 用户撤销/重做：读取 `.wal`。
- `save()`：主文件 checkpoint + 清理 redo + 持久化 WAL。

---

## 12. V1/V2 差异

| 项目 | V1 | V2 | V3/V4 |
|------|----|----|-------|
| header 大小 | 28 | 31 | 39 / 47 |
| keyCount | u8 | i32 | i32 |
| 关系存储 | 数据条目 `REF/ASSOC_*` | 同 V1 | 独立关系段 |
| 关系段 | 无 | 无 | 有 |
| TTL 扩展段 | 无 | 无 | V4 有 |
| 写入 | 不再支持 | 不再支持 | 支持 |
| 读取 | 支持（迁移输入） | 支持（迁移输入） | 支持 |

V1/V2 中关系条目的 value 是目标 key 的 UTF-8 字节。迁移时：

- `REF` → `ref` 关系；源条目 value 改写为 `NULL`。
- `ASSOC_ONEWAY` → `oneway` 关系；源条目 value 改写为 `NULL`。
- `ASSOC_MUTUAL` → `mutual` 关系；源条目 value 改写为 `NULL`。
- 目标不存在、成环、自引用、同源冲突 → 丢弃并计入迁移报告。
- `MULTI/TOMBSTONE/DELETED` → 原字节降级为 `BYTES` 保留。

详见 [MIGRATION_GUIDE.md](MIGRATION_GUIDE.md)。

---

## 13. 兼容性与校验规则

读取顺序：

1. 文件至少 28 字节。
2. magic 必须为 `RGB\0`。
3. 版本必须是 1/2/3/4。
4. header 长度足够。
5. 偏移非负、顺序合理、不越界。
6. 索引项逐条反序列化，`keyCount` 与索引区实际条目数一致。
7. V3+ 关系段偏移/长度连续且能完整解码。
8. V4 TTL 段偏移/长度连续且能完整解码。
9. 最后校验 CRC32。

主文件读取失败时，`FileBackend` 会尝试 `<name>.regbin.bak`；备份也失败则抛出原始异常。损坏文件会被隔离为 `.corrupt`，避免下次启动反复失败。

---

## 14. 格式黄金样本建议

新增格式字段时，至少冻结以下样本：

- 一个 V3 单 key 文件：断言 header 各偏移、index/data offset、CRC。
- 一个 V3 多 key + 关系文件：断言关系段字节顺序与长度。
- 一个 V4 含 TTL 文件：断言 `metaOffset/metaLength` 与 TTL 条目字节。
- 一个 V1/V2 fixture：断言只读解析与迁移结果。

现有测试中，`LegacyFixture` 冻结了 V1/V2 字节；`FileBackendCorruptionTest` 直接按 header 偏移打补丁；`RelationCodecTest` 校验关系段字节稳定性。修改格式时必须同步更新这些测试和本文件。
