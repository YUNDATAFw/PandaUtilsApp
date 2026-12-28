# CrashHandler 崩溃处理工具类

> 源码路径：`app/pandaLibrary/src/main/java/cn/panda/utils/library/CrashHandler.java`
> 包名：`cn.panda.utils.library`
> 类声明：`public class CrashHandler implements Thread.UncaughtExceptionHandler`
> 适用模块：`app/pandaLibrary`（`minSdk = 24`，`compileSdk = 35`）
> 最后更新：2026-12-28

`CrashHandler` 是一个进程级单例，通过 `Thread.setDefaultUncaughtExceptionHandler(this)` 接管 Java 未捕获异常。它在崩溃线程中**同步**完成三件事：尝试把崩溃信息写入本地文本文件、可选地调用开发者提供的 `CrashCallback`、最后交给初始化时保存的系统默认异常处理器（或在没有默认处理器时杀死进程）。

它只处理 **Java 层的未捕获异常**，不处理 NDK/native 崩溃（如 SIGSEGV）、ANR、被系统直接杀进程或业务代码已经 `catch` 的异常。多进程应用中单例和默认异常处理器都是**每进程独立**的，需要采集崩溃的进程都要各自完成初始化。

> 说明：类 Javadoc 中写有“兼容 API 16+”，但当前模块实际 `minSdk = 24`；本文按源码实际逻辑和模块配置描述。

---

## 1. 快速开始

### 1.1 最简初始化（默认配置）

```java
import cn.panda.utils.library.CrashHandler;

// 建议在 Application.onCreate() 中只调用一次
CrashHandler.getInstance().init(this, null);
```

```kotlin
import cn.panda.utils.library.CrashHandler

// 建议在 Application.onCreate() 中只调用一次
CrashHandler.getInstance().init(this, null)
```

`logPath == null`（或空白字符串）时，实际默认日志目录是 **`<application cacheDir>/crash/`**，不是外部存储上的 `BJK/crash/`（详见 2.3 节）；默认文件名形如 `Crash_2026-12-28_14-30-15.txt`。

### 1.2 完整 Java 示例：链式配置 + 回调

```java
import android.app.Application;
import android.util.Log;

import java.io.File;

import cn.panda.utils.library.CrashHandler;

public class MyApp extends Application {

    @Override
    public void onCreate() {
        super.onCreate();

        // 自定义目录使用应用私有 files 目录，避免默认 cache 被系统清理；
        // 传入的是“目录路径”，不是单个文件的路径。
        File logDir = new File(getFilesDir(), "crash-logs");

        CrashHandler.getInstance()
                .setFileNamePrefix("MyApp_")
                .setFileNameSuffix(".log")
                .setDateFormat("yyyyMMdd_HHmmss")
                .setDumpDeviceInfo(true)
                .setDumpCauseChain(false)
                .setAutoCleanDays(7)
                .init(this, logDir.getAbsolutePath(), (crashFile, info, thread, ex) -> {
                    // 运行在发生崩溃的线程，且同步执行；不要在这里做耗时操作，
                    // 也不要依赖异步任务一定能在进程退出前完成。
                    Log.e("MyApp", "crash on " + info.threadName
                            + ", type=" + info.exceptionType
                            + ", file=" + crashFile, ex);
                });
    }
}
```

### 1.3 完整 Kotlin 示例：链式配置 + 回调

```kotlin
import android.app.Application
import android.util.Log
import cn.panda.utils.library.CrashHandler
import java.io.File

class MyApp : Application() {

    override fun onCreate() {
        super.onCreate()

        val logDir = File(filesDir, "crash-logs")

        CrashHandler.getInstance()
            .setFileNamePrefix("MyApp_")
            .setFileNameSuffix(".log")
            .setDateFormat("yyyyMMdd_HHmmss")
            .setDumpDeviceInfo(true)
            .setDumpCauseChain(true)
            .setAutoCleanDays(7)
            .init(this, logDir.absolutePath) { crashFile, info, thread, ex ->
                // 崩溃线程同步回调；crashFile 可能为 null
                Log.e("MyApp", "crash on ${info.threadName}, file=$crashFile", ex)
            }
    }
}
```

---

## 2. 初始化与配置

### 2.1 获取单例与配置方法

| 方法签名 | 默认值 / 返回 | 说明 |
|---|---|---|
| `public static CrashHandler getInstance()` | 返回单例 `CrashHandler` | 私有构造器；双重检查锁 + `volatile` 保证线程安全。每个进程一个实例。 |
| `public CrashHandler setFileNamePrefix(String prefix)` | 默认 `"Crash_"`；返回 `this` | 设置日志文件名前缀。传入 `null` 或空字符串时**忽略**，保持原值。 |
| `public CrashHandler setFileNameSuffix(String suffix)` | 默认 `".txt"`；返回 `this` | 设置日志文件名后缀。传入 `null` 或空字符串时**忽略**。 |
| `public CrashHandler setDateFormat(String format)` | 默认 `"yyyy-MM-dd_HH-mm-ss"`；返回 `this` | 设置用于文件名和 `CrashInfo.crashTime` 的 `SimpleDateFormat` 模式。传入 `null` 或空字符串时忽略。**不校验格式合法性**，非法模式会在崩溃处理时抛异常，传入前请确保是有效的 `SimpleDateFormat` 格式。 |
| `public CrashHandler setDumpDeviceInfo(boolean dump)` | 默认 `true`；返回 `this` | 是否把应用包信息、系统版本、厂商、型号、ABI 等写入日志。传 `false` 可减少日志中的设备信息。 |
| `public CrashHandler setDumpCauseChain(boolean dump)` | 默认 `true`；返回 `this` | 是否在常规堆栈之外额外追加 `Cause Stack Trace:` 段落。传 `false` 关闭。 |
| `public CrashHandler setAutoCleanDays(int days)` | 默认 `-1`；返回 `this` | 设置自动清理旧日志的天数；`days > 0` 才会在 `init` 时执行一次清理，`<= 0` 表示不清理。 |
| `public void init(Context context, String logPath)` | 无返回值 | 等价于 `init(context, logPath, null)`，仅写日志、不调用自定义回调。 |
| `public void init(Context context, String logPath, CrashCallback callback)` | 无返回值 | 完整初始化：保存 `ApplicationContext`、回调、校验/准备日志目录、执行可选自动清理、保存旧默认处理器并把当前单例设为默认未捕获异常处理器。`context == null` 抛 `NullPointerException`。 |

配置时机的源码实情：

- 源码注释要求“必须在 `init` 之前调用”所有链式配置方法，但源码并没有用状态位强制阻止 `init` 之后修改。
- 前缀、后缀、日期格式、`dumpDeviceInfo`、`dumpCauseChain` 等字段在崩溃时读取，所以 `init` 后修改理论上会影响后续崩溃日志；但 `setAutoCleanDays` **只在 `init` 时执行清理**，之后再设置天数不会触发清理。为保证行为可预期，请始终在 `init` 之前完成全部配置。
- 这些配置字段没有声明为 `volatile`，也没有同步；应在 `Application.onCreate()` 等单线程启动阶段一次配置完成。

### 2.2 单例与默认处理器的保存顺序

`init` 的核心顺序（按源码）：

1. `Objects.requireNonNull(context, "Context cannot be null")` 校验 `context`，为 `null` 直接抛 `NullPointerException`。
2. 保存 `mAppContext = context.getApplicationContext()`，并保存 `mCallback = callback`。
3. 调用 `mLogPath = checkLogPath(logPath)` 解析/准备日志目录。
4. 若 `mAutoCleanDays > 0`，立即执行 `cleanOldLogs(mLogPath, mAutoCleanDays)`。
5. `mDefaultCrashHandler = Thread.getDefaultUncaughtExceptionHandler()`，保存当前默认处理器。
6. `Thread.setDefaultUncaughtExceptionHandler(this)`，把自己设为默认处理器。
7. 写一条 `Log.d` 初始化日志（包含日志路径、是否自定义回调、前缀、后缀）。

因此：

- 初始化前已经存在的其它默认处理器会被保存为兜底链的下一环，在 `CrashHandler` 写日志和回调之后被调用。
- 如果在 `CrashHandler.init` **之后**其它库又调用 `Thread.setDefaultUncaughtExceptionHandler(...)`，它会直接替换掉 `CrashHandler`，之后 `CrashHandler` 不再收到未捕获异常；需要协作时，应在 `CrashHandler.init` 之前安装前置 Handler。
- `init` 不返回初始化是否成功，也没有 `isInitialized()` 查询；日志目录的错误只能通过 Logcat 或后续写入行为观察。

### 2.3 `logPath` 解析规则与默认路径（重点）

参数名虽然叫 `logPath`，但源码把它当作**日志目录**使用，不是单个日志文件的完整路径。`checkLogPath` 的实际逻辑如下：

| 传入的 `logPath` | 实际行为 |
|---|---|
| `null` 或 `trim()` 后为空 | 正常路径（`mAppContext != null`）：返回 **`<cacheDir>/crash/`** 的绝对路径，末尾带 `File.separator`（Android 上为 `/`）。这是使用 `init(context, null)` 时的真实默认目录。该目录在 `init` 时不主动创建，写崩溃日志时才按需 `mkdirs()`。 |
| 非空路径，且 `new File(logPath).exists()` 为 `true` | 原样使用传入路径（仅补齐末尾分隔符）。源码**没有检查它是否为目录**：如果该路径实际是一个普通文件，后续创建崩溃日志会失败并返回 `null`。 |
| 非空路径，不存在，`mkdirs()` 成功 | 使用传入路径并补齐末尾分隔符。 |
| 非空路径，不存在，`mkdirs()` 失败 | 记录错误日志；由于 `mAppContext != null`，回退到 `<cacheDir>/crash/`（尝试 `mkdirs()`）并返回该路径；若回退目录创建也失败，仍返回该路径字符串。 |

源码中还有一个 `mAppContext == null` 时的理论回退分支：

- API 19+：`Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOCUMENTS)` 下的 `BJK/crash/`；
- API 19 以下：`Environment.getExternalStorageDirectory()` 下的 `BJK/crash/`。

但 `init` 已经强制要求 `context != null`，而正常 Android 环境下 `context.getApplicationContext()` 不会为 `null`，所以**这个 `BJK/crash/` 分支在正常应用中不会走到**（仅当自定义/测试 Context 的 `getApplicationContext()` 返回 `null` 时才可能进入）。不要把它当作默认路径；默认路径应理解为 `<cacheDir>/crash/`。同时注意：默认的 `cacheDir` 属于缓存目录，系统在存储紧张或用户“清除缓存”时可能删除其中的崩溃日志；如需更持久地保留，应传入应用私有持久目录（如 `new File(getFilesDir(), "crash-logs").getAbsolutePath()`）。

---

## 3. CrashInfo 与 CrashCallback

### 3.1 `CrashInfo` 字段

`CrashInfo` 是 `CrashHandler` 的 `public static class`，构造器为包级私有（外部不能 `new`），所有字段均为 `public final`，没有 getter。对象只在 `mCallback != null` 时由 `uncaughtException` 构造并传入回调。

| 字段 | 类型 | 来源与实际取值 |
|---|---|---|
| `crashFile` | `File` | 本次写入的崩溃日志文件；**如果本地写入失败则为 `null`**（例如目录创建失败、`FileWriter` 抛 `IOException`）。 |
| `crashTime` | `String` | 在回调阶段用当前 `mDateFormat` 重新调用 `getFormattedTime()` 生成的时间字符串。它与日志文件内的 `Crash Time:` 是**分别获取**的，跨秒时两者可能相差约 1 秒，并不保证完全相等。 |
| `exceptionType` | `String` | `ex.getClass().getName()`（完整类名，例如 `java.lang.RuntimeException`）；构造器对 `ex == null` 的兜底是 `"Unknown"`，但正常 `uncaughtException` 在 `ex == null` 时不会走到这里。 |
| `exceptionMessage` | `String` | `ex.getMessage()`；若异常对象本身没有 message，该字段为 `null`；只有 `ex == null` 的构造分支才会得到 `""`。 |
| `threadName` | `String` | `thread.getName()`；`thread == null` 时为 `"Unknown"`。 |
| `packageName` | `String` | `context.getPackageName()`；`context == null` 时为 `""`。正常初始化后为当前应用包名。 |
| `versionName` | `String` | 通过 `getPackageInfo(packageName, 0)` 读取的 `versionName`。初始默认值为 `"N/A"`；`NameNotFoundException` 时保留 `"N/A"`；查询成功但系统字段本身为 `null` 时，该字段也可能是 `null`。 |
| `versionCode` | `int` | 通过 `PackageInfo.versionCode` 读取；初始值 `0`，查询失败时保持 `0`。注意这里使用的是 `int` 字段（并非 `getLongVersionCode()` 的 `long`）。 |
| `osVersion` | `String` | `Build.VERSION.RELEASE`。 |
| `sdkInt` | `int` | `Build.VERSION.SDK_INT`。 |
| `manufacturer` | `String` | `Build.MANUFACTURER`。 |
| `model` | `String` | `Build.MODEL`。 |

### 3.2 `CrashCallback`

```java
public interface CrashCallback {
    void handleCrash(File crashFile, CrashInfo info, Thread thread, Throwable ex);
}
```

| 项目 | 说明 |
|---|---|
| 参数 | `crashFile`：日志文件，可能为 `null`；`info`：上述结构化崩溃信息；`thread`：发生未捕获异常的线程；`ex`：未被捕获的 `Throwable`。 |
| 调用线程 | 在 `uncaughtException` 内**同步直接调用**，即运行在发生崩溃的那个线程（主线程崩溃就在主线程，子线程崩溃就在子线程）；不会切换到主线程或后台线程。 |
| 调用时机 | 在尝试写日志之后、调用默认异常处理器之前。日志流在回调前已经关闭，正常写日志失败（返回 `null`）时仍会构造 `CrashInfo` 并调用回调。 |
| 异常处理 | 回调内部抛出 `Exception` 会被内层 `try/catch (Exception)` 捕获并记录 `Log.e(TAG, "user crash callback failed", ...)`，不会阻止 `finally` 中的默认处理器调用；`Error`（如 `OutOfMemoryError`）不在 `catch (Exception)` 范围，但 `finally` 仍会执行。 |
| 耗时操作 | 由于进程随后通常会被默认处理器杀死，且源码没有任何等待/休眠逻辑，回调中启动的异步网络上报、数据库写入等不保证能完成。应只做轻量同步操作（如落一份副本、记录 Log），避免阻塞、弹窗或等待。 |
| 可选性 | `callback == null` 时完全跳过回调、不构造 `CrashInfo`。接口只有一个抽象方法，可使用 Java lambda 或 Kotlin SAM 转换。 |

---

## 4. `uncaughtException` 处理流程

```mermaid
flowchart TD
    A[收到未捕获异常] --> B{ex 是否为 null}
    B -->|是| C{默认处理器是否存在}
    C -->|是| D[转交默认处理器并返回]
    C -->|否| E[直接返回]
    B -->|否| F[尝试写入崩溃日志]
    F -->|返回 File| G[crashFile 为文件]
    F -->|返回 null| H[crashFile 为 null]
    F -->|抛出 Exception| I[外层 catch 记录日志]
    G --> J[存在回调则构造 CrashInfo 并同步调用]
    H --> J
    J --> K{finally 中默认处理器是否存在}
    I --> K
    K -->|是| L[调用默认处理器 通常终止进程]
    K -->|否| M[Process.killProcess 后 Runtime.halt 0]
```

按源码逐步说明：

1. **`ex == null` 的防御分支**
   - 若 `mDefaultCrashHandler != null`，调用 `mDefaultCrashHandler.uncaughtException(thread, ex)` 后直接 `return`。
   - 若默认处理器也为 `null`，直接返回。
   - 该分支不写日志、不调用回调、不杀进程；系统框架正常情况下传入的 `ex` 不会是 `null`。

2. **写崩溃日志 `dumpExceptionToSDCard(ex)`**
   - **目录选择**：源码先假定使用内部缓存（`useInternalStorage = true`）。读取 `Environment.getExternalStorageState()`，当状态是 `MEDIA_MOUNTED`，或（API 19+ 且）`MEDIA_MOUNTED_READ_ONLY` 时，把 `useInternalStorage` 置为 `false`；否则保持 `true` 并打出警告日志。随后：
     - 若 `useInternalStorage && mAppContext != null`：使用 `<cacheDir>/crash`；
     - 否则：使用 `new File(mLogPath)`。
     也就是说，外部存储处于挂载（含只读挂载）状态时写入初始化时解析出的 `mLogPath`；当外部存储被卸载/不可用（状态不是 `MOUNTED` 或 `MOUNTED_READ_ONLY`）时，**强制改用内部缓存 `cacheDir/crash`，会绕开自定义的 `mLogPath`**。默认 `mLogPath` 本来就是 `cacheDir/crash`，因此默认配置下两种分支位置一致；自定义路径时需要注意该回退。
   - 目标目录不存在则 `mkdirs()`；失败时记录错误并直接返回 `null`（随后回调仍会收到 `crashFile = null`）。
   - 生成时间字符串和文件名：`fileName = mFileNamePrefix + getFormattedTime() + mFileNameSuffix`。默认前缀 `Crash_`、默认格式 `yyyy-MM-dd_HH-mm-ss`、默认后缀 `.txt`，得到类似 `Crash_2026-12-28_14-30-15.txt` 的文件名。时间由 `new SimpleDateFormat(mDateFormat).format(new Date())` 生成，使用默认 `Locale` 和默认时区。
   - 以 `new FileWriter(crashFile, false)` 覆盖方式打开文件，`BufferedWriter` + `PrintWriter` 写入，写入顺序为：
     1. `Crash Time: <timeStr>`；
     2. 若 `mDumpDeviceInfo == true`：写入应用包名、版本名（`Objects.toString(pi.versionName, "N/A")`）、版本号（`pi.versionCode`）、`OS Version`、`OS SDK Int`、`Device Vendor`（`Build.MANUFACTURER`）、`Device Model`（`Build.MODEL`）以及 ABI 信息（API 21+ 写 `Device Supported ABIs: ...`，用 `", "` 连接；源码还保留了更低版本的 `Device CPU ABI` / `Device CPU ABI2` 分支）。若查询包信息抛 `NameNotFoundException`，写入 `Dump App Info Failed: ...` 后继续写堆栈。若 `mAppContext == null`，该段直接跳过不写；
     3. 空行后写 `Crash Stack Trace:`，再执行 `ex.printStackTrace(pw)`；
     4. 若 `mDumpCauseChain == true`：从 `ex.getCause()` 开始逐级遍历，对每个 cause 写空行、`Cause Stack Trace:` 和 `cause.printStackTrace(pw)`。注意 `ex.printStackTrace(pw)` 本身通常已经包含 `Caused by:` 链，因此开启该项时日志中可能出现重复的 cause 堆栈；
     5. `pw.flush()`，随后 try-with-resources 关闭流。
   - 成功时记录 `Log.d` 并返回 `File`；`IOException` 时记录 `Log.e` 并返回 `null`。注意 `crashFile` 的赋值在 `dumpExceptionToSDCard` 正常返回后才发生（外层 `mCurrentCrashFile = dumpExceptionToSDCard(ex)`）。

3. **调用自定义回调**
   - 写日志步骤正常返回后（不论返回的是 `File` 还是 `null`），若 `mCallback != null`：
     - 重新调用 `getFormattedTime()` 取得 `timeStr`；
     - `new CrashInfo(mCurrentCrashFile, timeStr, ex, thread, mAppContext)`；
     - 在内层 `try/catch (Exception)` 中调用 `mCallback.handleCrash(mCurrentCrashFile, info, thread, ex)`，回调异常只记录日志。
   - 如果 `dumpExceptionToSDCard` 内部抛出的是非预期运行时异常（例如非法日期格式导致的 `IllegalArgumentException`，而不是它自己处理的 `IOException`），会直接跳到外层 `catch (Exception)` 记录日志并进入 `finally`，此时**不会执行回调步骤**。

4. **`finally` 兜底与进程终止**
   - 如果 `mDefaultCrashHandler != null`：调用 `mDefaultCrashHandler.uncaughtException(thread, ex)`（传入同一个线程和异常）。正常 Android 应用中它通常是系统默认处理器，会展示系统崩溃提示并终止进程；如果初始化前安装的是自定义 Handler 且其方法正常返回，则 `uncaughtException` 也可能直接返回，后续是否退出由该 Handler 决定。
   - 如果 `mDefaultCrashHandler == null`（例如初始化前系统没有默认处理器，或测试环境）：源码才执行 `Process.killProcess(Process.myPid())`，紧接着 `Runtime.getRuntime().halt(0)`。也就是说，**`killProcess + halt(0)` 不是每次崩溃都执行，只在没有保存到默认处理器时执行**；有默认处理器时终止进程由默认处理器负责，后面的分支不会执行。
   - 整个流程没有 `Thread.sleep`、没有等待对话框确认、没有重启逻辑。

### 4.1 关于 Toast（源码现状）

`CrashHandler` 源码中确实存在一个私有方法 `showCrashToast(final String message)` 和一个主线程 `Handler MAIN_HANDLER`，方法内部会在主线程直接 `Toast.makeText(...).show()`，否则通过 `Handler.post(...)` 显示。但**在当前源码中，`showCrashToast` 从未被调用**：`uncaughtException` 及初始化流程里都没有设置或显示任何崩溃 Toast。因此：

- 当前实现**不会**在崩溃时弹出 Toast；
- 不要依赖“崩溃时自动弹提示”的行为，也不要把 Toast 当作上报/落盘的等待机制；
- 如果业务确实需要崩溃提示，需要自行在回调里切主线程处理，但要意识到进程可能很快被默认处理器杀死，Toast 未必有机会显示。

### 4.2 默认处理链摘要

| 阶段 | 行为 |
|---|---|
| `init` 前 | 系统/其它库原有默认处理器保持不变；`CrashHandler` 尚未安装。 |
| `init` 时 | 保存当前默认处理器到 `mDefaultCrashHandler`，再把自己设为默认处理器。 |
| 崩溃时 | 写日志 → 可选回调 → 调用 `mDefaultCrashHandler`（若有）；没有则 `killProcess` + `halt(0)`。 |
| `init` 之后有人再次设置默认处理器 | 当前 `CrashHandler` 被替换，不再收到未捕获异常（除非对方主动转交）。 |

---

## 5. 日志文件、命名与自动清理

### 5.1 文件命名

默认命名规则：

```text
文件名 = mFileNamePrefix + SimpleDateFormat(mDateFormat).format(new Date()) + mFileNameSuffix
默认   = "Crash_" + yyyy-MM-dd_HH-mm-ss + ".txt"
示例   = Crash_2026-12-28_14-30-15.txt
```

- 文件写入目录：初始化时的 `mLogPath`（默认 `<cacheDir>/crash/`）；若写日志时外部存储状态既不是 `MEDIA_MOUNTED` 也不是 `MEDIA_MOUNTED_READ_ONLY`，则回退到 `<cacheDir>/crash/`。
- 文件以覆盖方式创建：`new FileWriter(crashFile, false)`，如果同名文件已存在会被覆盖。
- **没有自动追加序号/随机数/进程号**：默认日期格式只精确到秒；若同一目录下发生文件名冲突（例如自定义格式精度不足、同一进程通过自定义默认处理器存活后再次崩溃、并发崩溃等），后写入的日志会覆盖先前的同名日志。需要避免覆盖时应在 `setDateFormat` 中使用更高精度（如包含 `SSS`），并避免多个进程/实例写同一目录同名格式。
- 日志以纯文本写入：源码使用 `new FileWriter(crashFile, false)`，**没有显式指定字符集**，因此使用平台默认字符集；在 Android 上通常为 UTF-8，但源码没有显式保证编码。日志内容中的时间、设备信息和异常堆栈都按该默认字符集写入。

默认开启 `mDumpDeviceInfo = true` 时，日志内容示例（省略具体堆栈行）：

```text
Crash Time: 2026-12-28_14-30-15
App Package: com.example.app
App Version Name: 1.0.0
App Version Code: 1
OS Version: 14
OS SDK Int: 34
Device Vendor: Xiaomi
Device Model: 23127PN0CC
Device Supported ABIs: arm64-v8a, armeabi-v7a, armeabi

Crash Stack Trace:
java.lang.RuntimeException: boom
	at com.example.app.MainActivity.onCreate(MainActivity.java:42)
	...
```

`mDumpCauseChain = true` 时，在每个 cause 前会额外出现：

```text
Cause Stack Trace:
java.lang.IllegalStateException: root cause
	at ...
```

### 5.2 自动清理旧日志

源码只在 `init` 中调用一次 `cleanOldLogs(mLogPath, mAutoCleanDays)`，条件是 `mAutoCleanDays > 0`。具体行为：

| 项目 | 源码行为 |
|---|---|
| 执行时机 | **仅 `init` 期间执行一次**，在解析完 `mLogPath` 之后、安装默认异常处理器之前；不会定时、不会在每次崩溃后、也不会在启动后台任务中再次执行。 |
| 目录 | 只处理初始化解析出的 `mLogPath` 目录；不会递归子目录；也不会清理写日志时可能回退到的另一个 `cacheDir/crash` 目录（除非 `mLogPath` 本身就是它）。 |
| 过期判断 | `expireTime = System.currentTimeMillis() - days * 24 * 60 * 60 * 1000L`；删除满足 `file.isFile() && file.lastModified() < expireTime` 的文件（严格小于）。 |
| 删除范围 | 目录下**所有**满足时间条件的普通文件都会被删除，**不检查文件名前缀或后缀**。目录不会被删除。 |
| 失败处理 | 整个清理包裹在 `try/catch (Exception)` 中，异常只记录 `Log.w`；`delete()` 失败的单个文件忽略，不抛出。有删除时会记录 `Log.d` 删除数量。 |
| `days <= 0` | 不执行清理（默认 `-1`）。 |
| 修改配置的时机 | `init` 之后再调用 `setAutoCleanDays(...)` 不会触发清理，也不会改变已经完成的清理结果。 |
| 性能 | 清理在 `init` 调用线程同步执行；若日志目录很大，可能拖慢应用启动（通常不建议把 `init` 放在主线程做大量文件清理，或应控制目录规模）。 |

因此，开启自动清理时应让 `logPath` 指向**专用崩溃日志目录**，不要把包含其它重要文件的共享目录（例如整个 `filesDir`）传给它，否则旧文件可能被一并删除；也不要企图依赖它在运行期间持续控制日志数量。

---

## 6. 注意事项

1. **只初始化一次（非常重要）**：源码没有防止重复初始化的保护。第一次 `init` 后，系统默认处理器已被替换为当前 `CrashHandler` 单例；在同一进程再次 `init` 时，`mDefaultCrashHandler = Thread.getDefaultUncaughtExceptionHandler()` 通常取到的就是 `CrashHandler` 自身。此后发生崩溃时，`finally` 会再次调用自身 `uncaughtException`，形成递归委托，可能重复写日志/回调并最终导致 `StackOverflowError`，而不是交回系统原处理器。请在 `Application.onCreate()` 中仅调用一次；不要在回调、页面重建或多进程重复启动路径里反复 `init`。
2. **权限与 Scoped Storage**：`CrashHandler` 自身不申请权限。默认的 `<cacheDir>/crash/` 属于应用私有目录，写入不需要存储权限；传入 `filesDir` 等私有目录也不需要。如果自定义 `logPath` 指向共享外部存储或公共目录，在 Android 10+ 受 Scoped Storage 限制，在旧版本上也可能需要运行时存储权限；目录创建或写入失败时源码只会回退或返回 `null`，不会请求权限。建议始终使用应用私有目录（持久日志用 `getFilesDir()` 下的子目录）。
3. **`logPath` 必须是目录且可写**：源码只检查路径是否存在，不检查是否已经是普通文件，也不检查权限。传入一个已有普通文件的路径会导致日志写入失败（`crashFile = null`）；传入只读目录同理。传入前建议自行 `ensureDir` 或至少确认是目录。
4. **默认使用 cache 目录**：默认 `<cacheDir>/crash/` 可能被系统或用户清理；需要持久保留或上报的崩溃日志，建议改到 `<filesDir>/crash-logs` 等持久私有目录。
5. **没有任何崩溃 Toast 或界面**：`showCrashToast` 是未被调用的私有死代码；不存在弹窗、重启或“等待用户点击”的流程。
6. **回调线程与耗时**：回调运行在崩溃线程并同步执行，之后立即进入默认处理器流程（通常杀进程）。不要在回调里做网络请求、数据库重试、`Thread.sleep` 或等待异步任务；必须完成的保存应同步完成并尽量短小。回调抛出 `Exception` 会被吞掉并记录日志，但不应依赖这一保护。
7. **敏感信息与合规**：默认日志包含应用包名/版本、系统版本、设备厂商/型号、ABI、异常完整堆栈与异常消息；异常消息和堆栈可能夹带用户输入、令牌、URL、路径等敏感数据。测试包或正式包启用前应评估隐私合规、访问权限和保留期限；上传到服务端时注意脱敏与传输安全（源码本身没有加密、脱敏或上传能力）。`setDumpDeviceInfo(false)` 可以关闭设备/应用信息段落，但堆栈中的业务信息仍需自行审查。
8. **作用边界**：仅捕获 Java `Thread` 未捕获异常；不处理 native crash、ANR、系统直接杀进程、`System.exit` 或已被 `try/catch` 捕获的异常。`OutOfMemoryError` 属于 `Throwable` 会进入处理流程，但内存极度紧张时日志写入和 `CrashInfo` 构造本身也可能失败。多进程应用中，每个需要采集崩溃的进程都要各自调用 `init`，并建议为不同进程配置不同的日志目录或文件前缀，避免同名文件互相覆盖。
9. **日志编码与落盘**：源码使用 `FileWriter`（平台默认字符集，未显式指定 UTF-8），写入后通过 try-with-resources 关闭并 `flush`，但没有显式 `fsync`；对断电级持久性要求极高的场景需自行处理。非法 `SimpleDateFormat` 模式也会让日志时间格式化抛异常，应保证 `setDateFormat` 的格式有效。
10. **自动清理的范围**：只在 `init` 时执行一次，只删 `mLogPath` 下直接包含的、修改时间严格早于阈值的普通文件，不区分前缀/后缀，不递归，不删除目录，也不覆盖运行时回退的 `cacheDir/crash`（除非 `mLogPath` 就是该目录）。不要把共享目录设为带自动清理的日志目录。
11. **Context 与实际引用**：源码注释称 `mAppContext` 为“弱引用”，但字段实际是普通的强引用 `Context`；不过保存的是 `context.getApplicationContext()`，正常不会泄漏 Activity。仍应传入 `Application` Context（或任意 Context 让其取 ApplicationContext）。
12. **`CrashInfo` 的空值**：`crashFile` 可为 `null`，`exceptionMessage` 可为 `null`，`versionName` 可为 `null`，`thread` 参数在异常路径可能为 `null`；回调中拼接日志或展示前应做判空。

---

## 7. 相关文档

- [FileUtils 文件工具类](FileUtils.md)
- [DeviceInfoUtils 设备信息工具类](DeviceInfoUtils.md)
- [工具类目录](README.md)
- [文档索引](../README.md)
