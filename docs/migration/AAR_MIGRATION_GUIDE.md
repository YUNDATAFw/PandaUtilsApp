# pandaLibrary AAR 升级迁移指南（v2 → v3.2）

> 适用场景：项目通过 `libs/*.aar` 直接引入 `:app:pandaLibrary`，未使用 Maven 坐标。
> 当前最新版本：**v3.2**（对应 tag `v3.2`，提交 `736f26e`），包含 H0–H4 全部完成功能；v3.2 之后的蓝牙与日志增强见 §12。

---

## 1. 升级步骤（三步走）

### 1.1 替换 AAR 文件

```bash
# 1. 删除旧 AAR
rm -rf app/libs/pandaLibrary-*.aar

# 2. 拷贝新版 AAR 到 libs 目录
#    新版 AAR 位于构建产物：app/pandaLibrary/build/outputs/aar/pandaLibrary-release.aar
cp app/pandaLibrary/build/outputs/aar/pandaLibrary-release.aar app/libs/pandaLibrary-v3.2.aar
```

> 你的构建脚本会自动扫描 `libs/*.aar`，无需修改 `build.gradle.kts`。

### 1.2 同步 Gradle 并清理缓存

```bash
./gradlew clean --project-cache-dir
./gradlew :app:assembleDebug
```

### 1.3 检查编译是否通过

- 若 **无报错** → 仅享受修复与性能提升，**无需改业务代码**（大多数情况）。
- 若 **有报错** → 对照下文「破坏性变更」逐项修复。

---

## 2. 破坏性变更（必须改代码的地方）

| 变更 | 旧行为 | 新行为 | 修复建议 |
|------|--------|--------|----------|
| **RequestManager 删除** | `RequestManager.bindToLifecycle()` / `pause()` / `cancel(tag)` | 已彻底移除 | 改用单请求 `request.cancel()` 或 `bindToLifecycle(owner)` 扩展函数 |
| **取消回调语义** | `cancel()` 一定触发 `onFailure(-1, "Canceled")` | 设置了 `onCancel` 时**只走 `onCancel`**；需兼容旧语义加 `.cancelAsFailure()` | 依赖「取消即失败」的代码加 `.cancelAsFailure()` |
| **下载默认并发** | 默认 CPU 核心数并发（如 8 连接） | **默认单连接**；需并发显式 `.multiThread(n)` | 需要多连接的下载请加 `.multiThread(4)` |
| **下载写入路径** | 直接写目标文件 | 先写 `.part` 临时文件，完成后原子重命名 | 下载过程中**不能再读目标文件**；需边下边读请自行处理临时文件 |
| **断点续传校验** | 有文件就发 Range，不校验响应 | 必须返回 `206` + `Content-Range`；服务器忽略 Range 返回 `200` 则**失败并保留原文件** | 服务端需标准支持 Range；不可用的服务端请关闭 `.resume(false)` |
| **失败清理策略** | 失败可能残留/误删 | **只有本任务真正写过的文件**才清理 | 无需改代码，但行为更安全 |
| **日志出口** | `System.out` / `System.err` | `LogSink`（默认 `android.util.Log`，可按 tag 过滤） | CI 抓 stdout 的场景需自定义 `LogSink` 写回 stdout |
| **工具类 Locale** | 跟随系统 Locale（德语逗号、土耳其语 I 变 ı） | 固定 `Locale.US` | 依赖本地化小数/扩展名匹配的 UI 需自查 |
| **URL 取文件名** | `https://host` 返回 `host` | 无 path 时返回 `"download"` | 无需改代码，边界更合理 |

---

## 3. 新增能力（按需采用）

### 3.1 响应模型 `HttpResponse`（拿到头/二进制/耗时/错误体）

```kotlin
http.get(url)
    .onResponse { resp ->
        resp.code            // 状态码
        resp.headers         // 完整响应头
        resp.contentType     // Content-Type
        resp.bytes           // 成功时的原始字节
        resp.string()        // 成功时的字符串
        resp.errorBody       // 失败时的错误体（≤1MB）
        resp.elapsedMs       // 请求耗时
        resp.isSuccessful    // 是否命中成功判定
    }
    .execute()
```

### 3.2 成功判定自定义

```kotlin
http.get(url).strictSuccess()              // 只有 200
http.put(url).successCodes(200, 201, 204)  // 自定义码
http.get(url).successWhen { it in 200..299 || it == 304 } // 自定义谓词
```

### 3.3 回调上下文 `CallbackContext`（回调内转发/取消）

```kotlin
// Kotlin
http.get(url)
    .onSuccess { code, body, ctx ->
        if (body.isBlank()) ctx.failure(-2, "empty body") // 转失败
    }
    .onFailure { code, error, ctx ->
        if (code == 401) ctx.success(200, "{}")         // 转成功
    }
    .execute()

// Java
http.get(url)
    .onSuccess((code, body, ctx) -> {
        if (body.isEmpty()) ctx.failure(-2, "empty body");
    })
    .onFailure((code, error, ctx) -> { })
    .execute();
```

### 3.4 客户端级配置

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

### 3.5 请求级超时 & 新 HTTP 方法

```kotlin
http.get(url).callTimeout(5)       // 秒
http.patch(url).json(body)         // PATCH / HEAD / OPTIONS 已补齐
```

### 3.6 流式模块（独立任务、SSE、WebSocket、上传进度）

| 能力 | Kotlin 入口 | Java 入口 |
|------|-------------|-----------|
| 独立下载任务 | `client.downloadTask(url, file, DownloadConfig(...))` | `client.downloadTask(url, file)` → `DownloadTaskJava` |
| SSE 客户端 | `client.sseClient(url, SseConfig(...))` | `client.sseClient(url)` → `SseClientJava` |
| WebSocket 会话 | `client.webSocketSession(url, WebSocketConfig(...))` | `client.webSocketSession(url)` → `WebSocketSessionJava` |
| 上传进度 | `ProgressRequestBody` / `post.uploadProgress(...)` | 同左 |

---

## 4. 依赖变更（AAR 已打包传递，通常无需手动改）

| 依赖 | 版本 | 传递性 | 说明 |
|------|------|--------|------|
| `okhttp` | **4.12.0** | `api` ✅ | 自动传递，**消费方可见** |
| `androidx.core:core-ktx` | **1.15.0** | `implementation` | 需消费方自带或由其它库传递 |
| `androidx.appcompat:appcompat` | **1.7.0** | `implementation` | 同上 |
| `com.google.android.material:material` | **1.13.0** | `implementation` | 同上 |
| `org.msgpack:msgpack-core` | **0.9.5** | `implementation` | Registry 用 |
| `io.micrometer:micrometer-core` | **1.13.6** | `compileOnly` | **仅编译期**，运行期消费方自行提供或忽略 |

> **冲突处理**：若你的项目已有不同版本 OkHttp，请统一到 4.12.x（或兼容的 4.x）。

---

## 5. R8 / ProGuard（使用 `json(POJO)` / `JsonCodec` 时必加）

发布版 AAR 已包含 `consumer-rules.pro`，但**消费方仍需为自己的模型包保留规则**：

```proguard
# 仅保留会被 JsonCodec 读写的模型包，不要全量 **
-keepclassmembers class com.your.app.model.** {
    <fields>;
}
-keepclassmembers class com.your.app.model.** {
    <init>();
}
```

> 推荐改用显式序列化完全避开反射：
> ```kotlin
> client.post(url).json(mapOf("k" to "v"))   // Map
> client.post(url).json("{\"k\":\"v\"}")      // String
> JsonCodec.DEFAULT.encode(map)               // 手动转
> ```

---

## 6. 常见编译报错对照表

| 报错信息 | 原因 | 修复 |
|----------|------|------|
| `Unresolved reference: RequestManager` | 类已删除 | 改用 `request.cancel()` / `bindToLifecycle(this)` |
| `onCancel not found` / `CancelListener not found` | 新 API | 引入 `cn.panda.utils.library.HttpUtils.java.CancelListener` |
| `SuccessWithContextListener not found` | 新三参回调 | 引入 `...java.SuccessWithContextListener` / `FailureWithContextListener` |
| `multiThread() 默认并发变了` | 默认单连接 | 显式 `.multiThread(4)` |
| `formatFileSize 返回 1,50 KB` | Locale 固定 US | 代码无需改，UI 若依赖本地化需自行格式化 |
| `getFileNameFromUrl("https://host") 返回 download` | 无 path 边界修正 | 无需改，符合预期 |
| `LogCat 输出不到 logcat` | 改走 LogSink | 无需改，默认已输出到 `android.util.Log` |
| `R8 打包后 json(POJO) 字段名乱码` | 反射字段被混淆 | 加上 §5 的 keep 规则 |

---

## 7. 版本对照表

| 版本 | Tag | 核心变更 |
|------|-----|----------|
| **v2.x** | `v2-phase2-complete` | 旧版基线（RequestManager、无限并发、System.out 日志、无 HttpResponse、无流式模块） |
| **v3.0** | `v3.0` | H0–H2：测试地基、P0 止血、响应模型、Cookie、JSON、Java 同步 |
| **v3.1** | `v3.1` | H3：DownloadTask / SSE / WebSocket / 上传进度 + Java 门面 |
| **v3.2** | **`v3.2`** | **H4：Java 对等 100%、工具类 Locale、文档/迁移指南、性能冒烟** |

---

## 8. 回滚方案（出问题 5 分钟恢复）

```bash
# 1. 换回旧 AAR
cp 备份目录/pandaLibrary-v2.x.aar app/libs/

# 2. 仅关闭新行为（不换 AAR）
#    取消兼容旧语义
http.get(url).cancelAsFailure().execute()

#    下载强制单连接（默认已是单连接）
http.download(url).multiThread(1).execute()

#    日志回退 stdout
LogSinks.default = LogSink { _, _, msg -> println(msg) }
```

---

## 9. 验证清单（升级后自测）

- [ ] `:app:assembleDebug` / `assembleRelease` 编译通过
- [ ] 现有 GET/POST/PUT/DELETE 请求正常返回
- [ ] 下载功能：单连接/多连接/续传/覆盖/MD5 校验均正常
- [ ] SSE 长连接：事件解析、重连、Last-Event-ID、心跳超时正常
- [ ] WebSocket：连接/发送/重连/关闭/有界队列正常
- [ ] 上传进度回调、取消上传、大文件不 OOM
- [ ] 日志在 logcat 中按 tag 可过滤
- [ ] `formatFileSize` / `guessMimeType` / `getFileNameFromUrl` 单测通过
- [ ] R8 release 包体积无异常膨胀

---

## 10. Registry 模块变更（v3.2 同步修复）

| 变更 | 说明 | 影响 |
|------|------|------|
| **直方图 P50/P99 封顶修复** | `RegistryMetrics.capPercentile()` 新增：用精确观测到的最大值封顶分位数，保证 `P50 ≤ P99 ≤ max` 恒成立 | **无破坏性**，仅修复测试抖动；现有 `getMetrics()` 返回的 `Snapshot` 字段不变，数值更准 |
| **溢出桶语义明确** | `OVERFLOW_MICROS = -1L` 表示“超过最大桶（>10s）” | 同上 |

> **无需任何迁移动作** —— 这是透明的内部修复。若你在监控大屏里直接用 `readLatencyP50Micros` / `readLatencyP99Micros`，升级后数值会略微更准（不再出现 P99 > max 的异常情况）。

---

## 11. 联系与反馈

- 代码仓库：`app/pandaLibrary`（`master` 分支最新为 v3.2）
- 完整变更日志：[`HTTP_PLAN.md`](../http/HTTP_PLAN.md)、[`HTTP_MIGRATION.md`](../http/HTTP_MIGRATION.md)
- 使用文档：[`USAGE_KT.md`](../http/USAGE_KT.md)、[`USAGE_JAVA.md`](../http/USAGE_JAVA.md)、[`USAGE_LOGCAT.md`](../http/USAGE_LOGCAT.md)、[`USAGE_LOGCAT_JAVA.md`](../http/USAGE_LOGCAT_JAVA.md)
- 蓝牙文档：[`USAGE_BLUETOOTH_KT.md`](../bluetooth/USAGE_BLUETOOTH_KT.md)、[`USAGE_BLUETOOTH_JAVA.md`](../bluetooth/USAGE_BLUETOOTH_JAVA.md)
- 日志文档：[`APPLOGGER.md`](../applogger/APPLOGGER.md)

> 如遇未覆盖的问题，请对照 [`HTTP_MIGRATION.md`](../http/HTTP_MIGRATION.md) §7「升级步骤建议」逐项排查，或提 Issue 附上最小复现 Demo。

---

## 12. v3.2 之后累计更新（未单独发版）

> 基于 tag `v3.2`（`736f26e`）之后的修复与增强；接口以向后兼容为主，无强制迁移动作。

### 12.1 BluetoothUtils

- **双机互发稳定化**：仅保留「单机自检 + 双机互发」，已移除多机会话/设备列表/黑白名单/广播群发等 API 与页面。
- **连接可靠性修复**：
  - 忽略本端作为 GATT Client 连接对端时触发的伪 `BluetoothGattServer.onConnectionStateChange` 回调，避免产生幽灵 Server 链路；
  - Server 端主动断链时调用 `cancelConnection`，对端能及时收到断开并释放连接槽位；
  - `awaitReady` 等待链路自身进入 `Ready`（认证模式需认证完成），修复状态同步竞态；
  - 断线/重连后重置 `readyWaiter` 与 CCCD 状态，避免旧成功结果被复用。
- **认证与线程模型**：
  - 认证失败回发 `AUTH_FAIL` 快速失败；超时/取消也会关闭链路、释放线程；
  - 认证帧不再进入业务回调；`DONE` 后首条加密业务帧会等待会话密钥安装；
  - `BtLink` 传输事件与用户回调各自使用独立串行线程，避免主线程回调中同步写 BLE 导致 ANR；
  - 新增公开只读属性 `link.peerDeviceId`（认证握手后获取对端设备 ID）。
- **文件传输**：末块先校验 SHA-256 并原子落盘成功后才回 ACK，失败回 NACK 并删除目标文件。
- **超限行为明确**：
  - 单条消息超过 `maxMessageBytes`（默认 64KB）在压缩/加密前直接失败为 `BtError.Protocol(stage=SEND)`，不发送任何帧；**不会自动拆成多条消息**；上限以内按 MTU 自动分片/重组；
  - 文件超过 `maxTransferBytes`（默认 64MB）或分块数 > 65535 时立即失败。
- 详情见 [`USAGE_BLUETOOTH_KT.md`](../bluetooth/USAGE_BLUETOOTH_KT.md) §11 与 [Java 文档](../bluetooth/USAGE_BLUETOOTH_JAVA.md) §10。

### 12.2 AppLogger

- 新增分页查询：`getLogsPaged` / `getLogsPagedAsync`（正序）、`getLogsPagedReverse` / `getLogsPagedReverseAsync`（最新在前），返回 `PagedResult`（`entries/totalEstimated/hasMore/page/pageSize`）。
- 新增索引模式：`setIndexEnabled(true)`、`isIndexEnabled()`、`rebuildIndexAsync()`、`getLogsWithIndex(filter, limit)`、`getLogsWithIndexReverse(filter, limit)`；索引按文件粒度缓存，文件变化自动重建。
- `getLogs()` / `getLogs(filter)` 标记 `@Deprecated`，内部改为复用分页实现，建议迁移到分页接口避免全量加载。
- 新增 `AppLoggerPerformanceTest`：10,000 条二进制日志下前 3 页（每页 500 条）读取 < 1s。
- 完整用法见 [`APPLOGGER.md`](../applogger/APPLOGGER.md)。