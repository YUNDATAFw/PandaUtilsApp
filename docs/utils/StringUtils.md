# StringUtils 字符串工具类

> 源码：`app/pandaLibrary/src/main/java/cn/panda/utils/library/StringUtils.kt`
> 包名：`cn.panda.utils.library`
> 形态：Kotlin `class StringUtils` + `companion object`
> 依赖：`android.util.Base64`、`org.json`（Android 内置）
> 关联文档：[UrlBuilder.md](UrlBuilder.md) · [Utils 文档索引](README.md) · [文档索引](../README.md)

---

## 1. 概览与调用方式

### 1.1 结构、`@JvmStatic` 与 Java 调用

`StringUtils` 是一个无状态的 Kotlin 工具类：类本身只有一个 `companion object`，**全部 169 个公开方法都定义在 `companion object` 中，并且逐一标注了 `@JvmStatic`**（源码中共 169 个 `@JvmStatic`，唯一没有标注的是私有方法 `hash`）。因此：

- **Kotlin**：直接通过类名调用，例如 `StringUtils.isEmpty(str)`（也可写 `StringUtils.Companion.isEmpty(str)`）。
- **Java**：直接通过类名静态调用，例如 `StringUtils.isEmpty(str)`；不需要写成 `StringUtils.Companion.isEmpty(str)`。
- 类本身没有把构造器设为 `private`（编译产物中存在公开无参构造器 `StringUtils()`），但它是纯工具类，**不应实例化**。

> **Java 默认参数提醒**：源码使用 Kotlin 默认参数，但**没有使用 `@JvmOverloads`**。所以 Kotlin 中可以省略带默认值的参数，Java 中**必须传入全部参数**，不存在少参数的重载。例如：
>
> ```java
> StringUtils.defaultIfNull(str, "unknown");          // 不能只传 1 个参数
> StringUtils.substring(str, 1, null);                // 没有 substring(str, 1)
> StringUtils.split(str, ",");                        // 没有 split(str)
> StringUtils.join(list, ",");                        // 没有 join(list)
> StringUtils.toInt(str, 0);                          // 没有 toInt(str)
> ```
>
> 同样地，`StringUtils.toDate(str, "yyyy-MM-dd")`、`StringUtils.formatMoney(amount, 2)`、`StringUtils.using` 等带默认值的方法在 Java 中都必须写全参数。Java 调用 `join` 时可根据实参选择 `join(List<?>, String)` 或 `join(Object[], String)` 重载。

源码中 `DiffType` / `DiffResult` 定义在 `companion object` 内部，编译后的 JVM 类名为 `StringUtils$Companion$DiffType` 和 `StringUtils$Companion$DiffResult`。Java 中如需显式引用类型，可这样导入：

```java
import cn.panda.utils.library.StringUtils;
import cn.panda.utils.library.StringUtils.Companion.DiffResult;
import cn.panda.utils.library.StringUtils.Companion.DiffType;
```

### 1.2 Kotlin 与 Java 示例

```kotlin
import cn.panda.utils.library.StringUtils

val name = StringUtils.defaultIfBlank(input, "匿名")
val phone = StringUtils.maskMobile("13800138000")       // "138****8000"
val ok = StringUtils.isEmail("user@example.com")        // true
val url = StringUtils.template("https://{host}/{path}", mapOf("host" to "a.com", "path" to "x"))
val parts = StringUtils.split("a, b, ,c", ",")          // [a, b, c]
val md5 = StringUtils.md5("hello")                      // "5d41402abc4b2a76b9719d911017c592"
```

```java
import cn.panda.utils.library.StringUtils;
import java.util.Arrays;
import java.util.List;

String name = StringUtils.defaultIfBlank(input, "匿名");
String phone = StringUtils.maskMobile("13800138000");   // "138****8000"
boolean ok = StringUtils.isEmail("user@example.com");   // true
String url = StringUtils.template(
        "https://{host}/{path}",
        java.util.Map.of("host", "a.com", "path", "x"));
List<String> parts = StringUtils.split("a, b, ,c", ","); // [a, b, c]
String md5 = StringUtils.md5("hello");                   // "5d41402abc4b2a76b9719d911017c592"
String joined = StringUtils.join(Arrays.asList("a", null, "b"), ","); // "a,b"
```

### 1.3 线程安全与状态

- **无状态、线程安全**：`StringUtils` 没有可变的静态字段或共享缓存；所有方法只使用局部变量。
- 每次调用都会新建 `SimpleDateFormat` / `DecimalFormat` / `SecureRandom` / 正则对象，因此不存在 `SimpleDateFormat` 之类的共享实例并发问题。
- 需要留意的“全局状态”只有 JVM 默认 `Locale`、默认时区、默认字符集以及 Android `org.json` 的解析行为：日期、金额、小数点/千分位、`fromHex` 等结果可能随它们变化。
- 极端并发下反复调用 `random` 会频繁构造 `SecureRandom`，性能不如复用实例，但结果正确。

### 1.4 重要实现提示（以源码实际行为为准）

以下是与 KDoc 注释或直觉不一致、容易踩坑的行为，正文对应小节会再次说明：

1. **空字符串**：`isNumeric("")`、`isAlpha("")`、`isAlphanumeric("")` 实际返回 `true`，不是注释所写的 `false`（`null` 才返回 `false`）。
2. **空白匹配**：`removeWhitespace`、`normalizeSpace` 使用 Kotlin 默认 `\s`（未启用 `UNICODE_CHARACTER_CLASS`），只匹配 ASCII 空白，全角空格 `U+3000` 不会被处理。
3. **默认参数**：Kotlin 可用默认值，Java 必须传全参（见上）。
4. **JSON 嵌套路径**：`getJsonNestedValue` 只支持点号数组索引（`data.users.0.name`），注释中的 `data.users[0].name` **实际返回 `null`**。
5. **中文转换**：`toChineseMoney` 对整万/整十万等金额存在读法缺陷（如 `"10000"` 得到 `"万壹元整"`）；`toChineseNumber` 传入负数返回 `""`。详见第 20 节。
6. **其他边界**：`maskEmail("user@")` 会抛 `IndexOutOfBoundsException`；`truncateByBytes` 可能截断 UTF-8 多字节字符；`tree` 的 `indent` 参数实际未使用。

### 1.5 分组总览

| 节 | 源码分组 | 方法数 |
|----|----------|--------|
| 1 | 空值判断 | 6 |
| 2 | 默认值 | 6 |
| 3 | 空白处理 | 5 |
| 4 | 比较 | 4 |
| 5 | 包含判断 | 3 |
| 6 | 前缀后缀 | 2 |
| 7 | 子串 | 6 |
| 8 | 替换删除（修复版） | 7 |
| 9 | 分割连接 | 3 |
| 10 | 大小写 | 4 |
| 11 | 格式化 | 5 |
| 12 | 字符类型 | 3 |
| 13 | 脱敏 | 6 |
| 14 | 编码解码（Android Base64） | 6 |
| 15 | 相似度 | 2 |
| 16 | 随机 | 4 |
| 17 | 验证 | 5 |
| 18 | 提取 | 3 |
| 19 | HTML | 3 |
| 20 | 数字类型互转 | 10 |
| 21 | 日期时间 | 7 |
| 22 | 集合互转 | 7 |
| 23 | JSON | 4 |
| 24 | 文件路径 | 5 |
| 25 | 颜色 | 3 |
| 26 | 压缩 | 4 |
| 27 | 加密 | 4 |
| 28 | 文本处理 | 11 |
| 29 | 二维码 | 2 |
| 30 | 单位转换 | 4 |
| 31 | 模板引擎 | 3 |
| 32 | 正则工具 | 5 |
| 33 | 差异对比 | 2 |
| 34 | 其他工具 | 15 |

> 下表“方法签名”按 Kotlin 声明抄录（含默认参数和可空类型）；Java 调用时参数类型中的 `String?` 对应可空 `String`，`List<String>` 对应 `java.util.List<String>`，`Char` 对应 `char`，`BigDecimal` 对应 `java.math.BigDecimal`，`vararg` 对应可变参数。返回值为 Kotlin 类型；`String?` 表示可能为 `null`。

---

## 2. 空值判断（源码分组：空值判断）

| 方法签名 | 返回值 | 说明 |
|----------|--------|------|
| `isEmpty(str: String?): Boolean` | `Boolean` | `null` 或长度为 0 返回 `true`；不判断空白。 |
| `isBlank(str: String?): Boolean` | `Boolean` | `null`、空串或仅含空白字符返回 `true`（Kotlin `isNullOrBlank`，按 `Char.isWhitespace` 判断）。 |
| `isNotEmpty(str: String?): Boolean` | `Boolean` | `!isEmpty`。 |
| `isNotBlank(str: String?): Boolean` | `Boolean` | `!isBlank`。 |
| `isNull(str: String?): Boolean` | `Boolean` | 仅 `str == null` 时返回 `true`。 |
| `isNotNull(str: String?): Boolean` | `Boolean` | `str != null`。 |

```kotlin
StringUtils.isEmpty(null)        // true
StringUtils.isEmpty("")          // true
StringUtils.isEmpty("  ")        // false
StringUtils.isBlank(" \t\n")     // true
StringUtils.isNotBlank(" a ")    // true
```

---

## 3. 默认值（源码分组：默认值）

| 方法签名 | 返回值 | 说明 |
|----------|--------|------|
| `defaultIfNull(str: String?, defaultStr: String = ""): String` | `String` | `str` 为 `null` 时返回 `defaultStr`，否则返回 `str` 本身；空串 `""` 不会替换。 |
| `defaultIfEmpty(str: String?, defaultStr: String = ""): String` | `String` | `str` 为 `null` 或 `""` 时返回 `defaultStr`。 |
| `defaultIfBlank(str: String?, defaultStr: String = ""): String` | `String` | `str` 为 `null`、空串或纯空白时返回 `defaultStr`。 |
| `nullToEmpty(str: String?): String` | `String` | `null` 转 `""`，其他原样返回。 |
| `emptyToNull(str: String?): String?` | `String?` | `null` 或 `""` 返回 `null`；空白串 `" "` 原样返回。 |
| `blankToNull(str: String?): String?` | `String?` | `null`、空串或纯空白返回 `null`。 |

> `defaultStr` 在 Kotlin 中声明为非空 `String`；从 Java 强行传 `null` 时对应方法会返回 `null`，但不符合 Kotlin 契约，不建议这样做。

```kotlin
StringUtils.defaultIfNull(null, "x")        // "x"
StringUtils.defaultIfEmpty("", "x")         // "x"
StringUtils.defaultIfEmpty(" ", "x")        // " "
StringUtils.defaultIfBlank("  ", "x")       // "x"
StringUtils.blankToNull("  ")               // null
```

```java
StringUtils.defaultIfNull(null, "x");        // "x"
StringUtils.defaultIfBlank("  ", "x");       // "x"
```

---

## 4. 空白处理（源码分组：空白处理）

| 方法签名 | 返回值 | 说明 |
|----------|--------|------|
| `trim(str: String?): String?` | `String?` | 去除首尾空白；`null` 返回 `null`。使用 Kotlin `trim()`。 |
| `trimToEmpty(str: String?): String` | `String` | 去除首尾空白；`null` 返回 `""`。 |
| `trimToNull(str: String?): String?` | `String?` | 去除首尾空白后为空则返回 `null`，否则返回去空白后的字符串。 |
| `removeWhitespace(str: String?): String` | `String` | 删除所有空白字符；`null` 返回 `""`。实际正则 `"\\s".toRegex()` 只匹配 ASCII 空白（空格、`\t`、`\n`、`\x0B`、`\f`、`\r`）。 |
| `normalizeSpace(str: String?): String` | `String` | 先 `trim()`，再把连续 ASCII 空白折叠成一个空格；`null` 返回 `""`。全角空格等不会被折叠。 |

边界说明：

- 源码注释称 `\s` 匹配“所有 Unicode 空白字符”，但实现没有传入 `RegexOption.UNICODE_CASE` 或 `Pattern.UNICODE_CHARACTER_CLASS`，因此 **Unicode 空白（如全角空格 `U+3000`）不会被移除/折叠**：

```kotlin
StringUtils.removeWhitespace("a b\tc\nd")   // "abcd"
StringUtils.removeWhitespace("a\u3000b")    // "a\u3000b"（全角空格保留）
StringUtils.normalizeSpace("  a   b\tc  ")  // "a b c"
StringUtils.normalizeSpace(" a\u3000 b ")   // "a\u3000 b"
StringUtils.trim("  a  ")                   // "a"
StringUtils.trimToNull("   ")               // null
StringUtils.removeWhitespace(null)          // ""
```

---

## 5. 比较（源码分组：比较）

| 方法签名 | 返回值 | 说明 |
|----------|--------|------|
| `equals(str1: String?, str2: String?): Boolean` | `Boolean` | 区分大小写的相等比较；`null` 只与 `null` 相等。 |
| `equalsIgnoreCase(str1: String?, str2: String?): Boolean` | `Boolean` | 忽略大小写比较，`null` 安全：两个 `null` 返回 `true`，仅一个为 `null` 返回 `false`。 |
| `notEquals(str1: String?, str2: String?): Boolean` | `Boolean` | `!equals(str1, str2)`。 |
| `compare(str1: String?, str2: String?): Int` | `Int` | 区分大小写的字典序比较（`String.compareTo`）；`null == null` 返回 0，`null` 小于任何非 null，非 null 大于 `null`。 |

```kotlin
StringUtils.equals(null, null)                    // true
StringUtils.equalsIgnoreCase("Abc", "aBC")        // true
StringUtils.equalsIgnoreCase(null, null)          // true
StringUtils.equalsIgnoreCase(null, "a")           // false
StringUtils.compare(null, "a")                    // -1
StringUtils.compare("a", "b")                     // 负数
```

---

## 6. 包含判断（源码分组：包含判断）

| 方法签名 | 返回值 | 说明 |
|----------|--------|------|
| `contains(str: String?, search: String?): Boolean` | `Boolean` | 区分大小写、按字面量查找子串；任一参数为 `null` 返回 `false`。两个非 null 时 `contains("abc", "")` 为 `true`。 |
| `containsIgnoreCase(str: String?, search: String?): Boolean` | `Boolean` | 忽略大小写按字面量查找；任一参数为 `null` 返回 `false`。 |
| `doesNotContain(str: String?, search: String?): Boolean` | `Boolean` | `!contains`；因此任一参数为 `null` 时返回 `true`（`null` 被视为“不包含”任何东西）。 |

```kotlin
StringUtils.contains("hello", "ell")          // true
StringUtils.containsIgnoreCase("Hello", "ELL") // true
StringUtils.contains("hello", null)           // false
StringUtils.doesNotContain(null, "a")         // true
```

---

## 7. 前缀后缀（源码分组：前缀后缀）

| 方法签名 | 返回值 | 说明 |
|----------|--------|------|
| `startsWith(str: String?, prefix: String?): Boolean` | `Boolean` | 区分大小写；任一参数为 `null` 返回 `false`。 |
| `endsWith(str: String?, suffix: String?): Boolean` | `Boolean` | 区分大小写；任一参数为 `null` 返回 `false`。 |

```kotlin
StringUtils.startsWith("https://a.com", "https://") // true
StringUtils.endsWith("a.png", ".jpg")               // false
StringUtils.startsWith("abc", null)                 // false
```

---

## 8. 子串（源码分组：子串）

| 方法签名 | 返回值 | 说明 |
|----------|--------|------|
| `substring(str: String?, start: Int, end: Int? = null): String?` | `String?` | `null` 输入返回 `null`；`start` 负数按 0 处理；`end == null` 取到末尾；`end` 会被限制到 `[start, str.length]`。**并非所有越界都被吞掉**，见下方边界说明。 |
| `left(str: String?, n: Int): String?` | `String?` | 取左侧 `n` 个 UTF-16 字符；`null` 返回 `null`；`n <= 0` 返回 `""`；`n` 超过长度返回整个字符串。 |
| `right(str: String?, n: Int): String?` | `String?` | 取右侧 `n` 个 UTF-16 字符；`null` 返回 `null`；`n <= 0` 返回 `""`；`n` 超过长度返回整个字符串。 |
| `substringAfter(str: String?, separator: String?): String?` | `String?` | 返回**第一次**出现 `separator` 之后的内容；未找到或任一参数为 `null` 返回 `null`（与部分工具库“返回原串”不同）；分隔符在末尾返回 `""`。 |
| `substringBefore(str: String?, separator: String?): String?` | `String?` | 返回**第一次**出现 `separator` 之前的内容；未找到或任一参数为 `null` 返回 `null`；分隔符在开头返回 `""`。 |
| `substringBetween(str: String?, open: String?, close: String?): String?` | `String?` | 返回第一个 `open` 与其后第一个 `close` 之间的内容；任一参数为 `null` 或任一标记未找到返回 `null`。不做嵌套匹配。 |

`substring` 的边界行为（源码使用 `end?.coerceIn(start, str.length)` 与 `str.substring(start.coerceAtLeast(0), safeEnd)`）：

- `substring(null, 0, 1)` 返回 `null`。
- `substring("abcdef", 2, 4)` 返回 `"cd"`；`substring("abcdef", -3, 2)` 会把 `start` 归零，返回 `"ab"`；`substring("abcdef", 2, 100)` 返回 `"cdef"`。
- `substring("abcdef", 4, 2)`：`end` 被 `coerceIn` 到 `start = 4`，返回 `""`（不抛异常）。
- `substring("abcdef", -1, -1)`：`coerceIn(-1, 6)` 得到 `-1`，随后 `substring(0, -1)` 抛 `StringIndexOutOfBoundsException`。
- `substring("abc", 5, 10)`：`coerceIn(5, 3)` 因最小值大于最大值抛 `IllegalArgumentException`。
- `substring("abc", 5, null)`：直接 `substring(5, 3)` 抛 `StringIndexOutOfBoundsException`。
- 因此源码注释中的“安全版本/自动处理越界”只对常见情况成立；请保证 `start` 在 `[0, length]` 且 `end` 不为负，或自行先做范围校验。

```kotlin
StringUtils.substring("abcdef", 2, 4)        // "cd"
StringUtils.substring("abcdef", -3, 2)       // "ab"
StringUtils.substring("abcdef", 4, 2)        // ""
StringUtils.left("abcdef", 2)                // "ab"
StringUtils.left("abcdef", -1)               // ""
StringUtils.right("abcdef", 2)               // "ef"
StringUtils.substringAfter("abc@def", "@")   // "def"
StringUtils.substringAfter("abc", "@")       // null
StringUtils.substringBefore("abc@def", "@")  // "abc"
StringUtils.substringBefore("abc", "@")      // null
StringUtils.substringBetween("[abc]", "[", "]") // "abc"
StringUtils.substringBetween("[abc", "[", "]")  // null
```

---

## 9. 替换删除（源码分组：替换删除（修复版））

| 方法签名 | 返回值 | 说明 |
|----------|--------|------|
| `replace(str: String?, oldStr: String?, newStr: String?): String?` | `String?` | 按字面量替换**全部**匹配（区分大小写）。`str == null`、`oldStr` 为 `null`/空串、或 `newStr == null` 时**原样返回 `str`**。 |
| `replaceIgnoreCase(str: String?, oldStr: String?, newStr: String?): String?` | `String?` | 同上，但忽略大小写。 |
| `replacePattern(str: String?, regex: String?, replacement: String?): String?` | `String?` | 使用正则替换全部匹配；`str == null`、`regex` 为 `null`/空串、或 `replacement == null` 时原样返回 `str`。`replacement` 支持 `$1` 等正则分组引用；非法正则抛 `PatternSyntaxException`。 |
| `replaceOnce(str: String?, oldStr: String?, newStr: String?): String?` | `String?` | 只替换**第一次**出现的字面量匹配（底层调用 Kotlin 的 `replaceFirst` 扩展，不是 Java 正则版 `String.replaceFirst`）；保护条件与 `replace` 相同。 |
| `remove(str: String?, removeStr: String?): String?` | `String?` | 等价于 `replace(str, removeStr, "")`，删除所有字面量匹配；`removeStr` 为 `null`/空串时原样返回 `str`。 |
| `removeStart(str: String?, prefix: String?): String?` | `String?` | 若 `str` 以 `prefix` 开头则只移除一次该前缀，否则原样返回 `str`；任一参数为 `null` 返回 `str`。 |
| `removeEnd(str: String?, suffix: String?): String?` | `String?` | 若 `str` 以 `suffix` 结尾则只移除一次该后缀，否则原样返回 `str`；任一参数为 `null` 返回 `str`。 |

```kotlin
StringUtils.replace("hello world", "o", "0")             // "hell0 w0rld"
StringUtils.replace("hello", "l", null)                  // "hello"（newStr 为 null 不替换）
StringUtils.replaceIgnoreCase("Hello", "l", "L")         // "HeLLo"
StringUtils.replacePattern("a1b2", "\\d", "#")           // "a#b#"
StringUtils.replaceOnce("a.b.c", ".", "*")               // "a*b.c"
StringUtils.replaceOnce("abc123", "\\d+", "X")           // "abc123"（按字面量，不按正则）
StringUtils.remove("a-b-c", "-")                         // "abc"
StringUtils.removeStart("prefixBody", "prefix")          // "Body"
StringUtils.removeEnd("Body.txt", ".txt")                // "Body"
```

---

## 10. 分割连接（源码分组：分割连接）

| 方法签名 | 返回值 | 说明 |
|----------|--------|------|
| `split(str: String?, delimiter: String = ","): List<String>` | `List<String>` | 按字面量分隔符分割（不是正则），每个分段 `trim()` 并过滤空串；`str` 为 `null` 返回空列表。 |
| `join(list: List<*>?, separator: String = ","): String` | `String` | 用 `separator` 连接列表元素（`toString()`），**过滤 `null` 元素**；列表为 `null` 返回 `""`。 |
| `join(array: Array<*>?, separator: String = ","): String` | `String` | 同上，输入为数组；数组为 `null` 返回 `""`；过滤 `null` 元素。 |

```kotlin
StringUtils.split("a, b, ,c", ",")              // [a, b, c]
StringUtils.split("a.b", ".")                   // [a, b]（字面量 "."，不是正则）
StringUtils.split(null)                         // []
StringUtils.join(listOf("a", null, "b"))        // "a,b"
StringUtils.join(arrayOf("a", null, "b"), "-")  // "a-b"
StringUtils.join(null as List<*>?, ",")         // ""
```

```java
List<String> parts = StringUtils.split("a, b, ,c", ",");
String s1 = StringUtils.join(Arrays.asList("a", null, "b"), ",");
String s2 = StringUtils.join(new String[]{"a", null, "b"}, "-");
```

---

## 11. 大小写（源码分组：大小写）

| 方法签名 | 返回值 | 说明 |
|----------|--------|------|
| `capitalize(str: String?): String?` | `String?` | 首字符大写，其余不变；`null` 返回 `null`，空串返回 `""`。 |
| `uncapitalize(str: String?): String?` | `String?` | 首字符小写，其余不变；`null` 返回 `null`，空串返回 `""`。 |
| `camelToSnake(str: String?): String?` | `String?` | 驼峰转蛇形：在 `([a-z])([A-Z]+)` 之间插入 `_`，然后整体 `lowercase()`（Kotlin 无区域设置的小写）。`null` 返回 `null`。 |
| `snakeToCamel(str: String?): String?` | `String?` | 下划线转驼峰：按 `_` 分割，首段整体 `lowercase()`，后续段仅首字符大写（其余字符保持原样）；`null` 返回 `null`。 |

注意：

- `camelToSnake("XMLParser")` 结果不是 `"x_m_l_parser"` 或 `"xml_parser"`，而是 `"xmlparser"`（连续大写前没有小写字母边界时不插入下划线）。
- `snakeToCamel` 不会把后续段剩余字母转小写：`"HELLO_WORLD"` → `"helloWORLD"`；连续下划线产生的空段会被保留为空串后拼接。

```kotlin
StringUtils.capitalize("hello")      // "Hello"
StringUtils.uncapitalize("Hello")    // "hello"
StringUtils.camelToSnake("helloWorld") // "hello_world"
StringUtils.camelToSnake("userID")     // "user_id"
StringUtils.camelToSnake("XMLParser")  // "xmlparser"
StringUtils.snakeToCamel("hello_world") // "helloWorld"
StringUtils.snakeToCamel("HELLO_WORLD") // "helloWORLD"
```

---

## 12. 格式化（源码分组：格式化）

| 方法签名 | 返回值 | 说明 |
|----------|--------|------|
| `repeat(str: String?, count: Int): String?` | `String?` | `count > 0` 时返回 `str` 重复 `count` 次的结果（`str == null` 返回 `null`）；**`count <= 0` 时无条件返回 `""`**（即使 `str` 为 `null`）。 |
| `leftPad(str: String?, size: Int, pad: Char = ' '): String?` | `String?` | 左侧用字符 `pad` 填充到长度 `size`；`str` 为 `null` 返回 `null`；`size` 不大于原长度时原样返回。只能填充单个字符。 |
| `rightPad(str: String?, size: Int, pad: Char = ' '): String?` | `String?` | 右侧用字符 `pad` 填充到长度 `size`；`str` 为 `null` 返回 `null`。 |
| `abbreviate(str: String?, max: Int, marker: String = "..."): String?` | `String?` | 长度超过 `max` 时截取前 `max - marker.length` 个字符并追加 `marker`；`str == null` 或长度不超过 `max` 返回原串。**要求 `max >= marker.length`**，否则 `take` 负数会抛 `IllegalArgumentException`。 |
| `reverse(str: String?): String?` | `String?` | 反转字符串（按 UTF-16 字符反转，代理对可能被拆开）；`null` 返回 `null`。 |

```kotlin
StringUtils.repeat("ab", 3)            // "ababab"
StringUtils.repeat("ab", 0)            // ""
StringUtils.repeat(null, 3)            // null
StringUtils.repeat(null, 0)            // ""
StringUtils.leftPad("5", 3, '0')       // "005"
StringUtils.rightPad("a", 3)           // "a  "
StringUtils.abbreviate("abcdefgh", 5)  // "ab..."
StringUtils.abbreviate("abcdef", 3)    // "..."
StringUtils.abbreviate("abcdef", 2)    // 抛 IllegalArgumentException
StringUtils.reverse("abc")             // "cba"
```

---

## 13. 字符类型（源码分组：字符类型）

| 方法签名 | 返回值 | 说明 |
|----------|--------|------|
| `isNumeric(str: String?): Boolean` | `Boolean` | `str?.all { it.isDigit() } ?: false`。`null` 返回 `false`；**空串 `""` 返回 `true`**；按 Unicode 数字判断（全角数字、阿拉伯数字等也算）。不允许符号、小数点、空格。 |
| `isAlpha(str: String?): Boolean` | `Boolean` | `str?.all { it.isLetter() } ?: false`。`null` 返回 `false`；**空串返回 `true`**；按 Unicode 字母判断，汉字也会返回 `true`。 |
| `isAlphanumeric(str: String?): Boolean` | `Boolean` | `str?.all { it.isLetterOrDigit() } ?: false`。`null` 返回 `false`；**空串返回 `true`**；Unicode 语义。 |

> 源码 KDoc 写的是“null 或空字符串返回 false”，但实际实现对空串返回 `true`。如果业务要求空串为无效，请额外用 `isNotBlank` 判断。

```kotlin
StringUtils.isNumeric("12345")   // true
StringUtils.isNumeric("12.3")    // false
StringUtils.isNumeric("-1")      // false
StringUtils.isNumeric("")        // true（注意）
StringUtils.isNumeric(null)      // false
StringUtils.isAlpha("abc")       // true
StringUtils.isAlpha("中文")      // true（Unicode 字母）
StringUtils.isAlphanumeric("a1") // true
```

---

## 14. 脱敏（源码分组：脱敏）

| 方法签名 | 返回值 | 说明 |
|----------|--------|------|
| `maskMobile(mobile: String?): String?` | `String?` | **长度恰好为 11** 时返回前 3 位 + `****` + 后 4 位；其他长度或 `null` 原样返回。不校验是否为数字。 |
| `maskIdCard(id: String?): String?` | `String?` | **长度恰好为 18** 时返回前 6 位 + 8 个 `*` + 后 4 位；其他长度或 `null` 原样返回。 |
| `maskBankCard(card: String?): String?` | `String?` | 长度 `>= 8` 时返回前 4 位 + `" **** **** "` + 后 4 位（输出固定 19 个字符，含空格）；长度不足或 `null` 原样返回。 |
| `maskEmail(email: String?): String?` | `String?` | `null` 或不含 `@` 原样返回；否则按 `@` 分割，返回“用户名前 2 位 + `***@` + 第 2 段”。**边界**：`"user@"` 因 Kotlin `split` 丢弃末尾空段，`parts[1]` 越界抛 `IndexOutOfBoundsException`；多个 `@` 时只保留第 2 段（`"a@b@c"` → `"a***@b"`）。 |
| `maskName(name: String?): String?` | `String?` | `null`/空串原样返回；1 个字符返回 `"*"`；2 个字符返回 `"*"` + 最后 1 字；3 个及以上返回 `(len - 1)` 个 `*` + 最后 1 字。按 UTF-16 长度计算。 |
| `mask(str: String?, start: Int = 3, end: Int = 4, mask: String = "*"): String?` | `String?` | `null` 或 `str.length <= start + end` 时原样返回；否则保留前 `start` 个字符和后 `end` 个字符，中间每个字符用 `mask` 重复替换（`mask.repeat(len - start - end)`）。`start`/`end` 传负数且触发替换时会因 `take`/`takeLast` 抛 `IllegalArgumentException`。 |

```kotlin
StringUtils.maskMobile("13800138000")          // "138****8000"
StringUtils.maskMobile("1380013800")           // 原样返回
StringUtils.maskIdCard("11010119900307123X")   // "110101********123X"
StringUtils.maskBankCard("6222020200112233445") // "6222 **** **** 3445"
StringUtils.maskEmail("user@example.com")      // "us***@example.com"
StringUtils.maskEmail("a@b@c")                 // "a***@b"
StringUtils.maskEmail("user@")                 // 抛 IndexOutOfBoundsException
StringUtils.maskName("张三")                    // "*三"
StringUtils.maskName("张小三")                  // "**三"
StringUtils.mask("13800138000")                // "138****8000"
StringUtils.mask("123456789", 2, 2, "#")       // "12#####89"
```

---

## 15. 编码解码（源码分组：编码解码（修复版 - 使用 Android Base64））

| 方法签名 | 返回值 | 说明 |
|----------|--------|------|
| `base64Encode(str: String?): String?` | `String?` | 使用 `android.util.Base64.encodeToString(str.toByteArray(), Base64.DEFAULT).trim()`；UTF-8 编码；`null` 返回 `null`。`Base64.DEFAULT` 在长度较大时会按 RFC 2045 换行，`.trim()` 只去掉首尾换行，**长文本结果中间仍可能包含换行符**；如需单行请用 `Base64.NO_WRAP`（本类未提供）。 |
| `base64Decode(str: String?): String?` | `String?` | `Base64.decode(str, Base64.DEFAULT)` 后按 UTF-8 转字符串；`null` 返回 `null`；非法 Base64 输入抛 `IllegalArgumentException`。 |
| `urlEncode(str: String?, charset: String = "UTF-8"): String?` | `String?` | `URLEncoder.encode`；`null` 返回 `null`；空格编码为 `+`；非法字符集名抛 `UnsupportedEncodingException`（受检异常，Kotlin 不强制捕获）。 |
| `urlDecode(str: String?, charset: String = "UTF-8"): String?` | `String?` | `URLDecoder.decode`；`null` 返回 `null`；`+` 解码为空格；非法 `%` 转义抛 `IllegalArgumentException`。 |
| `toHex(str: String?): String?` | `String?` | 按默认 UTF-8 字节转小写十六进制（每字节 2 位）；`null` 返回 `null`；空串返回 `""`。 |
| `fromHex(hex: String?): String?` | `String?` | 每 2 个字符解析为 1 字节，再用 `String(bytes)` 按**平台默认字符集**解码（没有显式指定 UTF-8）；`null` 返回 `null`；非法十六进制字符抛 `NumberFormatException`；奇数长度时最后一个字符按单字符解析（不报错），可能得到非预期字节。 |

```kotlin
StringUtils.base64Encode("hello")                 // "aGVsbG8="
StringUtils.base64Decode("aGVsbG8=")              // "hello"
StringUtils.urlEncode("a b&c")                    // "a+b%26c"
StringUtils.urlDecode("a+b%26c")                  // "a b&c"
StringUtils.toHex("hello")                        // "68656c6c6f"
StringUtils.fromHex("68656c6c6f")                 // "hello"
StringUtils.fromHex("zz")                         // 抛 NumberFormatException
```

---

## 16. 相似度（源码分组：相似度）

| 方法签名 | 返回值 | 说明 |
|----------|--------|------|
| `levenshtein(s1: String?, s2: String?): Int` | `Int` | 计算 Levenshtein 编辑距离（插入/删除/替换，单字符代价均为 1）。`s1 == null` 返回 `s2?.length ?: 0`；`s2 == null` 返回 `s1.length`；两个 `null` 返回 0。时间复杂度与空间复杂度均为 `O(n*m)`，按 UTF-16 字符计算。 |
| `similarity(s1: String?, s2: String?): Double` | `Double` | 基于 Levenshtein 的相似度：`1 - distance / max(len1, len2)`，范围 `0.0..1.0`。两个都为 `null` 返回 `1.0`；仅一个为 `null` 返回 `0.0`；两个都是空串（`maxLen == 0`）返回 `1.0`。 |

```kotlin
StringUtils.levenshtein("kitten", "sitting") // 3
StringUtils.levenshtein(null, "abc")         // 3
StringUtils.levenshtein(null, null)          // 0
StringUtils.similarity("hello", "hello")     // 1.0
StringUtils.similarity("hello", "hallo")     // 0.8
StringUtils.similarity(null, null)           // 1.0
StringUtils.similarity(null, "a")            // 0.0
```

---

## 17. 随机（源码分组：随机）

| 方法签名 | 返回值 | 说明 |
|----------|--------|------|
| `random(len: Int, chars: String = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789"): String` | `String` | 每次调用新建 `java.security.SecureRandom`，从 `chars` 中等概率取字符生成 `len` 个字符；`len <= 0` 返回 `""`；`len > 0` 且 `chars` 为空串时 `nextInt(0)` 抛 `IllegalArgumentException`；`chars` 为 `null`（Java 传入）抛 `NullPointerException`。按 `chars` 的 UTF-16 字符索引，允许字符集重复。 |
| `randomNumeric(len: Int): String` | `String` | 等价于 `random(len, "0123456789")`。 |
| `randomAlphabetic(len: Int): String` | `String` | 等价于 `random(len, "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz")`。 |
| `uuid(): String` | `String` | `UUID.randomUUID().toString().replace("-", "")`，返回 32 位小写十六进制字符串（不带连字符）。 |

```kotlin
StringUtils.random(8)                 // 如 "aB3xY9Qz"
StringUtils.random(4, "ABC")          // 如 "BCAB"
StringUtils.random(0)                 // ""
StringUtils.random(-1)                // ""
StringUtils.randomNumeric(6)          // 如 "048271"
StringUtils.randomAlphabetic(6)       // 如 "aKzQmC"
StringUtils.uuid()                    // 如 "550e8400e29b41d4a716446655440000"
```

---

## 18. 验证（源码分组：验证）

| 方法签名 | 返回值 | 说明 |
|----------|--------|------|
| `isEmail(str: String?): Boolean` | `Boolean` | 用正则 `^[A-Za-z0-9+_.-]+@[A-Za-z0-9.-]+\.[A-Za-z]{2,}$` 整串匹配；`null` 返回 `false`；**不会先 `trim()`**，带首尾空格的邮箱返回 `false`；不校验域名真实性，允许 `..` 等。 |
| `isMobile(str: String?): Boolean` | `Boolean` | 用正则 `^1[3-9]\d{9}$` 校验 11 位中国大陆手机号；`null` 返回 `false`；不 `trim()`，不识别 `+86` 前缀或分隔符。 |
| `isIdCard(str: String?): Boolean` | `Boolean` | 用正则 `^\d{17}[0-9Xx]$` 校验 18 位格式；`null` 返回 `false`；**只校验格式，不校验校验位、出生日期或地区码**。 |
| `isUrl(str: String?): Boolean` | `Boolean` | 尝试 `URL(str)`，成功返回 `true`，任何异常返回 `false`；`null` 返回 `false`。必须带 JVM 认识的协议（如 `http://`、`https://`、`file:`、`ftp:` 等），所以 `"www.baidu.com"` 返回 `false`；不检查域名是否存在或地址是否可达，也不保证严格 URL 语义。 |
| `isJson(str: String?): Boolean` | `Boolean` | 先尝试构造 `JSONObject(str)`，失败再尝试 `JSONArray(str)`，任一成功返回 `true`；`null` 返回 `false`。依赖 Android 内置 `org.json` 的解析宽松度，**不等价于严格 RFC 8259 校验**；单个数字（如 `"123"`）既不是对象也不是数组，返回 `false`。 |

> 本分组只包含以上 5 个方法；源码中**没有** IP 地址校验方法。

```kotlin
StringUtils.isEmail("user@example.com")  // true
StringUtils.isEmail(" user@example.com") // false
StringUtils.isEmail("a@b")               // false
StringUtils.isMobile("13800138000")      // true
StringUtils.isMobile("12800138000")      // false
StringUtils.isIdCard("11010119900307123X") // true（仅格式）
StringUtils.isUrl("https://example.com/a") // true
StringUtils.isUrl("www.example.com")       // false
StringUtils.isJson("{\"a\":1}")            // true
StringUtils.isJson("[1,2]")                // true
StringUtils.isJson("123")                  // false
```

---

## 19. 提取（源码分组：提取）

| 方法签名 | 返回值 | 说明 |
|----------|--------|------|
| `extractDigits(str: String?): String` | `String` | 保留所有 Unicode 数字字符（`Char.isDigit`）；`null` 返回 `""`。 |
| `extractAlpha(str: String?): String` | `String` | 保留所有 Unicode 字母（`Char.isLetter`，包含汉字等）；`null` 返回 `""`。 |
| `extractAlphanumeric(str: String?): String` | `String` | 保留所有 Unicode 字母或数字；`null` 返回 `""`。 |

```kotlin
StringUtils.extractDigits("a1b2c3")        // "123"
StringUtils.extractAlpha("a1中b2")         // "a中b"
StringUtils.extractAlphanumeric("a1-中_2") // "a1中2"
StringUtils.extractDigits(null)            // ""
```

---

## 20. HTML（源码分组：HTML）

| 方法签名 | 返回值 | 说明 |
|----------|--------|------|
| `stripHtml(str: String?): String?` | `String?` | 用正则 `<[^>]*>` 删除标签；`null` 返回 `null`。只是简单正则，不是 HTML 解析器：不处理跨 `>` 的标签、注释残留等复杂情况，也不解码 HTML 实体。 |
| `escapeHtml(str: String?): String?` | `String?` | 依次转义：`&`→`&amp;`、`<`→`&lt;`、`>`→`&gt;`、`"`→`&quot;`、`'`→`&#x27;`；`null` 返回 `null`。 |
| `unescapeHtml(str: String?): String?` | `String?` | 依次替换：`&amp;`→`&`、`&lt;`→`<`、`&gt;`→`>`、`&quot;`→`"`、`&#x27;`→`'`、`&#39;`→`'`；`null` 返回 `null`。因为按顺序链式替换，双重转义的 `"&amp;lt;"` 会先变 `"&lt;"` 再变 `"<"`。 |

```kotlin
StringUtils.stripHtml("<p>a</p><br/>")                 // "a"
StringUtils.escapeHtml("<a href=\"x\">'&'</a>")        // "&lt;a href=&quot;x&quot;&gt;&#x27;&amp;&#x27;&lt;/a&gt;"
StringUtils.unescapeHtml("&lt;a&gt;&amp;&quot;")       // "<a>&\""
StringUtils.unescapeHtml("&amp;lt;")                   // "<"
```

---

## 21. 数字类型互转（源码分组：数字类型互转）

| 方法签名 | 返回值 | 说明 |
|----------|--------|------|
| `toInt(str: String?, default: Int = 0): Int` | `Int` | `str?.toIntOrNull() ?: default`。`null`、空串、非法数字、超出 `Int` 范围均返回 `default`；**不 `trim()`**（`" 1 "` 转换失败）。 |
| `toLong(str: String?, default: Long = 0L): Long` | `Long` | 同上，目标类型 `Long`。 |
| `toFloat(str: String?, default: Float = 0f): Float` | `Float` | 同上，目标类型 `Float`。 |
| `toDouble(str: String?, default: Double = 0.0): Double` | `Double` | 同上，目标类型 `Double`（遵循 Kotlin/JDK 的 `toDoubleOrNull` 解析规则）。 |
| `toBigDecimal(str: String?, default: BigDecimal = BigDecimal.ZERO): BigDecimal` | `BigDecimal` | `BigDecimal(str)`，任何异常（含 `null`、非法格式）返回 `default`；不清除空白；保留输入小数位。 |
| `toBoolean(str: String?, default: Boolean = false): Boolean` | `Boolean` | `null` 返回 `default`；忽略大小写匹配：`true`/`yes`/`1`/`on` → `true`，`false`/`no`/`0`/`off` → `false`，其余返回 `default`。**不 `trim()`**（`" true "` 返回 `default`）；小写使用 Kotlin `lowercase()`（与区域设置无关）。 |
| `fromNumber(num: Number?, format: String? = null): String?` | `String?` | `num` 为 `null` 返回 `null`；`format` 为 `null` 返回 `num.toString()`；否则用 `DecimalFormat(format).format(num)`（使用 JVM 默认 `Locale`，非法格式抛 `IllegalArgumentException`）。 |
| `formatMoney(amount: String?, decimal: Int = 2): String?` | `String?` | `amount` 为 `null` 返回 `null`；空串返回 `""`；否则用 `toBigDecimal(amount)` 转数字（**非法非空字符串会按 0 处理**），再按模式 `#,##0.` + `decimal` 个 `0` 用 `DecimalFormat` 格式化。小数分隔符与千分位取决于默认 `Locale`（例如德语区得到 `"1.234.567,89"`）；默认舍入为 `HALF_EVEN`；`decimal` 为负时 `"0".repeat(decimal)` 抛 `IllegalArgumentException`。 |
| `toChineseMoney(amount: String?): String?` | `String?` | 金额转中文大写。`amount` 为 `null`/空串原样返回；其余经 `toBigDecimal` 转数字（非法输入按 0 处理，得到 `"元整"`）。实现有明显局限，见下方说明。 |
| `toChineseNumber(num: String?): String?` | `String?` | 数字转中文数字。`num` 为 `null`/空串原样返回；先 `toInt(num)`（**非法或超出 Int 的数字按 0 处理**），结果有限制与缺陷，见下方说明。 |

### 21.1 格式化示例

```kotlin
StringUtils.toInt("42")                       // 42
StringUtils.toInt(" 42 ", 7)                  // 7
StringUtils.toInt("abc", 7)                   // 7
StringUtils.toInt("999999999999", 7)          // 7（溢出）
StringUtils.toBigDecimal("12.30")             // BigDecimal("12.30")
StringUtils.toBigDecimal("abc")               // BigDecimal.ZERO
StringUtils.toBoolean("YES")                  // true
StringUtils.toBoolean("off", true)            // false
StringUtils.toBoolean(" true ", false)        // false（不 trim）
StringUtils.toBoolean("2", true)              // true（走 default）
StringUtils.fromNumber(1234.5, "#,##0.00")    // "1,234.50"（默认 Locale 为英文/中文时）
StringUtils.formatMoney("1234567.89")         // "1,234,567.89"
StringUtils.formatMoney("abc")                // "0.00"（非法输入按 0）
StringUtils.formatMoney("")                   // ""
StringUtils.formatMoney(null)                 // null
```

### 21.2 `toChineseMoney` 边界与缺陷

- 常规示例可用：`toChineseMoney("1234.56")` → `"壹仟贰佰叁拾肆元伍角陆分"`；`toChineseMoney("1001")` → `"壹仟零壹元整"`。
- **负数会抛 `NumberFormatException`**（例如 `"-1"` 报 `For input string: "-"`）；没有针对负金额的处理。
- 小数超过 2 位会被**直接截断**（不四舍五入）：`"12.345"` → `"壹拾贰元叁角肆分"`。
- 最小货币单位处理不完整：`"12.3"` → `"壹拾贰元叁角"`（没有“零分”），`"12.05"` → `"壹拾贰元伍分"`（缺少“零”）。
- 零金额 `"0"` 输出 `"元整"`（不是 `"零元整"`）；非法非空字符串同样输出 `"元整"`。
- 整数部分按 4 位一组映射 `""/"万"/"亿"/"兆"`，**整万/整十万/整亿等存在错误读法**：实测 `"10000"` → `"万壹元整"`，`"100000"` → `"壹拾零万元整"`。
- 超过“兆”组（整数部分达到 17 位，即 `>= 10^16`）时访问 `smallUnits[4]` 抛 `ArrayIndexOutOfBoundsException`。
- 结论：用于展示普通正金额前请评估上述缺陷；对格式正确性有要求时使用成熟金额大写库或自行实现并补测。

### 21.3 `toChineseNumber` 边界与缺陷

- `toChineseNumber("123")` → `"一百二十三"`；`"10"` → `"十"`；`"11"` → `"十一"`；`"101"` → `"一百零一"`。
- `null`/`""` 原样返回；非法非空字符串（如 `"abc"`）或超出 `Int` 范围的字符串会因 `toInt` 返回 0 而得到 `"零"`。
- **负数返回 `""`**（循环条件 `temp > 0` 不执行）。
- 支持的 `Int` 前 9 位（0 到 999,999,999）；当数值达到 `1,000,000,000` 时 `unitIndex` 达到 9，访问 `bigUnits[9]` 抛 `ArrayIndexOutOfBoundsException`。由于先经过 `toInt`，超过 `2147483647` 的字符串会变成 `"零"` 而不是抛异常。
- 读法有简化：`"10010"` → `"一万零十"`（常规期望 `"一万零一十"`）；用于对外正式文本前请核对。

---

## 22. 日期时间（源码分组：日期时间）

| 方法签名 | 返回值 | 说明 |
|----------|--------|------|
| `toDate(str: String?, pattern: String = "yyyy-MM-dd HH:mm:ss"): Date?` | `Date?` | `SimpleDateFormat(pattern).parse(str)`，任何异常（含 `null` 输入、非法格式串、解析失败）返回 `null`。使用 JVM 默认 `Locale` 和默认时区；**默认 lenient**：会接受 `"2024-02-30 00:00:00"` 并顺延为 3 月 1 日，也会忽略尾部多余字符（`"2024-01-02 03:04:05xyz"` 解析成功）。 |
| `fromDate(date: Date?, pattern: String = "yyyy-MM-dd HH:mm:ss"): String?` | `String?` | `date` 为 `null` 返回 `null`；否则 `SimpleDateFormat(pattern).format(date)`。非法 `pattern` 抛 `IllegalArgumentException`（此处未捕获）；使用默认 `Locale`/时区。 |
| `fromTimestamp(timestamp: Long, pattern: String = "yyyy-MM-dd HH:mm:ss"): String` | `String` | 将毫秒时间戳按 `pattern` 格式化；非法 `pattern` 抛 `IllegalArgumentException`；使用默认 `Locale`/时区。 |
| `toTimestamp(str: String?, pattern: String = "yyyy-MM-dd HH:mm:ss"): Long` | `Long` | `toDate(str, pattern)?.time ?: 0L`；解析失败返回 `0L`（与真实的 1970-01-01 00:00:00 UTC 无法区分）。 |
| `now(pattern: String = "yyyy-MM-dd HH:mm:ss"): String` | `String` | 当前时间按 `pattern` 格式化；非法 `pattern` 抛 `IllegalArgumentException`。 |
| `today(): String` | `String` | 等价于 `now("yyyy-MM-dd")`。 |
| `friendlyTime(timeStr: String?): String?` | `String?` | 将时间字符串转为相对时间描述。`null` 返回 `null`；使用 `toDate(timeStr)` 默认格式 `yyyy-MM-dd HH:mm:ss` 解析，失败则原样返回 `timeStr`。规则：`< 60 秒` → `"刚刚"`；`< 60 分钟` → `"N分钟前"`；`< 24 小时` → `"N小时前"`；`< 7 天` → `"N天前"`；`< 30 天` → `"N周前"`；否则格式化为 `"yyyy-MM-dd"`。由于按 `now - date` 计算，**未来时间会产生负数差值并落入 `< 60 秒`，显示为 `"刚刚"`**。 |

```kotlin
val date = StringUtils.toDate("2024-01-02 03:04:05")          // Date
StringUtils.toDate("bad")                                    // null
StringUtils.fromDate(date, "yyyy/MM/dd")                     // "2024/01/02"
StringUtils.fromTimestamp(0L)                                // 取决于默认时区，如 "1970-01-01 08:00:00"
StringUtils.toTimestamp("2024-01-02 03:04:05")               // 毫秒时间戳
StringUtils.toTimestamp("bad")                               // 0L
StringUtils.now("yyyyMMdd")                                  // 如 "20261228"
StringUtils.today()                                          // 如 "2026-12-28"
StringUtils.friendlyTime("2024-02-30 00:00:00")              // 按 lenient 规则可能解析为 3 月 1 日
StringUtils.friendlyTime("not a date")                       // "not a date"
```

```java
Date d = StringUtils.toDate("2024-01-02 03:04:05", "yyyy-MM-dd HH:mm:ss");
String s = StringUtils.fromDate(d, "yyyy/MM/dd");
String now = StringUtils.now("yyyy-MM-dd HH:mm:ss");
```

> 所有日期方法都使用 JVM 默认时区和默认 `Locale`；没有线程安全共享问题（每次调用新建 `SimpleDateFormat`），但结果会受设备时区/系统语言影响。

---

## 23. 集合互转（源码分组：集合互转）

| 方法签名 | 返回值 | 说明 |
|----------|--------|------|
| `toList(str: String?, vararg delimiters: String): List<String>` | `List<String>` | `str` 为 `null` 返回空列表；把每个分隔符用 `Regex.escape` 转义后用正则或运算竖线连接成正则，分割后对每段 `trim()` 并过滤空串。分隔符是**字面量**，支持多个。**不传分隔符时**正则为空串，会按字符拆开（如 `"abc"` → `[a, b, c]`）。 |
| `toSet(str: String?, delimiter: String = ","): Set<String>` | `Set<String>` | 等价于 `toList(str, delimiter).toSet()`；去重并保持首次出现顺序（`LinkedHashSet`）；`null` 返回空集。 |
| `toMap(str: String?, entryDelimiter: String = ",", kvDelimiter: String = "="): Map<String, String>` | `Map<String, String>` | `null`/空串返回空 Map；按字面量 `entryDelimiter` 分条目，每条按 `kvDelimiter` 最多拆成 2 段（`limit = 2`）；键和值都 `trim()`；没有 `kvDelimiter` 的条目被忽略；重复键后者覆盖前者。 |
| `fromMap(map: Map<String, Any?>?, entryDelimiter: String = ",", kvDelimiter: String = "="): String` | `String` | `map` 为 `null` 返回 `""`；按迭代顺序拼接 `key + kvDelimiter + value`，条目间用 `entryDelimiter`。**不做转义**；`value == null` 会拼成字符串 `"null"`。 |
| `toIntList(str: String?, delimiter: String = ","): List<Int>` | `List<Int>` | 先 `toList(str, delimiter)`，再用 `mapNotNull { it.toIntOrNull() }`，无效或溢出的数字被丢弃；`null` 返回空列表。 |
| `toLongList(str: String?, delimiter: String = ","): List<Long>` | `List<Long>` | 同上，解析为 `Long`，无效项被丢弃。 |
| `fromList<T>(list: List<T>?, separator: String = ",", converter: (T) -> String = { it.toString() }): String` | `String` | `list` 为 `null` 返回 `""`；否则对每个元素调用 `converter` 并用 `separator` 连接。**不过滤 `null` 元素**：默认 `converter` 对 `null` 得到 `"null"`。Java 中第三个参数类型为 `kotlin.jvm.functions.Function1<T, String>`，可传 lambda（已用 Java lambda 验证可编译）。 |

```kotlin
StringUtils.toList("a;b|c", ";", "|")                  // [a, b, c]
StringUtils.toList("abc")                               // [a, b, c]（未传分隔符）
StringUtils.toList(null, ",")                           // []
StringUtils.toSet("a,b,a", ",")                         // [a, b]（LinkedHashSet）
StringUtils.toMap("a=1, b=2", ",", "=")                 // {a=1, b=2}
StringUtils.toMap("a=1,a=2,b", ",", "=")                // {a=2}（无分隔符的 b 被忽略）
StringUtils.fromMap(mapOf("a" to 1, "b" to null))       // "a=1,b=null"
StringUtils.toIntList("1,x, 3", ",")                    // [1, 3]
StringUtils.fromList(listOf("a", null, "b"), "-")       // "a-null-b"
StringUtils.fromList(listOf(1, 2), ",") { "#$it" }      // "#1,#2"
```

```java
List<String> list = StringUtils.toList("a;b|c", ";", "|");
String joined = StringUtils.fromList(Arrays.asList(1, 2), ",", n -> "#" + n); // "#1,#2"
```

---

## 24. JSON（源码分组：JSON）

| 方法签名 | 返回值 | 说明 |
|----------|--------|------|
| `toJson(obj: Any?): String?` | `String?` | `null` 返回 `null`；`String` **原样返回**（不校验、不添加引号）；`JSONObject`/`JSONArray` 返回 `toString()`；`Map` 包成 `JSONObject`；`Collection` 包成 `JSONArray`；`Array<*>` 先转 `List` 再包成 `JSONArray`；**其他任意对象**通过反射遍历 `declaredFields`（`setAccessible(true)`）把字段名/字段值放入 `JSONObject`，单个字段异常会被静默吞掉。注意反射会包含 `static` 字段（在 JDK + `org.json` 实测 `toJson(123)` 输出 `Integer` 的静态常量字段对象），不适合当作通用对象序列化器；也不做循环引用检测。 |
| `formatJson(json: String?): String?` | `String?` | 先尝试 `JSONObject(json).toString(2)`，失败再尝试 `JSONArray(json).toString(2)`，均失败时**原样返回 `json`**（`null` 返回 `null`，非法 JSON 返回原串，不抛异常）。 |
| `getJsonValue(json: String?, key: String): String?` | `String?` | `JSONObject(json).optString(key)`；JSON 非法、为 `null` 或顶层是数组时返回 `null`；**键不存在返回 `""`**（`optString` 默认值）；数字/布尔等会被转成字符串。注意无法用返回值区分“键不存在”和“键值为空串”。 |
| `getJsonNestedValue(json: String?, path: String): Any?` | `Any?` | 按点号路径取嵌套值；顶层必须是 JSON 对象（顶层数组直接返回 `null`）；遇到 `JSONObject` 用 `opt(key)`，遇到 `JSONArray` 把当前路径段 `toInt()` 后按下标取元素；任一层缺失、类型不符、非法 JSON 或 `json == null` 返回 `null`。**只支持点号数组下标**（如 `data.users.0.name`）；源码注释写的 `data.users[0].name` 这种方括号写法实际不支持，返回 `null`。`path` 在 Kotlin 中非空，Java 传 `null` 会抛 `NullPointerException`。 |

```kotlin
StringUtils.toJson(mapOf("a" to 1))                    // 类似 "{\"a\":1}"
StringUtils.toJson("raw text")                         // "raw text"（原样返回）
StringUtils.toJson(123)                                // 反射 Integer 静态字段得到的 JSON 对象，而非 "123"
StringUtils.formatJson("{\"a\":1}")                    // 带 2 空格缩进的美化 JSON
StringUtils.formatJson("not json")                     // "not json"
StringUtils.getJsonValue("{\"a\":1}", "a")             // "1"
StringUtils.getJsonValue("{\"a\":1}", "b")             // ""
StringUtils.getJsonValue("bad", "a")                   // null
StringUtils.getJsonNestedValue(
    "{\"data\":{\"users\":[{\"name\":\"Panda\"}]}}",
    "data.users.0.name"
)                                                      // "Panda"
StringUtils.getJsonNestedValue(
    "{\"data\":{\"users\":[{\"name\":\"Panda\"}]}}",
    "data.users[0].name"
)                                                      // null（不支持方括号）
```

---

## 25. 文件路径（源码分组：文件路径）

| 方法签名 | 返回值 | 说明 |
|----------|--------|------|
| `getFileNameWithoutExt(path: String?): String?` | `String?` | 取最后一个 `/` 之后的部分，再去掉最后一个 `.` 及其后内容；`null` 返回 `null`；无 `.` 时返回整个文件名；`.gitignore` 返回 `""`；`a.tar.gz` 返回 `a.tar`；只识别 `/`，不识别 `\`；以 `/` 结尾返回 `""`。 |
| `getFileExt(path: String?): String?` | `String?` | `path?.substringAfterLast(".", "")`：取**整个路径**最后一个 `.` 之后的内容，没有 `.` 返回 `""`，`null` 返回 `null`。不是基于文件名：`"dir.v1/file"` 会错误返回 `"v1/file"`；`.gitignore` 返回 `"gitignore"`；`a.tar.gz` 返回 `"gz"`；不识别 `\`。 |
| `getParentPath(path: String?): String?` | `String?` | `path?.substringBeforeLast("/")`：取最后一个 `/` 之前的内容；`null` 返回 `null`；**没有 `/` 时返回原字符串本身**；`"/file"` 返回 `""`；`"a/b/"` 返回 `"a/b"`；不解析 `.`/`..`，不识别 `\`。 |
| `joinPath(vararg paths: String?): String` | `String` | 过滤掉 `null` 片段，用 `/` 连接，并把连续多个 `/` 折叠成一个；无参数或全为 `null` 返回 `""`；保留开头的前导 `/`；不解析 `.`/`..`，不把 `\` 转为 `/`。 |
| `normalizePath(path: String?): String?` | `String?` | `null` 返回 `null`；把 `\` 统一成 `/`，再把连续 `/` 折叠成一个；保留前导 `/`；不解析 `.`/`..`；`""` 返回 `""`。 |

```kotlin
StringUtils.getFileNameWithoutExt("/a/b/photo.jpg") // "photo"
StringUtils.getFileNameWithoutExt("archive.tar.gz") // "archive.tar"
StringUtils.getFileNameWithoutExt(".gitignore")     // ""
StringUtils.getFileNameWithoutExt("noext")          // "noext"
StringUtils.getFileExt("photo.JPG")                 // "JPG"
StringUtils.getFileExt("noext")                     // ""
StringUtils.getFileExt("dir.v1/file")               // "v1/file"（实现缺陷）
StringUtils.getParentPath("/a/b/c.txt")             // "/a/b"
StringUtils.getParentPath("file.txt")               // "file.txt"（无分隔符时原样返回）
StringUtils.getParentPath("/file")                  // ""
StringUtils.joinPath("/a/", null, "b/", "c")        // "/a/b/c"
StringUtils.joinPath()                              // ""
StringUtils.normalizePath("C:\\a\\\\b\\c")          // "C:/a/b/c"
```

---

## 26. 颜色（源码分组：颜色）

| 方法签名 | 返回值 | 说明 |
|----------|--------|------|
| `hexToRgb(hex: String?): Triple<Int, Int, Int>?` | `Triple<Int, Int, Int>?` | `null`/空串返回 `null`；删除所有 `#` 后：长度 6 按每 2 位解析为 `(r,g,b)`，长度 3 按每位重复两次解析，其他长度（包括 8 位带透明度）返回 `null`。**长度为 3 或 6 但含非法十六进制字符时抛 `NumberFormatException`**（未捕获），不会返回 `null`。Java 中 `Triple` 可用 `getFirst()/getSecond()/getThird()` 取值。 |
| `rgbToHex(r: Int, g: Int, b: Int, withAlpha: Boolean = false, a: Int = 255): String` | `String` | 返回大写十六进制颜色：`withAlpha=false` 为 `#RRGGBB`；`withAlpha=true` 源码格式串为 `#%02X%02X%02X%02X` 且参数依次为 `r, g, b, a`，因此输出顺序是 **`#RRGGBBAA`**（不是 `#AARRGGBB`）。**不校验/不截断范围**：分量超出 0–255 会产生多于 2 位的十六进制（如 `rgbToHex(256,0,0)` → `"#1000000"`）。使用 `String.format` 默认 `Locale`。 |
| `hexToColorInt(hex: String?): Int?` | `Int?` | 删除所有 `#` 后 `toIntOrNull(16)`；`null`、非法内容、空串返回 `null`。6 位 `RRGGBB` 得到 `0xRRGGBB`；8 位值若最高位使结果超过 `Int.MAX_VALUE`（如 `#FF112233`）则 `toIntOrNull(16)` 溢出返回 `null`；没有透明度处理。 |

> 注：`rgbToHex` 源码实际是 `String.format("#%02X%02X%02X%02X", r, g, b, a)`，即 `withAlpha = true` 时输出顺序为 `#RRGGBBAA`，不是 Android 常见的 `#AARRGGBB`；且未做范围约束。

```kotlin
StringUtils.hexToRgb("#abc")          // Triple(170, 187, 204)
StringUtils.hexToRgb("#FF0000")       // Triple(255, 0, 0)
StringUtils.hexToRgb("#11223344")     // null（不支持 8 位）
StringUtils.hexToRgb("#GGGGGG")       // 抛 NumberFormatException
StringUtils.rgbToHex(255, 0, 0)       // "#FF0000"
StringUtils.rgbToHex(255, 0, 0, true, 128) // "#FF000080"（RRGGBBAA）
StringUtils.rgbToHex(256, 0, 0)       // "#1000000"
StringUtils.hexToColorInt("#112233")  // 0x112233
StringUtils.hexToColorInt("#FF112233") // null
StringUtils.hexToColorInt("bad")      // null
```

```java
Triple<Integer, Integer, Integer> rgb = StringUtils.hexToRgb("#FF0000");
int r = rgb.getFirst();
int g = rgb.getSecond();
int b = rgb.getThird();
```

---

## 27. 压缩（源码分组：压缩）

| 方法签名 | 返回值 | 说明 |
|----------|--------|------|
| `gzipCompress(str: String?): ByteArray?` | `ByteArray?` | `null` 返回 `null`；按默认 UTF-8 转字节后 GZIP 压缩返回字节数组。 |
| `gzipDecompress(bytes: ByteArray?): String?` | `String?` | `null` 返回 `null`；GZIP 解压后按 UTF-8 解码为字符串；数据非法/为空时抛 `IOException`（如 `EOFException`）。 |
| `gzipToBase64(str: String?): String?` | `String?` | `null` 返回 `null`；先 `gzipCompress`，再用 Android `Base64.encodeToString(..., Base64.DEFAULT).trim()`；大数据量时结果中间仍可能含换行（同 `base64Encode`）。 |
| `base64ToGzip(base64: String?): String?` | `String?` | `null` 返回 `null`；`Base64.decode(base64, Base64.DEFAULT)` 后 GZIP 解压并按 UTF-8 解码；非法 Base64 抛 `IllegalArgumentException`，非法 GZIP 数据抛 `IOException`。 |

```kotlin
val compressed = StringUtils.gzipCompress("hello hello hello")
val text = StringUtils.gzipDecompress(compressed)          // "hello hello hello"
val b64 = StringUtils.gzipToBase64("hello hello hello")
val back = StringUtils.base64ToGzip(b64)                   // "hello hello hello"
```

---

## 28. 加密（源码分组：加密）

| 方法签名 | 返回值 | 说明 |
|----------|--------|------|
| `md5(str: String?): String?` | `String?` | 计算 MD5，返回 32 位小写十六进制；`null` 返回 `null`；输入按默认 UTF-8 转字节。 |
| `sha1(str: String?): String?` | `String?` | 计算 SHA-1，返回 40 位小写十六进制；`null` 返回 `null`。 |
| `sha256(str: String?): String?` | `String?` | 计算 SHA-256，返回 64 位小写十六进制；`null` 返回 `null`。 |
| `hmacSha256(str: String?, key: String?): String?` | `String?` | 使用 `HmacSHA256` 计算签名，返回 64 位小写十六进制；`str` 或 `key` 任一为 `null` 返回 `null`；`key` 为空串允许（相当于空密钥 HMAC）；字符串均按默认 UTF-8 转字节。 |

```kotlin
StringUtils.md5("hello")                                   // "5d41402abc4b2a76b9719d911017c592"
StringUtils.sha1("hello")                                  // "aaf4c61ddcc5e8a2dabede0f3b482cd9aea9434d"
StringUtils.sha256("hello")                                // "2cf24dba5fb0a30e26e83b2ac5b9e29e1b161e5c1fa7425e73043362938b9824"
StringUtils.hmacSha256("hello", "secret")                  // 64 位小写十六进制
StringUtils.md5(null)                                      // null
```

> MD5/SHA-1 属于快速哈希，不适合直接用于密码存储；需要密码哈希时请使用专门的慢哈希/KDF 方案。

---

## 29. 文本处理（源码分组：文本处理）

| 方法签名 | 返回值 | 说明 |
|----------|--------|------|
| `countLines(str: String?): Int` | `Int` | `str?.lines()?.size ?: 0`；`null` 返回 0；**空串 `""` 返回 1**；行分隔符识别 CRLF、LF、CR；末尾换行会产生一个额外空行（`"a\n"` → 2）。 |
| `getLine(str: String?, lineNum: Int): String?` | `String?` | 取第 `lineNum` 行，**行号从 1 开始**；`null`、越界、`lineNum <= 0` 返回 `null`；空串的第 1 行返回 `""`。 |
| `countWords(str: String?): Int` | `Int` | 使用 `Regex("\\s+")` 分割、过滤空段后计数；`null` 返回 0；空串或纯 ASCII 空白返回 0；`\s` 为 ASCII 空白语义，全角空格不作为分隔。 |
| `byteLength(str: String?, charset: String = "UTF-8"): Int` | `Int` | 按指定字符集编码后的字节长度；`null` 返回 0；非法字符集名抛 `IllegalCharsetNameException` / `UnsupportedCharsetException`（均为 `IllegalArgumentException` 子类）。 |
| `truncateByBytes(str: String?, maxBytes: Int, charset: String = "UTF-8", suffix: String = "..."): String?` | `String?` | `null` 返回 `null`；字节长度 `<= maxBytes` 时原样返回；否则截取前 `maxBytes - suffix字节数` 个字节并用 `charset` 解码，再拼接 `suffix`。**实现简单，存在三个边界问题**：(1) 按字节硬截断可能切在多字节字符中间，产生替换字符 `U+FFFD`；(2) 当 `maxBytes < suffix` 的字节长度时，`take` 负数抛 `IllegalArgumentException`；(3) 替换字符可能占 3 字节，结果总字节数可能超过 `maxBytes`。另外 `suffix` 的字节长度用默认字符集计算，与 `charset` 不一致时可能偏差。 |
| `toHalfWidth(str: String?): String?` | `String?` | 全角 ASCII（`U+FF01..U+FF5E`）转对应半角（减去 `0xFEE0`）；全角空格 `U+3000` 转半角空格；`null` 返回 `null`；其他字符不变。 |
| `toFullWidth(str: String?): String?` | `String?` | 半角可见 ASCII（`0x21..0x7E`）转对应全角（加上 `0xFEE0`）；半角空格转全角空格 `U+3000`；`null` 返回 `null`；其他字符不变。 |
| `removeEmoji(str: String?): String?` | `String?` | 用正则删除以下码点区间的字符：`U+1F600–1F64F`、`U+1F300–1F5FF`、`U+1F680–1F6FF`、`U+2600–26FF`、`U+2700–27BF`；`null` 返回 `null`。其他 Emoji 区间（国旗、部分新 Emoji、变体选择符等）不在范围内。 |
| `removeSpecialChars(str: String?): String?` | `String?` | 仅保留 `\u4e00-\u9fa5`（常用汉字）、`a-z`、`A-Z`、`0-9`，其余全部删除；`null` 返回 `null`。不保留空格、下划线、重音字母等。 |
| `keepChinese(str: String?): String?` | `String?` | 仅保留 `\u4e00-\u9fa5`；`null` 返回 `null`；扩展区汉字不在范围内。 |
| `keepEnglish(str: String?): String?` | `String?` | 仅保留 ASCII 字母 `a-zA-Z`；`null` 返回 `null`。 |

```kotlin
StringUtils.countLines("a\nb")                         // 2
StringUtils.countLines("")                             // 1（注意）
StringUtils.countLines(null)                           // 0
StringUtils.getLine("a\nb\nc", 2)                      // "b"
StringUtils.getLine("a\nb", 0)                         // null
StringUtils.countWords("hello  world\t!")              // 3
StringUtils.byteLength("中文", "UTF-8")                // 6
StringUtils.truncateByBytes("你好", 10)                // "你好"
StringUtils.truncateByBytes("你好", 4, "UTF-8", "...") // "\uFFFD..."（实际 6 字节，超过 4）
StringUtils.truncateByBytes("你好", 2, "UTF-8", "...") // 抛 IllegalArgumentException
StringUtils.toHalfWidth("ＡＢＣ　１２３")              // "ABC 123"
StringUtils.toFullWidth("ABC 123")                     // "ＡＢＣ　１２３"
StringUtils.removeEmoji("hi😀")                        // "hi"
StringUtils.removeSpecialChars("a_b-中文!")            // "ab中文"
StringUtils.keepChinese("abc中文123")                  // "中文"
StringUtils.keepEnglish("abc中文123")                  // "abc"
```

---

## 30. 二维码（源码分组：二维码）

| 方法签名 | 返回值 | 说明 |
|----------|--------|------|
| `formatQrContent(type: String, content: String): String` | `String` | 按 `type.lowercase()` 生成二维码内容：`"wifi"` → `"WIFI:T:WPA;S:${content};P:password;;"`（**密码硬编码为 `password`**）；`"tel"` → `"tel:$content"`；`"mailto"` → `"mailto:$content"`；`"sms"` → `"sms:$content"`；其他类型原样返回 `content`。不转义 `content` 中的 `;`、`:` 等特殊字符；`type`/`content` 在 Kotlin 中非空。 |
| `parseWifiQr(qrContent: String?): Map<String, String>?` | `Map<String, String>?` | `null` 或**不是以大写 `"WIFI:"` 开头**时返回 `null`；否则截掉前 5 个字符，按 `;` 分割，每段按 `:` 最多拆 2 段，拆出 2 段的放入 Map（保持插入顺序，`LinkedHashMap`），其他段忽略。不做反斜杠转义还原；前缀大小写敏感（`"wifi:..."` 返回 `null`）。 |

```kotlin
StringUtils.formatQrContent("wifi", "MyNet")   // "WIFI:T:WPA;S:MyNet;P:password;;"
StringUtils.formatQrContent("TEL", "123")      // "tel:123"
StringUtils.formatQrContent("unknown", "abc")  // "abc"
StringUtils.parseWifiQr("WIFI:T:WPA;S:MyNet;P:pwd;;")
// {T=WPA, S=MyNet, P=pwd}
StringUtils.parseWifiQr("wifi:T:WPA;;")        // null
StringUtils.parseWifiQr("WIFI:")              // {}（空前缀后的空 Map）
```

---

## 31. 单位转换（源码分组：单位转换）

| 方法签名 | 返回值 | 说明 |
|----------|--------|------|
| `formatFileSize(size: Long, decimal: Int = 2): String` | `String` | 以 1024 为进制在 `B/KB/MB/GB/TB/PB` 间自动换算，`String.format("%.${decimal}f %s", value, unit)`。使用默认 `Locale`（如德语区小数点为逗号）；负数不进入除法循环，直接按 `B` 输出（如 `-2048` → `"-2048.00 B"`）；`decimal` 为负时 `String.format` 抛异常。 |
| `formatDuration(seconds: Long): String` | `String` | `hours = seconds / 3600`，`minutes = (seconds % 3600) / 60`，`secs = seconds % 60`；`hours > 0` 输出 `"HH:mm:ss"`，否则输出 `"mm:ss"`。小时数超过 99 不会截断；**负数秒不校验**：`-5` 输出 `"00:-5"`。使用默认 `Locale` 的 `String.format`。 |
| `formatDistance(meters: Double, decimal: Int = 2): String` | `String` | `meters < 1000` → `"%.0f m"`（`decimal` 不生效）；`1000 <= meters < 10000` → `"%.${decimal}f km"`；`>= 10000` → 固定 `"%.1f km"`（忽略 `decimal`）。使用默认 `Locale`。 |
| `formatNumberWithUnit(num: String?, decimal: Int = 1): String?` | `String?` | 先 `toDouble(num)`（`null`/非法按 0）：`>= 100000000` → `"%.${decimal}f亿"`；`>= 10000` → `"%.${decimal}f万"`；否则**原样返回 `num`**（所以 `null` 返回 `null`，`"9999"` 返回 `"9999"`，非法字符串也原样返回）。使用默认 `Locale`。 |

```kotlin
StringUtils.formatFileSize(1024)            // "1.00 KB"
StringUtils.formatFileSize(1536000)         // "1.46 MB"
StringUtils.formatFileSize(-2048)           // "-2048.00 B"
StringUtils.formatDuration(61)              // "01:01"
StringUtils.formatDuration(3661)            // "01:01:01"
StringUtils.formatDuration(-5)              // "00:-5"（负数不处理）
StringUtils.formatDistance(999)             // "999 m"
StringUtils.formatDistance(1500)            // "1.50 km"
StringUtils.formatDistance(15000)           // "15.0 km"
StringUtils.formatNumberWithUnit("12345")   // "1.2万"
StringUtils.formatNumberWithUnit("250000000") // "2.5亿"
StringUtils.formatNumberWithUnit("9999")    // "9999"
StringUtils.formatNumberWithUnit(null)      // null
```

---

## 32. 模板引擎（源码分组：模板引擎）

| 方法签名 | 返回值 | 说明 |
|----------|--------|------|
| `template(template: String?, params: Map<String, Any?>): String?` | `String?` | `template == null` 返回 `null`；否则遍历 `params`，把字面量占位符 `{key}` 替换为 `value?.toString() ?: ""`。未出现的占位符保持原样；不做转义/递归解析；替换按 Map 迭代顺序依次执行（后替换的值可能包含前面已替换进来的占位符，取决于顺序）。`params` 在 Kotlin 中非空，Java 传 `null` 抛 `NullPointerException`。 |
| `templateBatch(template: String?, list: List<Map<String, Any?>>): List<String?>` | `List<String?>` | 对 `list` 中每个参数 Map 调用 `template(template, it)` 并返回结果列表；`template == null` 时返回等长的 `null` 列表；`list` 非空约束同 Kotlin 签名（Java 传 `null` 抛 NPE）。 |
| `mustache(template: String?, params: Map<String, Any?>): String?` | `String?` | 与 `template` 相同，但占位符语法为双层花括号 `{{key}}`；`template == null` 返回 `null`；`value` 为 `null` 时替换为空串 `""`。 |

```kotlin
StringUtils.template("Hello {name}!", mapOf("name" to "World"))        // "Hello World!"
StringUtils.template("Hi {name} {x}", mapOf("name" to null))           // "Hi  {x}"
StringUtils.mustache("Hi {{name}}", mapOf("name" to "Bob"))            // "Hi Bob"
StringUtils.templateBatch("{a}", listOf(mapOf("a" to 1), mapOf("a" to 2))) // ["1", "2"]
StringUtils.template(null, emptyMap())                                 // null
```

```java
String s = StringUtils.template("Hello {name}!", java.util.Map.of("name", "World"));
```

---

## 33. 正则工具（源码分组：正则工具）

| 方法签名 | 返回值 | 说明 |
|----------|--------|------|
| `extractGroups(str: String?, regex: String?): List<List<String>>` | `List<List<String>>` | `str` 或 `regex` 为 `null` 返回空列表；用 `Pattern.compile(regex)` 循环 `find()`，每个匹配返回一个分组列表，下标 0 为整个匹配，其后为各捕获组；未参与匹配的可选组用 `""` 填充。无匹配返回空列表；非法正则抛 `PatternSyntaxException`。 |
| `extractFirst(str: String?, regex: String?): String?` | `String?` | 返回第一个匹配的完整字符串（不是分组）；`str == null` 返回 `null`；无匹配返回 `null`；非法正则抛 `PatternSyntaxException`。**注意**：`str` 非空而 `regex == null` 时，`Pattern.compile(null)` 会抛 `NullPointerException`（实测），不是返回 `null`。 |
| `replaceWithCallback(str: String?, regex: String, callback: (MatchResult) -> String): String?` | `String?` | `str == null` 返回 `null`；用 `regex.toRegex().replace(str) { callback(it) }` 对每个匹配调用 `callback` 并用返回值替换；非法正则抛 `PatternSyntaxException`；回调抛出的异常会向外传播。Java 中 `callback` 类型为 `kotlin.jvm.functions.Function1<MatchResult, String>`，可传 lambda（已用 Java lambda 验证可编译）。 |
| `isMatch(str: String?, regex: String?): Boolean` | `Boolean` | `str == null` 或 `regex == null` 返回 `false`；用 `str.matches(regex)` 做**整串完全匹配**（隐式锚定整个字符串，不是 `find`）；非法正则抛 `PatternSyntaxException`。 |
| `splitWithDelimiter(str: String?, regex: String): List<String>` | `List<String>` | `str == null` 返回空列表；按正则查找所有分隔符，把非空文本片段与每个匹配到的分隔符本身依次放入结果列表（不合并连续分隔符，空文本段不加入）。非法正则抛 `PatternSyntaxException`。 |

```kotlin
StringUtils.extractGroups("a1b22", "(\\d)(\\d)?")
// [[1, 1, ""], [22, 2, 2]]
StringUtils.extractFirst("abc123def", "\\d+")       // "123"
StringUtils.extractFirst("abc", "\\d+")             // null
StringUtils.extractFirst("abc", null)               // 抛 NullPointerException
StringUtils.replaceWithCallback("a1b2", "\\d") { m -> "[${m.value}]" } // "a[1]b[2]"
StringUtils.isMatch("abc123", "abc\\d+")            // true（整串匹配）
StringUtils.isMatch("abc123", "\\d+")               // false（要求整串）
StringUtils.splitWithDelimiter("a1b22c", "\\d+")    // [a, 1, b, 22, c]
```

```java
import kotlin.text.MatchResult;

String replaced = StringUtils.replaceWithCallback("a1b2", "\\d", m -> "[" + m.getValue() + "]");
```

---

## 34. 差异对比（源码分组：差异对比）

| 方法签名 | 返回值 | 说明 |
|----------|--------|------|
| `diffLines(old: String?, new: String?): List<DiffResult>` | `List<DiffResult>` | 任一参数为 `null` 返回空列表；否则按行（`lines()`，支持 CRLF/LF/CR）**按相同行下标逐行比较**，不是 LCS/最短编辑脚本算法：`old` 缺行 → `ADDED`，`new` 缺行 → `REMOVED`，两行不同 → `MODIFIED`，相同 → `UNCHANGED`。因此在中间插入一行会导致其后所有行都标记为 `MODIFIED`。`DiffResult` 为 `data class DiffResult(val type: DiffType, val lineNum: Int, val oldLine: String?, val newLine: String?)`，`lineNum` 从 1 开始。 |
| `unifiedDiff(old: String?, new: String?, oldName: String = "old", newName: String = "new"): String` | `String` | 任一参数为 `null` 返回 `""`；否则先 `diffLines`，输出 `--- oldName`、`+++ newName` 两行头部，再逐条输出：`REMOVED` → `-oldLine`，`ADDED` → `+newLine`，`UNCHANGED` → ` oldLine`（前置一个空格），`MODIFIED` → 先 `-oldLine` 再 `+newLine`。每行末尾追加换行符；没有 hunk 头（`@@`）或上下文行数控制，不是严格的 GNU Unified Diff。 |

嵌套类型：

```kotlin
enum class DiffType { ADDED, REMOVED, MODIFIED, UNCHANGED }

data class DiffResult(
    val type: DiffType,
    val lineNum: Int,
    val oldLine: String?,
    val newLine: String?
)
```

```kotlin
for (d in StringUtils.diffLines("a\nb", "a\nc")) {
    println("${d.type} ${d.lineNum} ${d.oldLine} -> ${d.newLine}")
}
// UNCHANGED 1 a -> a
// MODIFIED 2 b -> c

StringUtils.unifiedDiff("a\nb", "a\nc")
// "--- old\n+++ new\n a\n-b\n+c\n"（具体换行由 appendLine 追加）
```

```java
import cn.panda.utils.library.StringUtils;
import cn.panda.utils.library.StringUtils.Companion.DiffResult;
import cn.panda.utils.library.StringUtils.Companion.DiffType;

for (DiffResult d : StringUtils.diffLines("a\nb", "a\nc")) {
    DiffType type = d.getType();
    int lineNum = d.getLineNum();
    String oldLine = d.getOldLine();
    String newLine = d.getNewLine();
}
```

---

## 35. 其他工具（源码分组：其他工具）

| 方法签名 | 返回值 | 说明 |
|----------|--------|------|
| `toSlug(str: String?): String?` | `String?` | `null` 返回 `null`；先 `lowercase()`（与区域设置无关），删除不属于 `[a-z0-9\s-]` 的字符（中文等非拉丁字符直接删除，不做音译），`trim()` 后把连续空白替换为 `-`，再把连续 `-` 合并为 `-`。首尾已有的 `-` 不会被 `trim()` 去掉（`trim()` 只去空白），但连续 `-` 会合并。 |
| `toAcronym(str: String?): String?` | `String?` | `null` 返回 `null`；按空白分割，取每个非空词的首字符并 `uppercase()` 后拼接；空串返回 `""`。 |
| `escapeRegex(str: String?): String?` | `String?` | `Regex.escape(str)`，返回包裹在 `\Q...\E` 中的字面量转义字符串（如 `"a.b*c"` → `"\\Qa.b*c\\E"`）；`null` 返回 `null`。 |
| `escapeSql(str: String?): String?` | `String?` | 将单引号 `'` 替换为两个单引号 `''`；`null` 返回 `null`。仅做这一种替换，不处理反斜杠/注释等其他 SQL 注入面，不能替代参数化查询。 |
| `escapeJson(str: String?): String?` | `String?` | 按顺序转义：`\`→`\\`、`"`→`\"`、退格→`\b`、换行→`\n`、回车→`\r`、制表→`\t`；`null` 返回 `null`。**不添加首尾双引号**；不转义 `\f` 和其他控制字符，也不转义 Unicode。 |
| `containsChinese(str: String?): Boolean` | `Boolean` | 任一字符码点位于 `0x4E00..0x9FA5` 返回 `true`；`null`/空串返回 `false`。 |
| `containsJapanese(str: String?): Boolean` | `Boolean` | 任一 char 位于平假名 `0x3040..0x309F` 或片假名 `0x30A0..0x30FF` 返回 `true`；`null` 返回 `false`。不含汉字（汉字属于 `containsChinese` 范围），纯汉字日文会返回 `false`。 |
| `containsKorean(str: String?): Boolean` | `Boolean` | 任一 char 位于 `0xAC00..0xD7AF`（Hangul 音节）返回 `true`；`null` 返回 `false`；不包含韩文字母/兼容字母区。 |
| `containsEmoji(str: String?): Boolean` | `Boolean` | 用 `codePoints()` 判断是否包含以下区间的码点：`1F600–1F64F`、`1F300–1F5FF`、`1F680–1F6FF`、`2600–26FF`、`2700–27BF`；`null` 返回 `false`。与 `removeEmoji` 的区间一致，未覆盖全部 Emoji。 |
| `getDisplayWidth(str: String?): Int` | `Int` | `null` 返回 0；对每个 char：`code > 0xFF` 计 2，否则计 1。因此中文等宽字符为 2、ASCII 为 1；不处理组合字符、零宽字符、Emoji（代理对两个 char 各计 2，共 4）。 |
| `padToWidth(str: String?, width: Int, padChar: Char = ' ', left: Boolean = false): String?` | `String?` | `str == null` 返回 `null`；按 `getDisplayWidth(str)` 计算当前宽度，若已 `>= width` 原样返回；否则用 `padChar` 填充 `width - 当前宽度` 个字符：`left = true` 填在左侧，默认（`false`）填在右侧。每个填充字符按 1 列假设，若 `padChar` 本身是全角/宽字符，实际显示宽度会超出。 |
| `alignColumns(rows: List<List<String?>>, padding: Int = 2): String` | `String` | `rows` 为空返回 `""`；计算每列在所有行中的最大显示宽度（缺失单元格宽度按 0），每行每个单元格右侧补空格到 `colWidths[i] + padding`，行内单元格直接拼接，行间用 `\n` 连接；行尾保留 padding 个空格；行长度不一致时短行不会补齐尾部列；**行内 `null` 单元格经 `padToWidth(null, ...)` 返回 `null`，`joinToString` 会把它输出成文本 `"null"`**。 |
| `addNumbering(lines: List<String?>, start: Int = 1, format: String = "%d."): List<String?>` | `List<String?>` | 按 `i` 从 0 开始生成 `"${format.format(start + i)} ${line ?: ""}"`；`format` 为 `String.format` 模式，使用默认 `Locale`；`null` 行替换为空串；`format` 非法会抛异常。 |
| `addChineseNumbering(lines: List<String?>): List<String?>` | `List<String?>` | 每行生成 `"${toChineseNumber((i + 1).toString())}、${line ?: ""}"`，编号从 1 开始，例如 `["a", "b"]` → `["一、a", "二、b"]`；`null` 行替换为空串。 |
| `tree(lines: List<String?>, indent: String = "  ", branch: String = "├─ ", lastBranch: String = "└─ "): String` | `String` | 每行输出 `prefix + (line ?: "")`，最后一行用 `lastBranch`，其余用 `branch`，行间用 `\n` 连接；空列表返回 `""`。**`indent` 参数虽然存在但源码中完全没有使用**，输出不会缩进、也没有多层级结构。 |

```kotlin
StringUtils.toSlug("Hello, World! 你好")          // "hello-world"
StringUtils.toSlug("")                             // ""
StringUtils.toAcronym("Hello World")               // "HW"
StringUtils.toAcronym("hello world")               // "HW"
StringUtils.escapeRegex("a.b*c")                   // "\\Qa.b*c\\E"
StringUtils.escapeSql("it's")                      // "it''s"
StringUtils.escapeJson("a\"b\\c\n")                // "a\\\"b\\\\c\\n"
StringUtils.containsChinese("hello 中文")          // true
StringUtils.containsJapanese("こんにちは")         // true
StringUtils.containsKorean("안녕")                  // true
StringUtils.containsEmoji("hi😀")                  // true
StringUtils.getDisplayWidth("中文a")               // 5
StringUtils.padToWidth("中文", 6)                   // "中文  "（4 + 2）
StringUtils.padToWidth("ab", 4, '0', true)         // "00ab"

val rows = listOf(listOf("a", "b"), listOf("中文", "x"))
StringUtils.alignColumns(rows, 1)
// "a    b \n中文 x "（每行末尾保留 padding 空格）
StringUtils.addNumbering(listOf("a", null), 1, "%d.")
// ["1. a", "2. "]
StringUtils.addChineseNumbering(listOf("a", "b"))
// ["一、a", "二、b"]
StringUtils.tree(listOf("a", "b"))
// "├─ a\n└─ b"（indent 未生效）
```

```java
StringUtils.tree(Arrays.asList("a", "b"), "  ", "|- ", "`- ");
StringUtils.addNumbering(Arrays.asList("a", "b"), 1, "%d.");
```
