# Base64Utils 使用指南

> 文档索引：[工具目录](README.md) · [文档总览](../README.md)
>
> - 源码：`app/pandaLibrary/src/main/java/cn/panda/utils/library/Base64Utils.kt`
> - 包名：`cn.panda.utils.library`
> - 类型：`object Base64Utils`（Kotlin 单例对象），嵌套枚举 `Base64Utils.Base64Mode`
> - 用途：在 Android 上对字符串、字节数组、`Bitmap` 和文件进行 Base64 编解码，并用 `Base64Mode` 统一封装编码标志位。

---

## 1. 概述与运行约定

`Base64Utils` 是 Kotlin `object`，所有方法均为实例方法。源码中**没有任何 `@JvmStatic`**，因此 Java 必须通过 `Base64Utils.INSTANCE` 调用；所有公开方法均带 **`@JvmOverloads`**，默认参数在 Java 中会生成对应重载。

### 1.1 依赖

| 依赖 | 使用位置 |
|---|---|
| `android.util.Base64` | 所有编解码方法、`Base64Mode` 的标志位 |
| `android.graphics.Bitmap`、`android.graphics.BitmapFactory` | `bitmapToBase64`、`base64ToBitmap` |
| `java.io.ByteArrayOutputStream` | `bitmapToBase64` 的内存缓冲 |
| `java.io.File`、`FileInputStream`、`FileOutputStream`、`IOException` | `fileToBase64`、`base64ToFile` |

字符串与字节数组编解码依赖 `android.util.Base64`，属于 Android 框架 API，需要在 Android 运行环境（或提供相应实现的测试环境）中执行。

### 1.2 线程、空值与异常约定

| 主题 | 行为 |
|---|---|
| 线程 | 工具本身没有共享可变状态，也不创建线程，各方法可并发调用。方法均为**同步**执行；`bitmapToBase64` 的图片压缩和文件读写可能耗时，建议在后台线程调用。 |
| 空值 | `stringToBase64`、`base64ToString`：输入 `null` 返回 `null`；`base64ToBitmap`：输入 `null` 或全空白返回 `null`；`bitmapToBase64`：`bitmap == null` 返回 `""`；`byteToBase64`、`base64ToByte`、`base64ToFile` 的 `data`/`input`/`targetFile` 以及 `fileToBase64` 的 `file` 声明为非空，源码未做额外空值判断。`mode` 参数为非空枚举。 |
| 非法 Base64 | `base64ToString`、`base64ToByte` 直接调用 `android.util.Base64.decode`，非法字符或填充错误时 `IllegalArgumentException` **向上抛出**；`base64ToBitmap` 捕获所有 `Exception` 并返回 `null`；`base64ToFile` 只捕获 `IOException`，解码抛出的 `IllegalArgumentException` 会向上抛出。 |
| 文件异常 | `fileToBase64` 不捕获异常（如文件不存在时的 `FileNotFoundException`），直接抛出；`base64ToFile` 只捕获 `try` 块中的 `IOException` 并打印堆栈，**不向外抛出**，也不返回成功与否。 |
| 返回值 | 只有 `stringToBase64`、`base64ToString`、`base64ToBitmap` 返回可空类型；其余方法返回非空 `String`、`ByteArray` 或 `Unit`。 |

> 提示：`android.util.Base64.decode` 也可能因其他非法输入抛出 `IllegalArgumentException`。对来源不可信的数据，调用会抛异常的方法时请自行 `try/catch`。

---

## 2. Base64Mode 枚举与 Android 标志

源码定义：`enum class Base64Mode(val value: Int)`，每个枚举值只映射**一个** `android.util.Base64` 标志位。

| 枚举值 | 映射标志（数值） | 说明（以源码注释为准） |
|---|---|---|
| `Base64Mode.DEFAULT` | `Base64.DEFAULT`（`0`） | 默认模式：可能会在每 76 个字符处插入换行符。 |
| `Base64Mode.NO_WRAP` | `Base64.NO_WRAP`（`2`） | 无换行模式，输出紧凑字符串；**所有方法的默认模式**。源码注释推荐用于网络传输和 JSON 交互。 |
| `Base64Mode.URL_SAFE` | `Base64.URL_SAFE`（`8`） | URL 安全模式：将 `+` 替换为 `-`，`/` 替换为 `_`。 |
| `Base64Mode.NO_PADDING` | `Base64.NO_PADDING`（`1`） | 无填充模式：省略末尾的 `=` 填充字符。 |

使用要点：

- Kotlin 中通过 `import cn.panda.utils.library.Base64Utils.Base64Mode` 或全限定名 `Base64Utils.Base64Mode.NO_WRAP` 引用；Java 中使用嵌套枚举 `Base64Utils.Base64Mode.NO_WRAP`。
- **编码与解码应使用相同模式**：例如 `URL_SAFE` 编码的数据应以 `URL_SAFE` 解码；模式不一致时可能解码失败并抛出 `IllegalArgumentException`。
- 枚举只有 `DEFAULT`、`NO_WRAP`、`URL_SAFE`、`NO_PADDING` 四个单标志值，**不包含** `CRLF`、`NO_CLOSE`，也无法用一个枚举值表达多个标志的组合（例如 `URL_SAFE | NO_WRAP`）。需要组合标志，或需要接收原始 `Int` flags 时，请使用 [`ByteArrayUtils`](ByteArrayUtils.md) 的 `bytesToBase64` / `base64ToBytes`，或直接使用 `android.util.Base64`。
- `Base64Mode` 的属性 `value` 在 Java 中通过 `getValue()` 读取。

---

## 3. API 一览

所有方法均位于 `object Base64Utils` 中，没有 `@JvmStatic`。下表按源码顺序列出；Java 调用统一加 `Base64Utils.INSTANCE.` 前缀。

| 方法签名（Kotlin） | 返回值 | 说明 |
|---|---|---|
| `stringToBase64(input: String?, mode: Base64Mode = Base64Mode.NO_WRAP): String?` | `String?` | 将字符串按 **UTF-8** 编码为字节，再做 Base64 编码；`input == null` 返回 `null`。`@JvmOverloads`。 |
| `base64ToString(input: String?, mode: Base64Mode = NO_WRAP): String?` | `String?` | Base64 解码为字节，再按 **UTF-8** 构造字符串；`input == null` 返回 `null`；非法 Base64 抛 `IllegalArgumentException`。`@JvmOverloads`。 |
| `byteToBase64(data: ByteArray, mode: Base64Mode = NO_WRAP): String` | `String` | 字节数组编码为 Base64 字符串，无空值判断。`@JvmOverloads`。 |
| `base64ToByte(input: String, mode: Base64Mode = NO_WRAP): ByteArray` | `ByteArray` | Base64 字符串解码为字节数组；非法 Base64 抛 `IllegalArgumentException`。`@JvmOverloads`。 |
| `bitmapToBase64(bitmap: Bitmap?, quality: Int = 100, mode: Base64Mode = NO_WRAP): String` | `String` | 将 `Bitmap` 压缩为 **JPEG** 后做 Base64 编码；`bitmap == null` 返回 `""`。`@JvmOverloads`。 |
| `base64ToBitmap(input: String?, mode: Base64Mode = NO_WRAP): Bitmap?` | `Bitmap?` | 解码 Base64 并解析为 `Bitmap`；`null`、全空白或任何异常/解码失败返回 `null`。`@JvmOverloads`。 |
| `fileToBase64(file: File, mode: Base64Mode = NO_WRAP): String` | `String` | 读取整个文件内容并编码为 Base64；文件读取异常向上抛出。`@JvmOverloads`。 |
| `base64ToFile(input: String, targetFile: File, mode: Base64Mode = NO_WRAP)` | `Unit`（Java `void`） | Base64 解码并写入目标文件；不创建父目录；`try` 块中的 `IOException` 被捕获并打印，不抛出。`@JvmOverloads`。 |

### 3.1 Java 可见重载

由于全部方法都带 `@JvmOverloads` 且类无 `@JvmStatic`，Java 侧在 `Base64Utils.INSTANCE` 上可见如下方法（省略 `public final`）：

```java
// 调用者：Base64Utils.INSTANCE
String stringToBase64(String input);
String stringToBase64(String input, Base64Mode mode);
String base64ToString(String input);
String base64ToString(String input, Base64Mode mode);
String byteToBase64(byte[] data);
String byteToBase64(byte[] data, Base64Mode mode);
byte[] base64ToByte(String input);
byte[] base64ToByte(String input, Base64Mode mode);
String bitmapToBase64(Bitmap bitmap);
String bitmapToBase64(Bitmap bitmap, int quality);
String bitmapToBase64(Bitmap bitmap, int quality, Base64Mode mode);
Bitmap base64ToBitmap(String input);
Bitmap base64ToBitmap(String input, Base64Mode mode);
String fileToBase64(File file);
String fileToBase64(File file, Base64Mode mode);
void base64ToFile(String input, File targetFile);
void base64ToFile(String input, File targetFile, Base64Mode mode);
```

---

## 4. 转换关系图

```mermaid
flowchart LR
    S["String（UTF-8）"] -->|"stringToBase64"| B64["Base64 字符串"]
    B64 -->|"base64ToString"| S
    BA["ByteArray"] -->|"byteToBase64"| B64
    B64 -->|"base64ToByte"| BA
    BM["Bitmap"] -->|"bitmapToBase64（JPEG）"| B64
    B64 -->|"base64ToBitmap"| BM
    F["File"] -->|"fileToBase64"| B64
    B64 -->|"base64ToFile"| F
```

---

## 5. 字符串与字节数组

### 5.1 `stringToBase64` / `base64ToString`

- 字符串固定使用 **UTF-8**，不受平台默认字符集影响。
- `stringToBase64(null)` 返回 `null`；空字符串返回空字符串 `""`。
- `base64ToString(null)` 返回 `null`；空字符串解码为空字符串 `""`。
- `base64ToString` 直接调用 `Base64.decode`，没有 `try/catch`：非法 Base64 或模式不匹配时 `IllegalArgumentException` 向上抛出。
- `String(bytes, Charsets.UTF_8)` 对无法解码的字节序列使用替换字符处理，不会因 UTF-8 非法序列抛异常。
- 默认模式均为 `NO_WRAP`。使用 `Base64Mode.DEFAULT` 时输出可能包含换行符，不适合直接放入紧凑的 JSON 或 URL 参数。

```kotlin
val encoded: String? = Base64Utils.stringToBase64("Panda")
val decoded: String? = Base64Utils.base64ToString(encoded) // 输入 null 则返回 null
```

```java
String encoded = Base64Utils.INSTANCE.stringToBase64("Panda");
String decoded = Base64Utils.INSTANCE.base64ToString(encoded); // 输入 null 则返回 null
```

### 5.2 `byteToBase64` / `base64ToByte`

- `data` 与 `input` 为非空类型，源码没有 `if (data == null)` 之类的判断。
- `byteToBase64` 对空字节数组返回 `""`（由 Android `Base64.encodeToString` 决定）。
- `base64ToByte` 对非法 Base64 抛出 `IllegalArgumentException`，未捕获。
- 两个方法的默认模式都是 `NO_WRAP`。

```kotlin
val bytes = Base64Utils.base64ToByte("UGFuZGE=")
val text = Base64Utils.byteToBase64(bytes) // "UGFuZGE="
```

```java
byte[] bytes = Base64Utils.INSTANCE.base64ToByte("UGFuZGE=");
String text = Base64Utils.INSTANCE.byteToBase64(bytes);
```

---

## 6. Bitmap 与 Base64

### 6.1 `bitmapToBase64`

源码行为：

1. `bitmap == null` 时直接返回 `""`（不是 `null`）。
2. 创建 `ByteArrayOutputStream`，固定调用 `bitmap.compress(Bitmap.CompressFormat.JPEG, quality, bos)`。
3. 取 `bos.toByteArray()` 后调用 `Base64.encodeToString(..., mode.value)`。
4. `finally` 中关闭 `ByteArrayOutputStream`。

注意事项：

| 主题 | 行为 |
|---|---|
| 压缩格式 | **固定为 JPEG**，与源 Bitmap 的原始格式无关；JPEG 不支持透明通道，透明信息不会保留。 |
| 质量参数 | `quality` 为 `0..100`，默认 `100`，直接传给 `Bitmap.compress`。源码 KDoc 写“100 表示无损”，但实现是 **JPEG 有损压缩**，`100` 只是最高质量参数，并非无损编码。 |
| 压缩结果检查 | 源码**忽略** `bitmap.compress` 的布尔返回值。压缩失败时不会抛出库自定义异常，可能得到 `""` 或不完整的结果；需要严格校验时请检查返回字符串或改用原始字节流程。 |
| Bitmap 生命周期 | 源码**不调用** `bitmap.recycle()`，Bitmap 仍由调用方管理。 |
| 内存与线程 | 会同时在内存中持有压缩后的字节数组和 Base64 字符串；大图建议在后台线程执行（`compress` 为同步 CPU 操作）。 |

### 6.2 `base64ToBitmap`

源码行为：

- `input.isNullOrBlank()` 为真（`null`、空串或全空白）时直接返回 `null`。
- 在 `try` 中调用 `Base64.decode(input, mode.value)`，再用 `BitmapFactory.decodeByteArray(bytes, 0, bytes.size)` 解析。
- 捕获所有 `Exception`：调用 `e.printStackTrace()` 后返回 `null`。
- 若 Base64 合法但内容不是可识别的图片，`BitmapFactory.decodeByteArray` 返回 `null`，本方法同样返回 `null`。
- 未设置采样率或缩放，按图片原始尺寸解码；大图解码可能占用较多内存，建议在后台线程执行。

```kotlin
val base64Image: String = Base64Utils.bitmapToBase64(bitmap, quality = 85)
val decodedBitmap: Bitmap? = Base64Utils.base64ToBitmap(base64Image)
```

```java
String base64Image = Base64Utils.INSTANCE.bitmapToBase64(bitmap, 85); // JPEG，质量 85
Bitmap decodedBitmap = Base64Utils.INSTANCE.base64ToBitmap(base64Image); // 失败返回 null
```

---

## 7. 文件与 Base64

### 7.1 `fileToBase64`

源码实现：

```kotlin
inputFile = FileInputStream(file)
val buffer = ByteArray(file.length().toInt())
inputFile.read(buffer)
Base64.encodeToString(buffer, mode.value)
```

行为与限制：

- `file` 不存在、无读取权限或不可读时，`FileInputStream(file)` 抛出 `FileNotFoundException`（`IOException` 子类），**方法未捕获，异常向上抛出**。
- 一次性分配与文件等长的 `ByteArray`，**整个文件读入内存**；超大文件可能导致内存紧张。超过 `Int.MAX_VALUE` 字节的文件不支持（`file.length().toInt()` 会溢出）。
- 只调用一次 `inputFile.read(buffer)` 且**不检查返回值**。本地 `FileInputStream` 通常一次读满，但 `InputStream.read` 契约不保证总是读满；若发生短读，尾部保留初始零值并会被一起编码。需要严格完整性保证时，请自行使用循环读取或流式编码。
- `finally` 中关闭输入流；关闭流产生的 `IOException` 也没有被捕获。
- 空文件返回 `""`。

```kotlin
val fileBase64: String = Base64Utils.fileToBase64(File(context.filesDir, "sample.bin"))
```

```java
String fileBase64 = Base64Utils.INSTANCE.fileToBase64(new File(context.getFilesDir(), "sample.bin"));
```

### 7.2 `base64ToFile`

源码实现顺序：

1. `Base64.decode(input, mode.value)` 解码。
2. 打开 `FileOutputStream(targetFile)`（非追加模式，会覆盖已有文件）。
3. `write(decodeBytes)`、`flush()`。
4. `catch (IOException)`：仅 `e.printStackTrace()`，方法正常返回。
5. `finally`：关闭输出流。

行为与限制：

| 场景 | 行为 |
|---|---|
| 父目录不存在 | 源码**不会创建父目录**（没有 `mkdirs()`）；`FileOutputStream` 抛出 `FileNotFoundException`（属于 `IOException`），被捕获并打印堆栈，**不抛出异常**，目标文件不会写入。调用方需先创建父目录。 |
| `input` 非法 Base64 | `Base64.decode` 在打开流之前抛出 `IllegalArgumentException`；该异常不属于 `IOException`，**不会被捕获，向上抛出**，此时不会创建/覆盖目标文件。 |
| 打开/写入/刷新时的 `IOException` | 被捕获并仅打印堆栈，方法返回 `Unit`；无法从返回值判断是否成功。目标文件可能已被截断或只写入部分内容。 |
| `targetFile` 为目录 | 打开输出流抛出 `FileNotFoundException`，被捕获并打印，方法正常返回。 |
| 已有文件 | 成功时从文件开头覆盖写入（`FileOutputStream` 默认非追加）；失败时若流已打开，已有内容可能已被截断。 |
| 返回值 | 无返回值；写入是否成功需要通过检查文件或自行实现 IO 逻辑来确认。 |

```kotlin
val target = File(context.filesDir, "decoded.bin")
target.parentFile?.mkdirs() // base64ToFile 不会创建父目录
Base64Utils.base64ToFile(fileBase64, target)
```

```java
File target = new File(context.getFilesDir(), "decoded.bin");
File parent = target.getParentFile();
if (parent != null && !parent.exists()) {
    parent.mkdirs(); // base64ToFile 不会创建父目录
}
Base64Utils.INSTANCE.base64ToFile(fileBase64, target);
```

---

## 8. Kotlin 调用示例

```kotlin
import android.graphics.Bitmap
import cn.panda.utils.library.Base64Utils
import cn.panda.utils.library.Base64Utils.Base64Mode
import java.io.File

val text = "你好，Panda"

// 字符串：默认 NO_WRAP；返回类型为 String?
val encoded: String? = Base64Utils.stringToBase64(text)
val decoded: String? = Base64Utils.base64ToString(encoded, Base64Mode.NO_WRAP)

// URL_SAFE 编码与解码应使用同一模式
val urlSafe: String? = Base64Utils.stringToBase64(text, Base64Mode.URL_SAFE)
val urlDecoded: String? = Base64Utils.base64ToString(urlSafe, Base64Mode.URL_SAFE)

// 字节数组：参数非空，返回值非空
val raw: ByteArray = Base64Utils.base64ToByte(encoded ?: "")
val encodedAgain: String = Base64Utils.byteToBase64(raw)

// Bitmap：固定 JPEG 压缩；bitmap 为 null 时返回 ""
val imageBase64: String = Base64Utils.bitmapToBase64(bitmap, quality = 85, mode = Base64Mode.NO_WRAP)
val image: Bitmap? = Base64Utils.base64ToBitmap(imageBase64)

// 文件：源文件需存在；目标父目录需调用方自行创建
val source = File(context.filesDir, "sample.bin")
val fileBase64: String = Base64Utils.fileToBase64(source)
val target = File(context.filesDir, "copy.bin")
target.parentFile?.mkdirs()
Base64Utils.base64ToFile(fileBase64, target, Base64Mode.NO_WRAP)
```

## 9. Java 调用示例

```java
import android.graphics.Bitmap;
import cn.panda.utils.library.Base64Utils;
import cn.panda.utils.library.Base64Utils.Base64Mode;
import java.io.File;

// Base64Utils 是 Kotlin object 且没有 @JvmStatic，必须通过 Base64Utils.INSTANCE 调用
String encoded = Base64Utils.INSTANCE.stringToBase64("你好，Panda");                 // 默认 NO_WRAP
String decoded = Base64Utils.INSTANCE.base64ToString(encoded, Base64Mode.NO_WRAP);

String urlSafe = Base64Utils.INSTANCE.stringToBase64("你好，Panda", Base64Mode.URL_SAFE);
String urlDecoded = Base64Utils.INSTANCE.base64ToString(urlSafe, Base64Mode.URL_SAFE);

byte[] raw = Base64Utils.INSTANCE.base64ToByte(encoded, Base64Mode.NO_WRAP);
String encodedAgain = Base64Utils.INSTANCE.byteToBase64(raw);                        // 默认 NO_WRAP

String imageBase64 = Base64Utils.INSTANCE.bitmapToBase64(bitmap, 85);               // JPEG，质量 85
Bitmap image = Base64Utils.INSTANCE.base64ToBitmap(imageBase64);                    // 失败返回 null

File source = new File(context.getFilesDir(), "sample.bin");
String fileBase64 = Base64Utils.INSTANCE.fileToBase64(source);
File target = new File(context.getFilesDir(), "copy.bin");
File parent = target.getParentFile();
if (parent != null && !parent.exists()) {
    parent.mkdirs(); // base64ToFile 不会自动创建父目录
}
Base64Utils.INSTANCE.base64ToFile(fileBase64, target);                              // 默认 NO_WRAP
```

---

## 10. 注意事项与最佳实践

- **Base64 是编码不是加密**：不会提供机密性或完整性保护，不要用它“隐藏”敏感数据；日志、异常堆栈或外部存储中的 Base64 敏感信息仍可被直接解码。
- **默认用 `NO_WRAP`**：网络传输、JSON、Data URL 等紧凑场景使用 `NO_WRAP`；`DEFAULT` 可能带换行。URL 或文件名场景使用 `URL_SAFE`，并确保解码端使用同一模式。
- **异常边界不同**：`base64ToString` / `base64ToByte` 解码失败会抛 `IllegalArgumentException`；`base64ToBitmap` 失败返回 `null` 但会打印堆栈；`base64ToFile` 吞掉 `IOException` 但不会吞掉 Base64 解码的 `IllegalArgumentException`；`fileToBase64` 的 IO 异常直接抛出。
- **文件方法不是流式的**：`fileToBase64` 一次性把整个文件读进内存，只适用于尺寸可控的小文件；大文件请改用流式方案。`base64ToFile` 不创建父目录、不保证成功返回，调用后请根据业务需要确认文件结果。
- **Bitmap 格式限制**：`bitmapToBase64` 固定输出 JPEG，透明通道丢失且为有损压缩；如果必须保留 PNG/WebP 或透明度，请自行调用 `Bitmap.compress` 后使用 `byteToBase64`。
- **主线程**：图片压缩和文件读写均为同步阻塞操作，建议放到后台线程执行。
- **Java 调用**：不要写成 `Base64Utils.stringToBase64(...)`（没有 `@JvmStatic`，无法编译），应写成 `Base64Utils.INSTANCE.stringToBase64(...)`。

---

## 11. 相关文档

- [工具目录](README.md)
- [文档总览](../README.md)
- [ByteArrayUtils 使用指南](ByteArrayUtils.md) —— 提供可组合的 Base64 `flags` 版本以及 Hex、基本类型、哈希等字节数组工具
