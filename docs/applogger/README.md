# AppLogger 模块

> 源码：`app/pandaLibrary/src/main/java/cn/panda/utils/library/AppLogger.java`
> 完整使用文档：[APPLOGGER.md](APPLOGGER.md)

AppLogger 是 `pandaLibrary` 提供的进程内日志单例，支持 TXT / 二进制两种落盘格式、按天分片、容量与保留天数清理，以及分页/倒序查询和索引加速查询。

---

## 1. 能力概览

```mermaid
flowchart LR
    Call["业务代码 AppLogger.i/e/..."] --> Instance["AppLogger 单例"]
    Instance --> Memory["异步写队列"]
    Instance --> Logcat["Logcat 输出"]
    Instance --> File["本地日志文件"]
    File --> Query["分页 / 倒序 / 索引查询"]
    Query --> UI["App 日志查看页"]
```

| 能力 | 说明 |
|------|------|
| 统一写入 | `AppLogger.v/d/i/w/e` 及带异常重载 |
| 存储位置 | 内部/外部缓存与文件目录，或自定义路径 |
| 存储格式 | `TXT_ONLY`、`BINARY_ONLY`、`BOTH` |
| 自动分片 | 按日期与单文件大小分片 |
| 自动清理 | 按保留天数和总大小清理旧日志 |
| 查询 | 正序/倒序分页、异步分页、`LogFilter` 筛选 |
| 索引模式 | 按文件缓存索引，适合大数据量快速读取 |
| 实时回调 | `addCallback` 接收新日志（非主线程） |

---

## 2. 快速开始

```java
AppLogger.getInstance()
        .setLocation(AppLogger.LogLocation.INTERNAL_FILES)
        .setStorageMode(AppLogger.StorageMode.TXT_ONLY)
        .setMaxFileSize(2 * 1024 * 1024L)
        .setMaxKeepDays(7)
        .setMaxTotalSize(50 * 1024 * 1024L)
        .setMinLogLevel(AppLogger.DEBUG)
        .init(context);

AppLogger.i("MainActivity", "用户登录成功");
AppLogger.e("Network", "请求失败", exception);
```

退出时调用 `AppLogger.getInstance().release()`；需要立即落盘调用 `flush()`。

---

## 3. 文档入口

- [AppLogger 使用与查询指南](APPLOGGER.md)：配置项、写入、二进制格式、分页/倒序查询、`LogFilter`、索引模式、性能基线与迁移建议。
- 返回 [文档总索引](../README.md)。
