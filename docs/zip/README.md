# ZipExtractor ZIP 解压使用指南

> 模块路径：`app/pandaLibrary/src/main/java/cn/panda/utils/library/Zip/ZipExtractor.java`
> 包名：`cn.panda.utils.library.Zip`
> 所属模块：`pandaLibrary`
> 模块 minSdk：24（Android 7.0）；源码依赖 `java.nio.file`（API 26+），实际兼容性见 1.2 节
> 源码基线：当前仓库中的 `ZipExtractor.java`（Java 实现）
> 文档索引：[返回文档总索引](../README.md)

---

## 1. 模块定位与特性

### 1.1 定位

`ZipExtractor` 是 `pandaLibrary` 提供的 ZIP 解压工具，基于 `java.util.zip.ZipFile` 实现。它面向 Android UI 场景：在后台线程完成解压，把进度与结果切回主线程，支持取消，并对 ZIP 条目路径做 Zip Slip（路径穿越）防护。

同一个类还提供一个静态同步入口 `extractSync(File, File)`，供已经处于后台线程的调用方直接使用；它复用同一套核心解压逻辑，但没有进度、取消和回调。

当前 ZIP 模块只有一个公开类 `ZipExtractor`（含嵌套接口 `Callback`），不提供压缩功能。压缩与简单的同步解压见第 8 节 FileUtils 关联说明。

### 1.2 重要兼容性提示

- **模块配置**：`app/pandaLibrary/build.gradle.kts` 中 `minSdk = 24`，未启用 core library desugaring。
- **源码事实**：`ZipExtractor.java` 直接导入并使用 `java.nio.file.Files`、`java.nio.file.Path`、`java.nio.file.StandardCopyOption`，`Callback.onSuccess` 的参数类型也是 `java.nio.file.Path`。在 Android 上 `java.nio.file` 从 **API 26（Android 8.0）** 才开始提供。
- **实际影响**：在 API 24/25 设备上无法正常加载或调用本类（典型表现为 `NoClassDefFoundError` 等类缺失错误），因此 **虽然模块 minSdk 是 24，ZipExtractor 实际只能在 API 26+ 设备上运行**。
- **替代方案**：需要覆盖 API 24/25 时，使用 `FileUtils.unzip(File, File)`（只依赖 `java.io` 与 `java.util.zip`），或引入兼容实现并自行实测；仅当业务设备全部为 API 26+ 时才可直接依赖本类。

### 1.3 特性一览

| 特性 | 源码实现与说明 |
|------|----------------|
| 异步解压 | `extractAsync` 把任务提交到静态 `ExecutorService`（`Executors.newCachedThreadPool`），工作线程为守护线程，名称格式 `ZipExtractor-时间戳`；调用立即返回，不阻塞调用线程 |
| 主线程回调 | 每个回调都通过实例内的 `Handler(Looper.getMainLooper())` 以 `post` 方式投递，工作线程不会直接调用回调 |
| 进度回调 | 每个**非目录**条目写入完成后投递一次 `onProgress`；按条目计数，不是按字节 |
| 取消 | `cancel()` 将 `volatile cancelled` 置为 `true`，并对 `currentTask` 调用 `cancel(true)`；已解压文件保留，不清理、不回滚 |
| Zip Slip 防护 | 对每个条目执行 `targetDir.resolve(entry.getName()).normalize()`，要求结果 `startsWith(targetDir)`，否则抛出 `IOException("非法路径（Zip Slip 攻击检测）: " + 条目名)` |
| 同步解压 | `static extractSync` 在当前线程阻塞执行，无进度、无取消、无回调，失败直接抛 `IOException` |
| 覆盖行为 | 已存在的同名文件通过 `Files.copy(..., StandardCopyOption.REPLACE_EXISTING)` 覆盖；不保留时间戳与权限 |
| 字符编码 | 使用 `new ZipFile(File)` 构造，按 JDK/Android 默认 UTF-8 解码条目名，源码没有指定其他字符集 |
| 兼容性 | 模块 `minSdk = 24`，但源码使用 API 26+ 的 `java.nio.file`，API 24/25 实际不可用（见 1.2） |

### 1.4 公开入口一览

| 入口 | 形态 | 说明 |
|------|------|------|
| `extractAsync(File, File, Callback)` | 实例方法 | 异步解压，进度与结果回调到主线程 |
| `cancel()` | 实例方法 | 取消本实例 `currentTask` 指向的任务 |
| `extractSync(File, File)` | 静态方法 | 在调用线程同步解压，失败抛 `IOException` |
| `shutdown()` | 静态方法 | 关闭全局共享线程池，调用后不可恢复 |
| `Callback` | 嵌套接口 | `onProgress` / `onSuccess` / `onError` / `onCancelled`（默认空实现） |

> 使用模型：**一个 `ZipExtractor` 实例对应一次解压任务**。源码中的 `cancelled`、`currentTask` 是实例字段且缺少完整的并发同步，不建议在同一实例上并发或连续调用 `extractAsync`，原因见 3.7 节。

---

## 2. 快速开始

### 2.1 Java 最小示例

```java
import java.io.File;
import java.nio.file.Path;

import cn.panda.utils.library.Zip.ZipExtractor;

ZipExtractor extractor = new ZipExtractor();
File zipFile = new File(context.getFilesDir(), "archive.zip");
File targetDir = new File(context.getFilesDir(), "unzipped");

extractor.extractAsync(zipFile, targetDir, new ZipExtractor.Callback() {
    @Override
    public void onProgress(String entryName, int current, int total) {
        // 主线程：更新进度条
        progressBar.setMax(total);
        progressBar.setProgress(current);
    }

    @Override
    public void onSuccess(Path resultDir) {
        // 主线程：全部条目解压完成
        statusText.setText("解压完成: " + resultDir);
    }

    @Override
    public void onError(Exception e) {
        // 主线程：IO 异常、Zip Slip 等
        statusText.setText("解压失败: " + e.getMessage());
    }

    @Override
    public void onCancelled() {
        // 主线程：循环顶部检测到取消（不保证每次取消都会触发）
        statusText.setText("已取消，已解压的文件仍保留");
    }
});

// 需要时取消
// extractor.cancel();
```

完整的生命周期、取消按钮与错误处理示例见第 6 节。

### 2.2 Kotlin 最小示例

```kotlin
import cn.panda.utils.library.Zip.ZipExtractor
import java.io.File
import java.nio.file.Path

val extractor = ZipExtractor()
val zipFile = File(filesDir, "archive.zip")
val targetDir = File(filesDir, "unzipped")

extractor.extractAsync(zipFile, targetDir, object : ZipExtractor.Callback {
    override fun onProgress(entryName: String, current: Int, total: Int) {
        progressBar.max = total
        progressBar.progress = current
    }

    override fun onSuccess(targetDir: Path) {
        statusText.text = "解压完成: $targetDir"
    }

    override fun onError(e: Exception) {
        statusText.text = "解压失败: ${e.message}"
    }
    // onCancelled 是 Java default 方法，可以省略；需要时写 override fun onCancelled() { ... }
})
```

`Callback` 有 3 个抽象方法，不是单抽象方法接口，Kotlin 中不能写成 lambda，必须使用 `object : ZipExtractor.Callback` 表达式。详见 6.4 节。

---

## 3. API 参考

### 3.1 签名总览

```java
package cn.panda.utils.library.Zip;

public class ZipExtractor {

    public interface Callback {
        void onProgress(String entryName, int current, int total);
        void onSuccess(Path targetDir);
        void onError(Exception e);
        default void onCancelled() { }
    }

    public void extractAsync(File zipFile, File targetDir, Callback callback);
    public void cancel();
    public static void extractSync(File zipFile, File targetDir) throws IOException;
    public static void shutdown();
}
```

涉及类型：`java.io.File`、`java.io.IOException`、`java.nio.file.Path`（API 26+）、`android.os.Handler`、`android.os.Looper`、`java.util.concurrent.ExecutorService`、`java.util.concurrent.Future`、`java.util.zip.ZipFile`。

### 3.2 `extractAsync(File zipFile, File targetDir, Callback callback)`

在后台线程异步解压 ZIP，立即返回。

| 参数 | 源码校验 | 说明 |
|------|----------|------|
| `zipFile` | 仅校验非 `null`，否则同步抛 `IllegalArgumentException("zipFile 和 targetDir 不能为 null")` | 要解压的 ZIP 文件。源码不检查文件是否存在、是否可读、扩展名是否为 `.zip`；相关错误在后台线程以 `IOException`（含子类）经 `onError` 返回 |
| `targetDir` | 仅校验非 `null`，异常同上 | 解压目标目录。后台线程首先调用 `Files.createDirectories(targetDir)` 自动创建（含不存在的父级）。源码不校验它是目录；如果路径已被普通文件占用，创建目录失败并经 `onError` 返回，但此时 `zipFile` 尚未打开 |
| `callback` | **源码不校验** | 回调接口。Javadoc 声明“不可为 null”，但实现未做判空。传入 `null` 时进度回调因 `callback != null` 判断被跳过，但任务正常完成或失败时投递的 `() -> callback.onSuccess(...)` / `() -> callback.onError(...)` 会在主线程解引用 `null`，导致主线程 `NullPointerException` |

返回值：`void`，提交任务后立即返回。

**同步抛出的异常：**

| 异常 | 触发条件 |
|------|----------|
| `IllegalArgumentException` | `zipFile == null` 或 `targetDir == null` |
| `RejectedExecutionException` | 此前已调用过 `shutdown()`，静态线程池不再接收任务；该异常在调用线程同步抛出，不会转成 `onError` |

**异步执行流程（源码顺序）：**

1. 校验 `zipFile`、`targetDir` 非空。
2. 将实例字段 `cancelled` 置为 `false`。
3. 向静态 `EXECUTOR` 提交 lambda，并把返回的 `Future` 赋给 `currentTask`（直接覆盖旧值，**不会取消旧任务**，见 3.7）。
4. 工作线程执行 `doExtract(zipFile.toPath(), targetDir.toPath(), callback)`。
5. 若 `doExtract` 正常返回且此时 `cancelled == false`，`post(() -> callback.onSuccess(targetDir.toPath()))`。
6. 若 `doExtract` 抛出 `Exception`（`IOException`、运行时异常等）且此时 `cancelled == false`，`post(() -> callback.onError(e))`。
7. 若 `cancelled == true`，不投递成功或失败回调；取消回调只在 `doExtract` 循环顶部检测到取消时投递。

> 注意：`extractAsync` 是在提交前就把 `cancelled` 置为 `false`，而 `cancel()` 会把它置为 `true`；二者作用于同一实例的共享字段。

### 3.3 `Callback` 回调接口

```java
public interface Callback {
    void onProgress(String entryName, int current, int total);
    void onSuccess(Path targetDir);
    void onError(Exception e);
    default void onCancelled() { }
}
```

**线程语义：** 四个方法都不是在工作线程直接执行的，而是由工作线程调用 `mainHandler.post(...)` 投递到主线程 `Looper` 后，在主线程执行。`extractAsync` 可以在任意线程调用，但回调始终在主线程，可直接更新 UI。

| 方法 | 默认实现 | 触发时机（以源码为准） | 参数含义 |
|------|----------|------------------------|----------|
| `onProgress(String entryName, int current, int total)` | 无（抽象） | 每个**非目录**条目解压并写入完成后，且 `callback != null` 时投递一次。目录条目不会触发 | `entryName`：ZIP 条目原始名称（ZIP 内路径）。`current`：本次任务已完成的非目录条目累计数，从 1 开始。`total`：`zipFile.size()`，即 ZIP 全部条目数（**包含目录条目**） |
| `onSuccess(Path targetDir)` | 无（抽象） | `doExtract` 正常遍历完所有条目，且执行到成功检查时 `cancelled == false` | `targetDir`：源码直接传入 `targetDir.toPath()`，即调用 `extractAsync` 时传入的 `File` 转换结果，**未做绝对化或规范化** |
| `onError(Exception e)` | 无（抽象） | 后台任务捕获到 `Exception`（`IOException` 含 Zip Slip、`RuntimeException` 等），且检查时 `cancelled == false` | `e`：后台实际抛出的异常对象；`Error`（如 `OutOfMemoryError`）不会被 `catch (Exception)` 捕获 |
| `onCancelled()` | Java 8 `default` 空实现 | 仅在 `doExtract` 的 `while` 循环顶部检测到 `cancelled == true` 时，投递 `callback::onCancelled` 后 `return` | 无参数。`cancel()` 本身不会直接投递它 |

**关键语义与边界：**

- **进度计数可能永远到不了 `total`**：`total` 包含目录条目，`current` 只统计非目录条目。例如 ZIP 有 3 个目录、2 个文件，`total = 5`，`onProgress` 最后一次的 `current` 是 2。
- **进度不是按字节**：单个大文件在 `Files.copy` 完成前不会有任何中间进度；进度只反映“完成了一个条目”。
- **投递顺序**：所有 `post` 都来自同一工作线程且进入同一个主线程 `Handler` 队列。正常路径下，已投递的 `onProgress` 先于终止回调（`onSuccess` / `onCancelled` / `onError`）执行。
- **取消后仍可能收到进度**：`cancel()` 调用前已经 `post` 的进度消息仍会执行；正在写入的条目完成后也可能先 `post` 一次 `onProgress`，下一轮循环顶部才检测到取消并投递 `onCancelled`。
- **回调抛异常不会被库捕获**：`try/catch` 只包住工作线程中的 `doExtract` 调用；已投递到主线程的回调若抛出异常，会直接在主线程传播（通常导致应用崩溃）。
- **生命周期无关**：`Handler` 消息不感知 Activity/Fragment 生命周期，组件销毁后回调仍可能执行；需要在回调中自行做存活与归属判断（见第 7 节）。
- **每次任务最多一个终止回调**：正常路径下 `onSuccess`、`onError`、`onCancelled` 三者互斥且最多触发一个；但存在取消竞态时可能**没有任何终止回调**（见 3.4），同一实例被重复使用时也可能出现异常交错（见 3.7）。

### 3.4 `cancel()`

```java
public void cancel()
```

执行两个动作：

1. 将 `volatile boolean cancelled` 置为 `true`。
2. 如果 `currentTask != null`，调用 `currentTask.cancel(true)`（尝试中断工作线程；即使任务已完成，`cancel` 也只是无副作用）。

**行为要点：**

- `cancel()` **不直接投递 `onCancelled()`**。`onCancelled` 只会在工作线程的条目循环顶部观察到 `cancelled == true` 时投递。
- **已解压的文件保留**：不删除、不回滚、不清理目标目录；取消时正在写入的文件可能只写入一部分（取决于底层复制是否被中断或自行结束），需要调用方自行决定是否清理目标目录。
- **不会等待任务结束**：`cancel()` 立即返回，不 `join`、不阻塞。
- **取消响应是“条目级”的**：循环顶部在取下一个条目之前检查一次 `cancelled`。`Files.copy` 期间没有取消检查点，因此单个超大条目会延迟取消生效；线程中断能否立即打断文件 IO 取决于平台与底层实现，不应假定立即停止。
- **不会主动关闭 `ZipFile`**：`ZipFile` 由 `try-with-resources` 持有，要等工作线程退出 `doExtract` 才关闭。
- **线程说明**：方法本身没有 `synchronized`；`cancelled` 是 `volatile`，但 `currentTask` 不是 `volatile` 也没有加锁。建议在主线程顺序调用 `extractAsync` / `cancel`，不要把同一实例暴露给多线程并发调用。
- 重复调用 `cancel()` 幂等；对没有任务的新实例调用只是把 `cancelled` 置为 `true`，之后 `extractAsync` 会将其重置为 `false`。

**取消时机与回调结果（同一实例、单任务场景）：**

| 取消时机 | `onCancelled` | `onSuccess` / `onError` | 说明 |
|----------|---------------|-------------------------|------|
| 还有后续条目，工作线程在某条目结束后回到循环顶部 | 会触发（主线程） | 不会 | 循环顶部 `post(onCancelled)` 后 `return`，外层因 `cancelled == true` 不再投递成功/失败 |
| 正在处理**最后一个**条目期间取消 | **不会触发** | **不会触发** | 循环正常结束；外层成功检查看到 `cancelled == true` 跳过 `onSuccess`，`onCancelled` 未被投递，形成“无终止回调” |
| 任务尚未被线程池调度执行就被取消 | **不会触发** | 不会 | `Future.cancel(true)` 使任务不执行，`doExtract` 未运行 |
| 最后一个进度 `post` 之后、成功检查之前取消 | 不会触发 | 不会触发 | 同上，`onSuccess` 被 `cancelled == true` 抑制 |
| 任务已经回调成功后再取消 | 不会触发 | 不会再次触发 | `cancel` 对已结束的 `Future` 无效果 |
| 空 ZIP（无条目） | 不会触发 | 通常 `onSuccess` | 循环不进入，不会检测取消；除非外层成功检查前 `cancelled` 已为 `true`，则无终止回调 |
| 解压抛异常时已取消 | 不会触发 | `onError` 被抑制 | 异常路径同样检查 `cancelled` |

> 结论：**不要依赖 `onCancelled()` 一定会到来**。UI 状态最好在用户点击取消时立即更新，并在 `onCancelled` 到来时再做收尾，同时用超时/再次操作入口兜底。

### 3.5 `extractSync(File zipFile, File targetDir)`

```java
public static void extractSync(File zipFile, File targetDir) throws IOException
```

- 静态方法，**在调用线程同步执行**，阻塞直到完成或抛出异常。源码为 `new ZipExtractor().doExtract(zipFile.toPath(), targetDir.toPath(), null)`。
- 与异步入口共用同一个 `doExtract`，因此以下行为完全一致：创建目标目录、`ZipFile` 默认 UTF-8、按条目遍历、Zip Slip 校验与相同异常消息、目录创建、`REPLACE_EXISTING` 覆盖、不保留时间戳/权限、失败或中断后不清理已写入文件。
- **没有进度、没有回调、没有取消入口**；传入的 `callback` 为 `null`，进度分支不会执行；内部 `cancelled` 永远为 `false`。
- **同步异常**：
  - `zipFile == null` 或 `targetDir == null`：抛 `IllegalArgumentException`。
  - 打开/读取 ZIP 失败、创建目录或写入文件失败、Zip Slip 检测：抛 `IOException`（Zip Slip 为带“非法路径（Zip Slip 攻击检测）”前缀的 `IOException`）。
  - 条目名导致 `InvalidPathException` 等运行时异常：原样抛出（方法签名只声明了 `IOException`，运行时异常不受 checked 约束）。
- **返回值**：`void`；成功即正常返回。
- **与 `shutdown()` 的关系**：`extractSync` 不向线程池提交任务，因此即使已经调用 `shutdown()`，`extractSync` 仍可运行。
- 源码每次调用都会 `new ZipExtractor()`（构造时创建 `mainHandler`，但同步路径不会使用 `Handler.post`）。
- **不要在主线程调用**：文件解压与磁盘写入会阻塞 UI，可能导致 ANR；在 `Thread`、`ExecutorService`、协程 `Dispatchers.IO` 或 WorkManager 等后台上下文调用。

### 3.6 `shutdown()`

```java
public static void shutdown()
```

- 调用 `EXECUTOR.shutdown()`。`EXECUTOR` 是 `static final` 的 `Executors.newCachedThreadPool`，**被所有 `ZipExtractor` 实例共享**。
- 语义为优雅关闭：已提交的任务（包括排队中的）会继续执行到完成；不再接受新任务；本方法不等待任务结束、不阻塞、不返回状态，也没有 `awaitTermination`。
- 可重复调用；一旦关闭，**同一进程/类加载器内无法恢复**，之后任何 `extractAsync` 都会在提交时同步抛出 `RejectedExecutionException`。
- `extractSync` 不依赖线程池，关闭后仍可使用。
- 线程池工作线程是守护线程（`setDaemon(true)`），不会阻止 JVM 退出；线程名以 `ZipExtractor-` 开头加创建时的毫秒时间戳，便于日志/调试识别。缓存线程池的空闲线程默认会超时回收（JDK 默认 60 秒），任务结束后不会永久占用线程。
- **关于 Javadoc 的调用时机建议**：Javadoc 写到“应在 Application 的 `onTerminate()` 或主 Activity 销毁时调用，防止内存泄漏”。需要注意：
  - `Application.onTerminate()` 在 Android 真机正常生命周期中通常不会被调用；
  - 线程池是静态且不可逆的，若在 Activity 销毁时调用，用户离开该页面后应用内所有后续 `extractAsync` 都会抛 `RejectedExecutionException`；
  - 线程池与任务结束后并无需要手动释放的静态资源，**一般不需要在业务代码中调用 `shutdown()`**；仅在明确整个进程/测试环境不再使用解压功能时（例如 JVM 单元测试收尾、独立工具退出）调用一次即可。

### 3.7 重复调用 `extractAsync` 的真实行为（Javadoc 与源码不一致）

> **重要**：`extractAsync` 的 Javadoc 写着“多次调用会取消之前的任务”，但**当前源码没有取消旧任务**。

源码只做了两件事：

```java
cancelled = false;
currentTask = EXECUTOR.submit(() -> {
    // 后台解压与回调
});
```

实际后果：

1. 新调用直接覆盖 `currentTask`，没有对旧 `Future` 调用 `cancel`，旧任务继续在缓存线程池的另一个线程中运行。
2. `cancelled` 是**实例字段**，被新旧任务共享；新调用把它重置为 `false`，旧任务在循环顶部或收尾处看到的是 `false`，因此旧任务不会因这次“重置”而取消，仍可能继续解压并回调旧 `Callback`。
3. 新调用之后再调用 `cancel()`，只会取消 `currentTask` 指向的最新任务；旧任务不受影响，可能继续写文件、继续回调。
4. 竞态异常：若旧任务刚被 `cancel()` 置为 `true`，随后新任务把它重置为 `false`，旧任务可能重新看到 `false`，从而在取消后仍投递 `onSuccess`；旧任务也可能在新任务期间继续触发 `onProgress`。
5. 每个并发任务占用缓存线程池的一个线程，多个任务同时解压同一目标目录可能互相覆盖文件，进度也会交错。

**正确用法：**

| 场景 | 推荐做法 |
|------|----------|
| 单个任务 | 创建一个 `ZipExtractor`，调用一次 `extractAsync` |
| 新任务替换旧任务 | 先对旧实例调用 `cancel()`，再创建**新的** `ZipExtractor` 实例启动新任务 |
| 同一实例顺序复用 | 仅在确认上一个任务已经结束（收到终止回调或自行确认线程结束后）再调用；即便如此也建议一任务一实例，避免共享标志位与竞态 |
| 旧任务回调干扰新任务 | 在回调中检查“当前实例是否仍是发起该回调的实例”（示例见第 6 节 `isStale`），旧任务即使被库回调也可安全忽略 |

### 3.8 `extractAsync` 与 `extractSync` 差异对照

| 维度 | `extractAsync` | `extractSync` |
|------|----------------|---------------|
| 调用形态 | 实例方法 | 静态方法 |
| 执行线程 | 共享缓存线程池的工作线程（守护线程） | 调用线程，阻塞直到完成 |
| 返回 | 提交后立即返回 `void` | 完成后返回 `void` |
| 进度与回调 | `Callback`，全部投递到主线程；每个非目录条目一次 `onProgress` | 无回调、无进度 |
| 取消 | 支持 `cancel()`（条目级、尽力而为） | 不支持 |
| 参数为 `null` | 同步抛 `IllegalArgumentException` | 同步抛 `IllegalArgumentException` |
| 后台执行失败 | 工作线程捕获 `Exception`，未取消时经主线程 `onError(e)` 返回 | 直接抛 `IOException`（运行时异常原样抛出） |
| 目标目录创建 | 后台线程内创建 | 调用线程内创建 |
| `shutdown()` 之后 | 同步抛 `RejectedExecutionException` | 不受影响，仍可执行 |
| `callback == null` | 未校验，任务结束/失败时主线程 NPE | 不涉及 |
| 核心逻辑 | 同一个 `doExtract`（Zip Slip、UTF-8、覆盖、不保留时间戳等行为一致） | 同一个 `doExtract` |
| 对调用线程要求 | 任意线程 | 必须后台线程，禁止主线程调用 |

---

## 4. 解压行为细节

### 4.1 核心流程

`doExtract(Path zipPath, Path targetDir, Callback callback)` 的源码顺序：

1. `Files.createDirectories(targetDir)`：创建目标目录及不存在的父目录。
2. `try (ZipFile zipFile = new ZipFile(zipPath.toFile()))`：以默认字符集打开 ZIP，`try-with-resources` 保证关闭。
3. `total = zipFile.size()`，`current = 0`，获取 `zipFile.entries()` 枚举。
4. 遍历条目：
   - 循环顶部检查 `if (cancelled)`：成立则 `post(callback::onCancelled)` 并 `return`；
   - 取下一个 `ZipEntry`；
   - 调用 `extractEntry`；
   - 若条目不是目录且 `callback != null`：`++current`，`post(() -> callback.onProgress(entryName, current, total))`。

`extractEntry` 逻辑：

```java
Path entryPath = targetDir.resolve(entry.getName()).normalize();

if (!entryPath.startsWith(targetDir)) {
    throw new IOException("非法路径（Zip Slip 攻击检测）: " + entry.getName());
}

if (entry.isDirectory()) {
    Files.createDirectories(entryPath);
} else {
    Files.createDirectories(entryPath.getParent());
    try (InputStream is = zipFile.getInputStream(entry)) {
        Files.copy(is, entryPath, StandardCopyOption.REPLACE_EXISTING);
    }
}
```

### 4.2 条目、目录与编码

| 项目 | 行为（以源码为准） |
|------|--------------------|
| ZIP 打开方式 | `new ZipFile(zipPath.toFile())`，随机访问中央目录；不经过 `ZipInputStream`；`ZipFile` 与每个条目的 `InputStream` 都用 `try-with-resources` 关闭 |
| 字符编码 | `ZipFile(File)` 默认按 **UTF-8** 解码条目名；源码没有提供指定字符集的 API。GBK、Shift-JIS 等非 UTF-8 文件名的 ZIP 可能乱码或解析失败（异常经 `onError` 返回）；建议调用方确保 ZIP 使用 UTF-8 文件名 |
| 遍历顺序 | 按 `ZipFile.entries()` 返回顺序逐个同步解压，进度顺序与条目枚举顺序一致 |
| 普通文件条目 | 自动创建父目录；从 `ZipFile.getInputStream(entry)` 流式读取并用 `Files.copy` 写入；目标已存在时 `REPLACE_EXISTING` 覆盖 |
| 目录条目 | `entry.isDirectory()` 为 `true`（名称以 `/` 结尾）时只执行 `Files.createDirectories(entryPath)`；**不计入进度 `current`**，但计入 `total` |
| 缺失目录条目 | 允许。即使 ZIP 没有显式目录条目，普通文件的父目录也会被自动创建 |
| 空 ZIP | 创建 `targetDir` 后不进入循环；无 `onProgress`；`extractSync` 正常返回；`extractAsync` 在未取消时投递 `onSuccess`（`total` 为 0） |
| 重复条目名 | 源码不去重；后处理的条目覆盖先处理的同名文件，每次非目录写入都会增加 `current` 并触发进度 |
| 时间戳与权限 | 不保留 ZIP 中的修改时间、POSIX 权限或所有者；`Files.copy(InputStream, Path, ...)` 只写内容（这一点与 `FileUtils.unzip` 不同） |
| 写入方式 | 直接写最终路径，没有临时文件或原子重命名；失败或取消时可能留下不完整文件 |
| 资源限制 | 不限制条目数、单条目大小、解压总大小、压缩比，不检查剩余磁盘空间，没有超时；对不可信 ZIP 不能防止 Zip 炸弹或磁盘耗尽 |

### 4.3 路径穿越（Zip Slip）与目标目录

- 校验对所有条目生效（目录条目和文件条目都会先算 `entryPath` 并检查）。
- 校验方式是**纯词法路径判断**：`targetDir.resolve(name).normalize()` 后要求 `startsWith(targetDir)`。例如条目 `../../evil.txt` 规范化后会跳出目标目录，被拒绝并抛出 `IOException("非法路径（Zip Slip 攻击检测）: ../../evil.txt")`。
- **`targetDir` 本身没有被库规范化或转绝对路径**：比较对象是调用方传入的 `targetDir.toPath()` 原样路径。若传入包含内部 `..` 的相对路径（如 `new File("a/../b")`），规范化后的条目路径通常无法 `startsWith` 这个未规范化的 `targetDir`，合法条目也会被误判为 Zip Slip；若 `targetDir` 是根路径（如 `/`），任何绝对路径条目都能通过 `startsWith` 检查。**调用方应先对目标目录调用 `getCanonicalFile()`（或 `toPath().toAbsolutePath().normalize()`）再传入**。
- **符号链接不在防护范围内**：`startsWith` 是字符串路径检查。如果目标目录下已存在指向目录外部的符号链接目录，或目标目录本身经由符号链接指向别处，写入时操作系统会跟随链接，可能在预期目录之外落盘。对不可信来源的 ZIP，应解压到应用专属、干净且不可被其他方预置链接的目录，并按需在写入前对父路径做 `toRealPath()` 校验。
- **覆盖风险**：`REPLACE_EXISTING` 会静默覆盖目标目录中已有的同名文件，但不会删除目标目录中本次 ZIP 未包含的旧文件。不要把目标目录设为包含重要用户文件的目录；重复解压不同压缩包到同一目录可能残留旧文件，建议每次使用干净目录或先清理。
- 源 ZIP 是否可信、是否加密/签名、解压后是否执行其中的内容，都不在本类职责范围内。

### 4.4 覆盖、冲突与部分失败

| 情况 | 结果 |
|------|------|
| 目标文件已存在 | 被 `Files.copy(..., REPLACE_EXISTING)` 覆盖；失败中断时可能留下不完整或被替换的内容 |
| 文件条目与已有目录同名 | `Files.copy` 写入目录路径失败，抛 `IOException`（具体子类取决于平台），经 `onError` 或同步抛出 |
| 目录条目与已有普通文件同名 | `Files.createDirectories` 抛出 `FileAlreadyExistsException`（`IOException` 子类） |
| 解压中途异常 | 已写入的条目保留，不删除、不回滚；`targetDir` 在打开 ZIP 前已创建，所以 ZIP 本身无效时也会留下空目录 |
| 取消 | 已写入的条目保留；`onCancelled` 可能不触发；不清理、不回滚 |
| 目标目录是已存在文件 | `Files.createDirectories(targetDir)` 失败，抛 `IOException`（`FileAlreadyExistsException`） |
| ZIP 不存在或损坏 | 打开 `ZipFile` 抛 `IOException` 或其子类（如 `ZipException`）；异步经 `onError`，同步直接抛出 |

### 4.5 异常与反馈对照

| 场景 | `extractAsync` | `extractSync` |
|------|----------------|---------------|
| `zipFile` 或 `targetDir` 为 `null` | 同步抛 `IllegalArgumentException` | 同步抛 `IllegalArgumentException` |
| `shutdown()` 之后调用 | 同步抛 `RejectedExecutionException` | 正常运行（不使用线程池） |
| `callback` 为 `null` | 未校验；任务结束/失败时投递的回调在主线程抛 `NullPointerException` | 不涉及 |
| ZIP 不存在、损坏、无法读取 | 主线程 `onError(IOException)` | 抛 `IOException` |
| 目标目录创建失败、无权限、父路径非法 | 主线程 `onError(IOException)` | 抛 `IOException` |
| Zip Slip 路径 | 主线程 `onError(IOException)`，消息以 `非法路径（Zip Slip 攻击检测）: ` 开头 | 抛同样消息的 `IOException` |
| 文件/目录类型冲突、复制写入失败 | 主线程 `onError(IOException)` | 抛 `IOException` |
| 条目名触发 `InvalidPathException` 等运行时异常 | 主线程 `onError(RuntimeException)`（`Exception` 子类都会被捕获） | 原样抛出运行时异常 |
| 被取消期间发生异常 | 检查到 `cancelled == true`，静默丢弃，不回调 `onError` | 不涉及 |
| `Error`（如 `OutOfMemoryError`） | 不被 `catch (Exception)` 捕获，不会转成 `onError` | 不被包装，直接抛出 |

---

## 5. 流程图与时序图

### 5.1 异步解压流程图

```mermaid
flowchart TD
    A[调用 extractAsync]
    B{zipFile 或 targetDir 为 null}
    C[同步抛出 IllegalArgumentException]
    D[cancelled 置为 false 并提交后台任务]
    E[后台线程创建目标目录并打开 ZipFile]
    F[读取条目总数 total 与迭代器]
    G{还有未处理条目}
    H{cancelled 为 true}
    I[主线程回调 onSuccess]
    J[结束 且不触发更多回调]
    K{cancelled 为 true}
    L[主线程回调 onCancelled]
    M[取下一个条目并计算规范化路径]
    N{路径位于 targetDir 内}
    O[抛出 IOException 或运行时异常]
    P[未取消时主线程回调 onError]
    Q{是目录条目}
    R[创建目录]
    S[创建父目录并复制文件覆盖已有文件]
    T[主线程回调 onProgress]

    A --> B
    B -- 是 --> C
    B -- 否 --> D
    D --> E
    E -- 打开或创建失败 --> P
    E --> F
    F --> G
    G -- 否 --> H
    H -- 否 --> I
    H -- 是 --> J
    I --> J
    G -- 是 --> K
    K -- 是 --> L
    L --> J
    K -- 否 --> M
    M --> N
    N -- 否 --> O
    O --> P
    P --> J
    N -- 是 --> Q
    Q -- 是 --> R
    Q -- 否 --> S
    R -- 解压下一项 --> G
    S -- 解压下一项 --> T
    T --> G
    R -. 异常 .-> P
    S -. 异常 .-> P
```

> 图中“未取消时回调 `onError`”对应源码 `catch (Exception e) { if (!cancelled) post(...); }`；若异常发生时 `cancelled == true`，则静默结束。

### 5.2 异步解压时序图

```mermaid
sequenceDiagram
    autonumber
    participant Caller as 调用方
    participant ZE as ZipExtractor
    participant Pool as 后台线程池
    participant Main as 主线程 Handler
    participant CB as Callback

    Caller->>ZE: extractAsync(zipFile, targetDir, callback)
    ZE->>ZE: 校验 null 并置 cancelled 为 false
    ZE->>Pool: submit 任务
    ZE-->>Caller: 立即返回
    Note over Caller,Pool: cancel 可在任意时刻调用, 置 cancelled 为 true 并 cancel(true) 中断
    Pool->>Pool: 创建 targetDir 并打开 ZipFile
    loop 遍历 ZIP 条目
        Pool->>Pool: 循环顶部检查 cancelled 并解压条目
        Pool->>Main: post onProgress
        Main->>CB: onProgress(entryName, current, total)
    end
    alt 全部完成且 cancelled 为 false
        Pool->>Main: post onSuccess
        Main->>CB: onSuccess(targetDir)
    else 循环顶部发现 cancelled 为 true
        Pool->>Main: post onCancelled
        Main->>CB: onCancelled()
    else 抛出 Exception 且 cancelled 为 false
        Pool->>Main: post onError
        Main->>CB: onError(e)
    end
    Note over Caller,CB: 所有回调均在主线程执行, 取消竞态下可能没有终止回调
```

---

## 6. 调用示例

### 6.1 Java：Activity 中异步解压、更新进度、取消与错误处理

```java
import android.os.Bundle;
import android.util.Log;
import android.widget.Button;
import android.widget.ProgressBar;
import android.widget.TextView;

import androidx.appcompat.app.AppCompatActivity;

import java.io.File;
import java.nio.file.Path;
import java.util.concurrent.RejectedExecutionException;

import cn.panda.utils.library.Zip.ZipExtractor;

public class UnzipActivity extends AppCompatActivity {

    private static final String TAG = "UnzipActivity";

    private ProgressBar progressBar;
    private TextView statusText;
    private Button unzipButton;
    private Button cancelButton;

    private ZipExtractor extractor;
    private boolean cancelling = false;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        // setContentView(R.layout.activity_unzip);
        progressBar = findViewById(R.id.progressBar);
        statusText = findViewById(R.id.statusText);
        unzipButton = findViewById(R.id.unzipButton);
        cancelButton = findViewById(R.id.cancelButton);

        unzipButton.setOnClickListener(v -> startUnzip());
        cancelButton.setOnClickListener(v -> {
            cancelling = true;
            cancelButton.setEnabled(false);
            statusText.setText("正在取消...");
            ZipExtractor task = extractor;
            if (task != null) {
                task.cancel();
            }
        });
    }

    private void startUnzip() {
        // 同一实例重复调用 extractAsync 不会取消旧任务：
        // 先显式取消旧实例，再为新任务创建新的 ZipExtractor。
        if (extractor != null) {
            extractor.cancel();
        }
        cancelling = false;
        final ZipExtractor task = new ZipExtractor();
        extractor = task;

        progressBar.setProgress(0);
        cancelButton.setEnabled(true);
        statusText.setText("准备解压...");

        File zipFile = new File(getFilesDir(), "archive.zip");
        File targetDir = new File(getFilesDir(), "unzipped");

        try {
            task.extractAsync(zipFile, targetDir, new ZipExtractor.Callback() {
                @Override
                public void onProgress(String entryName, int current, int total) {
                    if (isStale(task) || cancelling) {
                        return;
                    }
                    progressBar.setMax(total);
                    progressBar.setProgress(current);
                    statusText.setText(entryName + " (" + current + "/" + total + ")");
                }

                @Override
                public void onSuccess(Path resultDir) {
                    if (isStale(task)) {
                        return;
                    }
                    cancelling = false;
                    cancelButton.setEnabled(false);
                    progressBar.setProgress(progressBar.getMax());
                    statusText.setText("解压完成: " + resultDir);
                }

                @Override
                public void onError(Exception e) {
                    if (isStale(task)) {
                        return;
                    }
                    cancelling = false;
                    cancelButton.setEnabled(false);
                    Log.e(TAG, "解压失败", e);
                    String message = e.getMessage() != null
                            ? e.getMessage()
                            : e.getClass().getSimpleName();
                    statusText.setText("解压失败: " + message);
                }

                @Override
                public void onCancelled() {
                    if (isStale(task)) {
                        return;
                    }
                    cancelling = false;
                    cancelButton.setEnabled(false);
                    progressBar.setProgress(0);
                    statusText.setText("已取消，已解压的文件仍保留在目标目录");
                }
            });
        } catch (IllegalArgumentException e) {
            // zipFile 或 targetDir 为 null
            cancelling = false;
            cancelButton.setEnabled(false);
            statusText.setText("参数错误: " + e.getMessage());
        } catch (RejectedExecutionException e) {
            // 静态线程池已被 shutdown()
            cancelling = false;
            cancelButton.setEnabled(false);
            statusText.setText("线程池已关闭，无法继续解压");
        }
    }

    /**
     * 忽略旧任务、已取消任务以及页面销毁后的迟到回调。
     */
    private boolean isStale(ZipExtractor task) {
        return extractor != task || isFinishing() || isDestroyed();
    }

    @Override
    protected void onDestroy() {
        // 先断开引用，再取消任务：cancel 之后仍可能有已经投递的进度消息到达，
        // isStale 会把这些回调直接忽略，避免访问已销毁的视图。
        ZipExtractor task = extractor;
        extractor = null;
        if (task != null) {
            task.cancel();
        }
        super.onDestroy();
    }
}
```

说明：

- 取消按钮只是“发起取消”，不等待线程结束；`onCancelled()` 可能因取消时机（例如最后一个条目处理期间取消）永远不来，因此页面保留“开始解压”按钮可再次发起新任务，不应让 UI 卡死在“正在取消...”。
- 如果业务必须在取消后立刻确认停止（例如马上删除目标目录），当前 API 没有提供 `isCancelled()` 或等待终止的方法；只能通过 `onCancelled()` 或自行确认（例如检查回调与线程状态）来协调。
- 示例假定 `archive.zip` 已存在于 `getFilesDir()`；实际应用需先下载/复制并校验 ZIP，再调用 `extractAsync`。也可改用 `getExternalFilesDir(null)` 或 `getCacheDir()`，但应使用应用专属目录。

### 6.2 Java：在后台线程中调用 `extractSync`

```java
import java.io.File;
import java.io.IOException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import cn.panda.utils.library.Zip.ZipExtractor;

ExecutorService ioExecutor = Executors.newSingleThreadExecutor();
File zipFile = new File(getFilesDir(), "archive.zip");
File targetDir = new File(getFilesDir(), "unzipped");

ioExecutor.execute(() -> {
    try {
        ZipExtractor.extractSync(zipFile, targetDir);
        runOnUiThread(() -> {
            if (isFinishing() || isDestroyed()) {
                return;
            }
            statusText.setText("解压完成");
        });
    } catch (IOException e) {
        // 包含 Zip Slip 检测失败（异常消息含“非法路径（Zip Slip 攻击检测）”）
        runOnUiThread(() -> {
            if (isFinishing() || isDestroyed()) {
                return;
            }
            statusText.setText("解压失败: " + e.getMessage());
        });
    }
});
ioExecutor.shutdown(); // 允许已提交任务执行完，之后不再接收新任务
```

注意：`extractSync` 一旦开始就无法通过本库取消（没有取消入口），也不会回传进度；耗时大且需要取消/进度时请改用 `extractAsync`。后台任务不要持有 Activity 强引用，或在回调时按上面的 `isFinishing() || isDestroyed()` 做判断。

### 6.3 Kotlin：Activity 中异步解压（完整示例）

```kotlin
package com.example.demo

import android.os.Bundle
import android.util.Log
import android.widget.Button
import android.widget.ProgressBar
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import cn.panda.utils.library.Zip.ZipExtractor
import java.io.File
import java.nio.file.Path
import java.util.concurrent.RejectedExecutionException

class UnzipActivity : AppCompatActivity() {

    private lateinit var progressBar: ProgressBar
    private lateinit var statusText: TextView
    private lateinit var unzipButton: Button
    private lateinit var cancelButton: Button

    private var extractor: ZipExtractor? = null
    private var cancelling = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // setContentView(R.layout.activity_unzip)
        progressBar = findViewById(R.id.progressBar)
        statusText = findViewById(R.id.statusText)
        unzipButton = findViewById(R.id.unzipButton)
        cancelButton = findViewById(R.id.cancelButton)

        unzipButton.setOnClickListener { startUnzip() }
        cancelButton.setOnClickListener {
            cancelling = true
            cancelButton.isEnabled = false
            statusText.text = "正在取消..."
            extractor?.cancel()
        }
    }

    private fun startUnzip() {
        // 同一实例重复 extractAsync 不会取消旧任务：先取消旧实例，再为新任务新建实例
        extractor?.cancel()
        cancelling = false
        val task = ZipExtractor()
        extractor = task

        progressBar.progress = 0
        cancelButton.isEnabled = true
        statusText.text = "准备解压..."

        val zipFile = File(filesDir, "archive.zip")
        val targetDir = File(filesDir, "unzipped")

        try {
            task.extractAsync(zipFile, targetDir, object : ZipExtractor.Callback {
                override fun onProgress(entryName: String, current: Int, total: Int) {
                    if (isStale(task) || cancelling) return
                    progressBar.max = total
                    progressBar.progress = current
                    statusText.text = "$entryName ($current/$total)"
                }

                override fun onSuccess(resultDir: Path) {
                    if (isStale(task)) return
                    cancelling = false
                    cancelButton.isEnabled = false
                    progressBar.progress = progressBar.max
                    statusText.text = "解压完成: $resultDir"
                }

                override fun onError(e: Exception) {
                    if (isStale(task)) return
                    cancelling = false
                    cancelButton.isEnabled = false
                    Log.e(TAG, "解压失败", e)
                    statusText.text = "解压失败: ${e.message ?: e.javaClass.simpleName}"
                }

                // onCancelled 是 Java default 方法，可以省略；这里重写以恢复 UI 状态
                override fun onCancelled() {
                    if (isStale(task)) return
                    cancelling = false
                    cancelButton.isEnabled = false
                    progressBar.progress = 0
                    statusText.text = "已取消，已解压的文件仍保留在目标目录"
                }
            })
        } catch (e: IllegalArgumentException) {
            cancelling = false
            cancelButton.isEnabled = false
            statusText.text = "参数错误: ${e.message}"
        } catch (e: RejectedExecutionException) {
            cancelling = false
            cancelButton.isEnabled = false
            statusText.text = "线程池已关闭，无法继续解压"
        }
    }

    private fun isStale(task: ZipExtractor): Boolean {
        return extractor !== task || isFinishing || isDestroyed
    }

    override fun onDestroy() {
        val task = extractor
        extractor = null
        task?.cancel()
        super.onDestroy()
    }

    companion object {
        private const val TAG = "UnzipActivity"
    }
}
```

### 6.4 Kotlin 互操作说明

- **不是 SAM 接口**：`ZipExtractor.Callback` 是 Java 接口，含 `onProgress`、`onSuccess`、`onError` 三个抽象方法以及带 `default` 实现的 `onCancelled`。它不是单抽象方法接口，Kotlin 中不能用 `ZipExtractor.Callback { ... }` 这种 lambda/SAM 简写，必须使用 `object : ZipExtractor.Callback { ... }`。
- **`onCancelled` 是 Java default 方法**：Kotlin 实现类可以不重写它；如果重写，使用 `override fun onCancelled()`。省略时调用 `onCancelled` 会走 Java 接口默认实现（模块 `compileOptions`/`kotlinOptions` 为 Java 11，Android D8 会处理默认方法）。
- **静态方法直接调用**：`extractSync` 和 `shutdown` 是 Java `static` 方法，Kotlin 直接写 `ZipExtractor.extractSync(zipFile, targetDir)`、`ZipExtractor.shutdown()`，不需要通过伴生对象。
- **受检异常**：Kotlin 没有受检异常，`extractSync` 的 `IOException` 不会强制 `try/catch`，但失败时仍会抛出，建议显式捕获并提示用户。
- **平台类型**：Java 参数没有可空性注解，在 Kotlin 中视为平台类型；`zipFile`、`targetDir`、`callback` 都必须传非空值，传给 `extractAsync` 的 `callback` 尤其不能为 `null`。
- **`Path` 类型**：`onSuccess` 参数是 `java.nio.file.Path`，Kotlin 中需要 `import java.nio.file.Path`。

Kotlin 中省略 `onCancelled` 的最小回调写法：

```kotlin
val callback = object : ZipExtractor.Callback {
    override fun onProgress(entryName: String, current: Int, total: Int) { /* 更新 UI */ }
    override fun onSuccess(resultDir: Path) { /* 完成 */ }
    override fun onError(e: Exception) { /* 错误 */ }
    // 不重写 onCancelled 也可以编译，取消时走 Java 默认空实现
}
```

### 6.5 Kotlin：`extractSync` 后台调用与 Fragment 生命周期

```kotlin
import java.util.concurrent.Executors

val ioExecutor = Executors.newSingleThreadExecutor()
val zipFile = File(filesDir, "archive.zip")
val targetDir = File(filesDir, "unzipped")

ioExecutor.execute {
    try {
        ZipExtractor.extractSync(zipFile, targetDir)
        runOnUiThread {
            if (isFinishing || isDestroyed) return@runOnUiThread
            statusText.text = "解压完成"
        }
    } catch (e: IOException) {
        runOnUiThread {
            if (isFinishing || isDestroyed) return@runOnUiThread
            statusText.text = "解压失败: ${e.message}"
        }
    }
}
ioExecutor.shutdown()
```

Fragment 中取消应放在 `onDestroyView()`，而不是只放在 `onDestroy()`，因为视图在 `onDestroyView()` 时已经销毁，回调中访问视图会触发空指针或内存泄漏：

```kotlin
class UnzipFragment : Fragment() {

    private var extractor: ZipExtractor? = null

    private fun startUnzip(zipFile: File, targetDir: File) {
        extractor?.cancel()
        val task = ZipExtractor()
        extractor = task

        task.extractAsync(zipFile, targetDir, object : ZipExtractor.Callback {
            override fun onProgress(entryName: String, current: Int, total: Int) {
                // 旧任务、页面已分离或视图已销毁时忽略
                if (extractor !== task || !isAdded || view == null) return
                // 更新 Fragment 视图
            }

            override fun onSuccess(resultDir: Path) {
                if (extractor !== task || !isAdded || view == null) return
                // 提示完成
            }

            override fun onError(e: Exception) {
                if (extractor !== task || !isAdded || view == null) return
                // 提示失败
            }
        })
    }

    override fun onDestroyView() {
        val task = extractor
        extractor = null
        task?.cancel()
        super.onDestroyView()
    }
}
```

> 不要只依赖 `viewLifecycleOwner.lifecycleScope` 或协程作用域取消来替代 `extractor.cancel()`：库任务运行在自己的线程池上，不经由协程/生命周期作用域管理。配置变更（旋转屏幕）会重建 Activity/Fragment，若希望任务跨配置变更继续，需要把解压状态提升到 ViewModel/保留实例或前台服务，并注意旧页面回调的归属校验；进程被杀时任务不会续传。

---

## 7. 生命周期与线程注意事项

### 7.1 回调线程模型

- `extractAsync` 可以在主线程或任意后台线程调用；它本身只做参数判空和向线程池提交任务，不会在调用线程执行解压。
- 工作线程只负责解压和 `post`；所有 `Callback` 方法都在 **主线程（`Looper.getMainLooper()`）** 执行。
- `post` 是异步入队：即使工作线程瞬间完成，回调也要等主线程消息队列调度后才执行。主线程繁忙时，进度和终止回调会延后到达。
- 回调内不要做耗时操作、不要调用 `extractSync`、不要 `Thread.sleep` 或同步等待任务结束；否则阻塞主线程。重 IO 放到工作线程，回调只更新 UI/状态。
- 回调抛出的异常不会被库捕获，会直接在主线程崩溃，必要时应自行 `try/catch`。

### 7.2 Activity / Fragment 生命周期

1. **在 `onDestroy()`（Activity）或 `onDestroyView()`（Fragment）中调用 `cancel()`**，并清空对 `ZipExtractor` 的引用。
2. **回调中做归属与存活校验**：判断发回调的 `ZipExtractor` 是否仍是当前实例（`extractor !== task` / `extractor != task`），以及页面是否已结束（`isFinishing() || isDestroyed()`；Fragment 用 `view == null || !isAdded`）。`cancel()` 之后，已排队的进度消息仍可能执行，`onCancelled()` 也可能在销毁之后才到。
3. **不要依赖“取消后不会再有回调”**：取消前已入队的主线程消息无法从 `Handler` 撤销；`onCancelled` 只是额外一次投递。
4. **配置变更**：默认情况下，Activity 重建后旧任务仍可能持有旧 Activity 的回调引用直到任务结束；即使 `cancel()`，当前条目也可能继续写完才退出。大文件解压若需跨旋转保留，应把任务放到 ViewModel/保留实例/前台 Service 中管理，并让 UI 只观察状态。
5. **进程被杀**：守护线程随进程终止，不会收到 `onError` 或 `onCancelled`；已写入文件可能不完整。下次启动应校验/清理目标目录，或用“先解压到临时目录，再改名切换”的业务策略。
6. **不要在 Activity/Fragment 销毁时调用 `shutdown()`**：会永久关闭整个进程共享的 `EXECUTOR`，导致后续所有 `extractAsync` 失败（见 3.6）。

### 7.3 并发与实例管理

- 一个任务一个 `ZipExtractor` 实例，每个任务保留自己的回调引用。
- 线程池是缓存的（按需创建、无固定上限），同时启动 N 个任务就会占用约 N 个工作线程并并发写磁盘；业务侧如需限制并发，请自行用队列/信号量控制，避免大量并发解压拖慢 IO 和 UI。
- 不同 `ZipExtractor` 实例之间共享 `EXECUTOR`，但 `cancelled`、`mainHandler`、`currentTask` 是实例字段，互不共享；因此不要在同一实例上并发调用 `extractAsync`。
- 同一目标目录不要同时运行多个解压任务，否则覆盖与进度都不确定。

---

## 8. 与 FileUtils.zip / unzip 的关联说明

`FileUtils` 中也有一组 zip/unzip 便捷方法（`FileUtils.java`），与本模块定位不同。完整 `FileUtils` 文档见 [docs/utils/FileUtils.md](../utils/FileUtils.md)，这里只做关联对比。

| 维度 | `ZipExtractor` | `FileUtils.zip` / `FileUtils.unzip` |
|------|----------------|-------------------------------------|
| 定位 | 单个 ZIP 的异步/同步解压器，偏 UI 交互 | 文件工具类中的布尔型压缩/解压快捷方法 |
| 压缩 | 不提供 | `FileUtils.zip(File src, File zipFile)` 返回 `boolean`；支持文件或目录，空目录写入目录条目，文件条目保留修改时间；失败返回 `false` |
| 解压入口 | `extractAsync(File, File, Callback)`、`extractSync(File, File)` | `FileUtils.unzip(File zipFile, File destDir)` 返回 `boolean` |
| 底层实现 | `java.util.zip.ZipFile` + `java.nio.file.Files` / `Path` | `ZipInputStream` + `FileInputStream` / `FileOutputStream`（`java.io`） |
| 线程与回调 | 异步走线程池，回调主线程；同步阻塞当前线程 | 全部同步阻塞调用线程，无回调、无进度、无取消 |
| 安全校验 | `normalize()` + `startsWith(targetDir)`；不通过抛 `IOException`，异步经 `onError` 上报 | `getCanonicalPath()` + `startsWith(canonicalDest)`；不通过抛 `SecurityException`，但被外层 `catch (Exception)` 捕获并返回 `false`，调用方无法区分 Zip Slip 与普通 IO 错误 |
| 覆盖 | `REPLACE_EXISTING` 覆盖同名文件 | `FileOutputStream` 覆盖同名文件 |
| 时间戳 | 不保留条目修改时间 | 普通文件解压后执行 `setLastModified(entry.getTime())` |
| 编码 | `ZipFile` 默认 UTF-8，无字符集参数 | `ZipInputStream` 默认 UTF-8，无字符集参数 |
| 失败反馈 | `onError(具体异常)` 或同步抛 `IOException` | 仅返回 `false`，无异常详情、无进度、不清理部分结果 |
| API 24/25 兼容性 | 依赖 API 26+ 的 `java.nio.file`，**API 24/25 不可用** | 只依赖 `java.io` / `java.util.zip`，**API 24/25 可用** |
| 适用场景 | 需要进度、取消、异步和具体错误类型的 UI 场景，且运行在 API 26+ | 简单同步压缩/解压，或需要兼容 API 24/25、只需成功/失败结果 |

> 注意：`FileUtils.zip` 与 `FileUtils.unzip` 的 `boolean` 返回值会吞掉具体失败原因；若业务需要区分 Zip Slip、无权限、ZIP 损坏等，应使用 `ZipExtractor`（或自行捕获异常）。不要把两者的返回约定混用。

---

## 9. 注意事项与常见问题

### 9.1 大文件与不可信 ZIP

- **流式复制，内存占用不与条目大小成正比**：每个文件通过 `ZipFile.getInputStream` 和 `Files.copy` 流式写入，不会把整个文件读入内存；但 `ZipFile` 会持有中央目录信息，条目数量极大时仍有内存开销。
- **没有按字节的进度**：单个超大文件在复制完成前不会触发新的 `onProgress`，进度条可能长时间停在同一个条目；取消也要等当前条目复制结束才在下一轮循环生效。
- **无 Zip 炸弹防护**：源码不限制条目数量、单条目解压后大小、总解压大小、压缩比，也不检查剩余磁盘空间或存储权限配额。解压不可信来源的 ZIP 前，建议先自行解析中央目录校验条目数与解压总大小，并在隔离目录中解压。
- **耗时与生命周期**：长时间解压不要绑定在随时会被销毁的 Activity/Fragment 上；必要时使用前台 Service 保持进程存活，并接受进程被杀时不续传、不回调的事实。
- **清理策略**：失败或取消后目标目录可能包含部分文件和本次 ZIP 未覆盖的旧文件；重试前可清理目标目录，或先解压到临时目录再整体校验/切换。

### 9.2 主线程阻塞

- **禁止在主线程调用 `extractSync`**：它会在调用线程完成目录创建、打开 ZIP、复制所有条目，可能造成界面卡顿或 ANR。请放到 `ExecutorService`、`Thread`、协程 `Dispatchers.IO` 等工作线程。
- `extractAsync` 本身不阻塞主线程，只做判空和提交；但不要在主线程里做 ZIP 预校验、复制大文件等重操作。
- 回调在主线程执行，更新进度条等操作应保持轻量；不要在回调里等待另一个线程、睡眠或执行新的同步解压。

### 9.3 IO 异常与错误处理

- **异步错误不会从 `extractAsync` 抛出**：ZIP 不存在、损坏、无权限、Zip Slip、写入失败等都在工作线程发生，经 `onError(Exception)` 回调；`extractAsync` 同步阶段只可能抛 `IllegalArgumentException`（参数为 `null`）或 `RejectedExecutionException`（线程池已 `shutdown`）。
- **`callback` 不能为 `null`**：源码没有判空，任务结束或失败时会在主线程抛 `NullPointerException`。Java/Kotlin 调用方都要确保传入非空实现。
- **Zip Slip 识别**：`onError` 收到 `IOException`，消息以 `非法路径（Zip Slip 攻击检测）: ` 开头；不要只展示泛化的“解压失败”，建议在日志中保留条目名与异常栈。
- **部分文件残留**：发生异常后不会回滚，目标目录可能已有部分文件；重试前清理或使用新目录。
- **`Error` 不被捕获**：如 `OutOfMemoryError` 不会转成 `onError`，会直接终止工作线程；调用方无法通过回调感知。
- **回调异常未捕获**：`onProgress/onSuccess/onError/onCancelled` 内的异常在主线程传播；需要的话在回调内部 `try/catch`。
- **本地 JVM 单元测试**：`extractSync` 内部也会 `new ZipExtractor()` 创建主线程 `Handler`，异步路径还依赖 `Looper` 和 `Handler.post`；在纯 JVM 单测（未使用 Robolectric 或 Android 仪器测试环境）中直接调用可能因 Android 桩类失败，请使用仪器测试或 Robolectric。

### 9.4 线程池、守护线程与 `shutdown`

- `EXECUTOR` 是类加载时创建的静态缓存线程池，所有实例共用；工作线程 `daemon = true`，名称 `ZipExtractor-<毫秒时间戳>`。
- 守护线程不会阻止 JVM 退出；在 Android 上进程结束时所有线程都会终止，守护属性并不能让任务跨进程存活。
- 缓存线程池按需创建线程、没有队列上限，空闲线程默认超时回收；并发调用 `extractAsync` 会同时占用多个线程。
- **`shutdown()` 不可逆**：关闭后 `extractAsync` 同步抛 `RejectedExecutionException`；已提交任务继续执行；`extractSync` 不受影响；没有 `awaitTermination` 或重启机制。
- 一般业务不需要主动 `shutdown()`；尤其不要在 Activity/Fragment 生命周期回调中调用。

### 9.5 取消语义与 UI 状态

- `cancel()` 只是置标志位 + `cancel(true)`，不会直接回调；`onCancelled()` 仅在循环顶部检测到取消时触发。
- 最后一个条目期间取消、任务尚未开始即取消等场景可能没有任何终止回调；UI 应在点击取消时自行更新状态，不能只等 `onCancelled()`。
- 取消前已投递的 `onProgress` 仍会到达主线程；若点击取消后不想再刷新进度，可在回调里用 `cancelling` 标志忽略。
- 取消不会删除已解压文件，也不会还原被覆盖的旧文件；当前正在写入的文件可能不完整。
- 同一实例的旧任务不会因再次调用 `extractAsync` 被取消（见 3.7），必须显式先 `cancel()` 旧实例，并用任务归属校验屏蔽旧回调。

### 9.6 安全校验细节

- 防护手段仅为：`targetDir.resolve(entryName).normalize()` 后 `startsWith(targetDir)` 的词法检查，命中失败抛 `IOException`。
- **目标目录需由调用方规范化**：传入前 `targetDir.getCanonicalFile()` 或 `targetDir.toPath().toAbsolutePath().normalize()`，并选择专属、干净、不可被其他应用/用户写入的目录。未规范化的相对路径（含 `..`）可能导致合法条目被误判，根路径 `/` 作为目标时 `startsWith` 几乎无法阻止绝对路径条目。
- **符号链接风险**：词法检查不解析符号链接；目标目录内预先存在指向外部的符号链接目录时，写入可能越界。高安全场景需在写入前解析真实路径（`toRealPath()`）并确认仍在目标目录内，或拒绝目标路径中任何已存在的符号链接组件。
- **覆盖已有文件**：会静默覆盖目标目录内同名文件，仅限 `REPLACE_EXISTING`；不会删除目录中不在 ZIP 内的其他文件。
- **不验证来源**：源码自身不做 ZIP 签名、密码、完整性等额外校验，也不限制恶意文件名编码；CRC 等校验由平台 `ZipFile` 的读取行为决定，失败时以异常暴露。对不可信 ZIP 还需考虑 Zip 炸弹和内容本身的安全风险。
- **异常信息**：Zip Slip 的 `IOException` 消息包含攻击条目名，可记录日志，但展示给终端用户前可按需过滤内部路径。

### 9.7 API 24/25 兼容性

- 模块 `minSdk = 24` 只是构建配置；本类源码使用 `java.nio.file.Files`、`Path`、`StandardCopyOption`（API 26 新增），且模块未启用 core library desugaring，在 API 24/25 设备上无法运行。
- 若应用 `minSdk` 仍为 24 并需要在这些设备上解压，请改用 `FileUtils.unzip` 或为低版本提供单独实现；若只面向 API 26+ 设备，可在业务层明确限制或按需在运行时判断 `Build.VERSION.SDK_INT >= 26`。
- 即便在 API 26+，上述 `ZipExtractor` 的所有行为（取消不保证回调、实例不并发安全等）同样适用。

### 9.8 编码、ZIP 特性与内容保真

- 只使用 `ZipFile(File)` 默认编码（UTF-8）；不提供指定 GBK 等字符集的入口，非 UTF-8 文件名可能乱码或解析失败。
- 源码未对加密 ZIP、分卷 ZIP 等特殊格式做额外支持；读取失败会以 `IOException`（异步经 `onError`，同步抛出）暴露。
- 目录条目是可选的；没有显式目录条目也能解压，但 `total` 与 `current` 的统计口径不同。
- 不保留时间戳、权限、扩展属性；只还原文件内容与目录结构。
- 重复条目名以后者覆盖前者；解压到已有内容的目录会保留 ZIP 之外的历史文件。

### 9.9 实例复用与线程安全

- `cancelled` 是 `volatile`，但 `currentTask` 不是 `volatile` 也未加锁；类没有声明线程安全。
- 推荐只在主线程（或单一控制线程）顺序调用同一实例的 `extractAsync` / `cancel`，并保持“一任务一实例”。
- 完全结束后顺序复用同一实例在源码上可行（新任务会重置 `cancelled = false` 并覆盖 `currentTask`），但一旦旧任务未真正结束或与 `cancel()` 并发，就可能出现共享标志位竞态；因此不推荐。

---

## 10. 源码已知不一致与限制汇总

以下结论均直接来自当前 `ZipExtractor.java` 实现，供业务接入和后续维护时参考：

| 项目 | Javadoc / 预期 | 源码实际行为 | 建议 |
|------|----------------|--------------|------|
| 重复调用 `extractAsync` | “多次调用会取消之前的任务” | 未取消旧 `Future`，直接覆盖 `currentTask` 并把共享 `cancelled` 重置为 `false`；旧任务继续运行并可能回调 | 先对旧实例 `cancel()`，新任务用新实例；回调做任务归属校验 |
| `cancel()` 与 `onCancelled` | “取消成功后触发 `onCancelled()`” | `cancel()` 本身不回调；只有循环顶部检测到 `cancelled` 才 `post(onCancelled)`；最后一个条目期间取消或任务未启动就取消时无终止回调 | UI 不等终止回调，点击取消时立即更新状态并保留重试入口 |
| `shutdown()` 时机 | 建议在 `Application.onTerminate()` 或主 Activity 销毁时调用 | 静态线程池不可逆；Activity 销毁时调用会让后续所有 `extractAsync` 抛 `RejectedExecutionException`；Android 真机 `onTerminate` 通常不触发 | 业务代码一般不调用；仅在进程/测试明确不再使用时调用一次 |
| `callback` 非空 | Javadoc 要求不可为 `null` | 未判空；任务结束/失败时投递的 lambda 在主线程解引用 `null` 抛 NPE | 始终传非空实现 |
| `onSuccess` 的 `targetDir` | “目标目录的完整路径” | 传入的是 `targetDir.toPath()` 原样结果，未转绝对路径、未规范化 | 需绝对路径时调用方自行规范化并传入 |
| Zip Slip 比较基准 | 目标目录安全校验 | `startsWith(targetDir)` 使用未规范化的 `targetDir`；目标路径含内部 `..` 时会误判；符号链接可绕过词法检查 | 传入 canonical/绝对规范化目录，使用专属干净目录 |
| minSdk 24 | 模块配置 minSdk 24 | 源码依赖 API 26+ 的 `java.nio.file`，且模块未开启 desugaring | API 24/25 改用 `FileUtils.unzip` 或兼容实现 |
| 异步 `onError` 边界 | 发生错误回调 `onError` | `cancelled == true` 时异常被静默丢弃；`Error` 不被 `catch (Exception)` 捕获 | 取消场景不依赖 `onError`；监控未捕获 `Error` 需进程级手段 |
| 目标目录与残留 | — | 打开 ZIP 前即创建目标目录；失败、取消均不清理、不回滚；不删除目标目录中多余旧文件 | 调用方负责清理、校验与目录隔离 |

---

相关文档：文档总索引 [docs/README.md](../README.md) ｜ [FileUtils 文档](../utils/FileUtils.md) ｜ [Registry API 文档](../registry/API.md)

