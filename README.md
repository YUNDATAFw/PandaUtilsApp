# PandaUtilsApp

PandaUtilsApp 是一个 Android 工具库示例与集成工程，包含 `pandaLibrary` 核心库以及 `PandaLibrary-MusicPlayer`、`PandaLibrary-Watch` 两个可选模块。

完整工具介绍与使用文档已按模块分类整理到 [`docs/`](docs/README.md)。

---

## 模块一览

| 模块 | 构建路径 | 说明 | 文档 |
|------|----------|------|------|
| pandaLibrary 核心库 | `:app:pandaLibrary` | AppLogger、HttpUtils、BluetoothUtils、Registry、Sql、Zip、基础 Utils | [docs/README.md](docs/README.md) |
| MusicPlayer | `:app:PandaLibrary-MusicPlayer` | 基于 Media3 ExoPlayer 的音乐播放、歌词、播放列表、MediaSession | [docs/musicplayer/README.md](docs/musicplayer/README.md) |
| Watch | `:app:PandaLibrary-Watch` | 手表端 Fragment 对话框、层级与队列管理 | [docs/watch/README.md](docs/watch/README.md) |
| 示例 App | `:app` | 单机自检 / 双机互发测试页面等 | — |

---

## 快速入口

### 文档

- [文档总索引](docs/README.md)
- [AppLogger](docs/applogger/APPLOGGER.md)
- [HttpUtils](docs/http/README.md)
- [BluetoothUtils](docs/bluetooth/README.md)
- [Registry](docs/registry/README.md)
- [Sql（SimpleSQLite / KeyValueStore）](docs/sql/README.md)
- [Zip（ZipExtractor）](docs/zip/README.md)
- [基础工具 Utils](docs/utils/README.md)
- [MusicPlayer](docs/musicplayer/README.md)
- [Watch](docs/watch/README.md)
- [AAR 升级迁移指南](docs/migration/AAR_MIGRATION_GUIDE.md)
- [Maven Central 发布指南](docs/publishing/README.md)

### 构建与测试

在 Windows 下使用 Gradle Wrapper（`gradlew.bat`），Linux/macOS 使用 `./gradlew`：

```bash
# 构建 Debug APK
./gradlew :app:assembleDebug

# 运行核心库单元测试
./gradlew :app:pandaLibrary:testDebugUnitTest

# 运行主模块单元测试
./gradlew :app:testDebugUnitTest
```

模块版本与依赖：

- `minSdk 24`，`compileSdk 35`，JVM 11
- Kotlin 与 Java 双语言可用（具体调用方式见各模块文档）
- 网络依赖 `okhttp`、蓝牙依赖 Nordic `android-ble-library`，首次同步依赖需联网

---

## 集成方式

### 项目内依赖

```kotlin
dependencies {
    implementation(project(":app:pandaLibrary"))

    // 可选模块
    // implementation(project(":app:PandaLibrary-MusicPlayer"))
    // implementation(project(":app:PandaLibrary-Watch"))
}
```

### Maven Central 引入

已发布的模块坐标为：

```kotlin
dependencies {
    implementation("io.github.yundatafw:panda-library:1.0.0-alpha01")
    implementation("io.github.yundatafw:music-player:1.0.0-alpha01")
}
```

`PandaLibrary-Watch` 暂不发布到 Maven Central。完整坐标、版本发布流程与签名配置见 [Maven Central 发布指南](docs/publishing/README.md)。

### AAR 引入

通过 AAR 集成的项目请参考 [pandaLibrary AAR 升级迁移指南](docs/migration/AAR_MIGRATION_GUIDE.md)，其中包含替换 AAR、破坏性变更、新增能力与升级验证清单。

---

## 目录结构

```text
PandaUtilsApp/
├── app/                               # 示例 App
├── app/pandaLibrary/                  # 核心 Android Library
├── app/PandaLibrary-MusicPlayer/      # 音乐播放 Library
├── app/PandaLibrary-Watch/            # 手表端对话框 Library
├── docs/                              # 分类文档中心
└── gradle/                            # Gradle Version Catalog 与 Wrapper
```

文档维护约定与分类导航见 [`docs/README.md`](docs/README.md)。
