# HttpUtils v3 迁移指南（行为变更清单）

> 适用版本：`v3.0` 起的 HttpUtils（对应提交 `75a22f9`、`b66eb0c` 及其后续）
> 面向对象：已在使用 `cn.panda.utils.library.HttpUtils` 的 Kotlin / Java 调用方
> 相关文档：[`USAGE_KT.md`](../app/pandaLibrary/src/main/java/cn/panda/utils/library/HttpUtils/USAGE_KT.md)、[`USAGE_JAVA.md`](../app/pandaLibrary/src/main/java/cn/panda/utils/library/HttpUtils/USAGE_JAVA.md)、[`HTTP_PLAN.md`](HTTP_PLAN.md)

---

## 1. 一页速查

| 变更 | 旧行为 | 新行为 | 需要改代码？ |
|------|--------|--------|--------------|
| `RequestManager` | 可创建、`pause()` / `resume()` / 按 tag 取消 | **已删除** | ✅ 改用 `request.cancel()` / `bindToLifecycle(owner)` |
| 取消回调 | 一律进 `onFailure(-1, "Canceled")` | 设置了 `onCancel` 时只走 `onCancel`；可选 `cancelAsFailure()` | ⚠️ 依赖「取消即失败」的代码需加 `cancelAsFailure()` |
| 成功判定 | `Response.isSuccessful`（200..299） | 仍为 200..299；新增 `strictSuccess()` / `successCodes()` / `successWhen {}` | ❌ |
| 下载默认并发 | CPU 核数个连接 | **默认 1（单连接）**，`multiThread(n)` 显式开启 | ⚠️ 需要多连接请显式调用 |
| 下载目标文件 | 直接写入目标路径 | 先写 `.part` 临时文件，完成后原子重命名 | ⚠️ 下载过程中不能读目标文件 |
| 断点续传 | 有文件就拼 `Range`，不校验响应 | 服务器必须返回 `206`；忽略 Range 返回 `200` 则失败并保留原文件 | ❌（更严格） |
| 失败清理 | 失败时可能残留/误删 | 只有本任务真正写过的目标文件才清理 | ❌ |
| 日志输出 | `System.out` / `System.err` | `LogSink`（默认 `android.util.Log`） | ❌ |
| 日志读取响应体 | 读全量 + 重建 Response | 只 `peekBody()` 取样文本，二进制/SSE 跳过 | ❌ |
| `asSse()` | 丢失 header / query / tag | 完整转发并补 `Accept: text/event-stream` | ❌ |
| 回调异常 | 触发第二次 `onFailure` | 只记录日志，不再二次回调 | ❌ |
| 回调嵌套 | 可能栈溢出 / 顺序错乱 | 每请求串行事件队列（上限 64 条） | ❌ |
| `bytes()` 上传 | `multipart/mixed` | `multipart/form-data` | ❌ |
| 上传进度 | 无 | `uploadProgress()` 包装整个请求体；文件级 listener 退化为可选 | ❌ |
| `formatFileSize` | 跟随系统 Locale | 固定 `Locale.US`（`1.50 KB`） | ⚠️ 依赖本地化小数的 UI 需自查 |
| `getFileNameFromUrl` | `https://host` 返回 host | 无 path 时返回 `"download"` | ⚠️ |
| Java 门面 | 缺少 context / cancel / response | 新增 `SuccessWithContextListener`、`FailureWithContextListener`、`CancelListener`、`ResponseListener` | ❌（新增） |

---

## 2. 破坏性变更（需要改代码）

### 2.1 `RequestManager` 已删除

**旧**：

```kotlin
val manager = RequestManager()
manager.bindToLifecycle(lifecycle)
manager.cancel("user_list")
manager.cancelAll()
manager.pause() / manager.resume()
```

**新**：

```kotlin
// 单个请求
val request = http.get(url).onSuccess { ... }
request.execute()
request.cancel()

// 绑定生命周期（Activity / Fragment）
http.get(url)
    .bindToLifecycle(this)   // ON_DESTROY 自动 cancel()
    .execute()

// 批量：自己保存请求对象
val requests = mutableListOf<RequestBuilder<*>>()
requests += http.get(url)
requests.forEach { it.cancel() }
```

- `pause()` / `resume()` 没有替代品：它们本来只改一个布尔值，语义不成立；需要节流请用 `Dispatcher.maxRequests`。
- `tag(...)` 仍然保留，会带到 OkHttp `Call` 上，供拦截器识别；不再有「按 tag 取消」的库内实现。

### 2.2 取消语义

```kotlin
// 旧：cancel() 一定进 onFailure(-1, "Canceled")

// 新（推荐）：
http.get(url)
    .onCancel { ctx -> hideLoading() }     // 取消走这里
    .execute()

// 兼容旧语义：
http.get(url)
    .cancelAsFailure()                      // 取消时额外触发 onFailure(-1, "Canceled")
    .execute()
```

兼容说明：**没有**设置 `onCancel` 且**没有**开启 `cancelAsFailure()` 时，仍会回调 `onFailure(-1, "Canceled")`，老代码不会静默丢回调。一旦设置了 `onCancel`，就按新语义只走取消回调。

### 2.3 下载默认单连接

`DownloadRequest.threadCount` 默认值从 `Runtime.availableProcessors()` 改为 `1`：

```kotlin
http.download(url).to(file).execute()                // 单连接
http.download(url).to(file).multiThread(4).execute() // 显式 4 连接
```

`DownloadTask` 同样默认 `threadCount = 1`。

### 2.4 下载写入方式

- 下载先写 `目标文件 + ".part"`（分片时还有 `.partN`），结束才重命名到目标路径；
- 下载过程中读目标文件会读到旧文件或不存在 —— 需要「边下边播」请改用 `DownloadRequest` 的 `onProgress` + 自己处理临时文件，或等待完成；
- `resume = true` 时，已有目标文件作为续传起点，**不会先删除**；服务器忽略 `Range`（返回 `200`）会失败并保留原文件；
- 只有本任务真正写过的文件才会在失败时清理，避免误删用户原文件。

### 2.5 日志出口改为 `LogSink`

**旧**：`System.out` / `System.err`（logcat 里统一是 `System.out` tag，无法按业务 tag 过滤）。
**新**：`LogSinks.default`，默认 `AndroidLogSink` → `android.util.Log`，tag 为 `logTag`。

```kotlin
// 全局替换
LogSinks.default = LogSink { level, tag, message -> myLogger.log(level, tag, message) }

// 单个 LogCat
LogCat.builder().sink { level, tag, message -> ... }

// 测试
LogSinks.reset()
```

Java 侧 `logCallback` 的 Kotlin 函数类型要求返回 `Unit`，更方便的是 `sink(LogSink)`：

```java
LogCat.builder().sink((level, tag, message) -> fileWriter.write(tag + ": " + message));
```

### 2.6 Java 侧取消监听

`cancel()` 不再必然触发 `onFailure`，Java 侧请用 `CancelListener`：

```java
http.get(url)
    .onCancel(ctx -> hideLoading())
    .execute();
```

### 2.7 工具类 Locale 与文件名

```kotlin
HttpUtils.formatFileSize(1536)          // 现在固定 "1.50 KB"（不再受系统区域影响）
HttpUtils.guessMimeType("A.ICO")        // 土耳其语环境下也能得到 "image/x-icon"
HttpUtils.getFileNameFromUrl("https://example.com") // "download"（旧：example.com）
```

---

## 3. 行为修复（不用改代码，但表现不同）

| 项 | 修复内容 |
|------|----------|
| 非 2xx 响应 | 仍进 `onFailure`；新增 4 参重载可拿到服务端错误体（≤1MB，超出截断），`onResponse` 可拿到完整 `HttpResponse` |
| 回调异常 | 用户回调抛异常只记日志，不会再触发一次 `onFailure` |
| 回调顺序 | 同一请求串行执行；`onComplete` 恰好一次；嵌套事件排队而非递归 |
| `onComplete` | 成功 / 失败 / 取消后都恰好一次 |
| `closeConnection()` | 真正添加 `Connection: close` 头（旧实现是空操作） |
| `asSse()` | 转发 header / query / tag / 超时等配置 |
| 流式 `isLast` | 只在真正 EOF 时为 `true`，且 response 会被关闭 |
| SSE 取消 | `cancel()` 后不再重连；`onClosed` 恰好一次 |
| SSE 解析 | 支持多行 `data:`、`event:`、`id:`、`retry:`、注释、`[DONE]` |
| 日志与 SSE | `LogCat` 不再读取 `text/event-stream` body，SSE 请求 3s 内返回 |
| 日志与二进制 | 二进制 / 未知长度 body 不读、不打印，不会改写原始响应 |
| 日志大文本 | 只取样前 `maxBodyBytes`（默认 256KB），并标记 `[TRUNCATED: ...]` |
| `json(String)` | 接受 JSON 数组（旧实现拒绝 `[...]`） |
| `json(POJO)` | 支持集合 / 嵌套 / 继承；跳过 `$stable` 等合成字段 |
| 上传 `bytes()` | multipart 类型改为 `multipart/form-data` |
| 上传大文件 | 新增 `ProgressRequestBody` / `SegmentedRequestBody`，不再整文件进内存 |
| 上传进度 | `uploadProgress(...)` 包装整个请求体；设置后文件级 listener 不重复回调 |
| `shutdown()` | 先 `dispatcher.cancelAll()`，再关闭线程池 / 连接池；在途请求不会挂到超时 |
| 并发限制 | 走 OkHttp `Dispatcher`，默认 `maxRequests = 64`、`maxRequestsPerHost = 5` |

> 成功判定默认仍是 `200..299`，与旧版 `Response.isSuccessful` 一致；旧文档里写的「2xx/3xx」是文档错误，已修正。

---

## 4. 新增能力（按需采用）

### 4.1 响应模型

```kotlin
http.get(url)
    .onResponse { response ->
        response.code
        response.headers
        response.contentType
        response.bytes / response.string()
        response.errorBody
        response.elapsedMs
    }
    .execute()
```

### 4.2 成功判定

```kotlin
http.get(url).strictSuccess()          // 只有 200
http.put(url).successCodes(200, 201, 204)
http.get(url).successWhen { it in 200..299 || it == 304 }
```

### 4.3 回调上下文（可在回调内转发）

```kotlin
http.get(url)
    .onSuccess { code, body, ctx ->
        if (body.isBlank()) ctx.failure(-2, "empty body")
    }
    .onFailure { code, error, ctx ->
        if (code == 401) ctx.success(200, "{}")
    }
    .execute()
```

Java：

```java
http.get(url)
    .onSuccess((code, body, ctx) -> {
        if (body.isEmpty()) ctx.failure(-2, "empty body");
    })
    .onFailure((code, error, ctx) -> { })
    .execute();
```

### 4.4 客户端级配置

```kotlin
HttpClient.create {
    cookieJar(MemoryCookieJar())
    authenticator(...)
    callTimeout(30)        // 秒
    pingInterval(15)       // 秒
    baseUrl("https://api.example.com")
    defaultHeader("X-App", "demo")
    maxRequests(32)
    maxRequestsPerHost(4)
}
```

### 4.5 请求级能力

```kotlin
http.get(url).callTimeout(5)   // 秒
http.patch(url).json(body)     // PATCH / HEAD / OPTIONS 已补齐
```

### 4.6 流式模块

| 能力 | Kotlin | Java |
|------|--------|------|
| 独立下载任务 | `client.downloadTask(url, file, DownloadConfig(...))` | `client.downloadTask(url, file)` → `DownloadTaskJava` |
| SSE 客户端 | `client.sseClient(url, SseConfig(...))`，事件为 `SseEvent` | `client.sseClient(url)` → `SseClientJava` |
| WebSocket 会话 | `client.webSocketSession(url, WebSocketConfig(...))` | `client.webSocketSession(url)` → `WebSocketSessionJava` |
| 上传进度 | `ProgressRequestBody` / `SegmentedRequestBody` / `post.uploadProgress(...)` | 同左 |

详见 `USAGE_KT.md` §15–§18、`USAGE_JAVA.md` §12–§15。

---

## 5. Java 迁移注意

1. **不需要** `Companion` / `$default`：`HttpClient.create()`、`HttpCallback.create(...)`、`ProgressListener.create(...)` 都是 `@JvmStatic`，默认参数也补了零参重载。
2. 回调统一用 `*Listener` 接口，不要用 Kotlin 函数类型：
   - 2 参成功 / 失败：`SuccessListener` / `FailureListener`
   - 3 参（带 `CallbackContext`）：`SuccessWithContextListener` / `FailureWithContextListener`
   - 4 参（带错误体）：`FailureWithBodyListener`
   - 取消：`CancelListener`
3. `logCallback` 的 lambda 必须返回 `kotlin.Unit.INSTANCE`；写日志优先用 `sink(LogSink)`。
4. `DownloadRequestJava.resume()` / `multiThread()` / `overwrite()` 等零参重载可用；`DownloadTaskJava` 提供 `start()` / `execute()` / `await(...)`。
5. Java 编译契约由 `HttpJavaApiTest.java` 守住：Kotlin 侧改签名会直接让测试编译失败；`HttpJavaParityTest` 再做方法名对等检查。

---

## 6. R8 / ProGuard

`HttpUtils.json(POJO)` / `JsonCodec.decode(json, Class)` 依赖反射读取字段名和无参构造。开启 minify 后：

```proguard
-keepclassmembers class com.example.app.model.** {
    <fields>;
}
-keepclassmembers class com.example.app.model.** {
    <init>();
}
```

或改用显式序列化（`json(String)` / `json(Map)` / 自己转换 DTO），完全避开反射。
`consumer-rules.pro` 里有同样的说明与示例。

---

## 7. 升级步骤建议

1. 全局搜索 `RequestManager`，改为 `request.cancel()` / `bindToLifecycle(owner)`；
2. 检查依赖「取消即 `onFailure`」的逻辑，按需加 `cancelAsFailure()`；
3. 检查下载是否依赖默认多连接 / 下载过程中读取目标文件，按需 `multiThread(n)` 或改用临时文件；
4. 检查日志是否依赖 `System.out`（CI 抓取 stdout 的场景），改为自定义 `LogSink`；
5. 使用 `json(POJO)` 的模块补 R8 keep 规则，或改为 `Map` / 显式 JSON；
6. 跑一遍 `.\gradlew.bat :app:pandaLibrary:test` 与 `:app:assembleDebug`。

---

## 8. 回滚

- 代码回滚：`git revert <commit>` 或切回 `v2-phase2-complete`；
- 仅关闭新行为：
  - 取消兼容：`cancelAsFailure()`；
  - 下载并发：`multiThread(1)`（默认已是 1）；
  - 日志：`LogSinks.default = LogSink { _, _, message -> println(message) }` 恢复 stdout 风格。
