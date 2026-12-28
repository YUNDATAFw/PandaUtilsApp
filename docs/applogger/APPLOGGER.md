# AppLogger 使用与查询指南

> 适用模块：`app/pandaLibrary/src/main/java/cn/panda/utils/library/AppLogger.java`
> 本文覆盖：初始化、写入、文件管理，以及新增的分页查询、反向分页、索引加速与筛选。

---

## 1. 快速开始

`AppLogger` 为进程内单例，建议在 `Application.onCreate()` 初始化：

```java
AppLogger.getInstance()
        .setLocation(AppLogger.LogLocation.INTERNAL_FILES) // 默认 INTERNAL_FILES
        .setStorageMode(AppLogger.StorageMode.TXT_ONLY)    // 默认 TXT_ONLY
        .setMaxFileSize(2 * 1024 * 1024L)                  // 默认 2MB
        .setMaxKeepDays(7)                                 // 默认 7 天
        .setMaxTotalSize(50 * 1024 * 1024L)                // 默认 50MB
        .setMinLogLevel(AppLogger.DEBUG)                   // 默认 VERBOSE
        .init(context);

AppLogger.i("MainActivity", "用户登录成功");
AppLogger.e("Network", "请求失败", exception);
```

安全退出时调用 `AppLogger.getInstance().release()`（停止异步线程并关闭文件流）。需要立即落盘时可调用 `flush()`。

### 1.1 常用配置

| 配置方法 | 默认值 | 说明 |
|---|---|---|
| `setLocation(LogLocation)` | `INTERNAL_FILES` | `INTERNAL_CACHE` / `INTERNAL_FILES` / `EXTERNAL_CACHE` / `EXTERNAL_FILES` / `CUSTOM` |
| `setCustomPath(path)` | 空 | `CUSTOM` 时必须设置 |
| `setStorageMode(StorageMode)` | `TXT_ONLY` | `TXT_ONLY` / `BINARY_ONLY` / `BOTH` |
| `setFileNamePrefix` / `setFileNameSuffix` | `Log_` / `.txt` | TXT 文件名规则 |
| `setBinaryFileNameSuffix` | `.bin` | 二进制文件名后缀 |
| `setDateFormat` | `yyyy-MM-dd` | 日期分片格式 |
| `setMaxFileSize` / `setMaxKeepDays` / `setMaxTotalSize` | 2MB / 7 天 / 50MB | 分片与清理策略 |
| `setWriteToFile` / `setWriteToLogcat` | true / true | 输出目标 |
| `setAsyncMode` | true | 异步写入；false 时同步写 |
| `setMinLogLevel` | `VERBOSE` | 低于该级别的日志忽略 |
| `setBufferSize` | 4096 | 文件写缓冲 |
| `addCallback` / `removeCallback` | — | 实时日志回调（回调线程非主线程） |

### 1.2 二进制存储格式

`BINARY_ONLY` / `BOTH` 每条日志的字节布局（用于排查和外部解析）：

```text
[1B 魔数 0x7A][1B 版本 0x01][1B 级别][8B 毫秒时间戳]
[1B TAG长度][N B TAG UTF-8]
[2B 消息长度][N B 消息 UTF-8]
[1B 是否有异常 0/1]（有异常时 [2B 异常长度][N B 异常文本]）
```

级别编码：`0x02=VERBOSE 0x03=DEBUG 0x04=INFO 0x05=WARN 0x06=ERROR 0x07=ASSERT`。

---

## 2. 查询接口总览

| 接口 | 执行线程 | 用途 |
|---|---|---|
| `getLogs()` / `getLogs(LogFilter)` | 调用线程 | **已废弃**，全量加载，仅兼容旧代码 |
| `getLogsPaged(page, pageSize[, filter])` | 调用线程 | 正序分页（旧 → 新），建议在 IO 线程调用 |
| `getLogsPagedAsync(page, pageSize[, filter], callback)` | 后台线程（异步模式） | 正序分页异步回调 |
| `getLogsPagedReverse(page, pageSize, filter)` | 调用线程 | 倒序分页（新 → 旧），适合“加载更多” |
| `getLogsPagedReverseAsync(page, pageSize, filter, callback)` | 后台线程（异步模式） | 倒序分页异步回调 |
| `getLogsWithIndex(filter, limit)` | 调用线程 | 开启索引后正序取前 `limit` 条 |
| `getLogsWithIndexReverse(filter, limit)` | 调用线程 | 开启索引后倒序取前 `limit` 条 |
| `getTotalLogSize()` | 调用线程 | 当前日志目录总字节数 |
| `clearLogs()` | 调用线程 | 清空日志文件 |

### 2.1 分页参数与返回

- `page` 从 **0** 开始；小于 0 会被纠正为 0。
- `pageSize <= 0` 时回退为 **100**。
- `PagedResult` 字段：
  - `entries`：当前页日志（倒序接口为时间倒序，其余为时间正序）；
  - `totalEstimated`：**估算**总条数（按文件大小粗略换算：TXT 约 100B/条，BINARY 约 150B/条），不是精确计数；
  - `hasMore`：是否可能还有更多（基于估算与是否提前凑满页的启发式判断）；
  - `page` / `pageSize`：实际使用的参数。
- `StorageMode.BOTH` 时查询只读取 TXT 文件（避免重复返回两份日志）。

### 2.2 同步分页示例

```java
AppLogger logger = AppLogger.getInstance();
AppLogger.PagedResult page = logger.getLogsPaged(0, 100);
for (AppLogger.LogEntry entry : page.entries) {
    Log.d("AppLog", entry.toString()); // timestamp/level/tag/message/throwable
}
boolean hasMore = page.hasMore;
```

### 2.3 异步分页示例（推荐用于 UI）

```java
logger.getLogsPagedAsync(0, 100, AppLogger.LogFilter.builder()
        .minLevel(AppLogger.WARN)
        .tags("Network", "Auth")
        .keyword("timeout")
        .build(), new AppLogger.LogQueryCallback() {
    @Override
    public void onSuccess(List<AppLogger.LogEntry> entries, long totalEstimated,
                          boolean hasMore, int page, int pageSize) {
        // 回调在后台线程，更新 UI 请切主线程
        runOnUiThread(() -> render(entries, hasMore));
    }

    @Override
    public void onError(Exception e) {
        Log.w("AppLog", "query failed", e);
    }
});
```

> 未初始化时异步回调直接 `onSuccess(空列表, 0, false, page, pageSize)`；`setAsyncMode(false)` 时异步方法退化为在当前线程执行后回调。

### 2.4 反向分页（最新日志在前）

```java
// page=0 返回最新的一页
AppLogger.PagedResult latest = logger.getLogsPagedReverse(0, 50,
        AppLogger.LogFilter.builder().minLevel(AppLogger.ERROR).build());

// 异步版本
logger.getLogsPagedReverseAsync(0, 50, filter, callback);
```

> TXT 反向读取需要扫描文件后反转（小文件可接受）；BINARY 支持带跳过的反向读取优化。

### 2.5 筛选条件 `LogFilter`

通过 `LogFilter.builder()` 组合，全部可选、AND 关系：

| Builder 方法 | 说明 |
|---|---|
| `minLevel(int)` / `maxLevel(int)` | 日志级别范围（包含边界） |
| `startTime(long)` / `endTime(long)` | 毫秒时间戳范围（包含边界） |
| `keyword(String)` | 不区分大小写，匹配 message 或 throwable |
| `tags(String...)` / `tags(List<String>)` | TAG 白名单，精确匹配任意一个即通过 |

`LogEntry` 为只读数据类：`timestamp`、`level`、`tag`、`message`、`throwable`。

---

## 3. 索引模式（大数据量毫秒级查询）

默认关闭。适合日志量较大（>10MB）且频繁查询/筛选的场景。

```java
AppLogger logger = AppLogger.getInstance();
logger.setIndexEnabled(true);   // 开启索引模式（首次查询按文件构建并缓存）
boolean enabled = logger.isIndexEnabled();

// 正序/倒序取前 N 条（带筛选）
List<AppLogger.LogEntry> errors = logger.getLogsWithIndex(
        AppLogger.LogFilter.builder().minLevel(AppLogger.ERROR).build(), 200);
List<AppLogger.LogEntry> newest = logger.getLogsWithIndexReverse(null, 200);

// 手动异步重建全部索引（异步模式下有效）
logger.rebuildIndexAsync();

// 关闭并清空索引缓存
logger.setIndexEnabled(false);
```

要点与注意事项：

- 索引按**文件粒度**缓存，以 `lastModified + length` 校验有效性；文件变化后下次查询自动重建。
- 查询前会先 `flush()` 确保最新日志写入文件；再次查询前若文件刚变化会重建对应文件索引。
- 索引会把文件全部条目缓存在内存中，日志很大时请评估内存占用；建议在后台线程首次触发构建，或先调用 `rebuildIndexAsync()`。
- 必须先 `setIndexEnabled(true)`，否则 `getLogsWithIndex*` 返回空列表。
- `rebuildIndexAsync()` 依赖异步 Handler；同步模式（`setAsyncMode(false)`）下无操作，可直接通过重新查询触发重建。
- `BOTH` 模式索引同样只基于 TXT 文件；`BINARY_ONLY` 基于二进制文件。
- 未开启索引时，分页接口按页跳过前面条目（正序 TXT/BINARY、倒序 BINARY 均有跳过优化），无需全量加载所有条目到返回列表。

---

## 4. 性能与测试基线

`AppLoggerPerformanceTest` 生成 10,000 条二进制日志（每条 50–150B）验证：

- 正序分页读取前 3 页（每页 500 条）耗时 < 1s；
- 全量读取条数准确（10,000 条）。

> 该测试直接覆盖核心二进制读取逻辑，不依赖 Android `Context`；完整初始化路径仍需真机/仪器测试覆盖。

---

## 5. 迁移建议

- 将 `getLogs()` / `getLogs(filter)` 替换为 `getLogsPaged*`，避免一次性加载全部日志造成内存峰值与卡顿。
- 日志展示页优先使用 `Async` 分页 + `hasMore` 实现“加载更多”；实时滚动日志使用 `getLogsPagedReverse*`。
- 日志文件超过 10MB 或需要频繁按 TAG/关键字筛选时，开启 `setIndexEnabled(true)`。
- 实时回调 `LogCallback` 仍在异步线程触发，不要直接操作 View。
