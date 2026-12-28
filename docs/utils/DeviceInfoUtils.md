# DeviceInfoUtils 设备信息工具类

> 源码路径：`app/pandaLibrary/src/main/java/cn/panda/utils/library/DeviceInfoUtils.java`
> 包名：`cn.panda.utils.library`
> 类声明：`public class DeviceInfoUtils`
> 适用模块：`app/pandaLibrary`（`minSdk = 24`，`compileSdk = 35`）
> 最后更新：2026-12-28

`DeviceInfoUtils` 提供设备硬件、系统、应用、存储、电量与网络信息的静态采集方法。源码中没有实例字段、初始化方法或缓存，共 **39 个 `public static` 方法**；所有方法每次调用都直接向 Android 系统 API 或虚拟文件系统取值。

重要约定：

- **失败文案是中文 `"未知"`，不是 `"unknown"`**。电池相关方法在读取不到 sticky Intent 或状态未知时返回 `"未知状态"`；外部存储未挂载时返回 `"未挂载"`；`getNetworkType` 无网络时返回 `"无网络"`。
- `getAppVersionCode` 查询失败返回 `-1`（不是 `0`）；`getAndroidId` 直接透传系统值，**可能为 `null`**；`getAppVersionName` 也可能返回 `null`（当系统的 `versionName` 本身为空时）。
- 除特别说明外，带 `Context` 参数的方法没有判空保护，传入 `null` 通常会抛 `NullPointerException`；只有被方法内 `try/catch` 覆盖的情况才会转成失败返回值。
- 源码所在模块的 `AndroidManifest.xml` 没有声明任何权限；需要权限的 API 必须由宿主应用声明（见第 2 节）。

---

## 1. 快速开始

### 1.1 Java 示例

```java
import android.content.Context;

import cn.panda.utils.library.DeviceInfoUtils;

public final class DeviceSummary {

    private DeviceSummary() {}

    public static String build(Context context) {
        // 建议在后台线程调用：内部涉及 PackageManager、StatFs、/proc/cpuinfo、
        // 网络接口枚举以及可能的 TelephonyManager 跨进程调用。
        Context app = context.getApplicationContext();

        return "brand=" + DeviceInfoUtils.getBrand()
                + ", model=" + DeviceInfoUtils.getModel()
                + ", android=" + DeviceInfoUtils.getSystemVersionName()
                + " (SDK " + DeviceInfoUtils.getSystemSdkVersion() + ")"
                + ", abi=" + DeviceInfoUtils.getCpuAbi()
                + ", cores=" + DeviceInfoUtils.getCpuCoreCount()
                + ", ram=" + DeviceInfoUtils.getTotalMemory(app)
                + " (free " + DeviceInfoUtils.getAvailableMemory(app) + ")"
                + ", storage=" + DeviceInfoUtils.getInternalStorageAvailable()
                + "/" + DeviceInfoUtils.getInternalStorageTotal()
                + ", battery=" + DeviceInfoUtils.getBatteryLevel(app)
                + " (" + DeviceInfoUtils.getBatteryChargingState(app) + ")"
                + ", network=" + DeviceInfoUtils.getNetworkType(app)
                + ", ip=" + DeviceInfoUtils.getLocalIpAddress()
                + ", app=" + DeviceInfoUtils.getAppVersionName(app)
                + " (" + DeviceInfoUtils.getAppVersionCode(app) + ")"
                + ", installedAt=" + DeviceInfoUtils.getAppInstallTime(app)
                + ", signatureMd5=" + DeviceInfoUtils.getAppSignatureMD5(app);
    }
}
```

### 1.2 Kotlin 示例

```kotlin
import android.content.Context
import android.util.Log
import cn.panda.utils.library.DeviceInfoUtils

fun logDeviceInfo(context: Context) {
    val app = context.applicationContext

    val info = mapOf(
        "brand" to DeviceInfoUtils.getBrand(),
        "model" to DeviceInfoUtils.getModel(),
        "device" to DeviceInfoUtils.getDeviceName(),
        "android" to DeviceInfoUtils.getSystemVersionName(),
        "sdk" to DeviceInfoUtils.getSystemSdkVersion().toString(),
        "androidId" to (DeviceInfoUtils.getAndroidId(app) ?: "null"),
        "versionName" to DeviceInfoUtils.getAppVersionName(app),
        "versionCode" to DeviceInfoUtils.getAppVersionCode(app).toString(),
        "signatureMd5" to DeviceInfoUtils.getAppSignatureMD5(app),
        "rooted" to DeviceInfoUtils.isDeviceRooted().toString(),
        "gpu" to DeviceInfoUtils.getGpuModel(),
        "mac" to DeviceInfoUtils.getMacAddress(app),
        "network" to DeviceInfoUtils.getNetworkType(app)
    )

    Log.d("DeviceInfo", info.toString())
}
```

### 1.3 权限声明示例

```xml
<!-- ConnectivityManager / getNetworkType：普通权限 -->
<uses-permission android:name="android.permission.ACCESS_NETWORK_STATE" />

<!-- API 24-28 的 getMacAddress() 通过 WifiManager 读取：普通权限 -->
<uses-permission android:name="android.permission.ACCESS_WIFI_STATE" />

<!-- 移动网络下区分 2G/3G/4G/5G 需要；属于危险权限，Android 6.0+ 需运行时申请 -->
<uses-permission android:name="android.permission.READ_PHONE_STATE" />
```

> 不需要移动网络细分时可以不声明 `READ_PHONE_STATE`，但 `getNetworkType()` 在移动网络下可能只能得到 `"移动网络"`（或因无权限抛异常）。

---

## 2. 权限与 API 差异

| 方法 / 能力 | 所需权限 | 平台限制与源码行为 |
|---|---|---|
| `getNetworkType(Context)` | `ACCESS_NETWORK_STATE`（必须声明） | 使用 `ConnectivityManager.getActiveNetworkInfo()`（旧 `NetworkInfo` API，已弃用但源码未替换）。 |
| `getNetworkType(Context)` 的移动网络分支 | `READ_PHONE_STATE`，或 API 33+ 的 `READ_BASIC_PHONE_STATE`（按平台文档二者择一） | 调用 `TelephonyManager.getDataNetworkType()`。源码只有 `@SuppressLint("MissingPermission")`，**没有运行时权限检查，也没有 try/catch**。无权限时通常返回 `NETWORK_TYPE_UNKNOWN` 并映射为 `"移动网络"`，但部分系统/ROM 可能直接抛 `SecurityException`。 |
| `getMacAddress(Context)` | API 24–28：`ACCESS_WIFI_STATE`；API 29+：不调用 WifiManager，直接返回固定占位值 | 源码在 `Build.VERSION.SDK_INT >= Q`（API 29）时直接返回 `"02:00:00:00:00:00"`；API 24–28 走 `WifiManager.getConnectionInfo().getMacAddress()`，内部 `try/catch (Exception)`，异常返回 `"未知"`。Android 6.0+ 对硬件标识的限制通常也会让旧分支拿到占位值，从而被源码转成 `"未知"`。 |
| `getLocalIpAddress()` | 无 Android 权限 | 只使用 `NetworkInterface.getNetworkInterfaces()` 枚举本地网卡地址，不调用 `WifiManager` 或 `ConnectivityManager`。 |
| `getBatteryLevel/Health/ChargingState` | 无 | 通过 `registerReceiver(null, new IntentFilter(ACTION_BATTERY_CHANGED))` 读取 sticky broadcast，不注册常驻接收器。 |
| `getAppVersionName/Code`、`getAppInstallTime`、`getAppSignatureMD5` | 读取本应用包信息不需要额外权限 | `getAppSignatureMD5` 在 API 28+ 使用 `GET_SIGNING_CERTIFICATES` 与 `signingInfo.getApkContentsSigners()`，低于 API 28 使用已弃用的 `GET_SIGNATURES` 与 `signatures`。 |
| `getAndroidId(Context)` | 无需 `READ_PHONE_STATE`（按源码注释，Android 8+ 亦是） | 直接读取 `Settings.Secure.ANDROID_ID`；系统可能返回 `null`。 |
| `getGpuModel()` | 无 Android 权限 | 通过反射访问隐藏类 `android.os.SystemProperties`；受隐藏 API 限制或属性不存在时返回 `"未知"`。 |
| `getCpuModel()` / `isDeviceRooted()` | 无 | 分别读取 `/proc/cpuinfo`、检查固定路径下的 `su` 文件；可能因系统限制或文件不可读而得不到真实结果。 |
| 其余系统属性、内存、存储、传感器、屏幕方法 | 无 | 只调用公开 Android API；`Context` 仍需非空。 |

API 分支提示：

- 源码中的 `Build.VERSION_CODES.P` 对应 **API 28（Android 9）**，不是 Android 11；`getAppSignatureMD5` 与 `getAppVersionCode` 的升级分支都在 API 28 切换。
- `Build.VERSION_CODES.Q` 对应 **API 29（Android 10）**，`getMacAddress` 从该版本起返回固定占位值。
- 模块最低 API 为 24，因此源码中低于 24 的分支（例如变量名中的旧存储注释）不会在支持范围内运行。

---

## 3. 全部 public static 方法

### 3.1 系统版本、设备标识与语言/时区

| 方法签名 | 返回 / 失败值 | 说明 |
|---|---|---|
| `public static String getSystemVersionName()` | `Build.VERSION.RELEASE`，例如 `"14"`；无失败回退 | 系统版本名称（Android 发行版本号字符串）。 |
| `public static int getSystemSdkVersion()` | `Build.VERSION.SDK_INT`，例如 `34`；无失败回退 | 系统 SDK 整数版本号。 |
| `public static String getBuildVersion()` | `Build.DISPLAY`；无失败回退 | 系统编译显示版本/构建号字符串。 |
| `public static String getBoard()` | `Build.BOARD`；无失败回退 | 设备主板/板卡名称。 |
| `public static String getBrand()` | `Build.BRAND`；无失败回退 | 设备品牌，如 `Xiaomi`、`samsung`。 |
| `public static String getDeviceName()` | `Build.DEVICE`；无失败回退 | 设备/工业设计名称（代码名），不是面向用户的营销型号；营销型号使用 `getModel()`。 |
| `public static String getManufacturer()` | `Build.MANUFACTURER`；无失败回退 | 设备制造商，如 `Xiaomi`、`HUAWEI`。 |
| `public static String getModel()` | `Build.MODEL`；无失败回退 | 设备型号，如 `MI 14`。 |
| `public static String getLanguageAndRegion()` | `Locale.getDefault().toLanguageTag()`，如 `"zh-CN"`；无失败回退 | 当前默认 Locale 的 BCP 47 语言标签，包含地区（若系统 Locale 带地区）。随系统语言设置变化。 |
| `public static String getTimeZone()` | `时区 ID + " (" + 显示名 + ")"`，如 `"Asia/Shanghai (中国标准时间)"`；无失败回退 | 使用 `TimeZone.getDefault().getID()` 和 `getDisplayName()`，显示名称受默认 Locale 影响，格式不是固定不变的。 |
| `public static long getBootTime()` | `long` 毫秒时间戳；无失败回退 | 源码实际计算为 `System.currentTimeMillis() - Process.getElapsedCpuTime()`。虽然注释称“系统启动时间”，但 `Process.getElapsedCpuTime()` 表示进程已运行的耗时而非开机后的实时耗时，因此该值**不能当作可靠的开机时刻**；需要真实开机时间时应自行使用 `System.currentTimeMillis() - SystemClock.elapsedRealtime()`（仍受时钟调整影响）。 |
| `public static boolean isDeviceRooted()` | `true` / `false` | 仅检查 `/system/bin/su`、`/system/xbin/su`、`/sbin/su`、`/su/bin/su` 四个路径是否存在且 `canExecute()`；全部不满足返回 `false`。属于启发式检测：隐藏 su、Magisk 等可能检测不到，也不保证未 Root。 |
| `public static String getAndroidId(Context context)` | `Settings.Secure.getString(..., ANDROID_ID)`；**可能返回 `null`**，源码不做兜底 | 读取 Android ID。Android 8.0+ 该值按应用签名密钥、用户和设备作用域区分，卸载重装/恢复出厂/更换签名可能变化；不要把它当永久不变的硬件序列号。 |

### 3.2 应用信息与签名

| 方法签名 | 返回 / 失败值 | 说明 |
|---|---|---|
| `public static String getAppVersionName(Context context)` | `PackageInfo.versionName`；捕获 `NameNotFoundException` 时返回 `"未知"` | 读取本应用 `versionName`。查询成功但系统包信息中的 `versionName` 为 `null` 时，源码会原样返回 `null`；仅捕获 `NameNotFoundException`，`context == null` 会抛 `NullPointerException`。 |
| `public static long getAppVersionCode(Context context)` | `long`；捕获 `NameNotFoundException` 时返回 `-1L` | API 28+ 调用 `PackageInfo.getLongVersionCode()`，API 24–27 返回 `packageInfo.versionCode`（`int` 扩展到 `long`）。`context == null` 抛 `NullPointerException`。 |
| `public static String getAppInstallTime(Context context)` | `yyyy-MM-dd HH:mm:ss` 字符串；捕获 `NameNotFoundException` 时返回 `"未知"` | 使用 `PackageInfo.firstInstallTime` 和 `SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault())` 格式化首次安装时间；不是最后更新时间。`context == null` 抛 `NullPointerException`。 |
| `public static String getAppSignatureMD5(Context context)` | 32 位小写十六进制 MD5；任意 `Exception` 返回 `"未知"` | 对签名证书原始字节计算 MD5。API 28+ 使用 `signingInfo.getApkContentsSigners()[0].toByteArray()`；低于 API 28 使用 `signatures[0].toByteArray()`。只取**第一个**签名证书；证书为空、`signingInfo` 为空、查询失败等都会被 `catch (Exception)` 转成 `"未知"`。 |

### 3.3 硬件能力、CPU、GPU 与传感器

| 方法签名 | 返回 / 失败值 | 说明 |
|---|---|---|
| `public static boolean isNfcSupported(Context context)` | `boolean` | `PackageManager.hasSystemFeature(FEATURE_NFC)`，表示设备是否声明支持 NFC 硬件特性，不代表 NFC 已开启。 |
| `public static boolean isBluetoothSupported(Context context)` | `boolean` | `PackageManager.hasSystemFeature(FEATURE_BLUETOOTH)`，表示是否声明支持蓝牙（不含 BLE 专项检查），不代表蓝牙已开启。 |
| `public static boolean isWifiSupported(Context context)` | `boolean` | `PackageManager.hasSystemFeature(FEATURE_WIFI)`，表示是否声明支持 Wi-Fi，不代表当前已连接 Wi-Fi。 |
| `public static String getCpuAbi()` | `Build.SUPPORTED_ABIS[0]`，如 `"arm64-v8a"`；无失败回退 | 主 CPU ABI（首个受支持 ABI）。源码未检查数组长度；正常设备数组非空，异常设备上可能抛 `ArrayIndexOutOfBoundsException`。 |
| `public static int getCpuCoreCount()` | `Runtime.getRuntime().availableProcessors()`；无失败回退 | 当前进程可见的处理器核心数（可能受 CPU 热插拔/调度策略影响，不等于物理核心数的绝对上限）。 |
| `public static String getCpuModel()` | 字符串；`IOException`、无匹配或无冒号分隔值时返回 `"未知"` | 读取 `/proc/cpuinfo`，找到第一行（不区分大小写）包含 `hardware` 的内容，按 `:` 分割后取 `parts[1].trim()` 返回。不是所有设备都有 `Hardware` 字段，部分新系统上文件也可能不可读。 |
| `public static String getGpuModel()` | 字符串；失败或属性为空返回 `"未知"` | 通过反射调用 `android.os.SystemProperties.get(String)`，先读系统属性 `ro.hardware.egl.renderer`，为空再读 `debug.egl.renderer`；返回第一个非空值。它不是标准 EGL 查询，依赖隐藏 API 和厂商属性，新版 Android 上反射可能失败。 |
| `public static int getSensorCount(Context context)` | 传感器数量；无失败回退 | `SensorManager.getSensorList(Sensor.TYPE_ALL).size()`，包含设备报告的全部传感器（含厂商虚拟传感器）；设备无传感器时返回 `0`。 |

### 3.4 内存、存储与屏幕

| 方法签名 | 返回 / 失败值 | 说明 |
|---|---|---|
| `public static String getTotalMemory(Context context)` | `"%.2f GB"` 字符串，如 `"7.62 GB"`；无失败回退 | `ActivityManager.MemoryInfo.totalMem` 按 `1024^3` 换算 GB 后格式化；使用默认 `Locale`，小数分隔符随系统区域设置变化。 |
| `public static String getAvailableMemory(Context context)` | `"%.2f GB"` 字符串；无失败回退 | `ActivityManager.MemoryInfo.availMem` 按 `1024^3` 换算后格式化；使用默认 `Locale`。反映系统当前可用内存估算值，随系统负载变化。 |
| `public static String getInternalStorageTotal()` | `"%.2f GB"` 字符串；任意 `Exception` 返回 `"未知"` | 对 `Environment.getDataDirectory()`（`/data`）所在文件系统用 `StatFs` 计算总容量：`blockSize * blockCount / 1024^3`。 |
| `public static String getInternalStorageAvailable()` | `"%.2f GB"` 字符串；任意 `Exception` 返回 `"未知"` | 对同一数据目录计算 `blockSize * availableBlocks / 1024^3`；使用默认 `Locale`。 |
| `public static String getExternalStorageTotal()` | 已挂载时 `"%.2f GB"`；未挂载返回 `"未挂载"`；异常返回 `"未知"` | 仅当外部存储状态为 `MEDIA_MOUNTED` 时继续（**只读挂载也视为未挂载**）；对 `Environment.getExternalStorageDirectory()` 所在文件系统计算总容量。取的是主共享外部存储根目录，不一定对应可拆卸 SD 卡。 |
| `public static String getExternalStorageAvailable()` | 已挂载时 `"%.2f GB"`；未挂载返回 `"未挂载"`；异常返回 `"未知"` | 判断条件与容量计算方式同上，改为读取可用块数。 |
| `public static String getScreenResolution(Context context)` | `宽 + "x" + 高`，如 `"1080x2400"`；无失败回退 | 使用 `WindowManager.getDefaultDisplay().getRealMetrics(DisplayMetrics)` 获取真实像素宽高；尺寸随当前屏幕方向变化，`getRealMetrics` 包含系统装饰占据的真实显示区域。`getDefaultDisplay`/`getRealMetrics` 在较高 API 上已弃用，但源码在 API 24+ 仍可编译运行。 |
| `public static String getScreenDensity(Context context)` | `densityDpi + "dpi"`，如 `"320dpi"`；无失败回退 | 使用 `context.getResources().getDisplayMetrics().densityDpi`；返回整数 dpi 字符串，不是 `density` 缩放系数（如 2.0/3.0）。多屏设备上基于该 Context 对应资源。 |

### 3.5 电池

| 方法签名 | 返回 / 失败值 | 说明 |
|---|---|---|
| `public static String getBatteryLevel(Context context)` | `"80%"` 形式；sticky Intent 为 `null`、`EXTRA_LEVEL == -1` 或 `EXTRA_SCALE == -1` 时返回 `"未知"` | 读取 `ACTION_BATTERY_CHANGED` sticky 广播中的 `EXTRA_LEVEL`/`EXTRA_SCALE`，计算 `(int) ((level / (float) scale) * 100)` 后拼接 `%`；强转 `int` 会**截断小数**而不是四舍五入。 |
| `public static String getBatteryHealth(Context context)` | `"良好"` / `"过温"` / `"已损坏"` / `"过压"` / `"未知故障"` / `"未知状态"` | sticky Intent 为 `null` 或 `EXTRA_HEALTH` 不属于以下已映射值时返回 `"未知状态"`：`GOOD -> 良好`、`OVERHEAT -> 过温`、`DEAD -> 已损坏`、`OVER_VOLTAGE -> 过压`、`UNSPECIFIED_FAILURE -> 未知故障`。`BATTERY_HEALTH_UNKNOWN`、`COLD` 等均落到 `"未知状态"`。 |
| `public static String getBatteryChargingState(Context context)` | `"充电中"` / `"放电中"` / `"已充满"` / `"未充电"` / `"未知状态"` | sticky Intent 为 `null` 或 `EXTRA_STATUS` 未匹配时返回 `"未知状态"`：`CHARGING -> 充电中`、`DISCHARGING -> 放电中`、`FULL -> 已充满`、`NOT_CHARGING -> 未充电`；`BATTERY_STATUS_UNKNOWN` 等为 `"未知状态"`。 |

### 3.6 网络与 IP / MAC

| 方法签名 | 返回 / 失败值 | 说明 |
|---|---|---|
| `public static String getNetworkType(Context context)` | `"WiFi"` / `"4G"` / `"5G"` / `"3G"` / `"2G"` / `"移动网络"` / `"无网络"` / `"未知"` | 见下方“网络类型映射”。源码无 `try/catch`；`ACCESS_NETWORK_STATE` 缺失或移动网络分支的 `READ_PHONE_STATE` 权限问题可能导致安全异常向外抛出。 |
| `public static String getLocalIpAddress()` | IPv4 字符串，如 `"192.168.1.20"`；无可用地址或异常返回 `"未知"` | 枚举所有 `NetworkInterface` 的地址，返回第一个非回环且 `hostAddress` 不含 `:`（即 IPv4）的地址。源码不判断网卡是否处于活动状态，也不限定 Wi-Fi；结果可能是 Wi-Fi、蜂窝、VPN、热点或其他接口地址，顺序不稳定。 |
| `public static String getMacAddress(Context context)` | API 29+ 固定 `"02:00:00:00:00:00"`；API 24–28 读取成功且非占位值时返回该字符串，否则 `"未知"` | API 29+ 直接返回系统未授权时使用的固定占位值，不访问 `WifiManager`。API 24–28 使用 `context.getApplicationContext()` 获取 `WifiManager`，读取 `WifiInfo.getMacAddress()`；为 `null` 或等于占位值时返回 `"未知"`，任意 `Exception` 也被捕获并返回 `"未知"`。 |

`getNetworkType(Context)` 的完整映射（以源码为准）：

1. `activeNetwork == null || !activeNetwork.isConnected()` → `"无网络"`。
2. `activeNetwork.getType() == TYPE_WIFI` → `"WiFi"`（即使同时有移动网络，也优先返回 WiFi）。
3. `activeNetwork.getType() == TYPE_MOBILE` 时调用 `TelephonyManager.getDataNetworkType()`：
   - `NETWORK_TYPE_LTE` → `"4G"`
   - `NETWORK_TYPE_NR` → `"5G"`
   - `NETWORK_TYPE_HSPAP` / `NETWORK_TYPE_HSUPA` / `NETWORK_TYPE_HSDPA` / `NETWORK_TYPE_UMTS` → `"3G"`
   - `NETWORK_TYPE_EDGE` / `NETWORK_TYPE_GPRS` → `"2G"`
   - 其他值（包括 `NETWORK_TYPE_UNKNOWN`、权限不足时的返回值、HSPA 等其他制式）→ `"移动网络"`
4. 其他活动网络类型（如以太网、VPN 等）→ `"未知"`。

---

## 4. 返回值速查

| 返回值 | 出现的方法 / 场景 |
|---|---|
| `"未知"` | 应用版本名/安装时间/签名 MD5 失败；GPU/CPU 型号失败；内部/外部存储容量读取异常；本地 IP 获取失败；MAC 读到占位值/为空/异常（API 24–28 分支）；`getNetworkType` 遇到未映射的非 Wi-Fi/非移动网络。 |
| `"未挂载"` | `getExternalStorageTotal()`、`getExternalStorageAvailable()`：外部存储状态不是 `MEDIA_MOUNTED`（包括只读挂载）。 |
| `"未知状态"` | `getBatteryHealth()`、`getBatteryChargingState()`：sticky Intent 为 `null` 或状态未映射。 |
| `"无网络"` | `getNetworkType()`：没有活动网络或活动网络未连接。 |
| `"移动网络"` | `getNetworkType()`：当前为移动网络，但数据网络制式未被源码映射（含无权限得到 `NETWORK_TYPE_UNKNOWN` 的情况）。 |
| `-1L` | `getAppVersionCode()`：`NameNotFoundException`。 |
| `null` | `getAndroidId()` 可能返回 `null`；`getAppVersionName()` 在系统 `versionName` 本身为 `null` 时也会返回 `null`；这些不是源码主动的错误兜底值。 |
| `false` | `isNfcSupported/isBluetoothSupported/isWifiSupported` 未声明对应特性；`isDeviceRooted` 未在四个固定路径发现可执行 su。 |
| `0` | `getSensorCount()` 在设备未报告传感器时返回 `0`，不是异常兜底。 |

源码中**没有**返回英文字符串 `"unknown"` 的分支；不要按 `"unknown"` 判断失败。

---

## 5. 使用注意事项

1. **在后台线程批量采集**：单次调用大多很快，但 `getApp*` 走 `PackageManager`，`getCpuModel` 读 `/proc/cpuinfo`，`getInternalStorage*`/`getExternalStorage*` 调 `StatFs`，`getLocalIpAddress` 枚举网卡，`getNetworkType` 可能跨进程调用 `TelephonyManager`；做启动页/日志上报采集时应放在工作线程，避免在主线程产生磁盘或 Binder IO。
2. **权限最小化**：`getNetworkType` 的 `ACCESS_NETWORK_STATE` 是必需的；只有需要移动网络细分时才申请 `READ_PHONE_STATE`（危险权限，需运行时授权并处理拒绝）；API 29+ 的 `getMacAddress` 返回固定占位值，无需为了它额外申请 `ACCESS_WIFI_STATE`。权限被拒绝时不要让崩溃，先把结果视为 `"移动网络"` / `"未知"` 的降级值，并自行捕获可能的 `SecurityException`。
3. **隐私合规**：`getAndroidId`、`getMacAddress`、应用签名 MD5、设备型号、安装时间等可能被视为设备/应用标识或个人信息。上报前应取得用户同意、遵循隐私政策并做最小化；Android ID 和 MAC 都不能作为跨卸载重装或跨设备的永久唯一标识（Android 10+ 的返回还是固定占位值）。
4. **返回的是瞬时快照**：内存、存储、电量、充电状态、网络类型每次调用都重新采集，数值会变化；不要缓存后当作实时状态，也不要在前后逻辑中假设两次调用结果一致。
5. **Locale 与时区影响格式**：内存/存储容量使用 `String.format("%.2f GB", ...)`（未固定 `Locale`），部分语言环境小数点为 `,`；安装时间 `SimpleDateFormat` 和时区显示名也使用默认 `Locale`/时区。如果用于机器解析，请在调用方重新格式化，或只把结果用于展示。
6. **`getBootTime` 不可靠**：如前所述，它是 `currentTimeMillis() - Process.getElapsedCpuTime()`，不是标准开机时间戳。
7. **`isDeviceRooted` 只是弱启发式**：只查 4 个固定 `su` 路径；不要用它做安全风控的唯一依据。
8. **`getGpuModel` 依赖隐藏 API 反射**：不要把它当作精确的 OpenGL/Vulkan 渲染器名称；失败时只有 `"未知"`，且每次调用都会反射查找类和方法。
9. **`getMacAddress` 的版本差异由源码硬编码**：Android 10+ 无论是否连接 Wi-Fi 都返回 `02:00:00:00:00:00`；Android 6–9 即使走旧分支也常因系统硬件标识限制得到占位值，源码最终返回 `"未知"`。任何依赖真实 MAC 的业务都应重新设计。
10. **外部存储方法**：`getExternalStorageTotal/Available` 使用已弃用的 `Environment.getExternalStorageDirectory()`，得到的是主共享外部存储根路径，不等于可拆卸 SD 卡；只读挂载时返回 `"未挂载"`。
11. **屏幕与版本 API**：`getScreenResolution` 基于 `getRealMetrics`，会随旋转变化；屏幕密度是整数 `dpi` 而非 `density` 倍数；较高的 Android 版本可能提示 `getDefaultDisplay`/`getRealMetrics` 已弃用，但当前源码未切换到 `WindowMetrics`。
12. **Context 来源**：静态方法不保存 `Context`，不会造成静态泄漏；但单次调用期间不要把 `null` 传入（`getMacAddress` 与 `getAppSignatureMD5` 的大范围 `catch (Exception)` 会吞掉 `NullPointerException`，其他多数方法会直接抛出）。

---

## 6. 相关文档

- [FileUtils 文件工具类](FileUtils.md)
- [CrashHandler 崩溃处理工具类](CrashHandler.md)
- [工具类目录](README.md)
- [文档索引](../README.md)
