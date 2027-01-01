# PandaUtilsApp

PandaUtilsApp 是一个 Android 工具库与集成示例工程，包含核心库 `pandaLibrary`、Root / 设备管理员模块 `PandaLibrary-RootAdmin`、音乐播放模块 `PandaLibrary-MusicPlayer`，以及仍在开发中的手表端模块 `PandaLibrary-Watch`。

- GitHub 仓库：<https://github.com/YUNDATAFw/PandaUtilsApp>
- 开源协议：[Apache License 2.0](LICENSE)
- Maven Central：`io.github.yundatafw`
- 文档中心：[docs/README.md](docs/README.md)

---

## 模块一览

| 模块 | 构建路径 | 说明 | Maven Central |
|------|----------|------|---------------|
| pandaLibrary 核心库 | `:app:pandaLibrary` | AppLogger、HttpUtils、BluetoothUtils、PermissionHelper、Crypto 加密工具、Registry、Sql、Zip、基础 Utils | 已发布 `panda-library` |
| RootAdmin | `:app:PandaLibrary-RootAdmin` | Root 完整版（持久化 Shell、文件、应用、系统、hosts、进程）+ 设备管理员（Device Admin / Device Owner / Profile Owner）完整版，零第三方运行时依赖 | 已配置 `root-admin` 发布（尚未实际上传） |
| MusicPlayer | `:app:PandaLibrary-MusicPlayer` | 基于 Media3 ExoPlayer 的音乐播放、歌词、播放列表、MediaSession | 已发布 `music-player` |
| Watch | `:app:PandaLibrary-Watch` | 手表端 Fragment 对话框、层级与队列管理 | **未发布（开发未完成）** |
| 示例 App | `:app` | 侧边栏分类测试台：HTTP/网络、AppLogger 日志、Registry、Sql、Zip、基础工具，以及 Bluetooth 调试、权限、加密、Root / 设备管理员等交互页面 | 不发布 |

各模块使用文档：

- [文档总索引](docs/README.md)
- [AppLogger](docs/applogger/APPLOGGER.md)
- [HttpUtils](docs/http/README.md)
- [BluetoothUtils](docs/bluetooth/README.md)
- [PermissionHelper 权限工具](docs/permission/README.md)
- [Crypto 加密工具](docs/crypto/README.md)
- [Root / 设备管理员工具（PandaLibrary-RootAdmin）](docs/rootadmin/README.md)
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
    implementation("io.github.yundatafw:panda-library:1.0.0-alpha02")
    implementation("io.github.yundatafw:music-player:1.0.0-alpha02")
}
```

```groovy
dependencies {
    implementation 'io.github.yundatafw:panda-library:1.0.0-alpha02'
    implementation 'io.github.yundatafw:music-player:1.0.0-alpha02'
}
```

当前版本 `1.0.0-alpha02` 已通过 GPG 签名并发布到 Maven Central，新增权限工具与加密工具；`1.0.0-alpha01` 为首个 Alpha 版本。完整变更见 [发布说明](docs/publishing/RELEASE_NOTES.md)，版本发布流程、签名配置和产物说明见 [Maven Central 发布指南](docs/publishing/README.md)。

### 权限工具（PermissionHelper）

核心库新增 `cn.panda.utils.library.permission` 权限工具：

- 运行时权限状态查询与 `ActivityResult` 申请封装（`PermissionHelper` / `PermissionRequester`）
- 按 Android 版本自动映射常见权限预设（`PermissionPresets`）
- 特殊权限状态查询与设置页跳转，失败自动回退应用详情页（`SpecialAccessHelper` / `SettingsNavigator`）
- AppOps 细粒度权限查询（`AppOpsHelper`）
- Manifest 全量权限声明与授权状态扫描（`ManifestPermissionScanner`）
- 独立 `permission.root` 实验性 Root 可用性检测与 `su` 授权请求，强制 `@ExperimentalRootApi` OptIn，尚未经过真机 Root 验证

详细说明、版本适配矩阵与 Kotlin/Java 示例见 [权限工具文档](docs/permission/README.md)；示例 App 启动后可通过侧边栏进入「权限测试」页面查看演示。

### 加密工具（Crypto）

核心库新增 `cn.panda.utils.library.crypto` 加密工具（不引入第三方加密依赖，minSdk 24）：

- 对称加密：AES-GCM、AES-CBC-HMAC-SHA256（Encrypt-then-MAC，不暴露裸 CBC），自描述信封 `PDCR1.*`
- 口令加密：PBKDF2-HMAC-SHA256（默认 600_000 次）文本/文件加解密
- 非对称：RSA-OAEP（短数据）、RSA-PSS / RSA-PKCS1 / ECDSA 签名与验签
- 摘要与校验：SHA-256 / SHA-512、HMAC-SHA256、文件与输入流
- 文件/流：AES-GCM 64 KiB 分块流式加解密 `PNDF1` / `PNDF2`（可选加密前 zlib 压缩），原子替换输出文件
- 密钥：AES / HMAC / RSA / EC 密钥生成，PEM / Base64 / 带前缀密钥串编解码
- 可选子模块 `crypto.keystore.AndroidKeyStoreHelper`：Android Keystore AES-GCM / EC 签名密钥管理与加解密、签名、验签，支持可选 StrongBox
- 统一 `CryptoResult` / `CryptoErrorCode` 结构化返回，公共 API 不抛出未捕获的加解密/参数异常

详细算法矩阵、信封/文件格式、安全边界与 Kotlin/Java 示例见 [加密工具文档](docs/crypto/README.md)；示例 App 启动后可通过侧边栏进入「加密测试」页面查看 5 个分页演示。

### Root 与设备管理员工具（PandaLibrary-RootAdmin）

独立 Android Library 模块 `cn.panda.utils.library.rootadmin`（不引入第三方运行时依赖，minSdk 24）：

- **Root 完整版**（`@ExperimentalRootAdminApi`）：Root 检测与 `su -c id` 授权；持久化 su Shell 与一次性 `su -c`；文件管理（原子写入、权限/所有者、SHA-256）；应用管理（安装/卸载、冻结/解冻、强停、清数据、权限、AppOps、组件、用户）；系统管理（属性、Settings、重启/关机、SELinux、remount）；hosts；进程管理
- **设备管理员完整版**：基础 Device Admin（激活/取消、锁屏、恢复出厂、相机、Keyguard、密码策略/复杂度等）；Device Owner / Profile Owner（隐藏应用、卸载限制、权限策略、用户限制、LockTask、组织名称、截屏/状态栏/锁屏、自动时间、Settings 写入、重启、静默安装/卸载）
- 模块不内置 `DeviceAdminReceiver` 与 `device_admin.xml`，需宿主自行声明；恢复出厂、清数据、卸载系统应用、remount、重启等高风险操作仅提供 API，由宿主二次确认
- 示例 App 侧边栏新增「Root / 设备管理员测试」页面（7 个分页）；当前尚未接入 Root 真机验证，模块 JVM 单元测试已通过

详细 API、Kotlin/Java 示例、Receiver 声明与风险提示见 [Root / 设备管理员工具文档](docs/rootadmin/README.md)。

---

## 集成方式

### 项目内依赖

```kotlin
dependencies {
    implementation(project(":app:pandaLibrary"))

    // 可选模块
    // implementation(project(":app:PandaLibrary-RootAdmin"))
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

# 运行 Root / 设备管理员模块单元测试
./gradlew :app:PandaLibrary-RootAdmin:testDebugUnitTest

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
├── app/PandaLibrary-RootAdmin/        # Root 与设备管理员 Library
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
