# HashUtils 使用指南

> 文档入口：[基础工具目录](README.md) ｜ [文档中心](../README.md)
>
> - 源码：`app/pandaLibrary/src/main/java/cn/panda/utils/library/HashUtils.kt`
> - 包名：`cn.panda.utils.library`
> - 类型：`object HashUtils`（Kotlin 单例，公开方法均标注 `@JvmStatic`）
> - 用途：计算字节数组、字符串、文件、输入流的哈希摘要，并支持十六进制校验

---

## 1. 能力概览

- 支持算法：`MD5`、`SHA1`、`SHA256`（默认）、`SHA384`、`SHA512`。
- 支持输入：`ByteArray`、`String`（可指定字符集，默认 UTF-8）、`File`、`InputStream`。
- 输出格式：`hashHex` 系列统一返回**小写十六进制**字符串；`digest` 返回原始摘要字节。
- 校验：`verify` 系列比较哈希值，忽略大小写和首尾空白，并使用常量时间比较。
- 线程安全：每次调用都会创建独立的 `MessageDigest`，可作为无状态工具类并发使用。
- 资源约定：`File` 方法内部自动关闭文件流；`InputStream` 方法**不关闭**传入的流，由调用方负责关闭。

> 安全提示：MD5 / SHA-1 仅适合文件校验、缓存键或兼容旧系统，不应作为密码存储或签名等安全场景的哈希算法；安全场景请使用 SHA-256 及以上。

---

## 2. 快速开始

### 2.1 Kotlin

```kotlin
import cn.panda.utils.library.HashUtils
import java.io.File

val md5 = HashUtils.md5("hello")
val sha256 = HashUtils.sha256("hello panda")
val fileHash = HashUtils.sha256(File("/sdcard/Download/demo.zip"))

val custom = HashUtils.hashHex(
    text = "hello",
    algorithm = HashUtils.Algorithm.SHA512
)
val digestBytes = HashUtils.digest("hello".toByteArray())

val ok = fileHash != null && HashUtils.verify(
    file = File("/sdcard/Download/demo.zip"),
    expectedHex = fileHash
)
```

### 2.2 Java

```java
import cn.panda.utils.library.HashUtils;
import java.io.File;

String md5 = HashUtils.md5("hello");
String sha256 = HashUtils.sha256("hello panda");
String fileHash = HashUtils.sha256(new File("/sdcard/Download/demo.zip"));
byte[] digest = HashUtils.digest("hello".getBytes());
boolean ok = HashUtils.verify("hello panda", sha256);
```

---

## 3. 算法枚举

```kotlin
enum class Algorithm(val jcaName: String) {
    MD5("MD5"),
    SHA1("SHA-1"),
    SHA256("SHA-256"),
    SHA384("SHA-384"),
    SHA512("SHA-512")
}
```

| 枚举值 | JCA 名称 | 十六进制长度 | 原始摘要长度 |
|---|---|---|---|
| `Algorithm.MD5` | `MD5` | 32 | 16 字节 |
| `Algorithm.SHA1` | `SHA-1` | 40 | 20 字节 |
| `Algorithm.SHA256` | `SHA-256` | 64 | 32 字节 |
| `Algorithm.SHA384` | `SHA-384` | 96 | 48 字节 |
| `Algorithm.SHA512` | `SHA-512` | 128 | 64 字节 |

---

## 4. API 一览

### 4.1 通用方法

| 签名（Kotlin） | 返回值 | 说明 |
|---|---|---|
| `digest(data: ByteArray, algorithm: Algorithm = SHA256): ByteArray` | 原始摘要字节 | 计算字节数组摘要 |
| `hashHex(data: ByteArray, algorithm: Algorithm = SHA256): String` | 小写十六进制 | 计算字节数组哈希 |
| `hashHex(text: String, algorithm: Algorithm = SHA256, charset: Charset = UTF_8): String` | 小写十六进制 | 计算字符串哈希 |
| `hashHex(file: File, algorithm: Algorithm = SHA256): String?` | 小写十六进制 / `null` | 流式读取文件计算哈希，失败返回 `null` |
| `hashHex(input: InputStream, algorithm: Algorithm = SHA256): String?` | 小写十六进制 / `null` | 流式读取输入流；不关闭输入流，读取失败返回 `null` |
| `verify(data: ByteArray, expectedHex: String, algorithm: Algorithm = SHA256): Boolean` | `Boolean` | 校验字节数组哈希 |
| `verify(text: String, expectedHex: String, algorithm: Algorithm = SHA256, charset: Charset = UTF_8): Boolean` | `Boolean` | 校验字符串哈希 |
| `verify(file: File, expectedHex: String, algorithm: Algorithm = SHA256): Boolean` | `Boolean` | 校验文件哈希 |

所有带默认参数的方法均标注 `@JvmOverloads`，Java 可直接使用省略默认参数的重载。

### 4.2 常用算法便捷方法

以下方法均提供 `ByteArray`、`String`、`File` 三个重载；`File` 重载在读取失败时返回 `null`。

| 方法 | 说明 |
|---|---|
| `md5(...)` | 使用 MD5 计算小写十六进制哈希 |
| `sha1(...)` | 使用 SHA-1 计算小写十六进制哈希 |
| `sha256(...)` | 使用 SHA-256 计算小写十六进制哈希 |
| `sha384(...)` | 使用 SHA-384 计算小写十六进制哈希 |
| `sha512(...)` | 使用 SHA-512 计算小写十六进制哈希 |

示例：

```kotlin
HashUtils.md5(byteArray)
HashUtils.sha1("text")
HashUtils.sha512(file)
```

---

## 5. 使用细节

- **字符串编码**：`hashHex(text)` 与 `verify(text, ...)` 默认使用 UTF-8，与其他工具类保持一致。如需其他编码，请显式传入 `Charset`，或先调用 `text.toByteArray(charset)` 再使用字节数组重载。
- **文件与流**：内部按 8 KB 缓冲区流式读取，不会将整个文件载入内存；适合大文件。校验失败或文件不存在时 `verify(file, ...)` 返回 `false`。
- **输入流所有权**：`hashHex(inputStream)` 只读取当前流位置到末尾，不会关闭流。典型用法：

```kotlin
FileInputStream(file).use { input ->
    val hash = HashUtils.hashHex(input)
}
```

- **十六进制校验**：`verify` 会去除期望值的首尾空白并忽略大小写，使用常量时间比较；期望值为空或长度不匹配时返回 `false`。
- **主线程**：文件与输入流计算涉及 IO，建议在后台线程调用。

---

## 6. 与现有工具的关系

- `StringUtils.md5/sha1/sha256`：仅面向字符串的便捷方法，新代码需要更多算法、文件/流或校验能力时优先使用 `HashUtils`。
- `FileUtils.getMD5/getSHA1/getSHA256`：面向文件的旧接口，`HashUtils` 新增了 SHA-384/SHA-512、字符串/流、原始摘要与校验能力。
- `ByteArrayUtils.md5/sha256`：返回原始摘要字节且失败时返回 `null`，`HashUtils.digest` 返回原始摘要、`hashHex` 返回十六进制。

返回 [基础工具目录](README.md)。
