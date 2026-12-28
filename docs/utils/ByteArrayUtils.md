# ByteArrayUtils 使用指南

> 文档索引：[工具目录](README.md) · [文档总览](../README.md)
>
> - 源码：`app/pandaLibrary/src/main/java/cn/panda/utils/library/ByteArray.kt`
> - 包名：`cn.panda.utils.library`
> - 类型：`object ByteArrayUtils`（Kotlin 单例对象）
> - 用途：在字节数组与基本类型、字符串、Hex、Base64 之间转换，并提供合并、截取、填充、恒定时间比较、MD5/SHA-256 哈希以及二进制字符串调试输出。

---

## 1. 概述与运行约定

`ByteArrayUtils` 是 Kotlin `object`，所有方法都是实例方法。源码中**没有任何 `@JvmStatic`**，因此 Java 必须通过 `ByteArrayUtils.INSTANCE` 调用。带默认参数的方法中，除 `slice` 外都标注了 **`@JvmOverloads`**；`slice` 没有标注，Java 调用时必须传齐 3 个参数。

### 1.1 依赖

| 依赖 | 使用位置 |
|---|---|
| `android.util.Base64` | `bytesToBase64`、`base64ToBytes` 及其默认标志 `Base64.NO_WRAP` |
| `java.nio.ByteBuffer` | `intToBytes`、`bytesToInt`、`longToBytes`、`bytesToLong`、`shortToBytes`、`bytesToShort` |
| `java.nio.charset.Charset`、`java.nio.charset.StandardCharsets` | `stringToBytes`、`bytesToString` 的字符集参数与 `UTF_8` 默认值 |
| `java.security.MessageDigest` | `md5`、`sha256` |

Base64 相关方法依赖 Android 框架的 `android.util.Base64`；其余方法只依赖 JDK/Kotlin 标准库，可在纯 JVM 中运行。

### 1.2 线程、空值与异常约定

| 主题 | 行为 |
|---|---|
| 线程 | 工具无共享可变状态；每次调用使用局部 `ByteBuffer`、局部数组，`md5`/`sha256` 每次新建 `MessageDigest`。可并发调用，不创建线程，也不做异步调度；大数组处理由调用线程同步执行。 |
| 空值 | 源码中所有参数都是非空 Kotlin 类型（`String`、`ByteArray`、`Charset` 等），没有显式 `null` 检查或空值返回逻辑。Java 传入 `null` 时会在 Kotlin 参数空检查或解引用处抛出 `NullPointerException`。 |
| 可空返回 | 仅 `base64ToBytes`（解码失败返回 `null`）以及 `md5`、`sha256`（发生异常时返回 `null`）返回可空类型；其余方法返回非空 `String`、`ByteArray`、数值或 `Boolean`。 |
| 基本类型解码 | `bytesToInt`/`bytesToLong`/`bytesToShort` 不校验长度：字节不足时 `ByteBuffer` 抛出 `BufferUnderflowException`；字节多余时只读取开头 4/8/2 字节，忽略剩余部分。 |
| Hex 解码 | `hexToBytes` 遇到非法十六进制字符抛出 `NumberFormatException`；奇数长度**不会抛异常**，末尾半字节被静默丢弃。 |
| `slice` 越界 | 捕获 `IndexOutOfBoundsException` 并返回空数组；但 `length < -1`，或 `length == -1` 且 `startIndex > bytes.size` 时底层抛出 `IllegalArgumentException`，不会被捕获。 |
| Java 调用 | 全部经 `ByteArrayUtils.INSTANCE`；`@JvmOverloads` 仅用于 `stringToBytes`、`bytesToString`、`bytesToBase64`、`base64ToBytes`、`pad`。`concat` 为可变参数；`slice` 无 Java 重载。 |

### 1.3 Java 可见签名

```java
// 所有方法均通过 ByteArrayUtils.INSTANCE 调用
byte[] intToBytes(int value);
int bytesToInt(byte[] bytes);
byte[] longToBytes(long value);
long bytesToLong(byte[] bytes);
byte[] shortToBytes(short value);
short bytesToShort(byte[] bytes);

byte[] stringToBytes(String text);                    // @JvmOverloads
byte[] stringToBytes(String text, Charset charset);   // 默认 UTF-8
String bytesToString(byte[] bytes);                   // @JvmOverloads
String bytesToString(byte[] bytes, Charset charset);  // 默认 UTF-8

String bytesToHex(byte[] bytes);
byte[] hexToBytes(String hex);

String bytesToBase64(byte[] bytes);                   // @JvmOverloads，默认 NO_WRAP
String bytesToBase64(byte[] bytes, int flags);
byte[] base64ToBytes(String base64);                  // @JvmOverloads，默认 NO_WRAP
byte[] base64ToBytes(String base64, int flags);       // 解码失败返回 null

byte[] concat(byte[]... arrays);
byte[] slice(byte[] bytes, int startIndex, int length); // 没有 @JvmOverloads，无重载，必须传 3 个参数
byte[] pad(byte[] bytes, int targetLength);             // @JvmOverloads，默认填充 0x00
byte[] pad(byte[] bytes, int targetLength, byte padByte);

boolean constantTimeEquals(byte[] a, byte[] b);
byte[] md5(byte[] bytes);                             // 失败返回 null
byte[] sha256(byte[] bytes);                          // 失败返回 null
String bytesToBinaryString(byte[] bytes);
```

---

## 2. 转换关系图

```mermaid
flowchart LR
    BA["ByteArray"] <-->|"int/long/shortToBytes 与 bytesToInt/Long/Short（大端）"| P["Int / Long / Short"]
    BA <-->|"stringToBytes / bytesToString（Charset）"| S["String"]
    BA -->|"bytesToHex（大写）"| H["Hex 字符串"]
    H -->|"hexToBytes（忽略大小写）"| BA
    BA <-->|"bytesToBase64 / base64ToBytes（flags）"| B64["Base64 字符串"]
    BA -->|"bytesToBinaryString"| BIN["8 位二进制字符串"]
    BA -->|"concat / slice / pad / constantTimeEquals"| BA
    BA -->|"md5 / sha256"| HASH["摘要字节（16 / 32 字节）"]
```

---

## 3. API 一览

下表按源码顺序列出，方法均位于 `object ByteArrayUtils` 中，Java 调用需加 `ByteArrayUtils.INSTANCE.` 前缀。

| 方法签名（Kotlin） | 返回值 | 说明 |
|---|---|---|
| `intToBytes(value: Int): ByteArray` | `ByteArray`（4 字节） | 大端序写入 `Int`。 |
| `bytesToInt(bytes: ByteArray): Int` | `Int` | 按大端序读取开头 4 字节；不足 4 字节抛 `BufferUnderflowException`。 |
| `longToBytes(value: Long): ByteArray` | `ByteArray`（8 字节） | 大端序写入 `Long`。 |
| `bytesToLong(bytes: ByteArray): Long` | `Long` | 按大端序读取开头 8 字节；不足 8 字节抛 `BufferUnderflowException`。 |
| `shortToBytes(value: Short): ByteArray` | `ByteArray`（2 字节） | 大端序写入 `Short`。 |
| `bytesToShort(bytes: ByteArray): Short` | `Short` | 按大端序读取开头 2 字节；不足 2 字节抛 `BufferUnderflowException`。 |
| `stringToBytes(text: String, charset: Charset = StandardCharsets.UTF_8): ByteArray` | `ByteArray` | 按指定字符集编码字符串，默认 UTF-8。`@JvmOverloads`。 |
| `bytesToString(bytes: ByteArray, charset: Charset = StandardCharsets.UTF_8): String` | `String` | 按指定字符集解码字节数组，默认 UTF-8。`@JvmOverloads`。 |
| `bytesToHex(bytes: ByteArray): String` | `String` | 转为**大写**十六进制字符串，每字节 2 个字符，无前缀和分隔符。 |
| `hexToBytes(hex: String): ByteArray` | `ByteArray` | 十六进制字符串转字节数组；支持大小写，会删除所有 `0x`/`0X` 与正则 `\s` 空白；非法字符抛 `NumberFormatException`。 |
| `bytesToBase64(bytes: ByteArray, flags: Int = Base64.NO_WRAP): String` | `String` | 使用 Android Base64 编码；`flags` 为原始 `Int` 位掩码，可组合。`@JvmOverloads`。 |
| `base64ToBytes(base64: String, flags: Int = Base64.NO_WRAP): ByteArray?` | `ByteArray?` | 使用 Android Base64 解码；捕获 `IllegalArgumentException` 并返回 `null`。`@JvmOverloads`。 |
| `concat(vararg arrays: ByteArray): ByteArray` | `ByteArray` | 按顺序合并多个字节数组，返回新数组；无参数时返回空数组。 |
| `slice(bytes: ByteArray, startIndex: Int, length: Int = -1): ByteArray` | `ByteArray` | 截取片段并返回新数组；`length == -1` 表示截到末尾。**无 `@JvmOverloads`**，Java 必须传 3 个参数。 |
| `pad(bytes: ByteArray, targetLength: Int, padByte: Byte = 0x00): ByteArray` | `ByteArray` | 长度不足时在末尾填充到 `targetLength`；已足够长时直接返回原数组引用。`@JvmOverloads`。 |
| `constantTimeEquals(a: ByteArray, b: ByteArray): Boolean` | `Boolean` | 恒定时间比较（长度不同时立即返回 `false`；长度相同时逐字节异或累加，不提前退出）。 |
| `md5(bytes: ByteArray): ByteArray?` | `ByteArray?`（16 字节） | 计算 MD5 原始摘要；异常时返回 `null`。 |
| `sha256(bytes: ByteArray): ByteArray?` | `ByteArray?`（32 字节） | 计算 SHA-256 原始摘要；异常时返回 `null`。 |
| `bytesToBinaryString(bytes: ByteArray): String` | `String` | 每个字节转为 8 位二进制，字节间用单个空格分隔；主要用于调试。 |

---

## 4. 基本类型与字节数组（大端序）

6 个方法都通过 `java.nio.ByteBuffer` 实现：

- `ByteBuffer.allocate(n).putXxx(value).array()`：默认字节序为**大端（BIG_ENDIAN）**，源码没有显式调用 `order()`。
- `ByteBuffer.wrap(bytes).xxx`：同样使用默认大端序。

| 调用 | 返回字节（十六进制） |
|---|---|
| `intToBytes(0x01020304)` | `01 02 03 04` |
| `longToBytes(0x0102030405060708L)` | `01 02 03 04 05 06 07 08` |
| `shortToBytes(0x0102)` | `01 02` |

解码行为与边界：

| 场景 | 行为 |
|---|---|
| 输入长度恰好 | 正常解码。 |
| 输入长度不足 | `ByteBuffer.wrap(bytes).int/long/short` 抛出 `BufferUnderflowException`（运行时异常，源码未捕获、未转换为默认值）。 |
| 输入长度多余 | 只读取开头 4/8/2 字节；剩余字节被忽略，不报错。 |
| 空数组 | 抛出 `BufferUnderflowException`。 |
| 字节序 | 固定为大端，不提供小端参数；读取小端协议数据需自行反转字节或使用 `ByteBuffer.order(ByteOrder.LITTLE_ENDIAN)`。 |

```kotlin
val intBytes = ByteArrayUtils.intToBytes(0x01020304) // [01, 02, 03, 04]
val value = ByteArrayUtils.bytesToInt(intBytes)      // 0x01020304
val shortBytes = ByteArrayUtils.shortToBytes(0x0102) // [01, 02]
```

```java
byte[] intBytes = ByteArrayUtils.INSTANCE.intToBytes(0x01020304);
int value = ByteArrayUtils.INSTANCE.bytesToInt(intBytes);
byte[] shortBytes = ByteArrayUtils.INSTANCE.shortToBytes((short) 0x0102);
```

---

## 5. 字符串转换

- `stringToBytes(text, charset = UTF_8)`：`text.toByteArray(charset)`。默认字符集是常量 `StandardCharsets.UTF_8`，不是平台默认字符集。
- `bytesToString(bytes, charset = UTF_8)`：`String(bytes, charset)`。默认 UTF-8；非法字节序列按该字符集的替换规则处理（UTF-8 下使用替换字符），**不抛异常**。
- 两者都带 `@JvmOverloads`，Java 有 `(String)` / `(String, Charset)` 与 `(byte[])` / `(byte[], Charset)` 两组重载。
- 源码不添加或移除 BOM；需要 GBK 等其他字符集时显式传入 `Charset`，且编码与解码必须使用相同字符集。
- `text`、`bytes`、`charset` 均为非空参数。

```kotlin
val utf8 = ByteArrayUtils.stringToBytes("Panda")                          // UTF-8
val gbk = ByteArrayUtils.stringToBytes("Panda", Charset.forName("GBK"))  // 指定字符集
val text = ByteArrayUtils.bytesToString(gbk, Charset.forName("GBK"))
```

```java
byte[] utf8 = ByteArrayUtils.INSTANCE.stringToBytes("Panda");                         // UTF-8
byte[] gbk = ByteArrayUtils.INSTANCE.stringToBytes("Panda", Charset.forName("GBK"));
String text = ByteArrayUtils.INSTANCE.bytesToString(gbk, Charset.forName("GBK"));
```

---

## 6. Hex 转换

### 6.1 `bytesToHex`

- 使用固定字符表 `"0123456789ABCDEF"`，输出**大写**十六进制。
- 每字节转为 2 个字符；`bytes[j].toInt() and 0xFF` 按无符号值处理，负数字节不会产生 `-` 或多余符号。
- 无 `0x` 前缀、无空格或其他分隔符；输出长度为 `bytes.size * 2`。
- 空数组返回 `""`。

```kotlin
ByteArrayUtils.bytesToHex(byteArrayOf(0x00, 0x0F, 0xFF.toByte())) // "000FFF"
```

### 6.2 `hexToBytes`

源码先清理输入，再按每 2 个字符一组解析：

```kotlin
val cleanHex = hex.replace("0x", "", ignoreCase = true).replace("\\s".toRegex(), "")
```

需要特别注意的实际行为：

| 输入/场景 | 实际行为 |
|---|---|
| 大小写 | 解析使用 `substring(...).toInt(16)`，`a-f` 与 `A-F` 均接受，输出为对应的字节。 |
| `0x` 前缀 | `replace("0x", "", ignoreCase = true)` 会删除字符串中**所有** `0x`/`0X` 子串，而不仅是开头的前缀。例如 `"0xA1 0xB2"` 正常得到 `A1 B2`；`"a0xb"` 也会被清理为 `"ab"` → `0xAB`。 |
| 空白 | 删除 Java 正则 `\s` 匹配的所有空白字符（如空格、制表符、换行）。其他 Unicode 空白不在 `\s` 范围内，会导致解析失败。 |
| 空输入 | `""` 或清理后为空（如 `"0x"`）返回空字节数组。 |
| 奇数长度 | **不抛异常**。按 `len / 2` 分配数组，最后一个落单的十六进制字符被忽略。例如 `"ABC"` → `[0xAB]`，`"F"` → 空数组。 |
| 非法字符 | 单字符 `toInt(16)` 抛出 `NumberFormatException`（未被捕获，向上抛出）。例如 `"GG"`、`"A1-B2"`。 |
| 性能 | 每次调用都会构造 `Regex` 并对每个半字节执行 `substring` + `toInt(16)`；大字符串解析较慢，适合配置、密钥、摘要等小数据。 |

```kotlin
val bytes = ByteArrayUtils.hexToBytes("0xA1 0xB2")
val hex = ByteArrayUtils.bytesToHex(bytes) // "A1B2"
```

```java
byte[] bytes = ByteArrayUtils.INSTANCE.hexToBytes("0xA1 0xB2");
String hex = ByteArrayUtils.INSTANCE.bytesToHex(bytes); // "A1B2"
```

---

## 7. Base64 转换

与 [`Base64Utils`](Base64Utils.md) 的 `Base64Mode` 枚举不同，这里直接接收 `android.util.Base64` 的原始 `Int` flags，因此**可以按位组合多个标志**。

| 标志（`android.util.Base64`） | 数值 | 说明 |
|---|---|---|
| `Base64.DEFAULT` | `0` | 默认标志。 |
| `Base64.NO_PADDING` | `1` | 不输出末尾的 `=` 填充。 |
| `Base64.NO_WRAP` | `2` | 不插入换行；本工具两个方法的默认值。 |
| `Base64.CRLF` | `4` | 编码换行使用 CRLF（在允许换行的编码中）。 |
| `Base64.URL_SAFE` | `8` | 使用 `-` 和 `_` 代替 `+` 和 `/`。 |
| `Base64.NO_CLOSE` | `16` | 流式编码用标志；本工具调用 `encodeToString`/`decode`，无需设置。 |

### 7.1 `bytesToBase64`

- 调用 `Base64.encodeToString(bytes, flags)`；返回非空字符串。
- 默认 `flags = Base64.NO_WRAP`，输出无换行；空字节数组返回 `""`（Android 编码结果）。
- `@JvmOverloads`：Java 重载为 `(byte[])` 和 `(byte[], int)`。
- 组合示例：`Base64.URL_SAFE or Base64.NO_WRAP`（Kotlin） / `Base64.URL_SAFE | Base64.NO_WRAP`（Java）。

### 7.2 `base64ToBytes`

- 调用 `Base64.decode(base64, flags)`，外层捕获 `IllegalArgumentException`，捕获后返回 `null`。
- 默认 `flags = Base64.NO_WRAP`；`@JvmOverloads`：Java 重载为 `(String)` 和 `(String, int)`。
- 失败的典型原因：非法 Base64 字符、错误填充、编码与解码 flags 不一致（例如用 URL-safe 编码却用普通解码标志）。失败时返回 `null`，**不打印堆栈、不抛异常**。
- 只捕获 `IllegalArgumentException`；`base64` 声明为非空参数，Java 传入 `null` 不会被转为 `null` 返回值，而是触发空指针异常。
- 空字符串正常解码为空字节数组（非 `null`）。
- 与 `Base64Utils.base64ToByte` 的差异：后者解码失败直接抛 `IllegalArgumentException`，本方法返回 `null`。

```kotlin
val encoded = ByteArrayUtils.bytesToBase64("Panda".toByteArray()) // "UGFuZGE="
val decoded: ByteArray? = ByteArrayUtils.base64ToBytes(encoded)   // ByteArray?，"Panda"

val flags = Base64.URL_SAFE or Base64.NO_WRAP
val urlSafe = ByteArrayUtils.bytesToBase64(byteArrayOf(1, 2, 3), flags)
val raw: ByteArray? = ByteArrayUtils.base64ToBytes(urlSafe, flags)
```

```java
String encoded = ByteArrayUtils.INSTANCE.bytesToBase64("Panda".getBytes(StandardCharsets.UTF_8));
byte[] decoded = ByteArrayUtils.INSTANCE.base64ToBytes(encoded); // 失败时返回 null

int flags = Base64.URL_SAFE | Base64.NO_WRAP;
String urlSafe = ByteArrayUtils.INSTANCE.bytesToBase64(new byte[]{1, 2, 3}, flags);
byte[] raw = ByteArrayUtils.INSTANCE.base64ToBytes(urlSafe, flags); // 失败时返回 null
```

---

## 8. 数组操作

### 8.1 `concat`

- 签名：`concat(vararg arrays: ByteArray): ByteArray`；Java 直接作为可变参数 `concat(byte[]... arrays)` 调用。
- 计算所有数组长度之和，分配一个新数组，然后按参数顺序逐个 `copyInto`。
- 不修改输入数组；即使只传一个数组，也返回新数组。
- 不传参数时返回空数组；传空数组参数时结果仍为空数组。
- 参数元素为非空类型，Java 在可变参数中传入 `null` 元素会在读取 `size` 时触发空指针异常。
- 时间复杂度 O(总字节数)，一次分配；在循环中反复合并请改用 `ByteArrayOutputStream` 或预估总长度后一次分配，避免多次复制。

```kotlin
val merged = ByteArrayUtils.concat(byteArrayOf(1, 2), byteArrayOf(3), byteArrayOf(4, 5))
// [1, 2, 3, 4, 5]
```

```java
byte[] merged = ByteArrayUtils.INSTANCE.concat(new byte[]{1, 2}, new byte[]{3}, new byte[]{4, 5});
```

### 8.2 `slice`

- 签名：`slice(bytes: ByteArray, startIndex: Int, length: Int = -1): ByteArray`。
- **没有 `@JvmOverloads`**：Kotlin 可以省略 `length`（默认 `-1`），Java 必须写成 `slice(bytes, startIndex, length)`，不存在 2 参数重载。
- 返回新数组（`copyOfRange`），不修改原数组；空切片返回空数组。
- 实际长度计算：`length == -1` 时取 `bytes.size - startIndex`，否则取传入的 `length`。

| 场景 | 实际行为 |
|---|---|
| `startIndex` 在 `0..bytes.size`，`length == -1` | 从 `startIndex` 截取到末尾；`startIndex == bytes.size` 时返回空数组。 |
| `length >= 0` 且 `startIndex + length <= bytes.size` | 返回长度为 `length` 的新数组；`length == 0` 返回空数组。 |
| 常见越界（如 `length` 超过剩余长度、常规负数起点、`startIndex` 超过末尾且 `length >= 0`） | `copyOfRange` 抛出的 `IndexOutOfBoundsException` 被捕获，返回空数组。 |
| `length < -1`（例如 `-2`） | 目标下标小于起始下标，`copyOfRange` 抛出 `IllegalArgumentException`；它不属于 `IndexOutOfBoundsException`，**不会被捕获，会向上抛出**。 |
| `length == -1` 且 `startIndex > bytes.size` | 同样因目标下标小于起始下标抛出 `IllegalArgumentException`，**未被捕获**。 |

安全用法：保证 `bytes` 非空、`startIndex in 0..bytes.size`、`length >= -1`，即可避免异常；其他情况不要依赖“越界必返回空数组”，因为上述两类会抛 `IllegalArgumentException`。

```kotlin
val bytes = byteArrayOf(10, 20, 30, 40, 50)
val tail = ByteArrayUtils.slice(bytes, 2)        // [30, 40, 50]，Kotlin 默认 length = -1
val part = ByteArrayUtils.slice(bytes, 1, 3)     // [20, 30, 40]
val empty = ByteArrayUtils.slice(bytes, 4, 10)   // 越界 -> 空数组
```

```java
byte[] bytes = new byte[]{10, 20, 30, 40, 50};
byte[] tail = ByteArrayUtils.INSTANCE.slice(bytes, 2, -1); // Java 必须传 length
byte[] part = ByteArrayUtils.INSTANCE.slice(bytes, 1, 3);
byte[] empty = ByteArrayUtils.INSTANCE.slice(bytes, 4, 10); // 越界 -> 空数组
```

### 8.3 `pad`

- 签名：`pad(bytes: ByteArray, targetLength: Int, padByte: Byte = 0x00): ByteArray`；`@JvmOverloads` 生成 Java 重载 `(byte[], int)` 和 `(byte[], int, byte)`。
- 若 `bytes.size >= targetLength`：直接返回**原数组引用**，不复制、不截断。
- 若 `bytes.size < targetLength`：返回新数组，内容为 `bytes` 后接 `targetLength - bytes.size` 个 `padByte`；不修改原数组。
- `targetLength <= 0` 或目标长度不大于当前长度时，同样直接返回原数组引用。
- `padByte` 是 `Byte`：Kotlin 中非 `0x00` 填充可写 `0xFF.toByte()`；Java 中写 `(byte) 0xFF`，否则编译不通过或传入错误值。
- 该方法只是简单字节填充；若用于分组密码等场景，不会自动写入 PKCS#7 填充长度字节，需要调用方自行处理。

```kotlin
val padded = ByteArrayUtils.pad(byteArrayOf(0x01, 0x02), 4)          // [01, 02, 00, 00]
val filled = ByteArrayUtils.pad(byteArrayOf(0x01), 3, 0xFF.toByte()) // [01, FF, FF]
val same = ByteArrayUtils.pad(padded, 4)                             // 返回 padded 本身
```

```java
byte[] padded = ByteArrayUtils.INSTANCE.pad(new byte[]{0x01, 0x02}, 4);           // [01, 02, 00, 00]
byte[] filled = ByteArrayUtils.INSTANCE.pad(new byte[]{0x01}, 3, (byte) 0xFF);   // [01, FF, FF]
```

---

## 9. 比较与哈希

### 9.1 `constantTimeEquals`

- 签名：`constantTimeEquals(a: ByteArray, b: ByteArray): Boolean`。
- 长度不同：立即返回 `false`（长度本身不被隐藏）。
- 长度相同：对所有字节执行 `result = result or (a[i] xor b[i])`，遍历完才以 `result == 0` 返回；内容比较过程**不会在首个不同字节处提前退出**。
- 用途：比较 MAC、HMAC、签名摘要、会话令牌、API 密钥摘要等秘密值，降低因提前返回导致的时序侧信道风险。
- 边界与说明：参数非空；长度为 0 的两个数组返回 `true`。长度差异仍会泄露长度信息，因此不要把秘密长度本身也当作机密。实现层面不提供跨 JVM/硬件的严格恒定时间保证，但避免了内容相关的分支和提前返回。
- 与之相对，`java.util.Arrays.equals` 在发现不同元素后会提前返回，不适合直接比较秘密值。

```kotlin
val expected = ByteArrayUtils.sha256(secretBytes)
val actual = ByteArrayUtils.sha256(receivedBytes)
val ok = expected != null && actual != null &&
    ByteArrayUtils.constantTimeEquals(expected, actual)
```

```java
byte[] expected = ByteArrayUtils.INSTANCE.sha256(secretBytes);
byte[] actual = ByteArrayUtils.INSTANCE.sha256(receivedBytes);
boolean ok = expected != null && actual != null
        && ByteArrayUtils.INSTANCE.constantTimeEquals(expected, actual);
```

### 9.2 `md5` / `sha256`

- 签名：`md5(bytes: ByteArray): ByteArray?`、`sha256(bytes: ByteArray): ByteArray?`。
- 每次调用通过 `MessageDigest.getInstance("MD5" / "SHA-256").digest(bytes)` 生成**原始摘要字节**：MD5 为 16 字节，SHA-256 为 32 字节。
- 返回的是原始字节，不是 Hex 字符串；展示为十六进制时使用 `bytesToHex(...)`，但注意返回值可空。
- 捕获所有 `Exception` 并返回 `null`（例如算法不可用时）；正常情况下标准 JDK/Android 均提供 MD5 与 SHA-256。
- 每次调用新建 `MessageDigest`，无共享状态，可并发调用。输入为空数组时计算的是空输入的摘要。
- 不添加盐、不做 HMAC、不进行字符集转换；输入字符串摘要需先明确字符集（如 `stringToBytes(text)` 默认 UTF-8）。

安全提示：

- **MD5 已不适用于安全用途**：存在已知碰撞攻击，不得用于数字签名、证书、口令存储或需要抗碰撞的完整性校验；仅可用于兼容旧格式或非安全场景的校验和。
- **SHA-256 是哈希不是加密，也不是口令哈希函数**：它不提供机密性；用于口令时应使用带盐的慢速 KDF（如 PBKDF2、bcrypt、scrypt、Argon2）；用于消息认证应使用 HMAC 等认证方案，而不是简单比较裸哈希。

```kotlin
val md5Hex = ByteArrayUtils.md5(utf8Bytes)?.let { ByteArrayUtils.bytesToHex(it) }
val sha256Hex = ByteArrayUtils.sha256(utf8Bytes)?.let { ByteArrayUtils.bytesToHex(it) }
```

```java
byte[] md5 = ByteArrayUtils.INSTANCE.md5(utf8Bytes);
String md5Hex = md5 == null ? null : ByteArrayUtils.INSTANCE.bytesToHex(md5);
byte[] sha256 = ByteArrayUtils.INSTANCE.sha256(utf8Bytes);
String sha256Hex = sha256 == null ? null : ByteArrayUtils.INSTANCE.bytesToHex(sha256);
```

---

## 10. `bytesToBinaryString`

- 将每个字节按无符号值（`and 0xFF`）格式化为 8 位二进制字符串，前导零补齐，字节之间用单个空格分隔。
- 输出长度：非空数组为 `8 * n + (n - 1)` 个字符；空数组返回 `""`。
- 主要用于调试查看位模式；实现中每个字节都调用一次 `String.format("%8s", ...)`，大数组性能较差，不适合生产路径或网络传输。

```kotlin
ByteArrayUtils.bytesToBinaryString(byteArrayOf(0x00, 0x0A, 0xFF.toByte()))
// "00000000 00001010 11111111"
```

```java
String bits = ByteArrayUtils.INSTANCE.bytesToBinaryString(new byte[]{0x00, 0x0A, (byte) 0xFF});
// "00000000 00001010 11111111"
```

---

## 11. Kotlin 调用示例

```kotlin
import android.util.Base64
import cn.panda.utils.library.ByteArrayUtils
import java.nio.charset.Charset

// 基本类型：大端
val intBytes = ByteArrayUtils.intToBytes(0x01020304) // [01, 02, 03, 04]
val value = ByteArrayUtils.bytesToInt(intBytes)
val longBytes = ByteArrayUtils.longToBytes(1L)
val shortBytes = ByteArrayUtils.shortToBytes(0x0102)

// 字符串：默认 UTF-8
val utf8 = ByteArrayUtils.stringToBytes("Panda")
val gbk = ByteArrayUtils.stringToBytes("Panda", Charset.forName("GBK"))
val text = ByteArrayUtils.bytesToString(utf8)

// Hex
val hex = ByteArrayUtils.bytesToHex(byteArrayOf(0xA1.toByte(), 0xB2.toByte())) // "A1B2"
val fromHex = ByteArrayUtils.hexToBytes("0xA1 0xB2")

// Base64：可组合 flags，默认 NO_WRAP
val b64 = ByteArrayUtils.bytesToBase64(utf8)
val flags = Base64.URL_SAFE or Base64.NO_WRAP
val b64Url = ByteArrayUtils.bytesToBase64(utf8, flags)
val raw: ByteArray? = ByteArrayUtils.base64ToBytes(b64Url, flags)

// 数组操作：concat、slice、pad
val merged = ByteArrayUtils.concat(byteArrayOf(1, 2), byteArrayOf(3))
val tail = ByteArrayUtils.slice(merged, 1)             // Kotlin 可省略 length，默认 -1
val aligned = ByteArrayUtils.pad(tail, 8)              // 末尾补 0x00 到 8 字节
val filled = ByteArrayUtils.pad(tail, 8, 0xFF.toByte())

// 比较与哈希
val equal = ByteArrayUtils.constantTimeEquals(merged, byteArrayOf(1, 2, 3))
val md5: ByteArray? = ByteArrayUtils.md5(utf8)         // 16 字节
val sha256: ByteArray? = ByteArrayUtils.sha256(utf8)   // 32 字节

// 调试输出
val bits = ByteArrayUtils.bytesToBinaryString(byteArrayOf(0x0A)) // "00001010"
```

## 12. Java 调用示例

```java
import android.util.Base64;
import cn.panda.utils.library.ByteArrayUtils;
import java.nio.charset.Charset;

// 注意：ByteArrayUtils 是 Kotlin object 且没有 @JvmStatic，必须通过 INSTANCE 调用

// 基本类型：大端
byte[] intBytes = ByteArrayUtils.INSTANCE.intToBytes(0x01020304); // 01 02 03 04
int value = ByteArrayUtils.INSTANCE.bytesToInt(intBytes);
byte[] longBytes = ByteArrayUtils.INSTANCE.longToBytes(1L);
byte[] shortBytes = ByteArrayUtils.INSTANCE.shortToBytes((short) 0x0102);

// 字符串：默认 UTF-8（@JvmOverloads 提供单参数重载）
byte[] utf8 = ByteArrayUtils.INSTANCE.stringToBytes("Panda");
byte[] gbk = ByteArrayUtils.INSTANCE.stringToBytes("Panda", Charset.forName("GBK"));
String text = ByteArrayUtils.INSTANCE.bytesToString(utf8);

// Hex
String hex = ByteArrayUtils.INSTANCE.bytesToHex(new byte[]{(byte) 0xA1, (byte) 0xB2}); // "A1B2"
byte[] fromHex = ByteArrayUtils.INSTANCE.hexToBytes("0xA1 0xB2");

// Base64：默认 NO_WRAP；可组合 flags
String b64 = ByteArrayUtils.INSTANCE.bytesToBase64(utf8);
int flags = Base64.URL_SAFE | Base64.NO_WRAP;
String b64Url = ByteArrayUtils.INSTANCE.bytesToBase64(utf8, flags);
byte[] raw = ByteArrayUtils.INSTANCE.base64ToBytes(b64Url, flags); // 失败返回 null

// 数组操作
byte[] merged = ByteArrayUtils.INSTANCE.concat(new byte[]{1, 2}, new byte[]{3});
byte[] tail = ByteArrayUtils.INSTANCE.slice(merged, 1, -1); // 无 @JvmOverloads，必须传 3 个参数
byte[] aligned = ByteArrayUtils.INSTANCE.pad(tail, 8);     // 默认填充 0x00
byte[] filled = ByteArrayUtils.INSTANCE.pad(tail, 8, (byte) 0xFF); // 非零填充需转换为 byte

// 比较与哈希
boolean equal = ByteArrayUtils.INSTANCE.constantTimeEquals(merged, new byte[]{1, 2, 3});
byte[] md5 = ByteArrayUtils.INSTANCE.md5(utf8);            // 16 字节，可能为 null
byte[] sha256 = ByteArrayUtils.INSTANCE.sha256(utf8);     // 32 字节，可能为 null

// 调试输出
String bits = ByteArrayUtils.INSTANCE.bytesToBinaryString(new byte[]{0x0A}); // "00001010"
```

---

## 13. 边界条件、性能与安全速查

| 主题 | 要点 |
|---|---|
| 基本类型解码 | 大端序；不足 4/8/2 字节抛 `BufferUnderflowException`；多出的字节被忽略。 |
| `hexToBytes` | 输入忽略大小写（与 `bytesToHex` 的大写输出配套）；所有 `0x`/`0X` 子串和 `\s` 空白都会被移除；奇数长度静默丢弃末尾半字节；非法字符抛 `NumberFormatException`。 |
| `hexToBytes` 性能 | 每次调用创建正则并逐半字节 `substring` + `toInt(16)`，大输入较慢；输入格式应保持规整。 |
| `slice` | 无 Java 重载；常规越界返回空数组，但 `length < -1` 或 `length == -1 && startIndex > bytes.size` 抛 `IllegalArgumentException`。 |
| `pad` | 已足够长时返回原数组引用（不是副本）；非零填充需 `Byte` / 显式强转。 |
| `base64ToBytes` | 失败返回 `null`（只捕获 `IllegalArgumentException`）；flags 默认 `NO_WRAP`，可与 `URL_SAFE` 等按位组合；与 `Base64Utils.base64ToByte`（失败抛异常）不同。 |
| `constantTimeEquals` | 长度不等立即返回 `false`；长度相同时内容比较不提前退出。适合校验秘密值，但长度本身仍可见；不构成跨平台的严格恒定时间保证。 |
| `md5` / `sha256` | 返回原始摘要或 `null`；MD5 不可用于安全目的；SHA-256 不适合直接作为口令哈希；需要认证时使用 HMAC 等方案。 |
| `concat` | 一次分配并按顺序复制；高频拼接优先使用 `ByteArrayOutputStream` 等方案。 |
| `bytesToBinaryString` | 仅用于调试，逐字节 `String.format` 性能较差。 |
| 通用安全 | Hex、Base64 都是编码不是加密；哈希不是加密；不要将包含敏感数据的字节数组长期留在日志或异常信息中。 |

---

## 14. 相关文档

- [工具目录](README.md)
- [文档总览](../README.md)
- [Base64Utils 使用指南](Base64Utils.md) —— 以 `Base64Mode` 枚举封装的文件、Bitmap、字符串 Base64 工具
