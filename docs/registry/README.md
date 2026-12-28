# Registry 模块

> 源码：`app/pandaLibrary/src/main/java/cn/panda/utils/library/Registry/`
> 包名：`cn.panda.utils.library.Registry`
> 版本基线：v3.0（磁盘格式 V3/V4）

Registry 是面向嵌入式场景的纯 Java 键值/关系存储引擎：零第三方运行时依赖、支持线程安全读写、ACID 事务、Undo/Redo、关系（REF）、TTL、Schema 校验、变更监听、指标、JSON 导入导出、快照与崩溃恢复。

---

## 1. 模块架构

```mermaid
flowchart TB
    API["应用层 API：get/set/事务/关系/TTL/Schema/监听/导入导出/快照"] --> Facade["Registry 门面"]
    Facade --> Lock["ReentrantReadWriteLock + memtable + undo/redo"]
    Facade --> Storage["存储与编码层"]
    Storage --> FileBackend["FileBackend / RedoLog / WALBackend"]
    Storage --> Aux["IndexTable / IdManager / RelationCodec / TtlManager / Compressor"]
    Storage --> Access["FileAccess"]
    Access --> Local["LocalFileAccess（file://）"]
    Access --> SAF["ContentFileAccess（content:// SAF）"]
```

### 1.1 写入与持久化流程

```mermaid
flowchart LR
    Set["set / delete / addRelation"] --> Redo["写 redo 日志"]
    Redo --> Mem["更新 memtable / 索引 / 关系 / TTL"]
    Mem --> Wal["记录 WAL（undo/redo 历史）"]
    Wal --> Event["释放写锁后投递 RegistryEvent"]
    Mem --> Auto["定时/阈值触发 save"]
    Auto --> Snapshot["序列化快照"]
    Snapshot --> Tmp["写 .tmp + fsync"]
    Tmp --> Rename["原子 rename + 保留 .bak"]
```

---

## 2. 快速示例

```java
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
    registry.close(); // 先 save()，再停止后台线程
}
```

> `close()` 必须调用；需要强持久化语义时，在关键写入后显式 `save()`。

---

## 3. 文档入口

| 文档 | 内容 |
|------|------|
| [API.md](API.md) | 快速开始、生命周期、键值/类型/关系/事务/Undo-Redo/TTL/Schema/监听/指标/导入导出/快照 API、异常与调优建议 |
| [DESIGN_DOC.md](DESIGN_DOC.md) | 目标与非目标、分层架构、内存模型、并发与锁、写入路径、持久化、redo/WAL、Compact、关系/TTL/Schema、导入导出、快照、指标、版本演进、失败恢复矩阵 |
| [FORMAT_V3.md](FORMAT_V3.md) | V3/V4 磁盘格式：header、ID 区、索引区、数据区、关系段、TTL 段、redo/WAL 记录、CRC、V1/V2 差异 |
| [MIGRATION_GUIDE.md](MIGRATION_GUIDE.md) | V1/V2 到 V3/V4 兼容矩阵、自动迁移、`.legacy.bak`、`MigrationReport`、失败回滚、破坏性变化 |
| [根目录重构计划](../../PLAN.md) | Registry 模块重构历史与任务记录 |

---

## 4. 已知边界

- 不支持多进程/多实例同时写同一文件。
- 不支持分布式复制、集群。
- 内置加密尚未实现：设置 `encryptionKey(non-null)` 会直接抛 `UnsupportedOperationException`（fail-fast）。
- `ContentFileAccess`（SAF `content://`）仅支持整文件读写，不支持随机访问。
- 默认最低支持 Android API 24，不依赖 `java.time` / `java.nio.file`。

返回 [文档总索引](../README.md)。
