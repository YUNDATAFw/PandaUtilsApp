# Root / 设备管理员工具（PandaLibrary-RootAdmin）

`PandaLibrary-RootAdmin` 是一个独立的 Android Library 模块（`namespace = cn.panda.utils.library.rootadmin`），面向需要 Root 或设备管理能力的工具类 App，提供 Root 完整版与设备管理员（Device Admin / Device Owner / Profile Owner）完整版封装。

> 返回 [文档中心](../README.md) · 根目录 [README](../../README.md)

- 模块路径：`app/PandaLibrary-RootAdmin`（构建任务 `:app:PandaLibrary-RootAdmin`）
- 最低版本：`minSdk 24`、`compileSdk 35`、JVM 11
- 运行时零第三方依赖：仅使用 Android SDK 与 Kotlin 标准库
- Maven 坐标：`io.github.yundatafw:root-admin:1.0.0-alpha02`（已配置与 `music-player` 相同的 Maven Central 发布，当前版本尚未实际上传）
- 与现有 `pandaLibrary` 中 `permission.root` / `DeviceAdminHelper` 互不冲突，原有能力保持不变

---

## 1. 能力总览

### 1.1 Root（完整版）

所有 Root 公共 API 均标注 `@ExperimentalRootAdminApi`（`RequiresOptIn` ERROR 级别），调用方必须显式 OptIn。

| 类 | 能力 |
|----|------|
| `RootDetector` | 检测常见 su 路径与 PATH（不启动 su、不弹授权窗）；识别 Magisk / KernelSU / APatch / SuperSU / KingRoot；`requestGrant()` 执行 `su -c id` 并解析 `uid=0` |
| `RootShell` | 持久化 `su` 常驻进程（串行复用、超时、输出上限、协议回传 stdout/stderr/exitCode）；`executeOnce` / `oneShot` 一次性 `su -c` |
| `RootFileManager` | 绝对路径校验的 `exists` / `isDirectory` / `isFile` / `stat` / `list` / `readBytes` / `readText` / `writeBytes` / `writeText`（同目录临时文件 + 可选 chmod/chown + mv 原子替换）/ `copy` / `move` / `delete` / `mkdirs` / `chmod` / `chown` / `sha256` |
| `RootAppManager` | `installApk`、`uninstall`（支持 `keepData` / `--user`）、`setEnabled`（冻结/解冻）、`forceStop`、`clearData`、`grantPermission` / `revokePermission`、`getAppOp` / `setAppOp`、`getPackagePath`、`isInstalled`、`listPackages`（系统/第三方）、`listUsers`、`setComponentEnabled` |
| `RootSystemManager` | `getProperty` / `setProperty` / `resetProperty`（Magisk resetprop）、`getSetting` / `putSetting` / `deleteSetting`（system / secure / global）、`reboot`（normal/recovery/bootloader/fastboot/edl）、`shutdown`、`getSelinuxMode` / `setSelinuxMode`、`remount` / `remountSystem` |
| `RootHostsManager` | 读写 hosts（默认 `/system/etc/hosts`）、`addEntry`（按主机名替换已有映射）、`removeHost`、`restoreDefault` |
| `RootProcessManager` | `listProcesses`（兼容 `ps -A -o PID,PPID,USER,NAME` 与标准 `ps -A` 回退）、`findProcesses`（包含/精确）、`getPidOf`、`kill`（拒绝 PID 0/1，signal 1..64） |
| `RootManager` | 统一入口，聚合上述管理器并实现 `Closeable`，使用完调用 `close()` 释放常驻 su 进程 |

持久化 Shell 协议说明：每条命令的 stdout/stderr 先重定向到 `/data/local/tmp/panda_root_<nonce>_<seq>_<token>.out|.err`，执行结束后通过带随机 token 的结束标记回传退出码与内容，再删除临时文件。命令输出在 `RootShellOptions.maxOutputBytes`（单路默认 1 MiB）处截断并报错。

### 1.2 设备管理员（完整版）

| 类 | 能力 |
|----|------|
| `DeviceAdminManager` | 普通 Device Admin：激活状态查询、打开系统激活页、取消激活、`lockNow`、`wipeData`、相机禁用、Keyguard 禁用特性、密码质量与 `DevicePasswordPolicy` 批量应用、Android 12+ 密码复杂度、最大错误密码次数、最大锁屏超时 |
| `DeviceOwnerManager` | Device Owner / Profile Owner：隐藏/显示应用、禁止/允许卸载、权限授予状态与权限策略、用户限制（`UserRestrictions`）、LockTask 白名单与特性、组织名称、禁止截屏、禁用状态栏/锁屏、自动时间与时区、账户管理限制、写入 Global/System/Secure 设置、重启、基于 `PackageInstaller` 的静默安装/卸载 |
| `DeviceAdminModels` | `PasswordQuality`、`PasswordComplexity`、`DevicePasswordPolicy`、`KeyguardDisableFlags`、`WipeFlags`、`LockTaskFeatures`、`PermissionPolicy`、`PermissionGrantState`、`UserRestrictions` |

**重要约束**：

- 本模块**不内置**任何 `DeviceAdminReceiver` 子类与 `res/xml/device_admin.xml`，仅提供工具类。宿主 App 必须自行声明 Receiver 组件与策略文件，并通过 `DeviceAdminManager.componentFor(context, YourReceiver::class.java)` 构造 `ComponentName`。
- `DeviceOwnerManager` 的静默安装/卸载必须在**后台线程**调用（主线程直接返回 `MAIN_THREAD` 失败）；Android 12+ 会设置 `USER_ACTION_NOT_REQUIRED`，旧版本或非 Device Owner 场景可能返回需要用户确认的失败结果，可改用 Root 模块安装。
- 恢复出厂（`wipeData`）、清除应用数据、卸载系统应用、`remount`、重启/关机等高风险操作，库只提供 API，**不做**二次确认；宿主 App 必须自行弹窗确认并提示风险。

---

## 2. 依赖接入

```kotlin
dependencies {
    implementation(project(":app:PandaLibrary-RootAdmin"))
    // 发布后的 AAR（当前尚未上传 Maven Central）：
    // implementation("io.github.yundatafw:root-admin:1.0.0-alpha02")
}
```

`settings.gradle.kts` 已包含 `include(":app:PandaLibrary-RootAdmin")`。

---

## 3. Root 使用示例

### 3.1 Kotlin

```kotlin
@OptIn(ExperimentalRootAdminApi::class)
suspend fun demo() = withContext(Dispatchers.IO) {
    // 1) 检测（不弹授权窗）与请求授权（会执行 su -c id，可能弹窗）
    val detection = RootDetector.detect()
    val grant = RootDetector.requestGrant(timeoutMs = 15_000L)

    val root = RootManager()
    try {
        // 2) 持久化 Shell（后台线程执行，主线程会返回错误结果）
        val idResult = root.shell.execute("id", 15_000L)
        if (idResult.isSuccess) {
            println(idResult.stdout)
        }
        // 一次性 su -c
        val once = root.shell.executeOnce("getprop ro.build.version.release")

        // 3) 文件（绝对路径；原子写入 + 权限）
        root.files.writeText(
            "/data/local/tmp/demo.txt",
            "hello",
            createParents = false,
            mode = "644",
            owner = "root:root"
        ).getOrNull()
        val text = root.files.readText("/data/local/tmp/demo.txt").getOrNull()
        val stat = root.files.stat("/system/build.prop")

        // 4) 应用
        val packages = root.apps.listPackages(onlyThirdParty = true)
        root.apps.setEnabled("com.example.app", enabled = false)
        root.apps.setAppOp("com.example.app", "android:coarse_location", RootAppOpMode.IGNORE)

        // 5) 系统 / hosts / 进程
        val release = root.system.getProperty("ro.build.version.release")
        root.system.putSetting(SettingsScope.SYSTEM, "screen_brightness", "128")
        root.hosts.read()
        val processes = root.processes.listProcesses()
        val pids = root.processes.getPidOf("com.example.app")
    } finally {
        root.close()
    }
}
```

### 3.2 返回类型

Root 管理器公共方法统一返回 `RootAdminResult<T>`（`Success<T>` / `Failure(code, message, detail)`），不会向调用方抛参数/执行异常：

```kotlin
when (val result = root.files.stat("/system/build.prop")) {
    is RootAdminResult.Success -> println("${result.value.size} ${result.value.mode}")
    is RootAdminResult.Failure -> println("[${result.code}] ${result.message} ${result.detail ?: ""}")
}
```

`RootCommandResult` 包含 `exitCode`、`stdout`、`stderr`、`timedOut`、`error`、`durationMs` 以及 `isSuccess` / `output` / `requireSuccess()`。

错误码包括：`INVALID_ARGUMENT`、`MAIN_THREAD`、`ROOT_UNAVAILABLE`、`ROOT_DENIED`、`TIMEOUT`、`COMMAND_FAILED`、`IO_ERROR`、`PARSE_ERROR`、`NOT_FOUND`、`PAYLOAD_TOO_LARGE`、`PERMISSION_DENIED`、`NOT_SUPPORTED`、`NOT_DEVICE_ADMIN`、`NOT_DEVICE_OWNER`、`ERROR`。

### 3.3 Java 调用注意

- `RootDetector` 的 `detect` / `requestGrant` / `findSuPath` 均带 `@JvmStatic`，可直接 `RootDetector.detect()`。
- 其余类为普通 Kotlin 类（`RootManager`、`RootFileManager` 等），Java 中通过构造器创建（带 `@JvmOverloads` 的构造器与方法提供默认参数重载）。
- Root API 标注 `@ExperimentalRootAdminApi`，Java 调用需加 `@OptIn(markerClass = ExperimentalRootAdminApi.class)` 或使用 Kotlin `@OptIn`（Java 侧编译警告/错误按 Kotlin 实验性 API 规则处理）。

---

## 4. 设备管理员使用示例

### 4.1 宿主 App 声明 Receiver 与策略

```xml
<!-- AndroidManifest.xml -->
<receiver
    android:name=".MyDeviceAdminReceiver"
    android:description="@string/device_admin_description"
    android:exported="true"
    android:label="@string/device_admin_label"
    android:permission="android.permission.BIND_DEVICE_ADMIN">
    <meta-data
        android:name="android.app.device_admin"
        android:resource="@xml/device_admin" />
    <intent-filter>
        <action android:name="android.app.action.DEVICE_ADMIN_ENABLED" />
    </intent-filter>
</receiver>
```

```xml
<!-- res/xml/device_admin.xml：按实际需要声明 uses-policies -->
<device-admin xmlns:android="http://schemas.android.com/apk/res/android">
    <uses-policies>
        <force-lock />
        <wipe-data />
        <disable-camera />
    </uses-policies>
</device-admin>
```

```kotlin
class MyDeviceAdminReceiver : DeviceAdminReceiver()
```

### 4.2 普通设备管理员

```kotlin
val component = DeviceAdminManager.componentFor(context, MyDeviceAdminReceiver::class.java)
val admin = DeviceAdminManager(context, component)

if (!admin.isAdminActive()) {
    admin.activate(explanation = "用于设备管理演示") // 拉起系统激活页
}

admin.lockNow()
admin.setCameraDisabled(true)
admin.applyPasswordPolicy(
    DevicePasswordPolicy(
        quality = PasswordQuality.ALPHANUMERIC,
        minLength = 6,
        minLetters = 1,
        minNumeric = 1,
        maxFailedAttemptsForWipe = 10,
        maxTimeToLockMs = 60_000L
    )
)
// 高风险：需宿主自行二次确认
// admin.wipeData(WipeFlags.EXTERNAL_STORAGE)
```

### 4.3 Device Owner / Profile Owner

通常通过 `adb shell dpm set-device-owner <package>/<receiver>` 或企业配置流程（QR/NFC/DPC）激活。示例 App 使用：

```bash
adb shell dpm set-device-owner cn.panda.utils.app/.PandaDeviceAdminReceiver
```

```kotlin
val owner = DeviceOwnerManager(context, component)
if (owner.isDeviceOwnerOrProfileOwner()) {
    owner.setApplicationHidden("com.example.app", true)
    owner.setUninstallBlocked("com.example.app", true)
    owner.setPermissionPolicy(PermissionPolicy.AUTO_GRANT)
    owner.setPermissionGrantState(
        "com.example.app",
        "android.permission.CAMERA",
        PermissionGrantState.GRANTED
    )
    owner.addUserRestriction(UserRestrictions.DISALLOW_CAMERA)
    owner.setLockTaskPackages(listOf("com.example.app"))
    owner.setScreenCaptureDisabled(true)
    owner.setStatusBarDisabled(true)
    owner.setGlobalSetting("adb_enabled", "0")
    owner.setSecureSetting("install_non_market_apps", "0")

    // 必须在后台线程执行
    withContext(Dispatchers.IO) {
        owner.installPackage(File(filesDir, "demo.apk"), timeoutMs = 60_000L)
        owner.uninstallPackage("com.example.app", timeoutMs = 60_000L)
    }
}
```

API 版本差异：`setLockTaskFeatures` / `setSystemSetting` 需要 API 28+，`setAutoTimeEnabled` / `setAutoTimeZoneEnabled` / `setRequiredPasswordComplexity` 需要 API 30/31+；低版本返回 `NOT_SUPPORTED`。`DeviceOwnerManager` 写入 Global 设置与 `reboot()` 要求 Device Owner 身份，普通 Profile Owner 会返回 `NOT_DEVICE_OWNER`。

---

## 5. 示例 App 页面

启动示例 App 后，打开侧边栏 →「Root / 设备管理员测试」，页面包含 7 个分页：

| 分页 | 内容 |
|------|------|
| Root 检测 | 检测 Root 环境（不弹窗）、请求 Root 授权（`su -c id`） |
| Shell | 持久化 Shell 与一次性 `su -c` 命令执行 |
| 文件 | `stat`、列目录、读取文本、SHA-256、原子写入演示文件（644 root:root）、删除演示文件（二次确认） |
| 应用 | 安装状态、APK 路径、第三方应用列表、系统用户、强停、冻结/解冻、清数据与卸载（二次确认） |
| 系统/进程 | 属性读写、SELinux 状态、亮度设置、hosts 读取、进程列表与 PID；SELinux/remount/hosts/重启等高风险操作需二次确认 |
| 设备管理员 | 激活状态、激活/取消激活、锁屏、相机禁用、密码策略演示 |
| Device Owner | Owner 身份、用户限制、隐藏应用、禁止卸载、禁止截屏、状态栏、相机限制、权限策略、组织名称、LockTask 白名单 |

示例 App 的 `PandaDeviceAdminReceiver` 与 `res/xml/device_admin.xml`（`force-lock`、`wipe-data`、`disable-camera`）仅用于演示，模块本身不包含这些组件。

---

## 6. 测试与验证

```bash
# 模块 JVM 单元测试（Shell 协议、解析器、命令构造、参数校验、设备管理员模型等）
./gradlew :app:PandaLibrary-RootAdmin:testDebugUnitTest

# 编译示例 App（含 RootAdmin 页面）
./gradlew :app:assembleDebug
```

- 单元测试位于 `app/PandaLibrary-RootAdmin/src/test/java/cn/panda/utils/library/rootadmin/`：
  - `root/RootInternalTest.kt`：`ShellQuote`、`Base64Codec`、`Validators`、`RootParsers`、协议文本、结果模型
  - `root/RootShellTest.kt`：假 su 进程验证持久化 Shell 协议、超时重连、关闭、参数校验
  - `root/RootDetectorTest.kt`：su 路径/管理器识别、授权结果评估
  - `root/RootManagersTest.kt`：文件/应用/系统/hosts/进程管理器的命令构造、输出解析、错误映射与参数校验
  - `admin/DeviceAdminModelsTest.kt`：密码策略校验、权限授予状态映射与常量
- Root 真机验证：示例 APK 已通过无线 ADB 推送至真机 `/sdcard/MT2/apks/app-debug.apk`，可在设备的「Root / 设备管理员测试」页面逐项验证 `su` 授权与实机命令（验证结果待回填）。

---

## 7. 风险与安全提示

1. Root 能力会以 root 身份执行系统级操作，请仅在受控设备与合法场景使用，并对高风险操作做二次确认。
2. 持久化 Shell 会在 `/data/local/tmp` 写入临时输出文件，执行结束即删除；若设备断电或进程被强杀，可能残留少量临时文件，可手动清理 `/data/local/tmp/panda_root_*`。
3. 命令参数已做 POSIX 单引号转义与格式校验（绝对路径、包名、权限名、属性名、设置名等），但宿主仍不应把未经校验的用户输入直接拼入自定义 Shell 命令。
4. 静默安装/卸载与其他 Device Owner 策略受系统版本、设备厂商与激活身份限制，失败时请根据 `RootAdminResult.Failure` 的 `code` / `detail` 处理。
5. 示例 App 的演示逻辑与默认策略不代表生产安全基线；正式集成请按业务合规要求配置。
