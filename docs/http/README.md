# HttpUtils 模块

> 源码：`app/pandaLibrary/src/main/java/cn/panda/utils/library/HttpUtils/`
> 完整文档：
> - Kotlin：[USAGE_KT.md](USAGE_KT.md) / 日志拦截器：[USAGE_LOGCAT.md](USAGE_LOGCAT.md)
> - Java：[USAGE_JAVA.md](USAGE_JAVA.md) / 日志拦截器：[USAGE_LOGCAT_JAVA.md](USAGE_LOGCAT_JAVA.md)
> - 行为变更：[HTTP_MIGRATION.md](HTTP_MIGRATION.md) / 规划记录：[HTTP_PLAN.md](HTTP_PLAN.md)

HttpUtils 是基于 OkHttp 4.x 的 Kotlin HTTP 客户端封装，同时提供完整的 Java 门面（`HttpClientJava` 及请求包装类）。支持 GET/POST/PUT/DELETE/HEAD/OPTIONS/PATCH、文件上传/下载、断点续传、SSE、WebSocket、Cookie、JSON 编解码与 LogCat 风格请求日志。

---

## 1. 架构速览

```mermaid
flowchart LR
    App["业务代码 Kotlin / Java"] --> Client["HttpClient / HttpClientJava"]
    Client --> Builder["RequestBuilder 子类"]
    Builder --> Engine["OkHttp + Dispatcher"]
    Engine --> Interceptor["拦截器 LogCat / 自定义"]
    Engine --> Net["网络 / WebSocket / SSE"]
    Client --> Callback["CallbackEngine 串行回调"]
    Callback --> UI["onSuccess / onFailure / onCancel / onResponse"]
```

### 1.1 请求生命周期

```mermaid
sequenceDiagram
    participant App as 业务代码
    participant Client as HttpClient
    participant OkHttp as OkHttp Dispatcher
    participant Server as 服务端

    App->>Client: get/post/download/...（构建请求）
    App->>Client: execute() 或队列自动执行
    Client->>OkHttp: enqueue / newCall
    OkHttp->>Server: HTTP 请求（可带 Cookie/Header/拦截器）
    Server-->>OkHttp: 响应（状态码/Header/Body）
    OkHttp-->>Client: Response / 流式事件
    Client-->>App: 串行回调引擎派发结果
```

---

## 2. 能力清单

| 能力 | 说明 | Kotlin 文档章节 |
|------|------|-----------------|
| 客户端配置 | 超时、连接池、SSL/TLS、代理、缓存、拦截器、EventListener | USAGE_KT §2 |
| 通用请求功能 | Header、Query、Tag、回调、取消、关闭连接 | USAGE_KT §3 |
| GET / POST / PUT / DELETE | 字符串、表单、JSON、二进制、流式响应 | USAGE_KT §4-§7 |
| 文件下载 | `.part` 临时文件、断点续传、多线程、进度、校验 | USAGE_KT §8 / §15 |
| SSE | `SseClient`、事件解析、重连、`Last-Event-ID` | USAGE_KT §9 / §16 |
| WebSocket | `WebSocketSession`、收发、重连、关闭 | USAGE_KT §10 / §17 |
| 日志拦截器 | `LogCat`、LogSink、脱敏、三种模式、手动日志 | USAGE_KT §11 / USAGE_LOGCAT |
| 生命周期 | `bindToLifecycle`、取消语义 `onCancel` / `cancelAsFailure` | USAGE_KT §12 |
| Java 支持 | `HttpClientJava`、请求包装类、监听器接口 | USAGE_JAVA |

### 2.1 关键行为约定

- 默认成功判定：HTTP `200..299`；可用 `strictSuccess()`、`successCodes(...)`、`successWhen { ... }` 自定义。
- 默认回调在后台线程；可用 `callbackOnMain()` / `callbackExecutor(...)` 切换。
- 取消时：设置了 `onCancel` 只走 `onCancel`；需要兼容旧“取消即失败”语义时使用 `cancelAsFailure()`。
- 下载默认单连接；需要并发时显式调用 `.multiThread(n)`。
- 断点续传要求服务端返回 `206` + `Content-Range`；若忽略 Range 返回 `200`，会失败并保留原文件。
- 日志默认经 `LogSink` 输出到 `android.util.Log`，可替换为自定义收集器。

---

## 3. 最小示例

### 3.1 Kotlin

```kotlin
val http = HttpClient.create(context)

http.get("https://example.com/api/users")
    .query("page", "1")
    .onSuccess { code, body -> /* 处理结果 */ }
    .onFailure { code, error -> /* 处理错误 */ }
    .execute()
```

### 3.2 Java

```java
HttpClientJava http = HttpClientJava.create(context);

http.get("https://example.com/api/users")
    .query("page", "1")
    .onSuccess((code, body) -> { /* 处理结果 */ })
    .onFailure((code, error) -> { /* 处理错误 */ })
    .execute();
```

更多完整配置、返回模型与错误处理请直接查看对应语言的 `USAGE_*` 文档。

---

## 4. 迁移提示

- 从旧版本升级：先阅读 [HTTP_MIGRATION.md](HTTP_MIGRATION.md)，重点关注 `RequestManager` 删除、取消语义、下载默认并发、`.part` 临时文件与断点续传校验。
- AAR 升级流程见 [AAR_MIGRATION_GUIDE.md](../migration/AAR_MIGRATION_GUIDE.md)。

---

## 5. 相关文档

- [Kotlin 使用文档](USAGE_KT.md)
- [Java 使用文档](USAGE_JAVA.md)
- [Kotlin LogCat 文档](USAGE_LOGCAT.md)
- [Java LogCat 文档](USAGE_LOGCAT_JAVA.md)
- [HTTP 迁移指南](HTTP_MIGRATION.md)
- [HTTP 规划与任务记录](HTTP_PLAN.md)
- 返回 [文档总索引](../README.md)。
