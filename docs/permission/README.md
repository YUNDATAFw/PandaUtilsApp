# 权限工具（Permission Helper）

> 源码：`app/pandaLibrary/src/main/java/cn/panda/utils/library/permission/`
> Root 实验性 API：`app/pandaLibrary/src/main/java/cn/panda/utils/library/permission/root/`
> 示例页面：`app/src/main/java/cn/panda/utils/app/PermissionTestActivity.kt`

权限工具用于统一处理 Android 权限状态查询、运行时权限申请、特殊权限设置页跳转、AppOps 查询、Manifest 全量权限扫描，以及实验性 Root 检测/授权接口。**库不内置任何权限说明弹窗或业务 UI**，只提供逻辑、结果模型与跳转能力。

---

## 1. 能力总览

| 能力 | 入口 | 说明 |
|------|------|------|
| 运行时权限状态 | `PermissionHelper` | 查询单个/批量权限状态、缺失列表、是否声明、是否运行时权限、`shouldShowRequestPermissionRationale` |
| 权限预设与版本适配 | `PermissionPresets` | 相机、麦克风、通知、定位、存储/媒体、蓝牙等按 API 版本自动映射 |
| 权限申请封装 | `PermissionRequester` | 基于 `ActivityResultContracts.RequestMultiplePermissions`，返回结构化结果 |
| 特殊权限查询与跳转 | `SpecialAccessHelper` | 悬浮窗、无障碍、安装未知应用、所有文件访问、修改系统设置、通知监听、电池优化、精确闹钟、使用情况访问 |
| 设备管理员 | `DeviceAdminHelper` | 查询指定 `DeviceAdminReceiver` 是否激活，跳转激活页/安全设置 |
| AppOps 查询 | `AppOpsHelper` / `AppOps` | 查询当前应用或指定包/uid 的 AppOps 模式，不修改系统状态 |
| Manifest 全量权限扫描 | `ManifestPermissionScanner` | 枚举 Manifest 声明权限，返回状态、保护级别、权限组、特殊权限关联 |
| 系统设置跳转 | `SettingsNavigator` | 统一处理专用页面 -> 回退页面 -> 应用详情页，返回结构化结果 |
| 实验性 Root | `RootHelper`（`permission.root`） | 强制 `@ExperimentalRootApi` OptIn；仅检测 `su` 可用性与请求授权 |

---

## 2. 权限状态模型

普通权限只使用两态：

```kotlin
enum class PermissionStatus {
    GRANTED,
    DENIED
}
```

Android 在首次申请前无法可靠区分“从未申请”和“永久拒绝”，因此本库不提供 `PERMANENTLY_DENIED` 状态。调用方需要区分时，可在申请回调后结合：

```kotlin
val canAskAgain = PermissionHelper.shouldShowRationale(activity, permission)
```

自行决定展示说明还是引导用户前往应用详情页。

---

## 3. 状态查询

### Kotlin

```kotlin
val granted = PermissionHelper.isGranted(context, Manifest.permission.CAMERA)
val status = PermissionHelper.status(context, Manifest.permission.CAMERA)
val missing = PermissionHelper.missing(
    context,
    listOf(Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO)
)
val declared = PermissionHelper.isDeclared(context, Manifest.permission.CAMERA)
val runtime = PermissionHelper.isRuntimePermission(context, Manifest.permission.CAMERA)
val directlyRequestable = PermissionHelper.isDirectlyRequestable(context, Manifest.permission.CAMERA)
```

### Java

```java
boolean granted = PermissionHelper.isGranted(context, Manifest.permission.CAMERA);
List<String> missing = PermissionHelper.missing(
        context,
        Arrays.asList(Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO)
);
```

失败处理：`checkSelfPermission` 抛出异常或权限名非法时，`status` 安全返回 `DENIED`，不向调用方抛出异常。

---

## 4. 权限预设与 Android 版本适配

`PermissionPresets` 提供静态常量和带 `apiLevel` 参数的方法，便于测试与显式指定目标版本；默认使用 `Build.VERSION.SDK_INT`。

| 预设 | API 范围 | 实际展开 |
|------|----------|----------|
| `CAMERA` | 全版本 | `CAMERA` |
| `MICROPHONE` | 全版本 | `RECORD_AUDIO` |
| `CONTACTS` | 全版本 | `READ_CONTACTS`、`WRITE_CONTACTS` |
| `LOCATION` / `location()` | 全版本 | `ACCESS_FINE_LOCATION` + `ACCESS_COARSE_LOCATION`（兼容 Android 12+ 成对申请约束） |
| `backgroundLocation()` | API 29+ | `ACCESS_BACKGROUND_LOCATION`；API 28 及以下返回空列表（需先获得前台定位） |
| `notification()` | API 33+ | `POST_NOTIFICATIONS`；API 32 及以下返回空列表，视为无需申请 |
| `mediaImages()` / `mediaVideo()` | API 32- | `READ_EXTERNAL_STORAGE` |
|  | API 33 | `READ_MEDIA_IMAGES` / `READ_MEDIA_VIDEO` |
|  | API 34+ | 追加 `READ_MEDIA_VISUAL_USER_SELECTED`（可用 `includePartial = false` 关闭） |
| `mediaVisual()` | API 32- | `READ_EXTERNAL_STORAGE` |
|  | API 33 | `READ_MEDIA_IMAGES`、`READ_MEDIA_VIDEO` |
|  | API 34+ | 追加 `READ_MEDIA_VISUAL_USER_SELECTED` |
| `mediaAudio()` | API 32- | `READ_EXTERNAL_STORAGE` |
|  | API 33+ | `READ_MEDIA_AUDIO` |
| `storageRead()` | 组合 | 媒体图片/视频 + 音频权限，按 API 版本展开 |
| `storageWrite()` | API 28- | `WRITE_EXTERNAL_STORAGE`；API 29+ 返回空列表（分区存储下不再作为有效写权限） |
| `bluetooth()` | API 30- | 与 `BtPermissions.requiredForApi` 一致：`BLUETOOTH`、`BLUETOOTH_ADMIN`、`ACCESS_FINE_LOCATION` |
|  | API 31+ | `BLUETOOTH_SCAN`、`BLUETOOTH_CONNECT`、`BLUETOOTH_ADVERTISE` |
| `activityRecognition()` | API 29+ | `ACTIVITY_RECOGNITION`；API 28 及以下返回空列表 |

Android 14（API 34）部分照片/视频授权检测：

```kotlin
val partial = PermissionHelper.hasPartialMediaAccess(context)
val anyVisual = PermissionHelper.hasAnyVisualMediaAccess(context)
```

> 注意：`PermissionPresets` 只负责生成权限名列表，实际调用前仍应确认相应权限已在宿主 App 的 `AndroidManifest.xml` 中声明，否则申请会返回 `NOT_DECLARED`。

---

## 5. 权限申请封装

### Kotlin（Activity）

```kotlin
class DemoActivity : ComponentActivity() {
    private lateinit var requester: PermissionRequester

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        requester = PermissionRequester.register(this) { result ->
            // 主线程回调
            when {
                !result.isSuccess -> handleError(result.error, result.message)
                result.allGranted -> onAllGranted()
                else -> {
                    val granted = result.granted
                    val denied = result.denied
                    val notDeclared = result.notDeclared
                    val notRuntime = result.notRuntime
                }
            }
        }
    }

    fun askCamera() {
        val immediate = requester.request(PermissionPresets.CAMERA)
        if (immediate != null) {
            // 未成功拉起系统弹窗，直接得到了结构化失败结果
            handleError(immediate.error, immediate.message)
        }
        // 返回 null 表示已拉起系统弹窗，结果会通过上面的回调返回
    }
}
```

Fragment 也可以直接传入，因为 `Fragment` 实现了 `ActivityResultCaller`：

```kotlin
val requester = PermissionRequester.register(
    caller = fragment,
    context = requireContext(),
    callback = { result -> /* ... */ }
)
```

### Java

```java
PermissionRequester requester = PermissionRequester.register(this, result -> {
    if (!result.isSuccess()) {
        // result.getError() / result.getMessage()
        return;
    }
    if (result.getAllGranted()) {
        // 全部授权
    }
});

PermissionRequestResult immediate = requester.request(
        Arrays.asList(Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO)
);
if (immediate != null) {
    // 拉起前失败，例如 EMPTY_REQUEST / NOT_DECLARED / NOT_RUNTIME_PERMISSION / LAUNCH_FAILED
}
```

### 申请结果模型

`PermissionRequestResult` 字段：

| 字段 | 说明 |
|------|------|
| `requested` | 规范化后的请求列表（去空白、去重） |
| `results` | 已声明权限的状态映射（`Map<String, PermissionStatus>`） |
| `granted` | 已授权权限列表 |
| `denied` | 已拒绝的已声明权限列表 |
| `notDeclared` | 未在 Manifest 声明的权限列表 |
| `notRuntime` | 已声明但不是运行时权限的权限（不会送入系统弹窗，状态取当前检查结果） |
| `error` | 申请未正常完成时的错误码，见下表 |
| `message` | 可读说明 |
| `isSuccess` | `error == null` |
| `allGranted` | 无错误且所有请求权限均已授权（非运行时/未声明均不算全部授权） |

错误码 `PermissionRequestError`：

| 错误码 | 场景 |
|--------|------|
| `EMPTY_REQUEST` | 请求列表为空或全是空白 |
| `NOT_DECLARED` | 所有请求权限都未在 Manifest 声明 |
| `NOT_RUNTIME_PERMISSION` | 所有已声明权限都不是可直接申请的运行时权限（例如只请求签名/系统权限） |
| `LAUNCH_FAILED` | 注册时机过晚、重复并发请求、Activity 已销毁或启动异常等 |

约定：

- 生命周期约束：`PermissionRequester.register` 必须在 Activity/Fragment 进入 `STARTED` 之前调用（通常在 `onCreate`）。注册过晚时不会崩溃，后续 `request` 返回 `LAUNCH_FAILED`。
- 混合请求中若同时包含运行时权限和非运行时权限，只会把运行时权限送入系统弹窗；非运行时权限出现在 `notRuntime`，状态由 `checkSelfPermission` 给出。
- 用户拒绝或部分授权属于正常回调，`error` 为空，通过 `granted` / `denied` 区分。
- 可通过 `requester.cancelPending()` 丢弃尚未回调的请求。

---

## 6. 特殊权限与系统设置跳转

`SpecialAccessHelper.status(context, access)` 返回：

- `GRANTED`：已授权；
- `DENIED`：未授权；
- `UNSUPPORTED`：当前系统版本不支持或无法通过公开 API 查询。

支持的特殊访问：

| `SpecialAccess` | 查询方式 | 跳转页面 | 版本/回退 |
|-----------------|----------|----------|-----------|
| `OVERLAY` | `Settings.canDrawOverlays` | `ACTION_MANAGE_OVERLAY_PERMISSION` | 失败回退应用详情 |
| `ACCESSIBILITY` | 解析 `ENABLED_ACCESSIBILITY_SERVICES` | `ACTION_ACCESSIBILITY_SETTINGS` | 失败回退应用详情 |
| `INSTALL_UNKNOWN_APPS` | `canRequestPackageInstalls()` | `ACTION_MANAGE_UNKNOWN_APP_SOURCES` | API 26+；低版本 `UNSUPPORTED` 并回退 |
| `MANAGE_ALL_FILES` | `Environment.isExternalStorageManager()` | `ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION` / `ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION` | API 30+；低版本 `UNSUPPORTED` 并回退 |
| `WRITE_SETTINGS` | `Settings.System.canWrite` | `ACTION_MANAGE_WRITE_SETTINGS` | 失败回退应用详情 |
| `NOTIFICATION_LISTENER` | 解析 `enabled_notification_listeners` | `ACTION_NOTIFICATION_LISTENER_SETTINGS` | 失败回退应用详情 |
| `IGNORE_BATTERY_OPTIMIZATION` | `PowerManager.isIgnoringBatteryOptimizations` | `ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS` -> `ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS` | 未声明权限触发异常时自动尝试下一页 |
| `EXACT_ALARM` | API 31+ `AlarmManager.canScheduleExactAlarms()`；低版本视为 `GRANTED` | `ACTION_REQUEST_SCHEDULE_EXACT_ALARM` | API 31+；失败回退应用详情 |
| `USAGE_ACCESS` | `AppOpsManager` 查询 `OPSTR_GET_USAGE_STATS` | `ACTION_USAGE_ACCESS_SETTINGS` | 失败回退应用详情 |
| `DEVICE_ADMIN` | 需使用 `DeviceAdminHelper` 指定组件查询 | `ACTION_SECURITY_SETTINGS` | `status` 返回 `UNSUPPORTED`，避免误判 |

使用示例：

```kotlin
if (!SpecialAccessHelper.isGranted(context, SpecialAccess.OVERLAY)) {
    val result = SpecialAccessHelper.openSettings(context, SpecialAccess.OVERLAY)
    if (!result.isSuccess) {
        // result.error / result.message / result.attemptedActions
    }
}
```

统一失败处理 `SettingsJumpResult`：

- 依次尝试专用 Intent、备用 Intent、应用详情页（`ACTION_APPLICATION_DETAILS_SETTINGS`）；
- 捕获 `ActivityNotFoundException`、`SecurityException` 及其他运行时异常；
- 非 `Activity` Context 自动添加 `FLAG_ACTIVITY_NEW_TASK`；
- 返回 `status`（`OPENED` / `FAILED`）、`usedFallback`、`openedAction`、`error`、`message`、`attemptedActions`；
- 全部失败时不抛出未捕获异常。

其他常用跳转：

```kotlin
SettingsNavigator.openAppDetails(context)
SettingsNavigator.openNotificationSettings(context)
SettingsNavigator.openLocationSettings(context)
SettingsNavigator.openAction(context, Settings.ACTION_WIFI_SETTINGS)
```

设备管理员：

```kotlin
val admin = ComponentName(context, MyDeviceAdminReceiver::class.java)
val active = DeviceAdminHelper.isActive(context, admin)
if (!active) {
    DeviceAdminHelper.openActivate(context, admin, explanation = "用于设备管理功能")
}
DeviceAdminHelper.openSettings(context)
```

> 宿主 App 需要自行声明 `DeviceAdminReceiver` 及 `device_admin.xml` 策略文件。

---

## 7. AppOps 细粒度权限查询

`AppOpsHelper` 只做查询，不修改 AppOps，也不通过 Root 修改系统状态。

```kotlin
val result = AppOpsHelper.check(context, AppOps.CAMERA)
when (result.mode) {
    AppOpMode.ALLOWED -> { /* 允许 */ }
    AppOpMode.IGNORED -> { /* 被忽略 */ }
    AppOpMode.ERRORED -> { /* 错误 */ }
    AppOpMode.FOREGROUND -> { /* 仅前台允许 */ }
    AppOpMode.DEFAULT -> { /* 默认策略 */ }
    AppOpMode.UNKNOWN -> { /* 无法查询，result.error 中有原因 */ }
}

// 自定义原始 op 字符串
val custom = AppOpsHelper.checkRaw(context, "android:post_notification", minApi = 33)

// 查询其他包（可能因权限不足返回 UNKNOWN）
val other = AppOpsHelper.checkForPackage(
    context,
    AppOps.CAMERA,
    packageName = "com.example.other",
    uid = 10086
)

// 打开应用详情页
AppOpsHelper.openSettings(context)
```

`AppOps` 内置常量包括：`CAMERA`、`MICROPHONE`、`FINE_LOCATION`、`COARSE_LOCATION`、`READ_CONTACTS`、`WRITE_CONTACTS`、`READ_CALENDAR`、`WRITE_CALENDAR`、`CALL_PHONE`、`READ_PHONE_STATE`、`READ_SMS`、`READ_EXTERNAL_STORAGE`、`WRITE_EXTERNAL_STORAGE`、`SYSTEM_ALERT_WINDOW`、`GET_USAGE_STATS`、`WRITE_SETTINGS`、`POST_NOTIFICATION`。

失败处理：低版本不存在对应 op、系统服务不可用、权限不足或查询异常时返回 `AppOpMode.UNKNOWN` 且 `error` 非空，不崩溃。

---

## 8. Manifest 全量权限扫描

```kotlin
val scan = ManifestPermissionScanner.scan(context)
if (scan.isSuccess) {
    scan.permissions.forEach { entry ->
        println(
            "${entry.permission} ${entry.status} ${entry.protection} " +
                "group=${entry.group} special=${entry.specialAccess} ${entry.specialAccessStatus}"
        )
    }
} else {
    println(scan.error)
}
```

每个 `ManifestPermissionEntry` 包含：

- `permission`：权限名；
- `status`：`GRANTED` / `DENIED`（关联特殊权限时优先使用特殊权限状态）；
- `protection`：`NORMAL` / `DANGEROUS` / `SIGNATURE` / `PRIVILEGED` / `INTERNAL` / `SPECIAL` / `UNKNOWN`；
- `protectionLevel`：原始保护级别值（读取失败为 `-1`）；
- `group`、`label`：权限组与标签（可能为空）；
- `specialAccess` / `specialAccessStatus`：关联的特殊访问及状态。

兼容处理：

- API 33+ 使用 `PackageManager.PackageInfoFlags` 查询 `requestedPermissions`，低版本使用旧 flags；
- 单条权限元数据读取失败不会中断整个扫描；
- Manifest 读取失败返回 `ManifestScanResult.error`，不抛出异常。

系统级/特权权限（如 `WRITE_SECURE_SETTINGS`）：

- 可通过 `PermissionHelper.status` 检测当前状态；
- `PermissionHelper.isDirectlyRequestable` 返回 `false`，说明无法通过普通权限弹窗申请；
- 本库只提供状态检测与说明/设置跳转，不通过 Root、adb 或隐藏 API 修改系统权限；
- 如确需授予，需要系统签名、平台权限、adb `pm grant` 或 Root 环境由业务方自行处理。

---

## 9. 实验性 Root API

Root API 位于独立子包：

```text
cn.panda.utils.library.permission.root
```

并强制要求显式 OptIn：

```kotlin
@RequiresOptIn(level = RequiresOptIn.Level.ERROR)
annotation class ExperimentalRootApi
```

> ⚠ 警告：当前没有真机 Root 环境用于验证，Root 功能仅通过抽象执行器与单元测试覆盖检测/授权/超时/失败分支，**尚未在真机 Root 环境验证**。真机验证作为后续待办。

能力范围仅限：

1. `RootHelper.detectAvailability()`：检查常见 `su` 路径及 `PATH` 中的 `su`，**不主动触发 Root 授权弹窗**；
2. `RootHelper.requestGrant(timeoutMs = 15_000L)`：后台执行 `su -c id`，解析输出并返回授权结果。

明确不提供：

- 通用 Root Shell / 任意命令执行 API；
- 通过 Root 执行 `pm grant`、`appops`、`settings` 等修改权限或系统状态的 API。

调用示例：

```kotlin
@OptIn(ExperimentalRootApi::class)
suspend fun checkRoot() = withContext(Dispatchers.IO) {
    val availability = RootHelper.detectAvailability()
    // availability.status: AVAILABLE / UNAVAILABLE / ERROR
    // availability.suPath

    val grant = RootHelper.requestGrant(timeoutMs = 15_000L)
    // grant.status: GRANTED / DENIED / UNAVAILABLE / TIMEOUT / ERROR
    // grant.message / grant.output / grant.exitCode / grant.elapsedMs
}
```

失败处理：

- 主线程调用直接返回 `ERROR`，提示切换到后台线程；
- `su` 不存在或无法启动返回 `UNAVAILABLE`；
- 授权被拒绝返回 `DENIED`；
- 超时强制销毁进程并关闭流，返回 `TIMEOUT`；
- 其他执行异常返回 `ERROR`，不向调用方抛出未捕获异常。

---

## 10. 示例 App 与侧边栏导航

示例 App 启动页为 `MainActivity`，使用 `ModalNavigationDrawer` 侧边栏导航（不使用最多只能容纳少量页面的底部导航栏），可继续扩展更多测试页面：

- **Bluetooth 调试测试**：`BtSelfTestActivity`，单机自检与双机互发测试；
- **权限测试**：`PermissionTestActivity`，包含四个分页：
  - **运行时**：各权限预设状态、单组申请、全部预设申请、最近一次申请结果；
  - **特殊访问**：全部特殊权限状态查询与设置页跳转、跳转结果；示例 App 内置 `PandaDeviceAdminReceiver`，可查看设备管理员激活状态并打开系统安全设置（设备管理员相关）页面；
  - **扫描/AppOps**：Manifest 全量权限扫描、AppOps 查询、系统级/特权权限说明；
  - **Root**：实验性 Root 可用性检测与 `su` 授权请求演示（带实验性警告）。

---

## 11. 单元测试

新增测试位于 `app/pandaLibrary/src/test/java/cn/panda/utils/library/permission/`：

- `PermissionPresetsTest`：各 Android 版本下权限预设展开结果；
- `PermissionRequestEvaluatorTest`：请求规范化、授权/拒绝/部分授权、未声明、非运行时权限与错误结果；
- `SpecialAccessTest`：特殊权限映射与 API 版本支持范围；
- `SettingsNavigatorTest`：设置页跳转候选顺序、回退与全失败结果；
- `ManifestPermissionScannerTest`：权限保护级别与特殊权限分类；
- `AppOpsMappingTest`：AppOps 模式映射与自定义 op；
- `RootHelperTest`：Root 路径候选构建、`su` 查找、输出解析及假执行器分支（授权/拒绝/超时/异常）。

运行：

```bash
./gradlew :app:pandaLibrary:testDebugUnitTest --tests "cn.panda.utils.library.permission.*"
```
