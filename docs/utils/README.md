# 基础工具（Utils）模块

> 源码：`app/pandaLibrary/src/main/java/cn/panda/utils/library/` 根目录下的 `*.java` / `*.kt`
> 包名：`cn.panda.utils.library`

本目录收录 `pandaLibrary` 中与具体业务无关的基础工具类文档，按用途分为编码/字节处理、字符串、URL、文件、设备信息与崩溃处理。

---

## 1. 工具总览

```mermaid
flowchart TB
    subgraph Encode["编码与字节"]
        Base64["Base64Utils<br/>字符串/Bitmap/文件 Base64"]
        Bytes["ByteArrayUtils<br/>基础类型/Hex/字节操作"]
        Hash["HashUtils<br/>字符串/文件/流哈希与校验"]
    end

    subgraph Text["文本与 URL"]
        StringTool["StringUtils<br/>判空/校验/格式化/脱敏/转换"]
        UrlTool["UrlBuilder<br/>多域名 URL 链式构建"]
    end

    subgraph FileGroup["文件与诊断"]
        FileTool["FileUtils<br/>路径/读写/复制/搜索/压缩/哈希"]
        DeviceTool["DeviceInfoUtils<br/>设备/系统/网络/电池/存储信息"]
        CrashTool["CrashHandler<br/>全局未捕获异常日志"]
    end

    Base64 --> Bytes
    Bytes --> Hash
    StringTool --> Hash
    StringTool --> UrlTool
    FileTool --> DeviceTool
    FileTool --> CrashTool
```

| 工具类 | 源码 | 形态 | 主要用途 | 文档 |
|--------|------|------|----------|------|
| `Base64Utils` | `Base64Utils.kt` | Kotlin `object` | 字符串、字节、Bitmap、文件与 Base64 互转 | [Base64Utils.md](Base64Utils.md) |
| `ByteArrayUtils` | `ByteArray.kt` | Kotlin `object` | int/long/short、Hex、Base64、拼接切片、常量时间比较、MD5/SHA-256 | [ByteArrayUtils.md](ByteArrayUtils.md) |
| `HashUtils` | `HashUtils.kt` | Kotlin `object` | MD5/SHA-1/SHA-2 哈希（字节/字符串/文件/流）与十六进制校验 | [HashUtils.md](HashUtils.md) |
| `StringUtils` | `StringUtils.kt` | Kotlin `class` + `companion object` | 判空/默认值/空白/比较/校验/格式化/脱敏/编码/转换 | [StringUtils.md](StringUtils.md) |
| `UrlBuilder` | `UrlBuilder.java` | Java 单例 | 默认域名 + 别名域名 + 路径/参数链式构建 URL | [UrlBuilder.md](UrlBuilder.md) |
| `FileUtils` | `FileUtils.java` | Java 静态工具 | 目录获取、路径处理、读写、复制、压缩、哈希、搜索、监听 | [FileUtils.md](FileUtils.md) |
| `DeviceInfoUtils` | `DeviceInfoUtils.java` | Java 静态工具 | 设备/系统/CPU/内存/存储/电池/网络/IP/MAC/传感器等 | [DeviceInfoUtils.md](DeviceInfoUtils.md) |
| `CrashHandler` | `CrashHandler.java` | Java 单例 | 捕获未处理异常、写崩溃文件、回调、自动清理 | [CrashHandler.md](CrashHandler.md) |

---

## 2. 使用建议

- **Java 调用注意**：Kotlin `object` / `companion object` 若未标注 `@JvmStatic`，Java 侧需通过 `INSTANCE` 或 `Companion` 调用；各文档已按源码标注准确的调用方式。
- **主线程 IO**：`FileUtils`、`Base64Utils` 文件转换、`CrashHandler` 初始化等涉及磁盘读写，建议放在后台线程；`CrashHandler` 回调线程见其文档。
- **文件压缩/解压**：`FileUtils.zip/unzip` 提供简单同步压缩能力；带进度、取消、Zip Slip 防护的异步解压优先使用 [ZipExtractor](../zip/README.md)。
- **存储选型**：简单键值或少量结构化数据可用 [Sql 模块](../sql/README.md)；需要事务、关系、TTL、快照、崩溃恢复时使用 [Registry](../registry/README.md)。

返回 [文档总索引](../README.md)。
