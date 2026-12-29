# PandaUtilsApp

PandaUtilsApp 是一个 Android 工具库与集成示例工程，包含核心库 `pandaLibrary`、音乐播放模块 `PandaLibrary-MusicPlayer`，以及仍在开发中的手表端模块 `PandaLibrary-Watch`。

- GitHub 仓库：<https://github.com/YUNDATAFw/PandaUtilsApp>
- 开源协议：[Apache License 2.0](LICENSE)
- Maven Central：`io.github.yundatafw`
- 文档中心：[docs/README.md](docs/README.md)

---

## 模块一览

| 模块 | 构建路径 | 说明 | Maven Central |
|------|----------|------|---------------|
| pandaLibrary 核心库 | `:app:pandaLibrary` | AppLogger、HttpUtils、BluetoothUtils、PermissionHelper、Registry、Sql、Zip、基础 Utils | 已发布 `panda-library` |
| MusicPlayer | `:app:PandaLibrary-MusicPlayer` | 基于 Media3 ExoPlayer 的音乐播放、歌词、播放列表、MediaSession | 已发布 `music-player` |
| Watch | `:app:PandaLibrary-Watch` | 手表端 Fragment 对话框、层级与队列管理 | **未发布（开发未完成）** |
| 示例 App | `:app` | 侧边栏导航测试台：Bluetooth 调试测试、权限测试页面等 | 不发布 |

各模块使用文档：

- [文档总索引](docs/README.md)
- [AppLogger](docs/applogger/APPLOGGER.md)
- [HttpUtils](docs/http/README.md)
- [BluetoothUtils](docs/bluetooth/README.md)
- [PermissionHelper 权限工具](docs/permission/README.md)
- [Registry](docs/registry/README.md)
- [Sql（SimpleSQLite / KeyValueStore）](docs/sql/README.md)
- [Zip（ZipExtractor）](docs/zip/README.md)
- [基础工具 Utils](docs/utils/README.md)
- [MusicPlayer](docs/musicplayer/README.md)
- [Watch](docs/watch/README.md)
- [AAR 升级迁移指南](docs/migration/AAR_MIGRATION_GUIDE.md)
- [Maven Central 发布指南](docs/publishing/README.md)

---

## Watch 模块说明（未发布）

`PandaLibrary-Watch` **暂不发布到 Maven Central**，原因是该模块开发尚未完成，且当前源码存在编译错误，包括回调接口签名不一致、`ImageView.setGravity` 调用不存在、缺少 `AnimRes` 导入等问题。

- 该模块不参与 `stageMavenCentralBundle` / `uploadToMavenCentral` 等发布流程；
- 当前仅保留源码与说明文档供开发参考，**请勿在生产项目中依赖**；
- 具体已知问题见 [docs/watch/README.md](docs/watch/README.md)；
- 待模块开发完成、修复编译错误并通过验证后，再纳入 Maven Central 发布。

---

## Maven Central 依赖

当前已发布的模块坐标为：

```kotlin
dependencies {
    implementation("io.github.yundatafw:panda-library:1.0.0-alpha01")
    implementation("io.github.yundatafw:music-player:1.0.0-alpha01")
}
```

```groovy
dependencies {
    implementation 'io.github.yundatafw:panda-library:1.0.0-alpha01'
    implementation 'io.github.yundatafw:music-player:1.0.0-alpha01'
}
```

`1.0.0-alpha01` 为第一个 Alpha 版本，已通过 GPG 签名并发布到 Maven Central。下一个版本 `1.0.0-alpha02` 已包含权限工具，目前尚未上传到 Maven Central；版本发布流程、签名配置和产物说明见 [Maven Central 发布指南](docs/publishing/README.md)。

### 权限工具（PermissionHelper）

核心库新增 `cn.panda.utils.library.permission` 权限工具：

- 运行时权限状态查询与 `ActivityResult` 申请封装（`PermissionHelper` / `PermissionRequester`）
- 按 Android 版本自动映射常见权限预设（`PermissionPresets`）
- 特殊权限状态查询与设置页跳转，失败自动回退应用详情页（`SpecialAccessHelper` / `SettingsNavigator`）
- AppOps 细粒度权限查询（`AppOpsHelper`）
- Manifest 全量权限声明与授权状态扫描（`ManifestPermissionScanner`）
- 独立 `permission.root` 实验性 Root 可用性检测与 `su` 授权请求，强制 `@ExperimentalRootApi` OptIn，尚未经过真机 Root 验证

详细说明、版本适配矩阵与 Kotlin/Java 示例见 [权限工具文档](docs/permission/README.md)；示例 App 启动后可通过侧边栏进入「权限测试」页面查看演示。

---

## 集成方式

### 项目内依赖

```kotlin
dependencies {
    implementation(project(":app:pandaLibrary"))

    // 可选模块
    // implementation(project(":app:PandaLibrary-MusicPlayer"))
    // implementation(project(":app:PandaLibrary-Watch")) // 开发未完成，暂不建议使用
}
```

### AAR 引入

通过 AAR 集成的项目请参考 [pandaLibrary AAR 升级迁移指南](docs/migration/AAR_MIGRATION_GUIDE.md)，其中包含替换 AAR、破坏性变更、新增能力与升级验证清单。

---

## 构建与测试

在 Windows 下使用 Gradle Wrapper（`gradlew.bat`），Linux/macOS 使用 `./gradlew`：

```bash
# 构建 Debug APK
./gradlew :app:assembleDebug

# 运行核心库单元测试
./gradlew :app:pandaLibrary:testDebugUnitTest

# 运行主模块单元测试
./gradlew :app:testDebugUnitTest

# 本地生成 Maven Central 发布包（不实际上传）
./gradlew stageMavenCentralBundle
```

环境与依赖：

- `minSdk 24`，`compileSdk 35`，JVM 11
- Kotlin 与 Java 双语言可用（具体调用方式见各模块文档）
- 网络依赖 `okhttp`、蓝牙依赖 Nordic `android-ble-library`，首次同步依赖需联网
- 命令行构建建议设置 `GRADLE_USER_HOME` 指向 Android Studio 使用的 Gradle 用户目录；发布凭据与签名私钥放在该目录下的 `gradle.properties` 与 `keys/panda-utils-signing/`，不要提交到仓库

---

## 目录结构

```text
PandaUtilsApp/
├── app/                               # 示例 App
├── app/pandaLibrary/                  # 核心 Android Library
├── app/PandaLibrary-MusicPlayer/      # 音乐播放 Library
├── app/PandaLibrary-Watch/            # 手表端对话框 Library（开发未完成，不发布）
├── docs/                              # 分类文档中心
├── gradle/                            # Gradle Version Catalog 与 Wrapper
├── LICENSE                            # Apache License 2.0
└── README.md                          # 本文件
```

文档维护约定与分类导航见 [`docs/README.md`](docs/README.md)。

---

## 参与与反馈

- 提交 Issue：<https://github.com/YUNDATAFw/PandaUtilsApp/issues>
- 查看提交记录：<https://github.com/YUNDATAFw/PandaUtilsApp/commits/main>
