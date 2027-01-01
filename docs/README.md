# PandaUtilsApp 文档中心

本文档中心按工具/模块分类整理 `PandaUtilsApp` 仓库中的 Android 工具库说明与使用文档，面向业务开发者、SDK 集成方和维护者。

> 仓库根目录：`D:\AndroidStudio\Project\PandaUtilsApp`
> 文档组织结构：`docs/<模块>/`
> 约定：所有文档均为 UTF-8 Markdown，示例代码默认面向 Android `minSdk 24`。

---

## 1. 文档导航

| 分类 | 模块/工具 | 文档入口 | 语言/形态 | 说明 |
|------|-----------|----------|-----------|------|
| 基础能力 | AppLogger | [applogger/APPLOGGER.md](applogger/APPLOGGER.md) | Java | 本地日志、分页查询、索引加速 |
| 网络 | HttpUtils | [http/README.md](http/README.md) | Kotlin / Java | OkHttp 封装：请求、下载、SSE、WebSocket、LogCat |
| 蓝牙 | BluetoothUtils | [bluetooth/README.md](bluetooth/README.md) | Kotlin / Java | BLE 双机通信、认证加密、文件传输 |
| 权限 | PermissionHelper | [permission/README.md](permission/README.md) | Kotlin / Java | 运行时权限查询/申请、特殊权限跳转、AppOps、Manifest 扫描、实验性 Root |
| 安全 | Crypto（加密工具） | [crypto/README.md](crypto/README.md) | Kotlin / Java | AES-GCM/CBC-HMAC、PBKDF2 口令加密、RSA-OAEP、摘要/HMAC/签名、文件流式、Android Keystore |
| 存储 | Registry | [registry/README.md](registry/README.md) | Java | 嵌入式键值/关系/TTL 存储引擎 |
| 存储 | Sql（SimpleSQLite / KeyValueStore） | [sql/README.md](sql/README.md) | Java | 轻量 SQLite 管理与 KV 存储 |
| 文件 | Zip（ZipExtractor） | [zip/README.md](zip/README.md) | Java | 异步/同步 ZIP 解压与安全防护 |
| 基础工具 | Utils（Base64/ByteArray/Hash/String/Url/File/DeviceInfo/Crash） | [utils/README.md](utils/README.md) | Kotlin / Java | 常用基础工具集合 |
| Root / 设备管理 | PandaLibrary-RootAdmin | [rootadmin/README.md](rootadmin/README.md) | Kotlin / Java | Root 完整版（Shell/文件/应用/系统/hosts/进程）+ 设备管理员与 Device Owner 完整版 |
| 多媒体 | MusicPlayer | [musicplayer/README.md](musicplayer/README.md) | Java | 基于 Media3 ExoPlayer 的音乐播放模块 |
| UI 组件 | Watch | [watch/README.md](watch/README.md) | Java | 手表端 Fragment 对话框组件 |
| 迁移 | AAR 升级迁移 | [migration/AAR_MIGRATION_GUIDE.md](migration/AAR_MIGRATION_GUIDE.md) | 文档 | 从 v2 升级到 v3.2+ 的迁移指引 |
| 发布 | Maven Central 发布 | [publishing/README.md](publishing/README.md) | 文档 | 发布坐标、签名配置、Central Portal 发布流程 |
| 发布 | 版本发布说明 | [publishing/RELEASE_NOTES.md](publishing/RELEASE_NOTES.md) | 文档 | 各版本新增能力、验证结果与已知限制 |

---

## 2. 模块架构总览

```mermaid
flowchart TB
    App["业务 App"] --> Library["pandaLibrary"]

    subgraph Core["pandaLibrary 核心工具"]
        AppLogger["AppLogger 日志"]
        Http["HttpUtils 网络"]
        Bt["BluetoothUtils 蓝牙"]
        Registry["Registry 存储引擎"]
        Sql["Sql SQLite / KV"]
        Zip["Zip ZIP 解压"]
        Utils["Utils 基础工具"]
        Permission["Permission 权限工具"]
        Crypto["Crypto 加密工具"]
    end

    subgraph Modules["独立 Library 模块"]
        Music["PandaLibrary-MusicPlayer"]
        Watch["PandaLibrary-Watch"]
        RootAdmin["PandaLibrary-RootAdmin"]
    end

    Library --> Core
    App --> Modules
    Utils --> Zip
    Registry --> Utils
    Sql --> Utils
    Http --> Utils
    Bt --> Utils
```

### 2.1 依赖关系速览

```mermaid
flowchart LR
    AppLogger["AppLogger"]
    Http["HttpUtils"]
    Bt["BluetoothUtils"]
    Registry["Registry"]
    Sql["Sql"]
    Zip["Zip"]
    Utils["基础工具"]

    AppLogger -.-> Utils
    Http -.-> Utils
    Bt -.-> Utils
    Registry -.-> Utils
    Sql -.-> Utils
    Zip -.-> Utils
```

> 说明：虚线表示可复用基础工具，并非所有类都有编译期强依赖；实际依赖关系以各模块源码为准。

---

## 3. 按场景快速查找

| 需求 | 推荐入口 |
|------|----------|
| 记录本地运行日志并在 App 内分页查看 | [AppLogger](applogger/APPLOGGER.md) |
| 发起 HTTP 请求、下载文件、上传、SSE、WebSocket | [HttpUtils Kotlin](http/USAGE_KT.md) / [HttpUtils Java](http/USAGE_JAVA.md) |
| 配置 HTTP 请求日志与脱敏 | [LogCat Kotlin](http/USAGE_LOGCAT.md) / [LogCat Java](http/USAGE_LOGCAT_JAVA.md) |
| 两台 Android 设备通过 BLE 互发消息/文件 | [BluetoothUtils](bluetooth/README.md) |
| 查询/申请运行时权限、跳转特殊权限、AppOps、Manifest 扫描 | [PermissionHelper](permission/README.md) |
| AES 加解密、口令派生加密、RSA-OAEP、摘要/HMAC/签名、文件流式加解密、Android Keystore | [Crypto 加密工具](crypto/README.md) |
| 保存结构化键值、关系、TTL 配置数据 | [Registry](registry/README.md) |
| 快速做本地表增删改查或简单 KV 缓存 | [Sql](sql/README.md) |
| 异步解压 ZIP 并显示进度 | [Zip](zip/README.md) |
| 字符串校验/脱敏/格式化、Base64、字节数组转换 | [Utils](utils/README.md) |
| 文件读写、复制、搜索、哈希、压缩 | [FileUtils](utils/FileUtils.md) |
| 获取设备型号/系统/电池/网络/存储信息 | [DeviceInfoUtils](utils/DeviceInfoUtils.md) |
| 捕获全局未处理异常并写入崩溃日志 | [CrashHandler](utils/CrashHandler.md) |
| 构建带多域名的 URL | [UrlBuilder](utils/UrlBuilder.md) |
| Root 检测/授权、持久化 Shell、Root 文件/应用/系统/hosts/进程管理 | [PandaLibrary-RootAdmin](rootadmin/README.md) |
| 设备管理员（Device Admin）与 Device Owner / Profile Owner 策略 | [PandaLibrary-RootAdmin](rootadmin/README.md) |
| 音乐播放、歌词同步、播放列表 | [MusicPlayer](musicplayer/README.md) |
| 手表端弹窗/对话框队列 | [Watch](watch/README.md) |
| 从 AAR v2 升级到 v3.2+ | [AAR 迁移指南](migration/AAR_MIGRATION_GUIDE.md) |
| 查看或执行 Maven Central 发布 | [Maven Central 发布指南](publishing/README.md) |
| 查看各版本变更与发布说明 | [发布说明](publishing/RELEASE_NOTES.md) |

---

## 4. 文档目录结构

```text
docs/
├── README.md                          # 本文档总索引
├── applogger/
│   └── APPLOGGER.md                   # AppLogger 使用与查询指南
├── bluetooth/
│   ├── README.md                      # 蓝牙模块总览
│   ├── USAGE_BLUETOOTH_KT.md          # Kotlin 使用文档
│   ├── USAGE_BLUETOOTH_JAVA.md        # Java 使用文档
│   └── BLUETOOTH_PLAN.md              # 蓝牙模块设计与实施记录
├── permission/
│   └── README.md                      # 权限工具、特殊权限、AppOps、Manifest 扫描与实验性 Root
├── crypto/
│   └── README.md                      # 加密工具：对称/口令/非对称、摘要/HMAC/签名、文件流式、Keystore
├── http/
│   ├── README.md                      # HTTP 模块总览
│   ├── USAGE_KT.md                    # Kotlin HTTP 客户端
│   ├── USAGE_JAVA.md                  # Java HTTP 客户端
│   ├── USAGE_LOGCAT.md                # Kotlin LogCat 拦截器
│   ├── USAGE_LOGCAT_JAVA.md           # Java LogCat 拦截器
│   ├── HTTP_MIGRATION.md              # v3 行为变更清单
│   └── HTTP_PLAN.md                   # HTTP 重构规划与记录
├── registry/
│   ├── README.md                      # Registry 模块总览
│   ├── API.md                         # API 使用指南
│   ├── DESIGN_DOC.md                  # 设计文档
│   ├── FORMAT_V3.md                   # V3/V4 磁盘格式规范
│   └── MIGRATION_GUIDE.md             # V1/V2 迁移指南
├── sql/
│   ├── README.md                      # SQL 模块总览
│   ├── SimpleSQLite.md                # SQLite 管理工具
│   └── KeyValueStore.md               # KV 存储工具
├── zip/
│   └── README.md                      # ZIP 解压工具
├── utils/
│   ├── README.md                      # 基础工具总览
│   ├── Base64Utils.md                 # Base64 转换
│   ├── ByteArrayUtils.md              # 字节数组转换/哈希
│   ├── StringUtils.md                 # 字符串工具
│   ├── UrlBuilder.md                  # URL 构建器
│   ├── FileUtils.md                   # 文件工具
│   ├── DeviceInfoUtils.md             # 设备信息
│   └── CrashHandler.md                # 崩溃处理
├── musicplayer/
│   └── README.md                      # 音乐播放模块
├── rootadmin/
│   └── README.md                      # Root 完整版与设备管理员 / Device Owner 工具模块
├── watch/
│   └── README.md                      # 手表端对话框组件
├── migration/
│   └── AAR_MIGRATION_GUIDE.md         # AAR 升级迁移指南
└── publishing/
    └── README.md                      # Maven Central 发布指南
```

---

## 5. 模块与源码路径对照

| 模块 | 源码位置 | 构建模块 |
|------|----------|----------|
| AppLogger | `app/pandaLibrary/src/main/java/cn/panda/utils/library/AppLogger.java` | `:app:pandaLibrary` |
| HttpUtils | `app/pandaLibrary/src/main/java/cn/panda/utils/library/HttpUtils/` | `:app:pandaLibrary` |
| BluetoothUtils | `app/pandaLibrary/src/main/java/cn/panda/utils/library/BluetoothUtils/` | `:app:pandaLibrary` |
| PermissionHelper | `app/pandaLibrary/src/main/java/cn/panda/utils/library/permission/`（Root 在 `permission/root/`） | `:app:pandaLibrary` |
| Crypto | `app/pandaLibrary/src/main/java/cn/panda/utils/library/crypto/`（Keystore 在 `crypto/keystore/`，内部实现 `crypto/internal/`） | `:app:pandaLibrary` |
| Registry | `app/pandaLibrary/src/main/java/cn/panda/utils/library/Registry/` | `:app:pandaLibrary` |
| Sql | `app/pandaLibrary/src/main/java/cn/panda/utils/library/Sql/` | `:app:pandaLibrary` |
| Zip | `app/pandaLibrary/src/main/java/cn/panda/utils/library/Zip/` | `:app:pandaLibrary` |
| Utils | `app/pandaLibrary/src/main/java/cn/panda/utils/library/*.java`、`*.kt` | `:app:pandaLibrary` |
| MusicPlayer | `app/PandaLibrary-MusicPlayer/src/main/java/cn/panda/utils/library/MusicPlayer/` | `:app:PandaLibrary-MusicPlayer` |
| RootAdmin | `app/PandaLibrary-RootAdmin/src/main/java/cn/panda/utils/library/rootadmin/`（`root/`、`admin/`、`core/`） | `:app:PandaLibrary-RootAdmin` |
| Watch | `app/PandaLibrary-Watch/src/main/java/cn/panda/utils/library/watch/watch/` | `:app:PandaLibrary-Watch` |

---

## 6. 通用集成说明

### 6.1 模块依赖

在 `settings.gradle.kts` 中已经包含：

```kotlin
include(":app")
include(":app:pandaLibrary")
include(":app:PandaLibrary-MusicPlayer")
include(":app:PandaLibrary-RootAdmin")
include(":app:PandaLibrary-Watch")
```

业务 App 按需依赖：

```kotlin
dependencies {
    implementation(project(":app:pandaLibrary"))
    // 可选：
    // implementation(project(":app:PandaLibrary-MusicPlayer"))
    // implementation(project(":app:PandaLibrary-RootAdmin"))
    // implementation(project(":app:PandaLibrary-Watch"))
}
```

### 6.2 最低版本与语言

- `pandaLibrary`：`minSdk 24`、`compileSdk 35`、JVM 11。
- Kotlin 与 Java 均可调用；Kotlin 工具类对 Java 的调用方式（是否需要 `.INSTANCE`）以各工具文档为准。
- 普通运行时权限的查询与申请封装由 `PermissionHelper` / `PermissionRequester` 提供；特殊权限、AppOps、Manifest 扫描与实验性 Root 说明见 [权限工具文档](permission/README.md)。

### 6.3 文档阅读约定

- 每个模块目录的 `README.md` 提供模块定位、能力清单、目录入口与图示。
- 具体用法优先查阅对应工具的 `USAGE_*` / 详细文档。
- 文档中的代码块均标注语言；Mermaid 图示可直接在支持 GFM + Mermaid 的 Markdown 查看器中渲染。
- 代码示例以源码签名为准；若文档与源码不一致，请以源码为准并提交文档修正。

---

## 7. 版本与维护

- 当前 `pandaLibrary` 版本基线：v3.2 及之后的未发版增强。
- 最近完成的重点：新增独立模块 PandaLibrary-RootAdmin（Root 完整版与设备管理员 / Device Owner 完整版，零第三方运行时依赖）、新增 PermissionHelper 权限工具（运行时权限、特殊权限、AppOps、Manifest 扫描、实验性 Root）、新增 Crypto 加密工具（AES-GCM/CBC-HMAC、PBKDF2 口令加密、RSA-OAEP、摘要/HMAC/签名、文件流式、Android Keystore）、BluetoothUtils 双机流程稳定化、AppLogger 分页/索引查询、AAR 迁移指南更新。
- 维护文档时请同步检查：
  1. 相对链接是否可打开；
  2. 代码块是否闭合；
  3. Mermaid 语法是否可渲染；
  4. API 签名是否与源码一致。
