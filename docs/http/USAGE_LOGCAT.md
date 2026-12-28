# LogCat 日志拦截器使用文档

`LogCat` 是 HttpUtils 内置的 OkHttp 拦截器，提供三种日志模式、JSON 格式化、敏感数据脱敏、URL 黑白名单过滤、状态码过滤、自定义日志回调等功能。

---

## 目录

- [1. 快速开始](#1-快速开始)
- [2. 创建与配置](#2-创建与配置)
  - [2.1 builder() 工厂方法](#21-builder-工厂方法)
  - [2.2 配置方法总览](#22-配置方法总览)
  - [2.3 链式调用](#23-链式调用)
- [3. 日志级别](#3-日志级别)
  - [3.1 LogLevel 枚举](#31-loglevel-枚举)
  - [3.2 日志过滤规则](#32-日志过滤规则)
- [4. 三种拦截器模式](#4-三种拦截器模式)
  - [4.1 BASIC — 基础日志](#41-basic--基础日志)
  - [4.2 DETAILED — 详细日志](#42-detailed--详细日志)
  - [4.3 FILE_TRANSFER — 文件传输日志](#43-file_transfer--文件传输日志)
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
- [9. Kotlin 完整示例](#9-kotlin-完整示例)
- [10. Java 完整示例](#10-java-完整示例)

---

## 1. 快速开始

### Kotlin

```kotlin
import cn.panda.utils.library.HttpUtils.interceptor.LogCat

val logCat = LogCat.builder()
    .logLevel(LogCat.LogLevel.DEBUG)
    .logTag("AppHTTP")
    .formatJson(true)
    .build()

val client = HttpClient.create {
    addInterceptor(logCat.getInterceptor(LogCat.InterceptorType.DETAILED))
}
```

### Java

```java
import cn.panda.utils.library.HttpUtils.interceptor.LogCat;

LogCat logCat = LogCat.builder()
    .logLevel(LogCat.LogLevel.DEBUG)
    .logTag("AppHTTP")
    .formatJson(true)
    .build();

HttpClientJava client = HttpClientJava.builder()
    .addInterceptor(logCat.getInterceptor(LogCat.InterceptorType.DETAILED))
    .build();
```

---

## 2. 创建与配置

### 2.1 builder() 工厂方法

#### `companion object.builder(): LogCat`

获取 LogCat 实例的唯一入口。`LogCat` 构造器私有，只能通过此方法创建。

| 项目 | 说明 |
|------|------|
| **功能** | 创建 LogCat 实例，返回的实例可通过链式方法配置参数 |
| **参数** | 无 |
| **返回值** | `LogCat` 实例 |
| **调用方式** | Kotlin: `LogCat.builder()` / Java: `LogCat.builder()` |
| **注意** | 每次调用 `builder()` 返回**全新**实例，配置不共享。如需多个拦截器共享配置，复用同一个 LogCat 实例。`build()` 非必需——所有配置方法返回 `LogCat` 自身 |

```kotlin
// 标准用法
val logCat = LogCat.builder()
    .logLevel(LogCat.LogLevel.DEBUG)
    .logTag("AppHTTP")
    .formatJson(true)

// build() 非必需，但建议显式调用以标明配置完成
val logCat2 = LogCat.builder()
    .logLevel(LogCat.LogLevel.INFO)
    .build()
```

### 2.2 配置方法详解

#### `logLevel(level: LogLevel): LogCat`

设置日志输出级别，低于该级别的日志将被过滤不输出。

| 项目 | 说明 |
|------|------|
| **功能** | 控制日志输出的详细程度。设置后仅输出级别 **ordinal ≥ 当前 level** 的日志（ordinal 顺序：VERBOSE=0 → ASSERT=5） |
| **参数** | `level: LogLevel` — 日志级别枚举，可选值：`VERBOSE`（全部输出）、`DEBUG`（调试）、`INFO`（信息）、`WARN`（警告）、`ERROR`（错误）、`ASSERT`（断言）、`NONE`（关闭所有日志） |
| **默认值** | `LogLevel.DEBUG` |
| **返回值** | `LogCat` 自身，用于链式调用 |
| **使用场景** | 开发环境设为 `VERBOSE` 或 `DEBUG`；生产环境设为 `WARN` 或 `ERROR`；紧急维护时临时设为 `NONE` 关闭日志 |
| **示例** | `LogCat.builder().logLevel(LogCat.LogLevel.WARN)` — 只输出 WARN 及以上级别 |

---

#### `logTag(tag: String): LogCat`

设置日志输出时的标签（Tag），用于在大量日志中快速定位本库的输出。

| 项目 | 说明 |
|------|------|
| **功能** | 自定义日志 Tag。所有通过 LogCat 输出的日志行都会以 `[$tag]` 开头 |
| **参数** | `tag: String` — 任意字符串，建议使用应用名或模块名，如 `"AppHTTP"`、`"Network"` |
| **默认值** | `"HttpUtils-LogCat"` |
| **返回值** | `LogCat` 自身，用于链式调用 |
| **使用场景** | 当多个模块使用 LogCat 或需要在 logcat 中快速过滤时，设置不同的 Tag |
| **示例** | `LogCat.builder().logTag("MyApp")` — 日志输出变为 `[MyApp] ...` |

---

#### `formatJson(enable: Boolean): LogCat`

控制是否对 JSON 字符串进行格式化缩进后再输出。

| 项目 | 说明 |
|------|------|
| **功能** | 开启后自动检测 body 中的 JSON 字符串（以 `{` 或 `[` 开头），按 4 空格缩进格式化输出 |
| **参数** | `enable: Boolean` — `true` 开启格式化，`false` 关闭（输出原始字符串） |
| **默认值** | `true` |
| **返回值** | `LogCat` 自身，用于链式调用 |
| **使用场景** | 开发时开启便于阅读；生产环境关闭以减少日志体积 |
| **注意** | 支持 `JSONObject`（`{}`）和 `JSONArray`（`[]`）；解析失败时输出原始字符串 |
| **示例** | `LogCat.builder().formatJson(false)` |

---

#### `showThreadInfo(enable: Boolean): LogCat`

控制日志中是否显示当前线程名称。

| 项目 | 说明 |
|------|------|
| **功能** | 开启后在日志内容前添加 `[线程名]` 信息，便于追踪异步请求的线程执行情况 |
| **参数** | `enable: Boolean` — `true` 显示线程名，`false` 隐藏 |
| **默认值** | `true` |
| **返回值** | `LogCat` 自身，用于链式调用 |
| **使用场景** | 调试多线程问题时开启；生产环境关闭减少冗余 |
| **示例** | `LogCat.builder().showThreadInfo(false)` |

---

#### `maskSensitiveData(enable: Boolean): LogCat`

控制是否对敏感数据（手机号、身份证、Token、密码、银行卡号）进行自动脱敏。

| 项目 | 说明 |
|------|------|
| **功能** | 开启后自动扫描请求头、请求体、响应体中的敏感信息并替换为掩码 |
| **参数** | `enable: Boolean` — `true` 开启脱敏，`false` 输出原始数据 |
| **默认值** | `true` |
| **返回值** | `LogCat` 自身，用于链式调用 |
| **使用场景** | 生产环境 **必须开启**，防止敏感信息泄露；开发环境视情况开启 |
| **脱敏规则** | 见下方表格 |
| **示例** | `LogCat.builder().maskSensitiveData(true)` |

脱敏规则：

| 敏感类型 | 匹配正则 | 脱敏效果 |
|----------|----------|----------|
| 手机号 | `1[3-9]\d{9}` | `138****1234` |
| 身份证号 | `\d{17}[0-9Xx]` | `110101********1234` |
| Token/Authorization | `(?i)(token\|authorization\|bearer)\s*[:=]\s*([^\s,]+)` | `token:****` |
| 密码 | `(?i)(password\|pwd)\s*[:=]\s*([^\s,]+)` | `password:****` |
| 银行卡号 | `\d{16,19}` | `6222 **** **** 1234` |

---

#### `sink(sink: LogSink): LogCat`

覆盖日志出口（D8）。默认出口是 `LogSinks.default`，即 `AndroidLogSink`（`android.util.Log`，logcat 里可按 tag 过滤）。

| 项目 | 说明 |
|------|------|
| **功能** | 把当前 `LogCat` 的日志改写到自定义 `LogSink`，用于接入自有日志框架 / 内存缓冲 / 测试 |
| **参数** | `sink: LogSink` — 函数式接口 `(LogLevel, String, String) -> Unit` |
| **默认值** | `null`（使用全局 `LogSinks.default`） |
| **返回值** | `LogCat` 自身，用于链式调用 |
| **注意** | 全局替换请用 `LogSinks.default = ...`；测试结束调 `LogSinks.reset()` 复原。sink 抛异常会被吞掉，不影响请求 |
| **示例** | `LogCat.builder().sink { level, tag, msg -> fileWriter.write("[$level][$tag] $msg") }` |

---

#### `maxBodyBytes(bytes: Long): LogCat`

响应体日志取样上限（H1-1）。

| 项目 | 说明 |
|------|------|
| **功能** | 只 `peekBody(maxBodyBytes)` 取样日志，不消费原始 body；超出时追加 `[TRUNCATED: ...]` 标记 |
| **参数** | `bytes: Long` — 取样字节数；负数表示不限制（不建议） |
| **默认值** | `256 * 1024`（256KB） |
| **返回值** | `LogCat` 自身，用于链式调用 |

---

#### `urlWhitelist(vararg urls: String): LogCat`

设置 URL 白名单，**仅**记录包含指定关键字的 URL 的请求。

| 项目 | 说明 |
|------|------|
| **功能** | 白名单模式：仅记录 URL 中包含任意一个指定关键字的请求。所有不在白名单中的 URL 被静默跳过 |
| **参数** | `urls: String` — 可变参数，URL 关键字，如 `"api.example.com"`。匹配方式是 `url.contains(keyword)` |
| **默认值** | 空列表（不过滤，记录所有 URL） |
| **返回值** | `LogCat` 自身，用于链式调用 |
| **使用场景** | 只想监控特定 API 的请求/响应；屏蔽第三方 SDK 请求的日志 |
| **注意** | 白名单非空时，黑名单失效；可与 `statusCodeFilter` 组合使用 |
| **示例** | `LogCat.builder().urlWhitelist("api.example.com", "example.org")` |

---

#### `urlBlacklist(vararg urls: String): LogCat`

设置 URL 黑名单，**屏蔽**包含指定关键字的 URL 的日志。

| 项目 | 说明 |
|------|------|
| **功能** | 黑名单模式：不记录 URL 中包含任意一个指定关键字的请求 |
| **参数** | `urls: String` — 可变参数，URL 关键字，如 `"analytics.example.com"`。匹配方式是 `url.contains(keyword)` |
| **默认值** | 空列表（不过滤，记录所有 URL） |
| **返回值** | `LogCat` 自身，用于链式调用 |
| **使用场景** | 屏蔽统计、广告等不关心的请求日志 |
| **注意** | 当白名单非空时，本设置无效（白名单优先级更高） |
| **示例** | `LogCat.builder().urlBlacklist("analytics.example.com", "ads.example.com")` |

---

#### `statusCodeFilter(vararg codes: Int): LogCat`

设置状态码过滤器，仅打印指定 HTTP 状态码的响应日志。

| 项目 | 说明 |
|------|------|
| **功能** | 仅对状态码在过滤器列表中的响应输出日志。不在列表中的响应被静默跳过 |
| **参数** | `codes: Int` — 可变参数，HTTP 状态码，如 `200`、`201`、`302` |
| **默认值** | 空列表（不过滤，打印所有状态码） |
| **返回值** | `LogCat` 自身，用于链式调用 |
| **使用场景** | 只想关注错误请求（过滤 4xx/5xx）；或只想关注成功请求 |
| **限制** | 仅对 `BASIC` 和 `DETAILED` 模式有效。`FILE_TRANSFER` 模式不受影响 |
| **示例** | `LogCat.builder().statusCodeFilter(200, 302)` — 仅打印 200 和 302 的响应 |

---

#### `logCallback(callback: (LogLevel, String, String) -> Unit): LogCat`

设置自定义日志处理回调，在默认的控制台输出之外额外处理日志。

| 项目 | 说明 |
|------|------|
| **功能** | 每次输出日志时，除了写入 [`LogSink`](#sinksink-logsink-logcat)，还会调用此回调。可用于写入文件、上传远程日志服务等 |
| **参数** | `callback: (LogLevel, String, String) -> Unit` — 三个参数：`level`（日志级别）、`tag`（日志 Tag）、`message`（完整日志内容，含时间戳和线程信息） |
| **默认值** | `null`（不额外处理） |
| **返回值** | `LogCat` 自身，用于链式调用 |
| **使用场景** | 文件日志持久化、错误日志上报、Android Logcat 输出 |
| **注意** | 回调在**手动日志**（`d()`、`i()` 等）和**拦截器日志**中都会触发。回调内不应抛出异常，否则会影响主流程 |
| **示例** | 见下方链式调用示例和 [第 9 节](#9-kotlin-完整示例) 的自定义日志写入文件 |

---

## 3. 日志级别

### 3.1 LogLevel 枚举

日志级别按严重程度升序排列，设置某个级别后将输出该级别及以上的日志。

| 级别 | ordinal | 输出 | 含义 | 使用场景 |
|------|---------|------|------|----------|
| `VERBOSE` | 0 | `LogSink` | 全部输出 | 完整调试，包含所有请求/响应的详细信息 |
| `DEBUG` | 1 | `LogSink` | 调试日志 | 开发调试，验证请求参数和响应数据 |
| `INFO` | 2 | `LogSink` | 信息日志 | 记录关键操作，如请求开始、成功完成 |
| `WARN` | 3 | `LogSink` | 警告日志 | 潜在问题但不影响主流程，如重试、降级 |
| `ERROR` | 4 | `LogSink` | 错误日志 | 请求失败、异常、服务端错误（4xx/5xx） |
| `ASSERT` | 5 | `LogSink` | 断言日志 | 严重错误，需要立即关注的问题 |
| `NONE` | 6 | — | 关闭日志 | **完全关闭所有日志输出**，生产环境禁用排查 |

```kotlin
// LogLevel 定义
enum class LogLevel {
    VERBOSE,
    DEBUG,
    INFO,
    WARN,
    ERROR,
    ASSERT,
    NONE
}
```

### 3.2 日志过滤规则

仅输出 **级别 ordinal ≥ 当前 logLevel** 的日志：

```kotlin
// 仅输出 WARN、ERROR、ASSERT
LogCat.builder().logLevel(LogCat.LogLevel.WARN)

// 关闭所有日志
LogCat.builder().logLevel(LogCat.LogLevel.NONE)

// 输出全部
LogCat.builder().logLevel(LogCat.LogLevel.VERBOSE)
```

日志输出目标：

| 级别 | 输出 |
|------|------|
| VERBOSE / DEBUG / INFO / WARN / ERROR / ASSERT | 当前 `LogSink`（默认 `AndroidLogSink` → `android.util.Log`，tag 为 `logTag`） |

> 旧版本输出到 `System.out` / `System.err`；H1-1 起统一走 [LogSink](#sinksink-logsink-logcat)，logcat 中可直接按 tag 过滤。

---

## 4. 三种拦截器模式

通过 `getInterceptor(type: InterceptorType): Interceptor` 获取 OkHttp `Interceptor` 实例，再通过 `addInterceptor()` 添加到 `HttpClient`。

### `getInterceptor(type: InterceptorType): Interceptor`

获取 LogCat 内置的 OkHttp 拦截器实例。

| 项目 | 说明 |
|------|------|
| **功能** | 根据指定的拦截器类型，返回配置好的 OkHttp `Interceptor` 实例。该拦截器已应用了 LogCat 的所有配置（日志级别、脱敏、过滤等） |
| **参数** | `type: InterceptorType` — 拦截器类型枚举 |
| **返回值** | `okhttp3.Interceptor` — 可直接传入 `HttpClient.Builder.addInterceptor()` |
| **使用方式** | `val interceptor = logCat.getInterceptor(LogCat.InterceptorType.DETAILED)` |
| **注意** | 同一个 LogCat 实例可以多次调用 `getInterceptor()` 获取不同类型的拦截器；各拦截器共享同一份配置 |

### `InterceptorType` 枚举

```kotlin
enum class InterceptorType {
    BASIC,          // 基础日志 — 记录请求/响应的核心信息
    DETAILED,       // 详细日志 — 记录完整请求/响应详情 + 性能统计
    FILE_TRANSFER   // 文件传输日志 — 仅记录传输元信息，不读取 body
}
```

**如何选择：**

| 类型 | 输出信息量 | 性能影响 | body 读取 | 推荐环境 |
|------|-----------|----------|-----------|----------|
| `BASIC` | 中 | 低 | 会读取（重建） | 生产环境 |
| `DETAILED` | 高 | 中 | 会读取（重建） | 开发/测试环境 |
| `FILE_TRANSFER` | 少 | 极低 | **不读取** | 大文件上传/下载 |

### 4.1 BASIC — 基础日志

输出内容：HTTP 方法、URL、状态码、请求耗时、响应体（格式化 + 脱敏）。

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

```kotlin
val interceptor = logCat.getInterceptor(LogCat.InterceptorType.BASIC)
```

### 4.2 DETAILED — 详细日志

输出内容：BASIC 的全部内容 + 请求头/响应头完整输出、请求体/响应体详细内容、**连接耗时**、**传输速度**、**响应体大小**。

```text
+------------------------------------------------------------------+
|                        REQUEST DETAIL                            |
+------------------------------------------------------------------+
Time: 2026-06-28 10:30:00.123
Method: POST
URL: https://api.example.com/data
Protocol: https
Host: api.example.com:443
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

```kotlin
val interceptor = logCat.getInterceptor(LogCat.InterceptorType.DETAILED)
```

**性能指标说明：**

| 字段 | 含义 |
|------|------|
| `Total Time` | 请求总耗时（含 DNS、连接、TLS 握手、传输） |
| `Connect` | 连接建立耗时（不含 DNS、TLS） |
| `Size` | 响应体大小（格式化显示） |
| `Speed` | 平均传输速率 |

### 4.3 FILE_TRANSFER — 文件传输日志

专为上传/下载场景设计，**不读取响应体**（避免大文件 OOM），仅记录传输元信息：

```text
+------------------------------------------------------------------+
|                     UPLOAD TRANSFER LOG                           |
+------------------------------------------------------------------+
URL: https://api.example.com/upload
Size: 15.25 MB
Duration: 2340ms
Speed: 6.52 MB/s
Status: 200
+------------------------------------------------------------------+
```

```kotlin
val interceptor = logCat.getInterceptor(LogCat.InterceptorType.FILE_TRANSFER)
```

**自动判断传输类型：**

| 条件 | 类型 |
|------|------|
| POST 请求且 body 为 MultipartBody | `UPLOAD` |
| 响应体非空且非 text 类型 | `DOWNLOAD` |
| 其他 | `NORMAL` |

---

## 5. 核心功能

### 5.1 JSON 格式化输出

默认开启。将 JSON body 按 4 空格缩进输出：

```kotlin
LogCat.builder().formatJson(true)  // 默认 true
LogCat.builder().formatJson(false) // 关闭格式化，原始字符串输出
```

格式化效果：

```text
// 原始
{"name":"Alice","age":30,"address":{"city":"Beijing","zip":"100000"}}

// 格式化后
{
    "name": "Alice",
    "age": 30,
    "address": {
        "city": "Beijing",
        "zip": "100000"
    }
}
```

支持 JSONObject (`{}`) 和 JSONArray (`[]`)，解析失败时输出原始字符串。

### 5.2 敏感数据脱敏

默认开启。自动识别并脱敏以下模式：

| 类型 | 识别规则 | 脱敏效果 |
|------|----------|----------|
| 手机号 | `1[3-9]\d{9}` | `138****1234` |
| 身份证 | `\d{17}[0-9Xx]` | `110101********1234` |
| Token/Authorization | `token[:=]值` / `authorization[:=]值` / `bearer[:=]值` | `token:****` |
| 密码 | `password[:=]值` / `pwd[:=]值` | `password:****` |
| 银行卡号 | `\d{16,19}` | `6222 **** **** 1234` |

```kotlin
LogCat.builder().maskSensitiveData(true)  // 默认 true，开启脱敏
LogCat.builder().maskSensitiveData(false) // 关闭脱敏，原始输出
```

脱敏作用于请求头、请求体、响应体。

### 5.3 URL 黑白名单过滤

```kotlin
// 白名单模式：仅记录包含指定关键字的 URL
LogCat.builder()
    .urlWhitelist("api.example.com", "example.org")
    // 只记录包含 "api.example.com" 或 "example.org" 的请求

// 黑名单模式：屏蔽包含指定关键字的 URL
LogCat.builder()
    .urlBlacklist("analytics.example.com", "ads.example.com")
    // 不记录包含 "analytics.example.com" 或 "ads.example.com" 的请求
```

优先级：白名单 > 黑名单。白名单非空时，仅白名单中的 URL 会输出；黑名单在白名单之后应用。

不过滤时（默认）记录所有 URL。

### 5.4 状态码过滤

```kotlin
// 仅打印指定状态码的响应日志
LogCat.builder()
    .statusCodeFilter(200, 201, 302)

// 不过滤（默认），打印所有状态码
```

对 BASIC 和 DETAILED 模式有效。FILE_TRANSFER 模式不受状态码过滤影响。

### 5.5 线程信息显示

```kotlin
LogCat.builder().showThreadInfo(true)  // 默认 true
LogCat.builder().showThreadInfo(false) // 隐藏线程名
```

开启时日志格式：`[Tag] [2026-06-28 10:30:00.123] [OkHttp https://...] 消息内容`

### 5.6 自定义日志 Tag

```kotlin
LogCat.builder().logTag("AppHTTP") // 默认 "HttpUtils-LogCat"
```

### 5.7 自定义日志回调

除了写入 `LogSink`，还可以设置回调在日志产生时额外处理：

```kotlin
LogCat.builder()
    .logCallback { level, tag, message ->
        // level: LogLevel — 日志级别
        // tag: String — 日志 Tag
        // message: String — 完整日志内容（含时间戳、线程信息）
        
        when (level) {
            LogCat.LogLevel.ERROR -> crashReporter.log(message)
            LogCat.LogLevel.WARN -> warningCollector.add(message)
            else -> logFileWriter.write("[$tag] $message")
        }
    }
```

回调在手动日志（`d()`、`i()` 等）和拦截器日志中都会触发。

---

## 6. 手动日志输出

`LogCat` 也可作为独立日志工具使用，无需添加到 OkHttp 拦截器。手动日志同样受 `logLevel`、`formatJson`、`maskSensitiveData`、`showThreadInfo`、`logCallback`、`sink` 影响。

### 手动日志方法

#### `v(message: String): Unit`
输出 `VERBOSE` 级别日志。
- **参数** `message`：日志内容
- **过滤条件**：`logLevel <= VERBOSE` 时才会输出
- **示例**：`logger.v("Entering method doSomething")`

#### `d(message: String): Unit`
输出 `DEBUG` 级别日志。
- **参数** `message`：日志内容
- **过滤条件**：`logLevel <= DEBUG` 时才会输出
- **示例**：`logger.d("Response body: $body")`

#### `i(message: String): Unit`
输出 `INFO` 级别日志。
- **参数** `message`：日志内容
- **过滤条件**：`logLevel <= INFO` 时才会输出
- **示例**：`logger.i("请求成功，状态码: $code")`

#### `w(message: String): Unit`
输出 `WARN` 级别日志。
- **参数** `message`：日志内容
- **过滤条件**：`logLevel <= WARN` 时才会输出
- **示例**：`logger.w("重试第 $retry 次")`

#### `e(message: String): Unit`
输出 `ERROR` 级别日志。
- **参数** `message`：日志内容
- **过滤条件**：`logLevel <= ERROR` 时才会输出
- **示例**：`logger.e("网络请求失败: ${e.message}")`

#### `a(message: String): Unit`
输出 `ASSERT` 级别日志。
- **参数** `message`：日志内容
- **过滤条件**：`logLevel <= ASSERT` 时才会输出
- **示例**：`logger.a("严重错误，需立即处理")`

### 输出格式

所有手动日志的输出格式为：
```text
[Tag] [时间戳] [线程名] 消息内容
```

例如：
```text
[MyModule] [2026-06-28 10:30:00.123] [main] User token: bearer ****
```

### 完整示例

```kotlin
val logger = LogCat.builder()
    .logTag("MyModule")
    .logLevel(LogCat.LogLevel.DEBUG)
    .formatJson(true)
    .maskSensitiveData(true)
    .showThreadInfo(true)

logger.v("verbose message")
logger.d("debug message")  // 输出: [MyModule] [时间] [线程] debug message
logger.i("info message")
logger.w("warning message")
logger.e("error message")
logger.a("assert message")

// 自动脱敏
logger.i("User token: bearer abc123def456")
// 输出: User token: bearer ****

// JSON 自动格式化
logger.d("""{"name":"Alice","age":30}""")
// 输出:
// {
//     "name": "Alice",
//     "age": 30
// }
```

---

## 7. 响应体处理机制

H1-1 起，`LogCat` **不再读取并重建 Response**，而是用 `peekBody()` 取样日志：原始 body 一个字节都不会被消费，下游拦截器和业务代码照常读取。

```kotlin
// 内部逻辑（简化）
private fun describeResponseBody(response: Response): String {
    val body = response.body ?: return "[EMPTY BODY]"
    val contentType = body.contentType()

    // 1. 只记录文本类：text/*（排除 text/event-stream）、json/xml/javascript/表单
    if (!isLoggableContentType(contentType)) {
        return "[SKIPPED] content-type=${contentType ?: "unknown"} (binary/stream)"
    }

    // 2. 长度未知（chunked / SSE 长连接）直接跳过，避免 peek 阻塞
    val contentLength = body.contentLength()
    if (contentLength < 0L) return "[SKIPPED] unknown content-length (streaming)"
    if (contentLength == 0L) return "[EMPTY BODY]"

    // 3. 只取样 maxBodyBytes（默认 256KB），不消费原 body
    val peeked = response.peekBody(maxBodyBytes)
    val text = peeked.bytes().toString(peeked.contentType()?.charset(UTF_8) ?: UTF_8)

    return if (contentLength > maxBodyBytes) {
        "$text\n[TRUNCATED: $contentLength bytes total, only first $maxBodyBytes bytes shown]"
    } else text
}
```

**关键点：**

- `peekBody()` 只读取副本，**不会**改动原始 `Response`，也不存在「重建 Response」的开销；
- 二进制 / 未知 `Content-Type` / `text/event-stream` 直接标记 `[SKIPPED]`，不会把二进制串进日志；
- 未知长度（chunked 长连接、SSE）也跳过，避免日志拦截器把流式请求卡死；
- 文本超过 `maxBodyBytes`（默认 256KB）时截断并追加 `[TRUNCATED: ...]`；
- 不手动解 gzip：应用拦截器拿到的 body 已由 OkHttp 透明解压。

---

## 8. 请求体安全读取

对于不同类型的请求体，采用不同策略：

| 类型 | 处理方式 |
|------|----------|
| `MultipartBody`（文件上传） | 不读取内容，仅输出各 part 的 header 和大小 |
| `application/octet-stream`、protobuf | 仅输出 `[Binary Data: 大小]` |
| 普通文本/JSON | 完整读取并输出 |

```kotlin
// MultipartBody 输出示例
[Multipart Data]
Part[0]: Content-Disposition: form-data; name="name" (Size: 4 B)
Part[1]: Content-Disposition: form-data; name="file"; filename="photo.jpg" (Size: 1.25 MB)

// 二进制输出示例
[Binary Data: 15.25 MB]

// JSON 输出示例
{"name":"Alice","age":30}
```

---

## 9. Kotlin 完整示例

### 开发环境（详细日志）

```kotlin
val logCat = LogCat.builder()
    .logLevel(LogCat.LogLevel.VERBOSE)
    .logTag("AppHTTP")
    .formatJson(true)
    .showThreadInfo(true)
    .maskSensitiveData(true)
    .build()

val client = HttpClient.create {
    addInterceptor(logCat.getInterceptor(LogCat.InterceptorType.DETAILED))
    addInterceptor(myAuthInterceptor)
}
```

### 生产环境（基础日志 + 错误监控）

```kotlin
val logCat = LogCat.builder()
    .logLevel(LogCat.LogLevel.INFO)
    .logTag("AppHTTP")
    .formatJson(false)           // 减少日志体积
    .showThreadInfo(false)
    .maskSensitiveData(true)     // 安全必须开启
    .logCallback { level, tag, msg ->
        // 仅上报错误到远程日志
        if (level == LogCat.LogLevel.ERROR) {
            remoteLogUploader.upload(tag, msg)
        }
    }
    .build()

val client = HttpClient.create {
    addInterceptor(logCat.getInterceptor(LogCat.InterceptorType.BASIC))
}
```

### 文件上传/下载专用

```kotlin
val fileLogCat = LogCat.builder()
    .logTag("FileTransfer")
    .maskSensitiveData(true)
    .build()

val client = HttpClient.create {
    addInterceptor(fileLogCat.getInterceptor(LogCat.InterceptorType.FILE_TRANSFER))
}
```

### 按 Build 类型切换

```kotlin
val logCat = if (BuildConfig.DEBUG) {
    LogCat.builder()
        .logLevel(LogCat.LogLevel.VERBOSE)
        .formatJson(true)
        .showThreadInfo(true)
        .build()
} else {
    LogCat.builder()
        .logLevel(LogCat.LogLevel.WARN)
        .formatJson(false)
        .showThreadInfo(false)
        .build()
}

val interceptorType = if (BuildConfig.DEBUG) {
    LogCat.InterceptorType.DETAILED
} else {
    LogCat.InterceptorType.BASIC
}

val client = HttpClient.create {
    addInterceptor(logCat.getInterceptor(interceptorType))
}
```

### 自定义日志回调写入文件

```kotlin
class FileLogWriter(private val logDir: File) {
    private val dateFormat = SimpleDateFormat("yyyy-MM-dd", Locale.getDefault())
    private val logFormat = SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.getDefault())

    fun write(level: LogCat.LogLevel, tag: String, message: String) {
        try {
            val today = dateFormat.format(Date())
            val logFile = File(logDir, "http-$today.log")
            logFile.appendText(
                "[${logFormat.format(Date())}] [$level] [$tag] $message\n"
            )

            // 清理 7 天前的日志
            if (logFile.length() > 5 * 1024 * 1024) {
                rotateLogs()
            }
        } catch (e: Exception) {
            // 日志写入失败不影响主流程
        }
    }

    private fun rotateLogs() {
        logDir.listFiles()
            ?.filter { it.name.startsWith("http-") }
            ?.sortedByDescending { it.lastModified() }
            ?.drop(7)
            ?.forEach { it.delete() }
    }
}

val logWriter = FileLogWriter(File(cacheDir, "logs"))

val logCat = LogCat.builder()
    .logLevel(LogCat.LogLevel.DEBUG)
    .formatJson(true)
    .maskSensitiveData(true)
    .logCallback { level, tag, msg ->
        logWriter.write(level, tag, msg)
    }
    .build()

// 同时输出到 logcat 和文件
// logcat 输出由默认 LogSink（AndroidLogSink）处理
// 文件写入由 logCallback 处理
```

### 同时使用多个拦截器

```kotlin
val debugLogCat = LogCat.builder()
    .logLevel(LogCat.LogLevel.DEBUG)
    .formatJson(true)
    .build()

val errorLogCat = LogCat.builder()
    .logLevel(LogCat.LogLevel.ERROR)
    .logCallback { level, tag, msg -> uploadCrashLog(msg) }
    .build()

val client = HttpClient.create {
    addInterceptor(debugLogCat.getInterceptor(LogCat.InterceptorType.DETAILED))
    addInterceptor(errorLogCat.getInterceptor(LogCat.InterceptorType.BASIC))
}
```

---

## 10. Java 完整示例

### 基本使用

```java
LogCat logCat = LogCat.builder()
    .logLevel(LogCat.LogLevel.DEBUG)
    .logTag("AppHTTP")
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
    .maskSensitiveData(true)
    .formatJson(false)
    .build();

HttpClientJava client = HttpClientJava.builder()
    .addInterceptor(logCat.getInterceptor(LogCat.InterceptorType.BASIC))
    .build();
```

### URL + 状态码过滤

```java
LogCat logCat = LogCat.builder()
    .logLevel(LogCat.LogLevel.DEBUG)
    .urlWhitelist("api.example.com")    // 只记录 api.example.com 的请求
    .statusCodeFilter(200, 201, 302)    // 只打印成功或重定向的响应
    .build();
```

### 自定义日志出口

```java
LogCat logCat = LogCat.builder()
    .sink((level, tag, message) -> {
        // 在 Android 中使用 Logcat
        switch (level) {
            case VERBOSE:
            case DEBUG:
                android.util.Log.d(tag, message);
                break;
            case INFO:
                android.util.Log.i(tag, message);
                break;
            case WARN:
                android.util.Log.w(tag, message);
                break;
            case ERROR:
            case ASSERT:
                android.util.Log.e(tag, message);
                break;
        }

        // 同时上报错误
        if (level == LogCat.LogLevel.ERROR) {
            CrashReporter.log("[" + tag + "] " + message);
        }
    })
    .build();
```

### 手动日志

```java
LogCat logger = LogCat.builder()
    .logTag("MyModule")
    .logLevel(LogCat.LogLevel.DEBUG)
    .formatJson(true)
    .maskSensitiveData(true)
    .build();

logger.d("debug message");
logger.i("User token: bearer abc123");

// 输出自动脱敏后的内容
// [MyModule] [时间] [线程] User token: bearer ****
```

### 按环境切换

```java
LogCat buildLogCat(boolean isDebug) {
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

// 使用
boolean isDebug = true; // 或者 BuildConfig.DEBUG
LogCat logCat = buildLogCat(isDebug);
LogCat.InterceptorType type = isDebug
    ? LogCat.InterceptorType.DETAILED
    : LogCat.InterceptorType.BASIC;

HttpClientJava client = HttpClientJava.builder()
    .addInterceptor(logCat.getInterceptor(type))
    .build();
```

### 多个拦截器组合

```java
LogCat debugLogCat = LogCat.builder()
    .logLevel(LogCat.LogLevel.DEBUG)
    .formatJson(true)
    .build();

LogCat errorLogCat = LogCat.builder()
    .logLevel(LogCat.LogLevel.ERROR)
    .sink((level, tag, msg) -> {
        // 上报错误日志
        uploadCrashReport(msg);
    })
    .build();

HttpClientJava client = HttpClientJava.builder()
    .addInterceptor(debugLogCat.getInterceptor(LogCat.InterceptorType.DETAILED))
    .addInterceptor(errorLogCat.getInterceptor(LogCat.InterceptorType.BASIC))
    .build();
```

### 文件传输监控

```java
LogCat fileLogCat = LogCat.builder()
    .logTag("FileTransfer")
    .build();

HttpClientJava client = HttpClientJava.builder()
    .addInterceptor(fileLogCat.getInterceptor(LogCat.InterceptorType.FILE_TRANSFER))
    .build();

// 上传时会在日志中看到：
// [UPLOAD] Start: 15.25 MB -> https://example.com/upload
// 下载完成后：
// +------------------------ UPLOAD TRANSFER LOG -----------------------+
// URL: https://example.com/upload
// Size: 15.25 MB
// Duration: 2340ms
// Speed: 6.52 MB/s
// Status: 200
// +--------------------------------------------------------------------+
```
