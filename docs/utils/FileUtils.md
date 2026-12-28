# FileUtils 文件工具类

> 源码路径：`app/pandaLibrary/src/main/java/cn/panda/utils/library/FileUtils.java`
> 包名：`cn.panda.utils.library`
> 类声明：`public final class FileUtils`
> 适用模块：`app/pandaLibrary`（`minSdk = 24`，`compileSdk = 35`）
> 最后更新：2026-12-28

`FileUtils` 是**无状态的静态工具类**：构造器私有且直接抛出 `UnsupportedOperationException`，不持有 `Context`、线程池或缓存，也不保存任何全局状态。源码共提供 **96 个 `public static` 方法**，以及公开的内部类型 `FileWatcher` 和 `FileChangeListener`。

工具类只处理基于 `java.io.File` 的本地文件系统路径，不提供 `content://` Uri 读写接口（源码虽然导入了 `android.net.Uri`，但没有公开的 Uri API）；也不声明任何权限。涉及权限、Scoped Storage、主线程 IO 的注意事项见第 5 节。

---

## 1. 快速开始

### 1.1 Java 示例

```java
import android.content.Context;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import cn.panda.utils.library.FileUtils;
import cn.panda.utils.library.FileUtils.FileWatcher;

public class FileUtilsDemo {

    public static void run(Context context) {
        // 1. 目录与路径
        File workDir = FileUtils.join(FileUtils.getInternalFilesDir(context), "demo");
        if (!FileUtils.ensureDir(workDir)) {
            return;
        }
        File textFile = new File(workDir, "note.txt");

        // 2. 文本读写（默认 UTF-8）
        boolean written = FileUtils.writeText(textFile, "第一行\n第二行", StandardCharsets.UTF_8);
        String text = FileUtils.readText(textFile);          // 失败返回 null
        List<String> lines = FileUtils.readLines(textFile);  // 失败返回 null
        long lineCount = FileUtils.countLines(textFile);     // 失败返回 -1
        String md5 = FileUtils.getMD5(textFile);             // 失败返回 null

        // 3. ZIP（输出文件不要放在被压缩目录内）
        File payloadDir = FileUtils.join(workDir, "payload");
        FileUtils.ensureDir(payloadDir);
        FileUtils.writeText(new File(payloadDir, "a.txt"), "hello", StandardCharsets.UTF_8);
        File zipFile = new File(workDir, "payload.zip");
        boolean zipped = FileUtils.zip(payloadDir, zipFile);

        File unzipDir = FileUtils.join(FileUtils.getInternalCacheDir(context), "unzipped");
        boolean unzipped = FileUtils.unzip(zipFile, unzipDir);

        // 4. 异步复制（线程池由调用方创建并负责关闭）
        ExecutorService io = Executors.newSingleThreadExecutor();
        try {
            File copyTarget = FileUtils.generateTempFile(
                    FileUtils.getInternalCacheDir(context), "copy", ".txt");
            Future<Boolean> copyFuture = FileUtils.copyAsync(textFile, copyTarget, true, io);
            // 在后台线程调用 copyFuture.get()，不要在主线程阻塞等待
        } finally {
            io.shutdown();
        }

        // 5. 文件监听：watchFile 会立即启动守护线程
        FileWatcher watcher = FileUtils.watchFile(textFile, 1000L, changedFile -> {
            // 注意：回调运行在 FileWatcher 的轮询线程，不是主线程
        });
        watcher.stop();
    }
}
```

### 1.2 Kotlin 示例

```kotlin
import android.content.Context
import cn.panda.utils.library.FileUtils
import java.io.File
import java.nio.charset.StandardCharsets
import java.util.concurrent.Executors

fun prepareReport(context: Context): File? {
    val workDir = FileUtils.join(FileUtils.getInternalFilesDir(context), "reports")
    if (!FileUtils.ensureDir(workDir)) return null

    val report = File(workDir, "report.txt")
    if (!FileUtils.writeText(report, "第一行\n第二行", StandardCharsets.UTF_8)) return null

    val text: String? = FileUtils.readText(report)          // 默认 UTF-8
    val lines: List<String>? = FileUtils.readLines(report)
    val sizeText: String = FileUtils.formatSize(FileUtils.calculateSize(workDir))
    val sha256: String = FileUtils.getSHA256(report) ?: return null

    val zipFile = File(FileUtils.getInternalCacheDir(context), "reports.zip")
    if (!FileUtils.zip(workDir, zipFile)) return null

    val unzipDir = File(FileUtils.getInternalCacheDir(context), "reports-unzipped")
    if (!FileUtils.unzip(zipFile, unzipDir)) return null

    val executor = Executors.newSingleThreadExecutor()
    try {
        val target = FileUtils.generateTempFile(unzipDir, "copy", ".txt")
        val future = FileUtils.copyAsync(report, target, true, executor)
        // future.get() 应放到后台线程；这里只演示 API 调用
    } finally {
        executor.shutdown()
    }

    val watcher = FileUtils.watchFile(report, 1_000L) { changed ->
        // 运行在轮询线程（非主线程）
    }
    watcher.stop()

    return report
}
```

---

## 2. API 分组总览

### 2.1 目录获取

| 方法签名 | 返回 | 说明 |
|---|---|---|
| `public static File getInternalFilesDir(Context context)` | `File` | 返回 `context.getFilesDir()`，应用私有持久文件目录（通常位于 `/data/data/<包名>/files`），无需存储权限。 |
| `public static File getInternalCacheDir(Context context)` | `File` | 返回 `context.getCacheDir()`，应用私有缓存目录；系统或用户清理缓存时可能被删除。 |
| `public static File getExternalFilesDir(Context context, String type)` | `File` | 返回 `context.getExternalFilesDir(type)`，应用专属外部存储目录，可传 `Environment.DIRECTORY_*` 或 `null`；外部存储不可用时可能返回 `null`。 |
| `public static File getExternalCacheDir(Context context)` | `File` | 返回 `context.getExternalCacheDir()`，应用专属外部缓存目录；可能返回 `null`。 |
| `public static File[] getExternalFilesDirs(Context context, String type)` | `File[]` | 返回 `context.getExternalFilesDirs(type)`（API 19+），包含多个外部存储卷上的应用专属目录；使用前对数组及元素判空。 |
| `public static File getDatabasePath(Context context, String name)` | `File` | 返回 `context.getDatabasePath(name)`；只给出数据库文件路径，不创建数据库文件或父目录。 |
| `public static File getPublicDownloadsDir()` | `File` | 返回 `Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)`；API 29+ 已弃用，直接写公共目录受 Scoped Storage 限制。 |
| `public static File getPublicPicturesDir()` | `File` | 返回 `Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES)`；限制同下载目录。 |

说明：

- 所有 `Context` 参数均未做空值检查，传 `null` 会抛 `NullPointerException`。
- 公共目录方法只返回**路径对象**，不代表当前进程有权限在该路径创建或写入文件。
- 应用专属外部目录（`getExternalFilesDir(s)` / `getExternalCacheDir`）在现代 Android 上通常不需要存储权限，但外部存储未挂载时可能返回 `null`，不能假定一定可写。

### 2.2 存储状态与空间

| 方法签名 | 返回 | 说明 |
|---|---|---|
| `public static String getExternalStorageState()` | `String` | 返回 `Environment.getExternalStorageState()`，例如 `MEDIA_MOUNTED`、`MEDIA_MOUNTED_READ_ONLY`、`MEDIA_REMOVED` 等状态常量字符串。 |
| `public static boolean isExternalStorageWritable()` | `boolean` | 仅当状态等于 `Environment.MEDIA_MOUNTED` 时返回 `true`。 |
| `public static boolean isExternalStorageReadable()` | `boolean` | 状态为 `MEDIA_MOUNTED` 或 `MEDIA_MOUNTED_READ_ONLY` 时返回 `true`。 |
| `public static long getAvailableSpace(File path)` | `long` | `path` 不存在返回 `0`；否则返回 `StatFs.getAvailableBytes()`（字节）。`StatFs` 构造或系统调用异常未捕获。 |
| `public static long getTotalSpace(File path)` | `long` | `path` 不存在返回 `0`；否则返回 `StatFs.getTotalBytes()`（字节）。异常未捕获。 |
| `public static boolean hasEnoughSpace(File path, long requiredBytes)` | `boolean` | 判断 `getAvailableSpace(path) > requiredBytes`；是**严格大于**，可用空间恰好等于所需字节数时返回 `false`；路径不存在也返回 `false`。 |
| `public static String formatSpaceInfo(File path)` | `String` | 返回 `"总空间: X, 已用: Y, 可用: Z"`，其中 `已用 = 总空间 - 可用空间`，数值经 `formatSize` 格式化。路径不存在时三项均为 `0 B`。使用默认 `Locale`。 |

### 2.3 路径与文件名处理

| 方法签名 | 返回 | 说明 |
|---|---|---|
| `public static File join(File base, String... segments)` | `File` | 在 `base` 下依次拼接非空片段；`base == null` 抛 `IllegalArgumentException`；跳过 `null`/空片段，并去掉每个片段开头的 `/`。不做 `.`/`..` 规范化，不创建文件。 |
| `public static String joinPath(String... paths)` | `String` | 纯字符串拼接路径：跳过 `null`/空串；对非空段去掉尾部 `/`，对后续段再去掉开头 `/`；保留第一段的开头 `/`；不解析 `.`/`..`，不做绝对化。全为空时返回 `""`。 |
| `public static String getBaseName(File file)` | `String` | 返回最后一个 `.` 之前的文件名；仅当最后一个 `.` 的位置 `> 0` 时截断。`a.tar.gz -> a.tar`、`.gitignore -> .gitignore`、`noext -> noext`。 |
| `public static String getFullName(File file)` | `String` | 返回 `file.getName()`（含扩展名，不含父路径）。 |
| `public static File changeExtension(File file, String newExt)` | `File` | 返回替换扩展名后的新 `File` 对象，**不重命名磁盘文件**；`newExt` 开头的一个 `.` 会被去掉，然后统一拼成 `baseName + "." + ext`；`newExt` 为空会得到末尾带 `.` 的名字。 |
| `public static File ensureExtension(File file, String ext)` | `File` | 当 `getExtension(file)` 为空时等价于 `changeExtension(file, ext)`，否则原样返回 `file` 对象；不修改磁盘文件。 |
| `public static File removeExtension(File file)` | `File` | 返回去掉扩展名后的新 `File` 对象，不修改磁盘文件；`.gitignore` 这类首字符为 `.` 且无其他 `.` 的名字保持不变。 |
| `public static String getRelativePath(File base, File target)` | `String` | 基于 `getCanonicalPath` 做字符串前缀截取。若 `target` 规范路径不以 `base` 规范路径开头，返回 `target` 的规范路径（捕获异常时为绝对路径）；否则去掉前缀和前导 `/` 返回相对部分。 |
| `public static String getCanonicalPath(File file)` | `String` | 返回 `file.getCanonicalPath()`；捕获 `IOException` 时退化为 `file.getAbsolutePath()`，不抛出 IOException。 |
| `public static String getAbsolutePath(File file)` | `String` | 返回 `file.getAbsolutePath()`。 |
| `public static File fromPath(String path)` | `File` | 等价于 `new File(path)`。 |
| `public static String sanitizeFileName(String name)` | `String` | 将文件名中的反斜杠、斜杠、冒号、星号、问号、双引号、尖括号和竖线逐个替换为 `_`（完整正则见下文）。不处理首尾空格/点、Windows 保留设备名、控制字符或文件名长度。 |

- `sanitizeFileName` 使用的正则表达式是 `[\\/:*?"<>|]`，每次匹配单个字符并替换为 `_`；它只做字符替换，不做路径解析或 Windows 保留名处理。
- `getRelativePath` 只判断 `targetPath.startsWith(basePath)`，没有检查路径分隔符边界。例如 `base = /a/b`、`target = /a/bc/d` 时，`/a/bc/d` 以 `/a/b` 开头，结果会错误地返回 `c/d`。不要在安全相关的路径校验中直接依赖该方法的返回值。

### 2.4 目录与临时文件

| 方法签名 | 返回 | 说明 |
|---|---|---|
| `public static boolean ensureDir(File dir)` | `boolean` | `dir == null` 返回 `false`；已存在时返回 `dir.isDirectory()`（存在同名普通文件返回 `false`）；不存在时返回 `dir.mkdirs()` 的结果。 |
| `public static boolean ensureParentDir(File file)` | `boolean` | `file == null` 返回 `false`；父路径 `getParentFile()` 为 `null`（例如纯相对文件名）时直接返回 `true`；否则调用 `ensureDir(parent)`。 |
| `public static File createTempDir(String prefix, String suffix, File parent) throws IOException` | `File` | 先调用 `File.createTempFile(prefix, suffix, parent)`，随后删除该文件并 `mkdirs()` 建目录。前缀必须至少 3 个字符（`File.createTempFile` 约束），否则抛 `IOException`；删除/建目录失败不会抛异常，可能返回不存在的路径。 |
| `public static File createTempDir() throws IOException` | `File` | 等价于 `createTempDir("temp", "", null)`，`parent` 为 `null` 时临时位置由 `File.createTempFile` 决定。 |
| `public static File createTempFile(String prefix, String suffix, File directory) throws IOException` | `File` | 直接委托 `File.createTempFile`；前缀至少 3 个字符，父目录不可用等失败场景抛 `IOException`。不会自动删除，需调用方清理。 |
| `public static boolean cleanDir(File dir)` | `boolean` | 清空目录内的所有子项但保留目录本身。目录不存在或不是目录时返回 `false`；对空目录返回 `true`；`listFiles()` 返回 `null`（例如无读取权限）也返回 `true`；有任一子项删除失败则最终返回 `false`（不会提前中止）。 |

### 2.5 删除、重命名与移动

| 方法签名 | 返回 | 说明 |
|---|---|---|
| `public static boolean deleteRecursively(File file)` | `boolean` | 递归删除文件或目录。`file == null` 或不存在返回 `true`；目录会先递归处理子项（忽略子项返回值），最终返回根节点 `file.delete()` 的结果。 |
| `public static boolean safeDelete(File file)` | `boolean` | 在 `try/catch (Exception)` 中调用 `deleteRecursively`；异常返回 `false`；传 `null` 时因 `deleteRecursively` 逻辑返回 `true`。 |
| `public static void deleteOnExit(File file)` | `void` | `file != null && file.exists()` 时调用 `file.deleteOnExit()`；依赖 JVM 正常退出，Android 进程被直接杀死时不保证执行。 |
| `public static boolean rename(File src, String newName)` | `boolean` | `src` 不存在返回 `false`；在 `src.getParent()` 下用 `newName` 构造目标并调用 `src.renameTo(dst)`。不创建父目录、不处理覆盖策略，跨分区或目标已存在时结果依赖平台。 |
| `public static boolean move(File src, File dst, boolean overwrite)` | `boolean` | `src` 不存在返回 `false`；`dst` 已存在且 `overwrite == false` 返回 `false`。忽略 `ensureParentDir(dst)` 的返回值；先尝试 `renameTo` 快速移动，失败则 `copy(src, dst, overwrite) && deleteRecursively(src)`。 |
| `public static boolean move(File src, File dst)` | `boolean` | 等价于 `move(src, dst, false)`。 |

`move` 的回退路径**不是原子操作**：复制成功但删除源失败时返回 `false`，此时源和目标可能同时存在；复制中途失败也可能在目标侧留下部分内容。

### 2.6 大小、行数、扩展名与 MIME

| 方法签名 | 返回 | 说明 |
|---|---|---|
| `public static long calculateSize(File file)` | `long` | 文件返回 `length()`；目录递归累加所有子项；`file == null` 或不存在返回 `0`；不可列出子项的目录按 `0` 累加。 |
| `public static String formatSize(long size)` | `String` | `size <= 0` 返回 `"0 B"`；否则按 1024 进位，单位依次为 `B/KB/MB/GB/TB/PB`，用 `"%.2f %s"` 和默认 `Locale` 格式化。正数字节也会显示两位小数（如 `512.00 B`），1024 为 `1.00 KB`。 |
| `public static long countLines(File file)` | `long` | 文件不存在或不是普通文件返回 `0`；用 `FileReader`（平台默认字符集，非显式 UTF-8）逐行 `readLine()` 计数；`IOException` 返回 `-1`。末尾无换行符的最后一行也计数，空文件为 `0`。 |
| `public static String getExtension(File file)` | `String` | 取最后一个 `.` 之后的部分并转小写（`Locale.ROOT`）；最后一个 `.` 位于索引 `0`（如 `.gitignore`）、没有 `.` 或 `.` 在末尾时返回 `""`。 |
| `public static String getMimeType(File file)` | `String` | 根据 `getExtension(file)` 查询 `MimeTypeMap.getSingleton().getMimeTypeFromExtension`；查询不到返回 `"application/octet-stream"`。 |
| `public static String getMimeTypeByExtension(String ext)` | `String` | 内置映射表（不查询系统 `MimeTypeMap`）：扩展名转小写并去掉开头一个 `.` 后匹配。支持 `jpg/jpeg -> image/jpeg`、`png -> image/png`、`gif -> image/gif`、`webp -> image/webp`、`mp4 -> video/mp4`、`mp3 -> audio/mpeg`、`pdf -> application/pdf`、`txt -> text/plain`、`json -> application/json`、`xml -> application/xml`、`html/htm -> text/html`、`zip -> application/zip`；其余返回 `"application/octet-stream"`。 |

### 2.7 哈希（MD5 / SHA-1 / SHA-256）

| 方法签名 | 返回 | 说明 |
|---|---|---|
| `public static String getMD5(File file)` | `String` | 以 8192 字节缓冲区流式计算整个文件的 MD5，返回 32 位小写十六进制字符串。 |
| `public static String getSHA1(File file)` | `String` | 同样方式计算 SHA-1，返回 40 位小写十六进制字符串。 |
| `public static String getSHA256(File file)` | `String` | 同样方式计算 SHA-256，返回 64 位小写十六进制字符串。 |

三个方法都通过同一个私有 `hashFile` 实现：文件不存在、读取失败、算法不可用等任意 `Exception` 都返回 `null`，不抛异常。哈希是流式读取，不会把整个文件载入内存；MD5/SHA-1 不适合安全对抗场景（如密码存储或签名校验），仅用于完整性/去重校验。

### 2.8 时间

| 方法签名 | 返回 | 说明 |
|---|---|---|
| `public static String getLastModified(File file, String pattern)` | `String` | 以 `SimpleDateFormat(pattern, Locale.getDefault())` 格式化 `file.lastModified()`。不检查文件存在性：不存在时 `lastModified()` 为 `0`，会格式化为本地时区的 1970 年附近时间；非法 `pattern` 抛 `IllegalArgumentException`。 |
| `public static String getLastModified(File file)` | `String` | 使用默认格式 `"yyyy-MM-dd HH:mm:ss"` 调用上一个重载。 |
| `public static boolean setLastModified(File file, long time)` | `boolean` | 直接返回 `file.setLastModified(time)`；文件不存在或设置失败返回 `false`。 |
| `public static boolean isNewerThan(File file, File reference)` | `boolean` | 判断 `file.lastModified() > reference.lastModified()`；不检查存在性，缺失文件的修改时间为 `0`。 |
| `public static boolean isNewerThan(File file, long timeMillis)` | `boolean` | 判断 `file.lastModified() > timeMillis`。 |

### 2.9 存在性、属性与权限

| 方法签名 | 返回 | 说明 |
|---|---|---|
| `public static boolean exists(File file)` | `boolean` | `file != null && file.exists()`。 |
| `public static boolean isFileExists(File file)` | `boolean` | 存在且 `isFile()`。 |
| `public static boolean isDirExists(File file)` | `boolean` | 存在且 `isDirectory()`。 |
| `public static boolean isEmptyDir(File dir)` | `boolean` | 不是存在的目录返回 `false`；是目录时若 `listFiles()` 为 `null` 或长度为 0 返回 `true`（无权限读取时也可能返回 `true`）。 |
| `public static boolean isHidden(File file)` | `boolean` | `file.isHidden()` 为 `true`，或文件名以 `.` 开头时返回 `true`。 |
| `public static String getPermissions(File file)` | `String` | 按读、写、执行顺序返回 3 位字符串，每位为 `r/w/x` 或 `-`（例如 `rw-`、`r-x`、`---`）；只反映 Java 的 `canRead/canWrite/canExecute`，不是完整的 POSIX 权限位。 |

### 2.10 文本与二进制读写

| 方法签名 | 返回 | 说明 |
|---|---|---|
| `public static String readText(File file, Charset charset)` | `String` | 用指定字符集读取整个文本文件；`IOException` 返回 `null`。内部流通过 try-with-resources 自动关闭。 |
| `public static String readText(File file)` | `String` | 使用 `StandardCharsets.UTF_8`。 |
| `public static List<String> readLines(File file, Charset charset)` | `List<String>` | 按行读取为 `ArrayList<String>`，不包含行终止符；`IOException` 返回 `null`。空文件返回空列表。 |
| `public static List<String> readLines(File file)` | `List<String>` | 使用 `StandardCharsets.UTF_8`。 |
| `public static boolean writeText(File file, String text, Charset charset)` | `boolean` | 覆盖写入（`FileOutputStream(file)` 截断/新建）；写入前调用 `ensureParentDir`；成功 `true`，`IOException` 时 `false`。不自动追加换行。 |
| `public static boolean writeText(File file, String text)` | `boolean` | 使用 `StandardCharsets.UTF_8`。 |
| `public static boolean appendText(File file, String text, Charset charset)` | `boolean` | 以 `FileOutputStream(file, true)` 追加写入，文件不存在时创建；写入前 `ensureParentDir`；成功 `true`，`IOException` 时 `false`。不自动追加换行。 |
| `public static boolean appendText(File file, String text)` | `boolean` | 使用 `StandardCharsets.UTF_8`。 |
| `public static boolean writeLines(File file, List<String> lines, Charset charset)` | `boolean` | 覆盖写入多行：逐项 `write`，相邻元素之间调用 `writer.newLine()`，最后一行后不追加换行；写入前 `ensureParentDir`；`IOException` 时 `false`。 |
| `public static boolean writeLines(File file, List<String> lines)` | `boolean` | 使用 `StandardCharsets.UTF_8`。 |
| `public static byte[] readBytes(File file)` | `byte[]` | 一次读入整个文件并返回字节数组；`IOException` 返回 `null`。文件过大时有内存溢出风险。 |
| `public static boolean writeBytes(File file, byte[] data)` | `boolean` | 覆盖写入字节数组，写入前 `ensureParentDir`；成功 `true`，`IOException` 时 `false`。 |

读写行为约定（以源码为准）：

- 默认字符集均为 **UTF-8**；带 `Charset` 的重载允许覆盖。`readLines` 丢弃每行的 `\n`、`\r`、`\r\n`；`writeLines` 的分隔符来自 `BufferedWriter.newLine()`（平台行分隔符），不是硬编码 `\n`。
- 读方法只捕获 `IOException` 并返回 `null`；写方法只捕获 `IOException` 并返回 `false`。**其他异常不会转成返回值**：例如 `file == null`、`text == null`、`charset == null`、`lines == null`、列表元素为 `null` 会抛 `NullPointerException`，部分场景下文件可能已被打开或截断。
- 写入前会尝试创建父目录，但 `ensureParentDir` 的返回值被忽略；父目录创建失败最终通常表现为写入时的 `IOException -> false`。
- 写入**不是原子操作**：先截断/打开目标再写入，中途失败会返回 `false` 但可能留下空文件或不完整内容；没有 `fsync`，进程/设备突然断电时不保证数据已落盘。需要原子写入时应自行写临时文件后重命名。
- `readText`、`readLines`、`readBytes` 都会把全部内容读入内存，大文件请改用流、`copyStream` 或哈希方法。

### 2.11 流拷贝、复制、进度回调与 mmap

| 方法签名 | 返回 | 说明 |
|---|---|---|
| `public static boolean copyFromStream(InputStream input, File target)` | `boolean` | 将输入流复制到目标文件（覆盖），内部先 `ensureParentDir`，用 try-with-resources 关闭目标输出流；成功 `true`，`IOException` 时 `false`。**不会关闭 `input`**。 |
| `public static long copyStream(InputStream input, OutputStream output) throws IOException` | `long` | 以 8192 字节缓冲区对拷，返回复制的总字节数；`IOException` 向上抛出。不关闭、不刷新任何流，由调用方负责。 |
| `public static boolean copyFileNIO(File src, File dst)` | `boolean` | 通过 `FileChannel.transferTo` 循环复制文件，`ensureParentDir(dst)`，覆盖目标（不检查 `overwrite`），成功后将 `dst` 的修改时间设为 `src` 的修改时间；`IOException` 返回 `false`。 |
| `public static ByteBuffer mapFile(File file)` | `ByteBuffer` | 以 `READ_ONLY` 模式将整个文件映射为 `MappedByteBuffer` 并返回；`IOException` 返回 `null`。返回的缓冲区是只读的，通道在方法返回前已关闭。 |
| `public static boolean copy(File src, File dst, boolean overwrite)` | `boolean` | 复制文件或目录。`src` 不存在返回 `false`；`dst` 已存在且 `!overwrite` 返回 `false`。若 `src` 是普通文件且长度 **严格大于** `100 * 1024 * 1024` 字节（100 MiB），走 `copyFileNIO`；否则走标准流复制/递归目录复制。 |
| `public static boolean copy(File src, File dst)` | `boolean` | 等价于 `copy(src, dst, false)`。 |
| `public static boolean copyWithProgress(File src, File dst, boolean overwrite, BiConsumer<Long, Long> progressCallback)` | `boolean` | 单文件带进度复制：`overwrite` 语义同 `copy`；每读取并写入一个缓冲区就同步调用 `progressCallback.accept(copied, totalSize)`；成功后将目标修改时间设为源修改时间；`IOException` 返回 `false`。 |

补充说明：

- `copy` 的大文件阈值是 **100 MiB**（`100 * 1024 * 1024` 字节），恰好等于阈值仍走标准复制。目录递归复制时每个子文件也会按该规则选择 NIO。
- `copy(src, dst, true)` 复制到已存在的目录时采用**合并/覆盖**语义：同名文件被覆盖，目标目录中多余的旧文件不会被删除；复制目录前不要求目标目录不存在，但 `overwrite=false` 时只要目标路径已存在就直接返回 `false`。
- 文件和目录复制失败时不会自动回滚；目录复制中途某个子项失败即停止并返回 `false`，已复制的部分保留。文件复制会保留 `lastModified`，不保证目录时间戳。
- `copyFileNIO` 直接调用时会覆盖已存在目标，且仅捕获 `IOException`。
- `copyFromStream` 会覆盖目标并关闭目标流，但输入流由调用方关闭；中途失败会在目标留下部分内容。
- `mapFile` 适合只读随机访问大文件；映射占用虚拟地址空间，没有提供 `unmap` 方法，回收依赖 GC；只捕获 `IOException`，超过映射大小上限（部分实现为 `Integer.MAX_VALUE`）等可能抛未受检异常。Android 上映射区仍占用地址空间，32 位进程处理超大文件需谨慎。
- `copyWithProgress` 只适用于**单个普通文件**；传目录时打开 `FileInputStream` 抛 `FileNotFoundException`，被捕获后返回 `false`。回调在调用线程同步执行，没有初始 `0/totalSize` 回调；空文件成功但一次回调也不会触发；回调抛出的异常不被捕获，会中断复制并向外传播。回调参数是装箱的 `Long`（`BiConsumer<Long, Long>`）。

### 2.12 搜索与列表

| 方法签名 | 返回 | 说明 |
|---|---|---|
| `public static List<File> searchFiles(File dir, Predicate<File> filter)` | `List<File>` | 从 `dir` 开始深度优先递归搜索；只对**普通文件**调用 `filter.test(file)`，匹配则加入结果；目录不参与过滤但会继续递归。`dir` 不是存在的目录时返回空列表。不排序，`listFiles()` 的顺序由文件系统决定。 |
| `public static List<File> searchByExtension(File dir, String... extensions)` | `List<File>` | 扩展名参数转小写并去掉开头一个 `.` 后放入集合，递归匹配 `getExtension(file)`；大小写不敏感；不传扩展名则无匹配。 |
| `public static List<File> searchByName(File dir, String pattern)` | `List<File>` | 将通配符 `*` 转成 `.*`、`?` 转成 `.`、`.` 转成 `\.`，再对完整文件名执行 Java 正则 `matches`。区分大小写；**其余正则元字符未转义**，会按正则语法生效。 |
| `public static List<File> searchBySize(File dir, long minSize, long maxSize)` | `List<File>` | 递归查找 `minSize <= file.length() <= maxSize`（两端闭区间）的普通文件。 |
| `public static List<File> searchByTime(File dir, long after, long before)` | `List<File>` | 递归查找 `after <= file.lastModified() <= before`（两端闭区间，毫秒时间戳）的普通文件。 |
| `public static List<File> listDirs(File dir)` | `List<File>` | 返回 `dir` 的直接子目录（不递归、不排序）；`listFiles` 返回 `null` 时返回新的空 `ArrayList`，否则返回 `Arrays.asList(...)` 的**固定长度列表**。 |
| `public static List<File> listFiles(File dir)` | `List<File>` | 返回 `dir` 的直接普通文件；返回列表特性同 `listDirs`。 |
| `public static List<File> listAll(File dir)` | `List<File>` | 返回 `dir` 的全部直接子项（文件、目录及其他类型）；返回列表特性同 `listDirs`。 |

补充说明：

- `searchByName` 中的模式是**整文件名匹配**，不是子串匹配。例如 `*.jpg` 匹配 `a.jpg`，`a.jpg` 只匹配完全同名的文件；若文件名含 `(`、`[`、`+`、`$`、`^` 等正则特殊字符，模式中应避免直接使用或自行转义。`searchFiles` 不与目录名匹配，空目录不会出现在结果中。
- 四个 `searchBy*` 和 `searchFiles` 每次调用都返回可修改的新 `ArrayList`；搜索没有最大深度/数量限制，目录树过深、符号链接成环或文件数量巨大时需要调用方自行控制。
- 三个 `list*` 方法不检查 `dir == null`，传 `null` 会抛 `NullPointerException`；目录不存在或不可读时通常返回空列表。非空结果由 `Arrays.asList` 包装，不能 `add/remove`，但可以 `set` 元素（会修改该数组包装列表，不影响文件系统）。

### 2.13 压缩与解压（ZIP）

| 方法签名 | 返回 | 说明 |
|---|---|---|
| `public static boolean zip(File src, File zipFile)` | `boolean` | 将 `src` 压缩为 ZIP 文件（覆盖已有 `zipFile`），压缩级别为 `Deflater.DEFAULT_COMPRESSION`。`src` 是文件时只写入一个以 `src.getName()` 命名的条目；是目录时以 `src.getName()/` 为顶层前缀递归写入所有子项，空目录会生成以 `/` 结尾的目录条目。文件条目的时间设为源文件 `lastModified()`（目录条目未显式设置时间）。`IOException` 返回 `false`。 |
| `public static boolean unzip(File zipFile, File destDir)` | `boolean` | 将 ZIP 解压到 `destDir`（不存在则尝试创建）。对每个条目做规范路径前缀校验；目录条目建目录，文件条目写文件（父目录自动创建、同名覆盖）并设置条目的修改时间；任何 `Exception`（包括触发的 `SecurityException`）返回 `false`。 |

使用 ZIP 的边界与安全提示：

- `zip` 没有校验 `src` 是否存在：当 `src` 是**不存在的目录**时，`src.isFile()` 为 `false`、`zipDir` 的 `listFiles()` 为 `null`，方法会生成一个空 ZIP 并返回 `true`。`src` 为 `null` 会在 `src.isFile()` 处抛 `NullPointerException`（只捕获 `IOException`）。
- **不要把 `zipFile` 放在被压缩的 `src` 目录内部**：递归扫描目录时可能把正在写入的输出 ZIP 本身也作为输入条目打包，导致结果损坏或体积异常。
- `unzip` 的 Zip Slip 防护逻辑是 `canonicalEntry.startsWith(canonicalDest)` 的**纯字符串前缀比较**，没有追加路径分隔符边界。它能挡住大多数 `../` 越界条目，但对与目标目录共享前缀的兄弟目录（例如目标为 `/tmp/out`，条目为 `../out_evil/x`）并不充分，也不能防御压缩炸弹（极大量条目/解压后超大文件）。不要用它解压不可信来源的归档，或在使用前自行校验/限制大小与条目路径。
- `unzip` 不清理失败前已解压的部分文件，也不防重名覆盖；解压失败返回 `false` 只表示过程中止，目标目录可能已有残留，也无法从返回值区分 Zip Slip、权限不足和 ZIP 损坏。
- ZIP 只是 FileUtils 中的轻量同步封装：没有进度、取消、异步回调，仅依赖 `java.io` / `java.util.zip`（兼容 API 24/25）。需要进度、取消、异步或更明确的错误类型时，优先使用 [ZIP 文档](../zip/README.md) 中介绍的 `ZipExtractor`（其依赖 API 26+ 的 `java.nio.file`，仅适用于 API 26 及以上）；更多约定和边界对比见该文档。

### 2.14 比较、异步与监听

| 方法签名 | 返回 | 说明 |
|---|---|---|
| `public static boolean contentEquals(File file1, File file2)` | `boolean` | 先比较文件长度，长度不同立即返回 `false`；长度相同则以 8192 字节缓冲区逐块读取并比较内容。`IOException` 返回 `false`。无空值检查，`file1` 或 `file2` 为 `null` 时在长度读取处抛 `NullPointerException`。 |
| `public static boolean quickEquals(File file1, File file2)` | `boolean` | 只比较 `length()` 和 `lastModified()`，不读取内容、不检查文件是否存在。 |
| `public static Future<Boolean> deleteAsync(File file, ExecutorService executor)` | `Future<Boolean>` | 等价于 `executor.submit(() -> deleteRecursively(file))`，异步执行递归删除；结果通过 `Future.get()` 获取。 |
| `public static Future<Boolean> copyAsync(File src, File dst, boolean overwrite, ExecutorService executor)` | `Future<Boolean>` | 等价于 `executor.submit(() -> copy(src, dst, overwrite))`，异步复制文件或目录。 |
| `public static FileWatcher watchFile(File file, long intervalMs, FileChangeListener listener)` | `FileWatcher` | 创建 `FileWatcher` 并立即调用 `start()` 启动轮询线程，返回已启动的监听器实例。 |
| `public static String generateUniqueName(String prefix, String ext)` | `String` | 用当前时间生成 `prefix + "_" + yyyyMMdd_HHmmss_SSS + "." + ext` 形式的文件名；`ext` 开头的一个 `.` 会被去掉；时间使用默认 `Locale` 和默认时区。 |
| `public static File generateTempFile(File dir, String prefix, String ext)` | `File` | 返回 `new File(dir, generateUniqueName(prefix, ext))`。只构造路径，不创建文件、不创建目录、不检查重名。 |
| `public static String getFingerprint(File file)` | `String` | 非普通文件（不存在/是目录）返回 `null`。否则计算文件前至多 1024 字节、文件长度十进制字符串、`lastModified()` 十进制字符串三部分拼接后的 MD5，返回 32 位小写十六进制字符串；任意 `Exception` 返回 `null`。 |

补充说明：

- `contentEquals` 对两个相同的空文件返回 `true`；两个都不存在的文件会在打开流时触发 `IOException` 并返回 `false`。读取失败与内容不同都返回 `false`，需要区分时应先检查存在性和可读性。
- `quickEquals` 是元数据快速判断：内容不同但大小和修改时间相同可能返回 `true`；两个不存在文件的长度和修改时间都是 `0`，也会返回 `true`。内容相同但修改时间不同返回 `false`。
- `deleteAsync` / `copyAsync` 不创建线程池、不切换主线程，完全使用调用方传入的 `executor`。`executor == null` 抛 `NullPointerException`；线程池已关闭时 `submit` 抛 `RejectedExecutionException`；任务内部抛出的 `Error` 等由 `Future` 捕获，调用 `get()` 时以 `ExecutionException` 呈现。任务结束前需由调用方管理线程池生命周期（如 `shutdown()`）。
- `generateUniqueName` 只保证名称包含毫秒时间戳，**不保证真正唯一**：同一毫秒内多次调用、系统时钟被修改或不同进程并发时可能生成相同名称，且不检查文件是否已存在。`ext` 为 `null` 会抛 `NullPointerException`，`prefix` 为 `null` 会按字符串拼接成 `"null_..."`。
- `generateTempFile` 与 `createTempFile` 不同：后者会真正创建文件并可能抛 `IOException`，前者只是构造一个尚未创建的唯一候选路径。

#### `FileWatcher` 与 `FileChangeListener`

```java
public interface FileChangeListener {
    void onChanged(File file);
}

public static class FileWatcher {
    public FileWatcher(File file, long intervalMs, FileChangeListener listener);
    public void start();
    public void stop();
}
```

`FileWatcher` 的行为（以源码为准）：

- **构造器**：保存 `file`、`intervalMs`、`listener`，记录构造时的 `lastModified()` 作为基线；**不启动线程**。`file == null` 会在构造器调用 `file.lastModified()` 时抛 `NullPointerException`。
- **`start()`**：若 `running` 已为 `true` 则直接返回（幂等）；否则将 `running` 置为 `true`，创建并启动一个**守护线程（daemon）**。线程循环执行：`Thread.sleep(intervalMs)` → 读取 `file.lastModified()` → 与上次值不同则更新基线并调用 `listener.onChanged(file)`。
- **`stop()`**：将 `running` 置为 `false`，并对 `watchThread` 调用 `interrupt()`，使处于 `sleep` 的线程以 `InterruptedException` 退出循环。`stop()` 不 `join`，不会等待轮询线程结束；如果回调正在执行，`stop()` 也不会中断该回调。
- **回调线程**：`onChanged` 在轮询的守护线程上执行，**不是主线程**；更新 UI 需自行切换线程。回调抛异常不会被捕获，会直接终止轮询线程。
- **检测范围**：只比较 `lastModified()`（毫秒时间戳），不比较文件大小、内容、存在性或权限。轮询间隔大于修改时间粒度时可能漏掉快速连续修改，同一毫秒内多次写入也只触发一次或零次；文件被删除/新建时修改时间在 `0` 与有效时间戳之间切换可能触发回调，但具体取决于基线。
- **参数注意**：`intervalMs` 应为正数（例如 `500`–`1000` 毫秒）。`intervalMs <= 0` 未做校验：`0` 会忙轮询占用 CPU，负数会让 `Thread.sleep` 抛 `IllegalArgumentException` 终止线程。
- **重启与异常**：`stop()` 之后可再次调用 `start()`（会创建新线程）；但 `stop()` 不等待旧线程退出，紧接着重启可能短暂出现两个轮询线程。源码只在循环内捕获 `InterruptedException`，若线程被其他方式中断，循环退出而 `running` 仍为 `true`，此后再 `start()` 不会生效。
- **`watchFile` 便捷方法**：构造后立刻 `start()`，所以返回时线程已经在运行；不再使用时务必调用 `stop()`，避免线程和监听器长期存活。

---

## 3. 异常与返回值约定速查

| 场景 | 典型返回值 / 行为 |
|---|---|
| 读取文本、行列表、字节数组失败 | `null`（仅 `IOException`；参数 `null` 等非受检异常不转成返回值） |
| 写入/追加/复制/删除/移动/ZIP 失败 | `boolean` 返回 `false`（各方法只捕获源码列出的异常类型） |
| 文件不存在时查询空间、大小 | `0` / `0L` |
| 文件不存在或不是普通文件时 `countLines` | `0`；存在但读取 `IOException` 返回 `-1` |
| 哈希、指纹失败 | `null` |
| `deleteRecursively(null)` / 删除不存在的路径 | `true`（幂等语义） |
| `safeDelete` 捕获异常 | `false` |
| `ensureDir(null)` / `ensureParentDir(null)` | `false` |
| `ensureParentDir` 对无父路径的文件 | `true` |
| `formatSize(>= 0)` | 正数两位小数；`<= 0` 为 `"0 B"` |
| `getExtension` 对无扩展名/仅前导点 | `""` |
| `getMimeType` / `getMimeTypeByExtension` 未识别 | `"application/octet-stream"` |
| `createTempDir` / `createTempFile` 参数非法或目录不可用 | 抛 `IOException` |
| `join` 的 `base` 为 `null` | 抛 `IllegalArgumentException` |

---

## 4. 典型使用场景

### 4.1 安全地读取配置并写回

```java
File configFile = new File(FileUtils.getInternalFilesDir(context), "config/settings.txt");

String oldText = FileUtils.readText(configFile); // UTF-8；不存在或读取失败返回 null
if (oldText == null) {
    oldText = "";
}

File tmpFile = new File(configFile.getParentFile(), configFile.getName() + ".tmp");
boolean saved = FileUtils.writeText(tmpFile, oldText + "\nupdated=true", StandardCharsets.UTF_8)
        && FileUtils.move(tmpFile, configFile, true); // 覆盖旧文件
if (!saved) {
    FileUtils.safeDelete(tmpFile);
}
```

### 4.2 遍历目录、筛选并打包

```java
File downloadDir = new File(FileUtils.getInternalFilesDir(context), "inbox");
List<File> images = FileUtils.searchByExtension(downloadDir, "jpg", "png");
for (File image : images) {
    String ext = FileUtils.getExtension(image);
    String summary = FileUtils.getFullName(image) + " " + FileUtils.formatSize(image.length());
}

File zipFile = new File(FileUtils.getInternalCacheDir(context), "inbox.zip");
if (FileUtils.zip(downloadDir, zipFile)) {
    File outDir = FileUtils.join(FileUtils.getInternalCacheDir(context), "inbox_out");
    if (!FileUtils.unzip(zipFile, outDir)) {
        FileUtils.safeDelete(outDir); // 自行清理部分解压结果
    }
}
```

---

## 5. 权限、Scoped Storage 与线程注意事项

### 5.1 权限与 Scoped Storage

- `FileUtils` 自身不声明、不申请任何权限；能否读写完全取决于传入路径和运行环境。
- 应用私有目录（`getFilesDir`、`getCacheDir`、`getExternalFilesDir`、`getExternalCacheDir` 等）通常不需要存储权限；其中内部 `files` 更可靠，`cache` 可能被系统回收。
- API 28 及以下访问共享外部存储一般需要 `READ_EXTERNAL_STORAGE` / `WRITE_EXTERNAL_STORAGE` 运行时权限。API 29+ 启用 Scoped Storage 后，通过 `Environment.getExternalStoragePublicDirectory` 返回的公共目录直接用 `File` 创建/写入通常会被限制（`getPublicDownloadsDir`、`getPublicPicturesDir` 已标记弃用）；应改用 `MediaStore`、Storage Access Framework（SAF）或 `MediaStore.Downloads`。
- API 30+ 若确实需要广泛访问共享存储，只能按平台政策申请 `MANAGE_EXTERNAL_STORAGE` 等特殊权限；普通应用应优先使用应用专属目录或 SAF。
- `FileUtils` 不支持 `content://` Uri；从系统选择器、相册、下载提供方获取的 Uri 需通过 `ContentResolver` 打开流，再配合 `copyFromStream` 写入自己的 `File`。
- 外部存储可能处于 `MEDIA_MOUNTED_READ_ONLY`、`MEDIA_REMOVED` 等状态；写前用 `getExternalStorageState` / `isExternalStorageWritable` 判断，并对 `getExternalFilesDir` 等返回值判空。
- 不要硬编码 `/sdcard`、`/storage/emulated/0` 等路径；多用户、多存储卷、可拆卸介质场景下应使用 `Context` / `Environment` API。

### 5.2 主线程与并发

- 除 `deleteAsync` / `copyAsync`（使用调用方传入的 `ExecutorService`）和 `watchFile` / `FileWatcher`（轮询线程）外，所有方法都是**同步阻塞**的，在调用线程执行文件 IO。
- Android 主线程执行大文件复制、哈希、ZIP 压缩/解压、递归搜索/删除或 `countLines` 可能导致 ANR、掉帧和 StrictMode 告警；应在后台线程执行，结果再切回主线程。
- `deleteAsync` / `copyAsync` 不会自动切回主线程，也不会自动关闭 `executor`；在后台等待 `Future.get()`，并处理 `ExecutionException` / `CancellationException`。
- `copyWithProgress` 的回调、`FileChangeListener.onChanged` 都在同步调用/轮询线程执行，不是 UI 线程。
- 工具类本身无状态，但多个线程对同一文件并发写、移动、删除或解压没有加锁/原子性保障，需要业务层自行串行化；`FileWatcher` 的 `running` 是 `volatile`，但 `stop()` 不等待线程结束。

### 5.3 大文件与内存

- `readText`、`readLines`、`readBytes` 会把整个文件内容载入内存，`writeText/appendText/writeLines/writeBytes` 也需要完整的 `String`/`byte[]`；大文件应改用 `copyStream`、`copyFileNIO`、`copy(src, dst, ...)`、`copyWithProgress`，或先 `getMD5` 等流式方法。
- `copy` 对大于 100 MiB 的普通文件自动改用 NIO；但 `copyWithProgress`、哈希、`countLines`、`readBytes` 等并不改变各自的内存行为。
- `mapFile` 返回整个文件的只读映射，不会在调用返回时把整个文件读入堆内存，但映射仍占用虚拟地址空间并可能受 32 位地址空间、GC 回收时机和平台映射大小上限影响；仅捕获 `IOException`。
- `searchFiles`、递归复制/删除/ZIP 遍历没有深度和数量上限；处理不可信目录树时注意符号链接成环（源码未做循环检测）、超大目录和超长路径。

### 5.4 数据完整性与安全

- 写操作不是原子写入，也不调用 `fsync`；关键配置建议写临时文件后 `move(..., true)`，并在必要时自行同步。
- `zip` / `unzip` 的安全边界有限（前缀比较的 Zip Slip 防护、无解压大小/数量限制、失败残留）；详见 [ZIP 文档](../zip/README.md)。不要用 `unzip` 处理不可信归档，除非先做额外校验。
- `quickEquals` 不能作为内容一致性的依据；`contentEquals` 返回 `false` 同时涵盖“内容不同”和“读取失败”；`getRelativePath` 是前缀截取，`sanitizeFileName` 只是字符替换，均不能替代严格的安全校验。
- `getLastModified` 使用默认时区和 `Locale`，`formatSize` / `formatSpaceInfo` 使用默认 `Locale`（部分语言小数点为逗号）；跨区域日志解析时应固定 `Locale` 或自行格式化。
- `getFingerprint` 只覆盖前 1024 字节、长度和修改时间，不能代替全文件哈希；MD5/SHA-1 也不适合安全签名场景。

---

## 6. 相关文档

- [ZIP 文档](../zip/README.md)
- [工具类目录](README.md)
- [文档索引](../README.md)
- [DeviceInfoUtils 设备信息工具类](DeviceInfoUtils.md)
- [CrashHandler 崩溃处理工具类](CrashHandler.md)
