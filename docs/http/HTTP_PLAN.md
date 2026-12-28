# HttpUtils（OkHttp 封装）完善与修复规划

> **文档版本**：v1.3  
> **创建日期**：2026-10-30  
> **最近更新**：2026-10-31（H0–H4 全部完成，M5 已交付）  
> **负责模块**：`app/pandaLibrary/src/main/java/cn/panda/utils/library/HttpUtils/`  
> **目标**：在不破坏现有公开 API 的前提下，修复请求生命周期、下载、SSE、WebSocket、日志等确定性缺陷，补齐 Cookie / 响应模型 / 请求级超时等关键能力，并建立可回归的 Kotlin + Java 双语言测试体系。  
> **非目标**：不引入 Retrofit / 协程网络框架，不做 HTTP/3，不重写 Registry 模块。

---

## 1. 现状基线

| 项 | 数值 |
|------|------|
| Kotlin 源文件 | 15 个 / 3411 行（其中 `java/HttpClientJava.kt` 1011 行） |
| 使用文档 | 4 份 / 5517 行（`USAGE_KT.md`、`USAGE_JAVA.md`、`USAGE_LOGCAT.md`、`USAGE_LOGCAT_JAVA.md`） |
| 运行依赖 | `okhttp 4.12.0`（`api`）、Android 内置 `org.json` |
| 测试依赖 | `junit 4.13.2`、`mockwebserver 4.12.0`（已声明，**尚未使用**） |
| 现有测试 | **0 个 HttpUtils 用例** |
| 仓库内消费方 | `:app` 主模块尚未调用 HttpUtils（重构风险低） |
| Java 支持 | `HttpClientJava` + 7 个包装类 + 6 个 Listener，可用但靠手写镜像；详见 §5 |
| 审计结论 | 7 个 P0、15 个 P1、10 个 P2（见 §7 任务映射） |

### 关键约束

- `minSdk = 24`，模块未开启 core library desugaring → 禁止 `java.time.*`、`java.nio.file.*`、`java.util.Base64`。
- `compileSdk = 35`、`JVM target = 11`、Kotlin 2.2.10。
- 库以 `api(libs.okhttp)` 暴露 OkHttp 类型，公开 API 已经与 OkHttp 耦合，改动时保持这一现状。
- 单元测试跑在 JVM 上：`android.util.Log`、Android 内置 `org.json` 都是抛异常的 stub，必须提供注入点或测试替身。

---

## 2. 设计原则与兼容策略

1. **先锁行为，再改行为**：先在 H0 用 MockWebServer 写 characterization 测试固定当前语义，之后每改一处都有回归网。
2. **只加不删**：保留所有现有方法签名（`onSuccess(code, body)`、`execute()`、`cancel()` 继续可用），新能力通过新重载 / 新回调叠加；确需改语义的加 `@Deprecated` 并在 [`HTTP_MIGRATION.md`](HTTP_MIGRATION.md) 说明。
3. **取消语义可切换**：新增独立 `onCancel`；需要「取消也进 onFailure」时用一行开关或手动转发。
4. **线程模型显式化**：默认行为不变（回调在后台线程），新增 `callbackExecutor(...)` / `callbackOnMain()`。
5. **可测试性优先**：把 `android.util.Log`、`org.json`、`SimpleDateFormat` 收敛到可注入的薄接口后。
6. **双语言对等**：每个公开 Kotlin API 都必须有 Java 可用路径，并由编译期契约测试保障，不靠人肉记忆。

---

## 3. 设计决策

| ID | 决策点 | 结论 | 理由 |
|------|--------|------|------|
| **D1** | 请求执行模型 | 改用 `Dispatcher.enqueue()`，暴露 `maxRequests` / `maxRequestsPerHost`，默认 64 / 5 | 获得限流、排队、真正可取消；替换现有静态无界 `CachedThreadPool` |
| **D2** | 回调线程 | 默认后台线程；新增 `callbackExecutor(Executor)` 与 `callbackOnMain()` | 不改既有行为，同时满足 Android UI 需求 |
| **D3** | 响应模型 | 新增 `HttpResponse`（code / headers / contentType / bytes / string / errorBody / elapsedMs），保留旧 `onSuccess(code, body)` | 旧 API 拿不到响应头、二进制和非 2xx 的 body |
| **D4** | 下载默认并发 | 默认单连接；`multiThread(n)` 显式开启 | 避免 8 核设备默认 8 连接压垮服务端 |
| **D5** | JSON 实现 | 内部 `JsonCodec`：支持数组 / 集合 / 嵌套 / 继承 / 跳过合成字段；保留 org.json 零依赖 | 修掉 `json(List)` 不可用、`$stable` 泄漏等问题 |
| **D6** | `RequestManager` | 删除（死代码、`pause()` 语义错误）；保留轻量 `bindToLifecycle(() -> Unit)` | 避免两套取消机制；同时消除对 `androidx.lifecycle` 的公开 API 泄漏 |
| **D7** | Java 支持策略 | **保留 `HttpClientJava` 作为 Java 入口**（不重写、不改已有签名）；Kotlin 侧补零参重载 + `@JvmStatic`；新增 Java 编译契约测试与对等反射测试 | 重写 1011 行收益低、破坏面大；但「靠人肉同步」必须用编译期测试兜住 |
| **D8** | 日志输出 | 引入 `LogSink`，默认 `AndroidLogSink`（`android.util.Log`），单测注入 `RecordingLogSink` | 当前全部日志落到 `System.out`，logcat 无法按 tag 过滤 |
| **D9** | 成功判定 | **默认 `200..299` 视为成功**；新增 `successCodes(200)` / `successWhen { code -> }`；显式声明 `strictSuccess()` 时仅 `200` | 201/204/206 是合法成功码；强制等于 200 会把 POST 创建、DELETE 无内容、断点续传全部误判为失败 |
| **D10** | 取消回调 | 新增独立 `onCancel`，**默认不触发 `onFailure`**；提供 `cancelAsFailure()` 一行开关；`CallbackContext` 可手动转发到任意回调 | 取消不是错误，混在一起调用方无法区分；同时保留需要「取消当失败」的用法 |
| **D11** | 回调重入 | 允许在回调里调用其他回调；采用**每请求串行事件队列**（非递归），`onComplete` 在本轮嵌套事件排空后触发一次；嵌套深度上限 64 | 不额外占线程、不持锁、不会栈溢出；保证顺序与「完成只来一次」 |
| **D12** | 回调签名 | 旧 lambda 全部保留；新增带 `CallbackContext` 的 3 参重载 | 不破坏现有调用点，同时给重入提供入口 |

---

## 4. 回调模型（D9 / D10 / D11 落地）

### 4.1 成功 / 失败判定

```kotlin
// 默认：200..299 成功，其余全部进 onFailure（并带 errorBody）
http.post(url).json(body).execute()

// 只想让 200 成功（严格模式）
http.get(url).strictSuccess().execute()

// 自定义：201/202/204 算成功，其余失败
http.put(url).json(body)
    .successCodes(200, 201, 202, 204)
    .execute()

// 或完全自定义判定
http.get(url).successWhen { code -> code in 200..299 || code == 304 }.execute()
```

非 2xx 时：

- `onFailure(code, error, body, ctx)`：`body` 为服务端返回的错误体（最多读取 1MB，超出截断并标记）。
- 旧的 `onFailure(code, error)` 继续可用，行为等价于丢弃 `body`。

### 4.2 取消

```kotlin
// 默认：取消只触发 onCancel，不进 onFailure
http.get(url)
    .onCancel { ctx -> log("canceled") }
    .execute()

// 开关：取消时等价于 emitFailure(CANCELED, "Canceled")
http.get(url).cancelAsFailure().execute()

// 手动转发：想走哪个回调就走哪个
http.get(url)
    .onCancel { ctx -> ctx.failure(-1, "Canceled") }
    .execute()
```

### 4.3 回调里调用其他回调

```kotlin
http.get(url)
    .onSuccess { code, body, ctx ->
        if (body.isBlank()) {
            ctx.failure(-2, "empty body")   // 不会再进 onSuccess，只会进 onFailure
        }
    }
    .onFailure { code, error, body, ctx ->
        if (code == 401) ctx.success(200, "{}")   // 也允许反向
    }
    .onComplete { println("done once") }
    .execute()
```

语义保证：

| 规则 | 说明 |
|------|------|
| 串行 | 同一请求的所有回调在**同一线程**顺序执行，不并发 |
| 非递归 | 回调内再次触发的事件**入队**，由外层循环消费，不会栈溢出 |
| 完成一次 | `onComplete` 在本轮所有嵌套事件排空后触发，且**只触发一次** |
| 深度上限 | 单请求嵌套事件超过 64 条时丢弃后续事件并打 warning，防止 `onSuccess ↔ onFailure` 死循环 |
| 数据快照 | 回调拿到的 `body/headers` 是已完成读取的不可变快照，回调期间不持有 `Response`、不持有锁 |
| 异常隔离 | 回调自身抛异常只记录日志，不再触发 `onFailure`（修掉当前的二次回调） |

### 4.4 `CallbackContext` 接口（Java 友好写法）

不使用默认参数（`@JvmOverloads` 在接口方法上不可用），全部写成显式重载，Kotlin / Java 都能直接调用：

```kotlin
interface CallbackContext {
    fun success(code: Int, body: String)
    fun success(body: String)                       // = success(200, body)
    fun failure(code: Int, error: String)
    fun failure(code: Int, error: String, body: String?)
    fun complete()
    fun cancel()
    fun isCanceled(): Boolean
}
```

`onStart` / `onSuccess` / `onFailure` / `onCancel` / `onComplete` 均提供带 `CallbackContext` 的重载；旧签名内部桥接到同一事件队列。

---

## 5. Java 支持方案

### 5.1 现状盘点（基于 `javap` 核对编译产物）

| 项 | 实测现状 | 结论 |
|---|---|---|
| `HttpClientJava` + 7 个 Request 包装 + 6 个 Listener | 1011 行，GET/POST/PUT/DELETE/下载/SSE/WebSocket 全覆盖 | ✅ 可用 |
| Kotlin 接口默认方法 | `ProgressListener.onSpeed/onRemainingTime` 编译为 JVM `default` 方法 | ✅ Java 只实现 `onProgress` 即可 |
| `@JvmStatic` 工厂 | `HttpClient.create()` 有；`HttpCallback.create()` / `ProgressListener.create()` **没有** | ⚠️ Java 必须写 `Companion.create(...)` |
| Kotlin 默认参数 | 只生成 `xxx$default` 静态方法，Java 不可见 | ⚠️ Java 必须传全参（`stream(true)` / `resume(true)` / `close(1000,"Normal closure")`） |
| `HttpClient.create { }` | 参数类型是 `kotlin.jvm.functions.Function1` | ⚠️ Java 不可用，只能走 `HttpClientJava.create(config)` |
| 回调 lambda | 类型是 `kotlin.jvm.functions.Function0/2` | ⚠️ Java 必须用 `*Listener` 接口替代 |
| `asSse()` 丢配置 | header / query / tag 不转发 | ❌ Bug（Kotlin / Java 同样受影响） |
| Java 编译测试 | 无 | ❌ 改 Kotlin 签名后 Java 断了没人发现 |

### 5.2 规范（J1–J7）

| ID | 规范 | 落地位置 |
|---|---|---|
| **J1** | 公开 API 不依赖「Java 看不见」的默认参数；每个带默认值的方法**同时提供零参重载** | `GetRequest.stream()`、`DownloadRequest.resume()` / `multiThread()` / `overwrite()`、`WebSocketRequest.close()` / `reconnect()`、`HttpClient.shutdown()`、`RequestBuilder.closeConnection()` |
| **J2** | 所有 `companion object` 工厂加 `@JvmStatic`；带默认参数的加 `@JvmOverloads` | `HttpCallback`、`ProgressListener` |
| **J3** | `CallbackContext` 不使用默认参数，全部写成显式重载 | 见 §4.4 |
| **J4** | 每个新回调都提供 `*Listener` 函数式接口 + Java 包装类方法 | `CancelListener`、`SuccessWithContextListener`、`FailureWithContextListener`、`ResponseListener` |
| **J5** | `HttpClientJava` 不重写、不改已有签名；新能力按「Kotlin → Java 包装 → 契约测试」三步走 | `java/HttpClientJava.kt` |
| **J6** | **Java 编译契约测试**：`src/test/java` 下真实 `.java` 文件调用全部公开 API，签名一断就编译失败 | `src/test/java/.../HttpJavaApiTest.java` |
| **J7** | **方法对等反射测试**：Kotlin 请求接口的每个公开方法，`*Java` 包装类必须有同名方法 | `src/test/java/.../HttpJavaParityTest.java` |

### 5.3 Java 目标用法（改造后）

```java
HttpClientJava http = HttpClientJava.builder()
        .connectTimeout(10)
        .cookieJar(new JavaCookieJar())
        .build();

http.get("https://api.example.com/user")
    .header("Authorization", "Bearer xxx")
    .onSuccess((code, body) -> { /* ... */ })
    .onCancel(ctx -> ctx.failure(-1, "Canceled"))   // 取消转失败，一行
    .execute();

http.post("https://api.example.com/upload")
    .file("file", file, listener)
    .uploadProgress(listener)
    .execute();
```

> Java 侧永远不需要接触 `kotlin.jvm.functions.*`、`Companion`、`$default`。

### 5.4 反射 JSON 与 R8

当前 `json(Object)` 依赖 `declaredFields` 的**字段名**。R8 重命名字段后会产出 `{"a":1,"b":2}` 这类错误 JSON：

- `consumer-rules.pro` 增加说明：使用 `json(POJO)` 的类需 `-keepclassmembers class * { <fields>; }`，或改用 `Map` / `JsonCodec.adapter(...)`；
- `JsonCodec` 优先显式适配器，反射仅作兜底，并在文档标注。

---

## 6. 阶段任务

### Phase H0：测试地基（✅ 已完成）

| ID | 任务 | 文件 | 验收标准 |
|------|------|------|----------|
| H0-1 | 测试基础设施：`MockWebServer` 基类（启停、`takeRequest`、临时目录）、`testImplementation("org.json:json")`、`LogSink` 注入点 | `app/pandaLibrary/build.gradle.kts`、`src/test/.../HttpUtils/HttpTestSupport.kt` | `:app:pandaLibrary:test` 可运行；org.json 在 JVM 上可用 |
| H0-2 | Characterization 测试（锁定现状）：GET 200/404、header/query 透传、`cancel`、`json(Map)`、单线程下载、SSE `data:` 解析 | `src/test/.../HttpUtils/*Test.kt` | 6 条全绿 |
| H0-3 | 把已知缺陷登记为 `@Ignore` 用例清单 | 同上 | 与 §7 的 P0/P1 一一对应 |
| H0-4 | **Java 契约测试基座**：`*Java` 类全量调用 + MockWebServer 端到端，编译即验证签名 | `src/test/java/.../HttpJavaApiTest.java`、`HttpJavaParityTest.java` | Java 用例随 `:app:pandaLibrary:test` 一起编译并通过 |

### Phase H1：P0 止血（✅ 已完成）

| ID | 任务 | 主要文件 | 验收标准 |
|------|------|----------|----------|
| H1-1 | **LogCat 安全化**：只对 `text/*` 且非 `event-stream` 读 body；`peek` + 限长 256KB；二进制/未知长度跳过；修正 gzip 判断；`SimpleDateFormat` 加锁；输出走 `LogSink` | `interceptor/LogCat.kt` | SSE 请求 3s 内返回不阻塞；1MB 二进制 body 不被改写；并发 200 次打日志无异常 |
| H1-2 | **执行器与生命周期**：改 `enqueue()`；`callbackExecutor` 可配；`shutdown()` 真正取消在途请求；`cancel` 走 `onCancel` | `request/RequestBuilder.kt`、`client/HttpClient.kt` | 并发受 `maxRequests` 约束；`shutdown()` 后无活跃请求；cancel 只触发 `onCancel` |
| H1-3 | **下载正确性**：统一 `buildRequest()`；校验 206 + `Content-Range`；`.part` 临时文件 + 原子重命名；合并前 `setLength(0)`；分片 Call 纳入取消；忙等改 `Future.get()`；MD5 失败清理；进度节流 100ms | `request/DownloadRequest.kt` | 服务器忽略 Range 时报错而非损坏；覆盖更小文件后长度正确；取消后无残留线程/分片 |
| H1-4 | **SSE 取消安全 + 解析器**：`cancelled` 标志 + 可中断等待；解析 `data/event/id/retry`、多行 data、注释；`Last-Event-ID`；所有路径 `response.close()`；退避重连 | `request/SseRequest.kt` | cancel 后 5s 内不再连接；多行 data 拼装正确；`[DONE]` 后 `onClosed` 恰好一次 |
| H1-5 | **回调事件队列**（D11）：串行队列、非递归、完成只一次、异常隔离、深度上限 | `request/RequestBuilder.kt` | `onSuccess` 抛异常不触发 `onFailure`；嵌套 emit 顺序正确 |
| H1-6 | **小项批量**：`closeConnection` 生效或删除；`asSse()` 转发 headers/query/tag；`stream()` 的 `isLast` 改为 EOF；流式路径关闭 response | `request/GetRequest.kt`、`RequestBuilder.kt` | `get().header("A","1").asSse()` 服务端收到 `A: 1` |
| H1-7 | **Java 层同步（止血部分）**：`asSse` 配置转发；`HttpCallback.create` / `ProgressListener.create` 加 `@JvmStatic` + `@JvmOverloads`；按 J1 补零参重载 | `java/HttpClientJava.kt`、`response/*.kt`、`request/*.kt` | H0-4 契约测试全绿；Java 调用不再出现 `Companion` / `$default` |

### Phase H2：API 能力补齐（✅ 已完成）

| ID | 任务 | 验收标准 |
|------|------|----------|
| H2-1 | `HttpResponse` + `onResponse`；非 2xx 读 errorBody（≤1MB） | 404 时 `errorBody` 可读 |
| H2-2 | Builder 补 `cookieJar` / `authenticator` / `callTimeout` / `pingInterval` / `networkInterceptors` / `dispatcher` / `baseUrl` / `defaultHeaders` | 跨请求携带 cookie；`baseUrl + "/path"` 正确 |
| H2-3 | 请求级超时、`addHeader` 多值、`PATCH/HEAD/OPTIONS`、幂等请求指数退避重试 | 多值头收到两条；PATCH 正常 |
| H2-4 | `JsonCodec`：数组 / 集合 / 嵌套 / 继承 / 合成字段 / null 策略；三处反射去重 | `json(listOf(...))` 可用；嵌套 POJO 往返一致 |
| H2-5 | 取消与标签收敛：`tag` 贯穿 `Call`；删除 `RequestManager` | 按 tag 取消生效；公开 API 不再出现 `Lifecycle` |
| H2-6 | **Java 侧同步新能力**：`onResponse` / `onCancel` / `cancelAsFailure` / `successCodes` / `cookieJar` / `HttpResponse` 包装 + `ResponseListener` / `CancelListener` | `HttpJavaApiTest` 覆盖全部新 API；`HttpJavaParityTest` 无缺失 |

### Phase H3：流式模块重写（✅ 已完成）

| ID | 任务 | 验收标准 |
|------|------|----------|
| H3-1 | `DownloadTask`：单/多连接统一调度、令牌桶限速、可恢复元数据 | 100MB 中断续传后 MD5 一致 |
| H3-2 | SSE 客户端：`SseEvent` 模型、心跳超时、断线续传 | 服务端断开后带 `Last-Event-ID` 重连 |
| H3-3 | WebSocket 会话：状态机 + 有界队列 + 指数退避 + ping + 服务端 close 处理 + executor 关闭 | 离线 send 不超上限；回收后无线程残留 |
| H3-4 | 上传进度：okio 分段 + 节流 + 可取消；修 `bytes()` 的 `multipart/mixed` | 100MB 上传内存 < 2MB |
| H3-5 | **流式模块 Java 侧**：`DownloadRequestJava` 零参重载、`SseRequestJava` 事件对象、`WebSocketRequestJava` 状态/队列同步 | 三个模块的 Java 契约测试全绿 |

### Phase H4：收尾（✅ 已完成）

| ID | 任务 | 验收标准 |
|------|------|----------|
| H4-1 | `HttpClientJava` 全量对齐（`SuccessWithContextListener` / `FailureWithContextListener`、`asSse` 配置、新增能力），`HttpJavaParityTest` 覆盖 100% 公开方法 | Java 侧可用 3 参上下文回调并在回调内转发；PATCH/HEAD/OPTIONS 契约编译通过 |
| H4-2 | `HttpUtils` 工具类：Locale 修正、URL 取文件名边界 | 德语/土耳其语区域下 `formatFileSize` / `guessMimeType` 稳定；无 path 的 URL 返回 `"download"` |
| H4-3 | 更新 4 份 USAGE 文档；新增 `HTTP_MIGRATION.md`（行为变更清单）；`consumer-rules.pro` 补 R8 说明 | 文档与实现一致（成功码 / 取消 / 下载默认值 / LogSink / peekBody） |
| H4-4 | 全量测试 + `:app:assembleDebug` + 性能冒烟（100MB 下载 / SSE 1000 事件 / WS 断网重连） | debug + release 各 413 tests 全绿；`BUILD SUCCESSFUL`；冒烟 3 用例通过 |

---

## 7. 缺陷 → 任务映射

| 级别 | 缺陷 | 任务 |
|------|------|------|
| P0 | 静态无界线程池、绕开 Dispatcher、`shutdown()` 无效 | H1-2 |
| P0 | LogCat 读全量 body：SSE 阻塞 / 大文件 OOM / 二进制损坏 | H1-1 |
| P0 | `SimpleDateFormat` 非线程安全 | H1-1 |
| P0 | SSE `cancel()` 触发重连 | H1-4 |
| P0 | 多线程下载丢 header/query/tag，取消不生效 | H1-3 |
| P0 | 多线程合并不截断 | H1-3 |
| P0 | 断点续传不校验 206 | H1-3 |
| P1 | 非 2xx 丢弃 body；无响应头 / 二进制 | H2-1 |
| P1 | cancel 混入 onFailure | H1-2、D10 |
| P1 | 回调异常导致二次回调 | H1-5 |
| P1 | `closeConnection` 空实现 | H1-6 |
| P1 | `asSse()` 丢配置 | H1-6、H1-7 |
| P1 | `stream()` 的 `isLast` 误判 + 流未关闭 | H1-6 |
| P1 | `json(String)` 拒绝数组；反射组 JSON 缺陷 | H2-4 |
| P1 | `bytes()` 使用 `multipart/mixed` | H3-4 |
| P1 | 下载忙等、分片失败不回滚 | H1-3 |
| P1 | 下载回调线程不一致 | H1-3 |
| P1 | MD5 失败不清理文件 | H1-3 |
| P1 | SSE 解析简陋、无 Last-Event-ID | H1-4、H3-2 |
| P1 | WebSocket 队列竞争、线程泄漏、无退避 | H3-3 |
| P1 | `RequestManager` 死代码 | H2-5 |
| P1 | Java 侧缺 `CancelListener` / `ResponseListener`，新 API 无法从 Java 使用 | H2-6、H3-5 |
| P2 | 缺 Cookie / Authenticator / callTimeout / ping | H2-2 |
| P2 | 缺 PATCH/HEAD/OPTIONS、多值头、请求级超时 | H2-3 |
| P2 | 日志走 System.out | H1-1（D8） |
| P2 | 上传请求体整文件进内存 | H3-4 |
| P2 | `trustAllCertificates()` 无 debug 保护 | H4-3（文档标注） |
| P2 | Java 层与 Kotlin 层漂移 | H0-4、H1-7、H4-1 |
| P2 | Java 侧默认参数 / `Companion` / `Function1` 不友好 | H1-7（J1–J3） |
| P2 | 反射 JSON 与 R8 冲突 | H4-3 |
| P2 | 工具类 Locale / 边界 | H4-2 |
| P2 | 零测试 | H0、全程 |

---

## 8. 测试矩阵

| 层次 | 手段 | 覆盖 |
|------|------|------|
| 纯逻辑 | JUnit4 | JSON codec、URL 拼接、脱敏、SSE 行解析、限速算法、成功码判定 |
| 协议 | MockWebServer | GET/POST/PUT/DELETE/PATCH、201/204/206、非 2xx errorBody、多值头、cookie、重定向、超时、chunked |
| 并发 | JUnit + `CountDownLatch` | 限流、cancel、shutdown、回调异常隔离、回调嵌套顺序 |
| 流式 | MockWebServer 分块 body | SSE 多行事件 / 断线续传、下载中断、上限保护 |
| **性能冒烟** | `HttpSmokeTest`（裸 `ServerSocket` 流式响应） | 100MB 下载边收边落盘 + MD5 一致、SSE 1000 事件有序、WebSocket 断网自动重连 |
| **Java 编译** | `src/test/java/**/*.java` | 全部公开 API 的真实 Java 调用，签名变更即编译失败 |
| **Java 对等** | 反射 | Kotlin 接口方法 ↔ `*Java` 包装类方法一一对应 |
| 回归 | 现有 `:app:pandaLibrary:test` | Registry 258 用例不得受影响 |

---

## 9. 验证命令与提交策略

```powershell
.\gradlew.bat :app:pandaLibrary:test --console=plain
.\gradlew.bat :app:assembleDebug --console=plain
```

- 每个 Phase 独立提交：`httputils: H0 测试地基`、`httputils: H1 止血`……
- 每个 Phase 结束时 debug + release 双跑，0 failures / 0 errors。
- 提交前检查 `git status --short` 无构建产物、无 `build-*.log`。

---

## 10. 风险与回滚

| 风险 | 影响 | 缓解 |
|------|------|------|
| D1 改 `enqueue` 后并发受限 | 依赖无限并发的调用方变慢 | 默认 `maxRequests=64`，文档标注可调 |
| D3 新响应模型 | 新旧回调同时设置导致双触发 | 构造时校验，仅允许一种 |
| H1-3 改临时文件 | 依赖目标路径即时可读的逻辑受影响 | 保留 `overwrite()` 旧路径开关，文档说明 |
| D8 改 `android.util.Log` | JVM 单测不可用 | `LogSink` 默认实现 + 测试注入 |
| `org.json:json` 与 Android stub 冲突 | 单测 `not mocked` | H0-1 先验证；失败则改 Robolectric 或只测 `JsonCodec` |
| D11 重入 | 用户写出 `onSuccess ↔ onFailure` 死循环 | 深度上限 64 + warning |
| Java 重载与 Kotlin lambda 冲突 | Java 传 lambda 时重载歧义 | Kotlin lambda 重载与接口重载**不同名**（`onSuccess` vs `onSuccessListener`），Java 只见接口版 |
| R8 重命名字段 | `json(POJO)` 产出错误 JSON | `consumer-rules.pro` 说明 + 优先显式适配器 |

---

## 11. 里程碑

| 里程碑 | 内容 |
|--------|------|
| **M1** | ✅ H0 完成：Kotlin + Java 测试地基与现状快照 |
| **M2** | ✅ H1 完成：7 个 P0 全部关闭，双跑全绿，Java 契约测试通过 |
| **M3** | ✅ H2 完成：响应模型 / Cookie / 请求级超时 / JSON 可用，Java 侧同步 |
| **M4** | ✅ H3 完成：下载 / SSE / WebSocket 可上生产，Java 侧同步 |
| **M5** | ✅ H4 完成：Java 对等测试 100%、文档更新、性能冒烟通过 |
