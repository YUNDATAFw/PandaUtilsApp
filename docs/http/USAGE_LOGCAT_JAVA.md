# LogCat Java 使用文档

`LogCat` 是 HttpUtils 内置的 OkHttp 拦截器，提供三种日志模式、JSON 格式化、敏感数据脱敏、URL 黑白名单过滤、状态码过滤、自定义日志回调等功能。

**本文档所有示例均为 Java 代码。** 如需 Kotlin 版参见 `USAGE_LOGCAT.md`。

---

## 目录

- [1. 快速开始](#1-快速开始)
- [2. 创建与配置](#2-创建与配置)
  - [2.1 builder() 工厂方法](#21-builder-工厂方法)
  - [2.2 配置方法详解](#22-配置方法详解)
- [3. 日志级别](#3-日志级别)
  - [3.1 LogLevel 枚举](#31-loglevel-枚举)
  - [3.2 日志过滤规则](#32-日志过滤规则)
- [4. 三种拦截器模式](#4-三种拦截器模式)
  - [4.1 getInterceptor() 方法](#41-getinterceptor-方法)
  - [4.2 BASIC — 基础日志](#42-basic--基础日志)
  - [4.3 DETAILED — 详细日志](#43-detailed--详细日志)
  - [4.4 FILE_TRANSFER — 文件传输日志](#44-file_transfer--文件传输日志)
- [5. 核心功能](#5-核心功能)
  - [5.1 JSON 格式化输出](#51-json-格式化输出)
  - [5.2 敏感数据脱敏](#52-敏感数据脱敏)
  - [5.3 URL 黑白名单过滤](#53-url-黑白名单过滤)
  - [5.4 状态码过滤](#54-状态码过滤)
  - [5.5 线程信息显示](#55-线程信息显示)
  - [5.6 自定义日志 Tag](#56-自定义日志-tag)
  - [5.7 自定义日志回调](#57-自定义日志回调)
- [6. 手动日志输出](#6-手动日志输出)
- [7. 响应体处理机制](#7-响应体处理机制)
- [8. 请求体安全读取](#8-请求体安全读取)
- [9. 完整示例](#9-完整示例)

---

## 1. 快速开始

```java
import cn.panda.utils.library.HttpUtils.interceptor.LogCat;
import okhttp3.Interceptor;

// 1. 创建 LogCat 实例并配置
LogCat logCat = LogCat.builder()
    .logLevel(LogCat.LogLevel.DEBUG)
    .logTag("AppHTTP")
    .formatJson(true)
    .build();

// 2. 获取拦截器
Interceptor interceptor = logCat.getInterceptor(LogCat.InterceptorType.DETAILED);

// 3. 添加到 HttpClientJava
HttpClientJava client = HttpClientJava.builder()
    .addInterceptor(interceptor)
    .build();
```

---

## 2. 创建与配置

### 2.1 builder() 工厂方法

#### `static LogCat builder()`

获取 LogCat 实例的唯一入口。

| 项目 | 说明 |
|------|------|
| **功能** | 创建新的 LogCat 实例 |
| **参数** | 无 |
| **返回值** | `LogCat` — 新创建的实例，可通过链式方法配置 |
| **调用** | `LogCat.builder()` |
| **注意** | 每次调用返回**全新**实例。`build()` 非必需，但建议显式调用以标明配置完成 |

```java
// 标准用法
LogCat logCat = LogCat.builder()
    .logLevel(LogCat.LogLevel.DEBUG)
    .logTag("AppHTTP")
    .formatJson(true)
    .build();

// build() 非必需，配置方法返回 LogCat 自身
LogCat logCat2 = LogCat.builder()
    .logLevel(LogCat.LogLevel.INFO);
    // .build() 可省略，但建议保留
```

### 2.2 配置方法详解

所有配置方法返回 `LogCat` 自身，支持链式调用。配置完毕后通过 `getInterceptor()` 获取 OkHttp `Interceptor`。

---

#### `LogCat logLevel(LogCat.LogLevel level)`

设置日志输出级别，低于该级别的日志将被过滤不输出。

| 项目 | 说明 |
|------|------|
| **功能** | 控制日志输出的详细程度。仅输出级别 ordinal ≥ 当前 level 的日志（VERBOSE=0 → ASSERT=5） |
| **参数** | `level: LogCat.LogLevel` — 枚举值：`VERBOSE`、`DEBUG`、`INFO`、`WARN`、`ERROR`、`ASSERT`、`NONE` |
| **默认值** | `LogCat.LogLevel.DEBUG` |
| **返回值** | `LogCat` — 当前实例，用于链式调用 |
| **使用场景** | 开发设 `DEBUG`、生产设 `WARN`、紧急关闭设 `NONE` |
| **示例** | `LogCat.builder().logLevel(LogCat.LogLevel.WARN)` |

```java
// 只输出 WARN 及以上级别
LogCat.builder().logLevel(LogCat.LogLevel.WARN);

// 关闭所有日志
LogCat.builder().logLevel(LogCat.LogLevel.NONE);
```

---

#### `LogCat logTag(String tag)`

设置日志输出的标签（Tag）。

| 项目 | 说明 |
|------|------|
| **功能** | 自定义日志 Tag，所有输出以 `[$tag]` 开头，便于过滤 |
| **参数** | `tag: String` — 任意字符串，建议用应用名或模块名 |
| **默认值** | `"HttpUtils-LogCat"` |
| **返回值** | `LogCat` — 当前实例，用于链式调用 |
| **示例** | `LogCat.builder().logTag("MyApp")` |

```java
LogCat.builder().logTag("AppHTTP");
// 输出格式: [AppHTTP] [2026-06-28 10:30:00.123] [main] 消息内容
```

---

#### `LogCat formatJson(boolean enable)`

控制是否对 JSON 字符串格式化缩进后输出。

| 项目 | 说明 |
|------|------|
| **功能** | 自动检测以 `{` 或 `[` 开头的 body，按 4 空格缩进格式化 |
| **参数** | `enable: boolean` — `true` 开启，`false` 关闭 |
| **默认值** | `true` |
| **返回值** | `LogCat` — 当前实例，用于链式调用 |
| **使用场景** | 开启便于调试阅读，关闭减少日志体积 |
| **示例** | `LogCat.builder().formatJson(false)` |

```java
LogCat.builder().formatJson(true);

// 格式化效果:
// 原始: {"name":"Alice","age":30}
// 输出:
// {
//     "name": "Alice",
//     "age": 30
// }
```

---

#### `LogCat showThreadInfo(boolean enable)`

控制日志中是否显示当前线程名称。

| 项目 | 说明 |
|------|------|
| **功能** | 在线程名前添加 `[线程名]`，便于追踪异步请求的执行线程 |
| **参数** | `enable: boolean` — `true` 显示，`false` 隐藏 |
| **默认值** | `true` |
| **返回值** | `LogCat` — 当前实例，用于链式调用 |
| **使用场景** | 调试多线程问题时开启，生产关闭减少冗余 |
| **示例** | `LogCat.builder().showThreadInfo(false)` |

```java
LogCat.builder().showThreadInfo(false);
```

---

#### `LogCat maskSensitiveData(boolean enable)`

控制是否对敏感数据自动脱敏。

| 项目 | 说明 |
|------|------|
| **功能** | 自动扫描请求头、请求体、响应体中的敏感信息并替换为掩码 |
| **参数** | `enable: boolean` — `true` 开启脱敏，`false` 原始输出 |
| **默认值** | `true` |
| **返回值** | `LogCat` — 当前实例，用于链式调用 |
| **安全提示** | 生产环境**必须开启**，防止 Token、密码等泄露 |
| **脱敏规则** | 见下方表格 |

```java
LogCat.builder().maskSensitiveData(true);
```

脱敏规则：

| 敏感类型 | 匹配规则 | 脱敏效果 |
|----------|----------|----------|
| 手机号 | `1[3-9]\d{9}` | `138****1234` |
| 身份证 | `\d{17}[0-9Xx]` | `110101********1234` |
| Token/Authorization | 匹配 `token:`、`authorization:`、`bearer:` 后的值 | `token:****` |
| 密码 | 匹配 `password:`、`pwd:` 后的值 | `password:****` |
| 银行卡号 | `\d{16,19}` | `6222 **** **** 1234` |

---

#### `LogCat sink(LogSink sink)`

覆盖日志出口（D8）。默认出口是 `LogSinks.INSTANCE.getDefault()`，即 `AndroidLogSink`（`android.util.Log`）。

| 项目 | 说明 |
|------|------|
| **功能** | 把当前 `LogCat` 的日志改写到自定义 `LogSink`（Java 可直接用 lambda） |
| **参数** | `sink: LogSink` — 函数式接口 `void log(LogLevel level, String tag, String message)` |
| **默认值** | `null`（使用全局 `LogSinks`） |
| **返回值** | `LogCat` — 当前实例，用于链式调用 |
| **示例** | 见下方 |

```java
import cn.panda.utils.library.HttpUtils.interceptor.LogSink;

LogCat logCat = LogCat.builder()
    .logTag("AppHTTP")
    .sink((level, tag, message) -> {
        // 写入文件 / 上传 / 自定义控制台
        logWriter.write("[" + level + "][" + tag + "] " + message);
    })
    .build();
```

---

#### `LogCat maxBodyBytes(long bytes)`

响应体日志取样上限（H1-1），默认 `256 * 1024`。

| 项目 | 说明 |
|------|------|
| **功能** | 只 `peekBody(maxBodyBytes)` 取样日志，不消费原始 body；超出时追加 `[TRUNCATED: ...]` |
| **参数** | `bytes: long` — 取样字节数；负数表示不限制（不建议） |
| **默认值** | `256 * 1024` |
| **返回值** | `LogCat` — 当前实例，用于链式调用 |

```java
LogCat.builder().maxBodyBytes(64 * 1024); // 只记录前 64KB
```

---

#### `LogCat urlWhitelist(String... urls)`

设置 URL 白名单，仅记录包含指定关键字的 URL。

| 项目 | 说明 |
|------|------|
| **功能** | 白名单模式：仅记录 URL 中包含任意一个指定关键字的请求 |
| **参数** | `urls: String...` — 可变参数，URL 关键字，匹配方式 `url.contains(keyword)` |
| **默认值** | 空（不过滤，记录所有） |
| **返回值** | `LogCat` — 当前实例，用于链式调用 |
| **使用场景** | 只关心特定 API 的日志，屏蔽第三方请求 |
| **注意** | 白名单非空时黑名单无效 |

```java
// 仅记录 api.example.com 和 example.org 的请求
LogCat.builder().urlWhitelist("api.example.com", "example.org");
```

---

#### `LogCat urlBlacklist(String... urls)`

设置 URL 黑名单，屏蔽包含指定关键字的 URL。

| 项目 | 说明 |
|------|------|
| **功能** | 不记录 URL 中包含指定关键字的请求 |
| **参数** | `urls: String...` — 可变参数，URL 关键字 |
| **默认值** | 空（不过滤，记录所有） |
| **返回值** | `LogCat` — 当前实例，用于链式调用 |
| **使用场景** | 屏蔽统计、广告等不关心的请求 |
| **注意** | 白名单非空时此设置无效 |

```java
// 不记录 analytics 和 ads 域名的请求
LogCat.builder().urlBlacklist("analytics.example.com", "ads.example.com");
```

---

#### `LogCat statusCodeFilter(int... codes)`

设置状态码过滤器，仅打印指定状态码的响应。

| 项目 | 说明 |
|------|------|
| **功能** | 仅对状态码在列表中的响应输出日志 |
| **参数** | `codes: int...` — 可变参数，HTTP 状态码，如 `200`、`404` |
| **默认值** | 空（不过滤，打印所有） |
| **返回值** | `LogCat` — 当前实例，用于链式调用 |
| **限制** | 仅对 `BASIC`、`DETAILED` 模式有效 |

```java
// 仅打印 200 和 302 的响应
LogCat.builder().statusCodeFilter(200, 302);

// 仅打印错误
LogCat.builder().statusCodeFilter(400, 401, 403, 404, 500, 502, 503);
```

---

#### `LogCat logCallback(Function3<LogCat.LogLevel, String, String, Unit> callback)`

设置自定义日志处理回调。

| 项目 | 说明 |
|------|------|
| **功能** | 每次输出日志时，除了写入 `LogSink`，还会调用此回调 |
| **参数** | Kotlin 函数类型 `(LogLevel, String, String) -> Unit`；Java lambda **必须返回** `kotlin.Unit.INSTANCE` |
| **默认值** | `null`（不额外处理） |
| **返回值** | `LogCat` — 当前实例，用于链式调用 |
| **注意** | 回调在手动日志和拦截器日志中都会触发。回调内不应抛出异常 |
| **推荐** | Java 侧更推荐用 [`sink(LogSink)`](#logcat-sinklogsink-sink)，没有 `Unit` 返回值的负担 |

```java
import kotlin.Unit;

LogCat.builder().logCallback((level, tag, message) -> {
    if (level == LogCat.LogLevel.ERROR) {
        CrashReporter.log("[" + tag + "] " + message);
    }
    return Unit.INSTANCE;
});
```

### 链式调用完整示例

```java
LogCat logCat = LogCat.builder()
    .logLevel(LogCat.LogLevel.VERBOSE)
    .logTag("MyApp")
    .formatJson(true)
    .showThreadInfo(true)
    .maskSensitiveData(true)
    .urlWhitelist("api.example.com")
    .statusCodeFilter(200, 201, 302)
    .maxBodyBytes(64 * 1024)
    .sink((level, tag, msg) -> logWriter.write("[" + level + "][" + tag + "] " + msg))
    .build();
```

---

## 3. 日志级别

### 3.1 LogLevel 枚举

日志级别按严重程度升序排列。设置某级别后输出该级别及以上的日志。

```java
// 定义
public enum LogLevel {
    VERBOSE,    // 全部输出
    DEBUG,      // 调试日志
    INFO,       // 信息日志
    WARN,       // 警告日志
    ERROR,      // 错误日志
    ASSERT,     // 断言日志
    NONE        // 关闭所有日志
}
```

| 级别 | ordinal | 输出目标 | 含义 | 推荐场景 |
|------|---------|----------|------|----------|
| `VERBOSE` | 0 | `LogSink` | 全部输出 | 完整调试 |
| `DEBUG` | 1 | `LogSink` | 调试日志 | 开发调试 |
| `INFO` | 2 | `LogSink` | 信息日志 | 关键操作记录 |
| `WARN` | 3 | `LogSink` | 警告日志 | 潜在问题 |
| `ERROR` | 4 | `LogSink` | 错误日志 | 请求失败/异常 |
| `ASSERT` | 5 | `LogSink` | 断言日志 | 严重错误 |
| `NONE` | 6 | — | 关闭日志 | 完全关闭 |

> H1-1 起统一走 `LogSink`（默认 `AndroidLogSink` → `android.util.Log`），不再写 `System.out` / `System.err`。

### 3.2 日志过滤规则

```java
// 仅输出 WARN、ERROR、ASSERT
LogCat.builder().logLevel(LogCat.LogLevel.WARN);

// 关闭所有日志
LogCat.builder().logLevel(LogCat.LogLevel.NONE);

// 输出全部（ordinal ≥ 0）
LogCat.builder().logLevel(LogCat.LogLevel.VERBOSE);
```

---

## 4. 三种拦截器模式

### 4.1 getInterceptor() 方法

#### `Interceptor getInterceptor(LogCat.InterceptorType type)`

获取配置好的 OkHttp 拦截器实例。

| 项目 | 说明 |
|------|------|
| **功能** | 根据类型返回 OkHttp `Interceptor`，该拦截器已应用所有 LogCat 配置 |
| **参数** | `type: LogCat.InterceptorType` — 拦截器类型 |
| **返回值** | `okhttp3.Interceptor` |
| **调用** | `logCat.getInterceptor(LogCat.InterceptorType.DETAILED)` |
| **注意** | 同一 LogCat 实例可多次调用获取不同类型，共享配置 |

#### `InterceptorType` 枚举

```java
public enum InterceptorType {
    BASIC,          // 基础日志
    DETAILED,       // 详细日志（含性能统计）
    FILE_TRANSFER   // 文件传输日志（不读取 body）
}
```

| 类型 | 信息量 | 性能影响 | 读取 body | 推荐环境 |
|------|--------|----------|-----------|----------|
| `BASIC` | 中 | 低 | 是（重建） | 生产 |
| `DETAILED` | 高 | 中 | 是（重建） | 开发/测试 |
| `FILE_TRANSFER` | 少 | 极低 | **不读取** | 大文件传输 |

### 4.2 BASIC — 基础日志

输出 HTTP 方法、URL、状态码、耗时、响应体。

```text
================== REQUEST START ==================
GET https://api.example.com/users?page=1
{Authorization: Bearer ****}
================== REQUEST END ==================

================== RESPONSE START ==================
235ms | Status: 200
{Content-Type: application/json;charset=utf-8}
{
    "users": [...]
}
================== RESPONSE END ==================
```

```java
Interceptor interceptor = logCat.getInterceptor(LogCat.InterceptorType.BASIC);
```

### 4.3 DETAILED — 详细日志

输出 BASIC 全部内容 + 请求/响应头、body 详情、连接耗时、传输速度、响应体大小。

```text
+------------------------------------------------------------------+
|                        REQUEST DETAIL                            |
+------------------------------------------------------------------+
Time: 2026-06-28 10:30:00.123
Method: POST
URL: https://api.example.com/data
Headers:
  Authorization: Bearer ****
  Content-Type: application/json
Body:
  {
      "name": "Alice",
      "age": 30
  }
+------------------------------------------------------------------+

+------------------------------------------------------------------+
|                        RESPONSE DETAIL                           |
+------------------------------------------------------------------+
Total Time: 350ms (Connect: 120ms)
Status: 200 OK
Size: 1.25 KB
Speed: 3571 B/s
Headers:
  Content-Type: application/json;charset=utf-8
Body:
  {
      "id": 1,
      "name": "Alice"
  }
+------------------------------------------------------------------+
```

```java
Interceptor interceptor = logCat.getInterceptor(LogCat.InterceptorType.DETAILED);
```

**性能指标：**

| 字段 | 含义 |
|------|------|
| `Total Time` | 请求总耗时（含 DNS、连接、TLS、传输） |
| `Connect` | 连接建立耗时 |
| `Size` | 响应体大小 |
| `Speed` | 平均传输速率 |

### 4.4 FILE_TRANSFER — 文件传输日志

专为大文件上传/下载设计，不读取 body，仅记录传输元信息。

```text
+------------------------ FILE TRANSFER LOG -----------------------+
URL: https://api.example.com/upload
Size: 15.25 MB
Duration: 2340ms
Speed: 6.52 MB/s
Status: 200
+--------------------------------------------------------------------+
```

```java
Interceptor interceptor = logCat.getInterceptor(LogCat.InterceptorType.FILE_TRANSFER);
```

**自动判断传输类型：**

| 条件 | 标记为 |
|------|--------|
| POST + MultipartBody | `UPLOAD` |
| 响应体非空且非 text | `DOWNLOAD` |
| 其他 | `NORMAL` |

---

## 5. 核心功能

### 5.1 JSON 格式化输出

```java
// 开启（默认）
LogCat.builder().formatJson(true);

// 关闭
LogCat.builder().formatJson(false);
```

支持 `{}` 和 `[]` 开头的 JSON，解析失败输出原始字符串。格式化效果：

```text
// 原始
{"name":"Alice","address":{"city":"Beijing"}}

// 格式化后
{
    "name": "Alice",
    "address": {
        "city": "Beijing"
    }
}
```

### 5.2 敏感数据脱敏

```java
// 开启（默认）
LogCat.builder().maskSensitiveData(true);

// 关闭（仅调试用）
LogCat.builder().maskSensitiveData(false);
```

脱敏规则：

| 类型 | 识别方式 | 效果 |
|------|----------|------|
| 手机号 | `1[3-9]` 开头的 11 位数字 | `138****1234` |
| 身份证 | 17 位数字 + 数字/X/x | `110101********1234` |
| Token | 匹配 `token:`、`authorization:`、`bearer:` 后值 | `token:****` |
| 密码 | 匹配 `password:`、`pwd:` 后值 | `password:****` |
| 银行卡 | 16-19 位数字 | `6222 **** **** 1234` |

### 5.3 URL 黑白名单过滤

```java
// 白名单：仅记录这些 URL
LogCat.builder().urlWhitelist("api.example.com", "example.org");

// 黑名单：不记录这些 URL（白名单为空时生效）
LogCat.builder().urlBlacklist("analytics.example.com", "ads.example.com");
```

优先级：白名单 > 黑名单。

### 5.4 状态码过滤

```java
// 仅打印成功和重定向
LogCat.builder().statusCodeFilter(200, 201, 302);

// 仅打印错误
LogCat.builder().statusCodeFilter(400, 401, 403, 404, 500, 502);
```

对 `BASIC` 和 `DETAILED` 模式有效。

### 5.5 线程信息显示

```java
LogCat.builder().showThreadInfo(true);   // 默认 true
LogCat.builder().showThreadInfo(false);  // 隐藏线程名
```

开启时格式：`[Tag] [时间] [线程名] 消息`

### 5.6 自定义日志 Tag

```java
LogCat.builder().logTag("AppHTTP");
// 默认 "HttpUtils-LogCat"
```

### 5.7 自定义日志出口

Java 侧推荐用 `sink(LogSink)`（无返回值负担）：

```java
LogCat.builder().sink((level, tag, message) -> {
    // 写入文件
    try (FileWriter fw = new FileWriter(logFile, true)) {
        fw.write("[" + level + "][" + tag + "] " + message + "\n");
    } catch (IOException e) {
        // 日志失败不影响主流程
    }

    // 上报错误
    if (level == LogCat.LogLevel.ERROR) {
        crashReportApi.upload(message);
    }
});
```

`logCallback` 仍然可用，但 Java lambda 必须返回 `kotlin.Unit.INSTANCE`（见 [2.2](#logcat-logcallbackfunction3logcatloglevel-string-string-unit-callback)）。

---

## 6. 手动日志输出

LogCat 可不作为拦截器，直接当作日志工具使用。手动日志同样受所有配置影响。

### 手动日志方法

#### `void v(String message)`
输出 `VERBOSE` 级别日志。
- **参数** `message`：日志内容
- **过滤**：`logLevel ≤ VERBOSE` 时输出
- **示例**：`logger.v("Entering method doSomething");`

#### `void d(String message)`
输出 `DEBUG` 级别日志。
- **参数** `message`：日志内容
- **过滤**：`logLevel ≤ DEBUG` 时输出
- **示例**：`logger.d("Response: " + body);`

#### `void i(String message)`
输出 `INFO` 级别日志。
- **参数** `message`：日志内容
- **过滤**：`logLevel ≤ INFO` 时输出
- **示例**：`logger.i("请求成功，状态码: " + code);`

#### `void w(String message)`
输出 `WARN` 级别日志。
- **参数** `message`：日志内容
- **过滤**：`logLevel ≤ WARN` 时输出
- **示例**：`logger.w("重试第 " + retry + " 次");`

#### `void e(String message)`
输出 `ERROR` 级别日志。
- **参数** `message`：日志内容
- **过滤**：`logLevel ≤ ERROR` 时输出
- **示例**：`logger.e("网络请求失败: " + e.getMessage());`

#### `void a(String message)`
输出 `ASSERT` 级别日志。
- **参数** `message`：日志内容
- **过滤**：`logLevel ≤ ASSERT` 时输出
- **示例**：`logger.a("严重错误，需立即处理");`

### 输出格式

```text
[Tag] [时间戳] [线程名] 消息内容
```

### 完整示例

```java
LogCat logger = LogCat.builder()
    .logTag("MyModule")
    .logLevel(LogCat.LogLevel.DEBUG)
    .formatJson(true)
    .maskSensitiveData(true)
    .showThreadInfo(true)
    .build();

logger.d("debug message");
logger.i("info message");
logger.w("warning message");
logger.e("error message");

// 自动脱敏
logger.i("User token: bearer abc123def456");
// 输出: [MyModule] [时间] [main] User token: bearer ****

// JSON 自动格式化
logger.d("{\"name\":\"Alice\",\"age\":30}");
// 输出:
// [MyModule] [时间] [main] {
//     "name": "Alice",
//     "age": 30
// }
```

---

## 7. 响应体处理机制

H1-1 起，LogCat **不再读取并重建 Response**，而是用 `peekBody()` 取样日志：原始 body 不会被消费，下游仍可正常读取。

关键点：
- 只记录文本类（`text/*`，排除 `text/event-stream`、`json`/`xml`/表单等），二进制标记 `[SKIPPED]`
- 未知长度（chunked / SSE 长连接）直接跳过，避免阻塞流式响应
- 只取样 `maxBodyBytes`（默认 256KB），超出追加 `[TRUNCATED: ...]`
- `peekBody()` 只读副本，不存在「重建 Response」的开销
- 不手动解 gzip：应用拦截器拿到的 body 已由 OkHttp 透明解压

---

## 8. 请求体安全读取

| 请求体类型 | 处理方式 |
|-----------|----------|
| `MultipartBody`（文件上传） | 不读内容，仅输出各 part 的 header 和大小 |
| `application/octet-stream` / protobuf | 仅输出 `[Binary Data: 大小]` |
| 普通文本 / JSON | 完整读取并输出 |

```text
// MultipartBody 输出
[Multipart Data]
Part[0]: Content-Disposition: form-data; name="name" (Size: 4 B)
Part[1]: Content-Disposition: form-data; name="file"; filename="photo.jpg" (Size: 1.25 MB)

// 二进制输出
[Binary Data: 15.25 MB]

// JSON 输出
{"name":"Alice","age":30}
```

---

## 9. 完整示例

### 开发环境

```java
LogCat logCat = LogCat.builder()
    .logLevel(LogCat.LogLevel.VERBOSE)
    .logTag("AppHTTP-Debug")
    .formatJson(true)
    .showThreadInfo(true)
    .maskSensitiveData(true)
    .build();

HttpClientJava client = HttpClientJava.builder()
    .addInterceptor(logCat.getInterceptor(LogCat.InterceptorType.DETAILED))
    .build();
```

### 生产环境

```java
LogCat logCat = LogCat.builder()
    .logLevel(LogCat.LogLevel.WARN)
    .logTag("AppHTTP")
    .formatJson(false)
    .showThreadInfo(false)
    .maskSensitiveData(true)  // 安全必须开启
    .sink((level, tag, msg) -> {
        if (level == LogCat.LogLevel.ERROR) {
            remoteLogUploader.upload(tag, msg);
        }
    })
    .build();

HttpClientJava client = HttpClientJava.builder()
    .addInterceptor(logCat.getInterceptor(LogCat.InterceptorType.BASIC))
    .build();
```

### 按环境切换

```java
public class LogCatFactory {
    public static LogCat createForEnvironment(boolean isDebug) {
        if (isDebug) {
            return LogCat.builder()
                .logLevel(LogCat.LogLevel.VERBOSE)
                .logTag("AppHTTP-Debug")
                .formatJson(true)
                .showThreadInfo(true)
                .maskSensitiveData(true)
                .build();
        } else {
            return LogCat.builder()
                .logLevel(LogCat.LogLevel.WARN)
                .logTag("AppHTTP")
                .formatJson(false)
                .showThreadInfo(false)
                .maskSensitiveData(true)
                .build();
        }
    }
}

// 使用
boolean isDebug = true; // 或 BuildConfig.DEBUG
LogCat logCat = LogCatFactory.createForEnvironment(isDebug);
LogCat.InterceptorType type = isDebug
    ? LogCat.InterceptorType.DETAILED
    : LogCat.InterceptorType.BASIC;

HttpClientJava client = HttpClientJava.builder()
    .addInterceptor(logCat.getInterceptor(type))
    .build();
```

### Android Logcat 输出 + 文件持久化

默认 `LogSink` 已经输出到 Android Logcat；这里再叠加文件持久化：

```java
import android.util.Log;

LogCat logCat = LogCat.builder()
    .logTag("AppHTTP")
    .logLevel(LogCat.LogLevel.DEBUG)
    .formatJson(true)
    .maskSensitiveData(true)
    .sink((level, tag, message) -> {
        // Android Logcat
        switch (level) {
            case VERBOSE: Log.v(tag, message); break;
            case DEBUG:   Log.d(tag, message); break;
            case INFO:    Log.i(tag, message); break;
            case WARN:    Log.w(tag, message); break;
            case ERROR:
            case ASSERT:  Log.e(tag, message); break;
        }

        // 文件持久化
        File logFile = new File(context.getCacheDir(),
            "http-" + new SimpleDateFormat("yyyy-MM-dd", Locale.getDefault())
                .format(new Date()) + ".log");
        try (FileWriter fw = new FileWriter(logFile, true)) {
            fw.write("[" + tag + "] " + message + "\n");
        } catch (IOException ignored) {}
    })
    .build();
```

### 文件上传监控

```java
LogCat fileLogCat = LogCat.builder()
    .logTag("FileTransfer")
    .build();

HttpClientJava client = HttpClientJava.builder()
    .addInterceptor(fileLogCat.getInterceptor(
        LogCat.InterceptorType.FILE_TRANSFER))
    .build();

// 上传大文件时输出：
// [UPLOAD] Start: 15.25 MB -> https://example.com/upload
// +------------------------ UPLOAD TRANSFER LOG -----------------------+
// Size: 15.25 MB
// Duration: 2340ms
// Speed: 6.52 MB/s
// Status: 200
// +--------------------------------------------------------------------+
```

### 多拦截器组合

```java
// 调试日志（详细）
LogCat debugLogCat = LogCat.builder()
    .logLevel(LogCat.LogLevel.DEBUG)
    .formatJson(true)
    .build();

// 错误监控（仅错误级别 + 上报）
LogCat errorLogCat = LogCat.builder()
    .logLevel(LogCat.LogLevel.ERROR)
    .sink((level, tag, msg) -> {
        uploadCrashReport(msg);
    })
    .build();

HttpClientJava client = HttpClientJava.builder()
    .addInterceptor(debugLogCat.getInterceptor(
        LogCat.InterceptorType.DETAILED))
    .addInterceptor(errorLogCat.getInterceptor(
        LogCat.InterceptorType.BASIC))
    .build();
```
