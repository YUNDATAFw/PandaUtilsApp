# BluetoothUtils Kotlin 使用文档

基于 Nordic Android-BLE-Library `2.11.0` 的 Android BLE 双向通信组件，API 风格对齐 `HttpUtils`：`create(context) { Builder }`、结构化 `BtResult<BtError>`、串行回调引擎、可插拔拦截器与统一日志出口。

- **minSdk 24**，不强制升级编译目标；仅 Android。
- **双角色**：每台设备同时运行 GATT Server（广播）与 Scanner（发现），由确定性仲裁得出唯一 `BtLink`。
- **默认不配对、明文传输**；敏感场景请使用 PIN / PSK + AES-GCM。
- 两端 App 需同时打开蓝牙功能并完成权限授予；不支持对面未启动 App 时唤醒。

---

## 目录

- [1. 依赖与权限](#1-依赖与权限)
- [2. 创建 BluetoothClient](#2-创建-bluetoothclient)
- [3. 建连与链路状态](#3-建连与链路状态)
- [4. 发送与接收数据](#4-发送与接收数据)
- [5. 请求-应答](#5-请求-应答)
- [6. 文件传输](#6-文件传输)
- [7. 认证与加密](#7-认证与加密)
- [8. 自定义拦截器与编解码](#8-自定义拦截器与编解码)
- [9. 错误处理与诊断](#9-错误处理与诊断)
- [10. 配置速查与限制](#10-配置速查与限制)
- [11. 载荷上限与超限行为](#11-载荷上限与超限行为)

---

## 1. 依赖与权限

`pandaLibrary` 已通过 `api(libs.nordic.ble)` 引入 Nordic 2.11.0，使用方无需重复声明。

使用方 `AndroidManifest.xml`：

```xml
<!-- Android 12+ (API 31+) -->
<uses-permission android:name="android.permission.BLUETOOTH_SCAN"
    android:usesPermissionFlags="neverForLocation" />
<uses-permission android:name="android.permission.BLUETOOTH_CONNECT" />
<uses-permission android:name="android.permission.BLUETOOTH_ADVERTISE" />

<!-- Android 6.0–11 (API 24–30) -->
<uses-permission android:name="android.permission.BLUETOOTH" />
<uses-permission android:name="android.permission.BLUETOOTH_ADMIN" />
<uses-permission android:name="android.permission.ACCESS_FINE_LOCATION" />

<uses-feature android:name="android.hardware.bluetooth_le" android:required="true" />
```

运行期先由 App 自行申请权限与打开蓝牙（库只判定、不弹框）：

```kotlin
import cn.panda.utils.library.BluetoothUtils.permission.BtPermissions
import cn.panda.utils.library.BluetoothUtils.model.BtError

val missing = BtPermissions.missing(this)
if (missing.isNotEmpty()) {
    requestPermissions(missing.toTypedArray(), 100)
    return
}
when (val check = BtPermissions.check(this)) {
    is BtResult.Failure -> when (check.error) {
        is BtError.BluetoothDisabled -> /* 引导用户打开系统蓝牙 */
        is BtError.Unsupported      -> /* 设备不支持 BLE 或外设广播 */
        is BtError.PermissionDenied -> /* 权限仍未授予 */
    }
    else -> Unit
}
```

> `BtPermissions.check(context)` 返回 `BtResult<Unit>`，同时覆盖 BLE 特性、`BluetoothAdapter`、开关与权限检查。

---

## 2. 创建 BluetoothClient

建议在 `Application.onCreate()` 中调用一次；`EPHEMERAL` 身份在 `create()` 时生成随机 UUID，进程内稳定。

```kotlin
import cn.panda.utils.library.BluetoothUtils.client.BluetoothClient
import cn.panda.utils.library.BluetoothUtils.client.BtConfig
import cn.panda.utils.library.BluetoothUtils.model.AuthMode
import cn.panda.utils.library.BluetoothUtils.model.DeviceIdPolicy

val bt = BluetoothClient.create(applicationContext) {
    requestMtu(517)                       // 23..517，默认 517；对端不支持时自动回落
    ackTimeoutMs(3_000L)
    maxRetries(2)
    autoReconnect(true)
    deviceIdPolicy(DeviceIdPolicy.EPHEMERAL) // 默认：进程内随机 UUID
    deviceNickname("Panda Phone")
    appVersion("1.0.0")

    // 默认 Header：初始化设置一次，每条消息自动携带（类 HTTP 默认请求头）
    defaultHeader("x-app-name", "PandaDemo")
    defaultHeader("x-device-model", "Pixel")
}
```

**认证示例**（两端必须配置相同秘密，否则握手失败）：

```kotlin
val bt = BluetoothClient.create(applicationContext) {
    authMode(AuthMode.PIN)        // 或 AuthMode.PRE_SHARED_KEY
    authSecret("135790")          // 必填，建议使用 6 位 PIN 或约定 PSK
}
```

`AuthMode.BONDING` 或 `requireBonding(true)` 会在 MTU/CCCD 前触发系统配对；默认 `AuthMode.NONE` 不配对。释放时调用 `bt.close()`（幂等，停止广播、扫描并关闭所有链路）。

---

## 3. 建连与链路状态

**两端都执行以下三步**，无需区分 Client / Server：

```kotlin
import cn.panda.utils.library.BluetoothUtils.callback.BtCallback
import cn.panda.utils.library.BluetoothUtils.model.BtResult
import cn.panda.utils.library.BluetoothUtils.model.LinkState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

val serverResult = bt.startServer()       // 打开 GATT Server 并广播
val scanner = bt.scanner()                // 默认按 appId + serviceUuid 过滤
scanner.start(
    onFound = { device -> /* 可选：展示附近设备 */ },
    onError = { error -> /* 扫描异常 */ }
)

val linkResult = withContext(Dispatchers.IO) { bt.awaitLink(10_000L) }
val link = linkResult.getOrThrow()        // 唯一可用 BtLink
```

- 广播携带 `[appId:2][shortDeviceId:3]`；`deviceId` 派生的 24-bit 短 ID **小者只广播、大者只发起**，避免双端同时互连。
- `Ready` 必须完成 Discover → MTU → CCCD 订阅（PIN/PSK 还需认证通过）才触发；CCCD 未订阅前不会进入 `Ready`。
- 断线后按 `RetryPolicy` 指数退避自动重连，重连会完整重走三步，不复用旧句柄。

监听链路状态与消息：

```kotlin
link.addCallback(object : BtCallback {
    override fun onStateChanged(state: LinkState) {
        // Idle / Advertising / Scanning / Connecting / Initializing /
        // Authenticating / Ready / Disconnected / Failed / Closed
        updateUi(state.toString())
    }

    override fun onMessage(msg: BtMessage) {
        val text = msg.asString()
        val appName = msg.header("x-app-name")
        handleIncoming(text, appName)
    }

    override fun onError(error: BtError) {
        showError(error.code, error.message)
    }
})
```

> 回调由 `BtCallbackEngine` 在 `BtLink` 专属单线程（非主线程、非 BLE 传输线程）串行派发：非递归、一次终态、用户回调异常隔离。可在 `onMessage` 内直接调用 `reply()` / `send()`；更新 UI 需自行切回主线程，请勿做长时间阻塞操作。`BtLink` 内部把传输事件与业务回调分线程处理，避免在主线程回调中同步写 BLE 造成自锁/ANR。

- `link.peerDeviceId` 为对端通过认证握手交换的设备 ID（仅认证模式可用；未认证为 `null`）。
- 只有单机链路（每端至多一条活跃 `BtLink`），不提供多设备会话/广播发送接口。

主动重连 / 停止：

```kotlin
bt.reconnect()       // 清理 Failed 链路并按仲裁对已知设备重连
scanner.stop()
bt.stopServer()
bt.close()           // 退出时总释放
```

---

## 4. 发送与接收数据

`BtLink` 隐藏 Client/Server 方向差异，发送 API 不强制 suspend。

```kotlin
import cn.panda.utils.library.BluetoothUtils.payload.BtBody
import cn.panda.utils.library.BluetoothUtils.payload.BtCodec
import cn.panda.utils.library.BluetoothUtils.payload.BtContentType
import cn.panda.utils.library.BluetoothUtils.payload.BtSendRequest
import cn.panda.utils.library.BluetoothUtils.payload.CompressMode
import cn.panda.utils.library.BluetoothUtils.message.BtFrame

// ByteArray 一等公民
val ticket = link.send(byteArrayOf(1, 2, 3, 4))
val sent = ticket.awaitResult(3_000L)     // BtResult<BtMessage>

// 文本 / JSON / MsgPack
link.sendString("你好，Panda")
link.sendJson("""{"cmd":"ping"}""")
link.send(BtBody.msgpack(mapOf("cmd" to "sync", "seq" to 1)))

// 自定义 BtCodec<T>
link.send(BtBody.of(MyModel("panda"), BtCodec.json(MyModel::class.java)))

// 精细控制：Header、压缩、ACK、业务 type
link.send(
    BtSendRequest.Builder()
        .body(BtBody.json("""{"msg":"hello"}"""))
        .header("x-trace-id", "trace-001")
        .compress(CompressMode.ALWAYS)
        .needAck(true)
        .type(BtFrame.Type.DATA)
        .build()
)
```

接收端按 `contentType` 解码：

```kotlin
override fun onMessage(msg: BtMessage) {
    when (BtContentType.fromCode(msg.contentType)) {
        BtContentType.TEXT -> println(msg.asString())
        BtContentType.JSON -> parseJson(msg.asString())
        BtContentType.MSGPACK -> BtCodec.msgpackMap().deserialize(msg.payload)
        else -> processBytes(msg.payload)
    }
}
```

- 自动压缩：`CompressMode.AUTO`（默认）在可压缩、超过阈值且压缩后更小时启用；MTU 23 时自动关闭，避免挤占首片空间。
- 分包重组内置 CRC-16 与 `msgId` 去重；`SendTicket.cancel()` 可取消等待中的发送。
- 单条消息超过 `maxMessageBytes`（默认 64KB）时**不会自动拆成多条消息**：发送立即失败为 `BtError.Protocol(stage=SEND)`，不发送任何帧；上限以内才按当前 MTU 自动分片/重组。详见 [§11](#11-载荷上限与超限行为)。

---

## 5. 请求-应答

`request()` 等待携带 `replyTo = msgId` 的响应；`reply()` 自动回填该字段。

```kotlin
// 发起方
val result = link.request(BtBody.json("""{"cmd":"time"}"""), timeoutMs = 3_000L)
if (result.isSuccess) {
    val answer = result.getOrThrow().asString()
}

// 应答方
override fun onMessage(msg: BtMessage) {
    if (msg.asString().contains("\"cmd\":\"time\"")) {
        link.reply(msg, BtBody.json("""{"ts":${System.currentTimeMillis()}}"""))
    }
}
```

---

## 6. 文件传输

窗口=1、逐块 ACK/NACK、端到端 SHA-256 校验，失败自动清理 `.part` 临时文件。适用于 KB～几 MB 偶发文件，不建议传输大体积文件。

```kotlin
import java.io.File
import cn.panda.utils.library.BluetoothUtils.payload.BtTransferInfo
import cn.panda.utils.library.HttpUtils.response.ProgressListener

// 发送方：接收 progress 回调，awaitResult 返回文件名/大小/SHA-256
val source = File(getExternalFilesDir(null), "photo.jpg")
val transfer = link.sendFile(source, object : ProgressListener {
    override fun onProgress(current: Long, total: Long, done: Boolean) {
        updateProgressBar(current, total, done)
    }
})
val info = withContext(Dispatchers.IO) { transfer.awaitResult(120_000L) }.getOrThrow()
println("${info.name} ${info.size}B sha256=${info.sha256}")

// 取消
transfer.cancel()
```

接收方：默认写入 `context.cacheDir/bt-transfers`；可自定义落盘路径与进度监听：

```kotlin
link.setIncomingTransferHandler { info: BtTransferInfo ->
    val target = File(getExternalFilesDir("received"), info.name)
    target.parentFile?.mkdirs()
    target
}
link.setIncomingTransferProgressListener(object : ProgressListener {
    override fun onProgress(current: Long, total: Long, done: Boolean) {
        updateReceiveProgress(current, total, done)
    }
})
```

> 返回 `null` 表示拒收该文件；末块先完成 SHA-256 校验并原子落盘，成功后才回 ACK，校验失败回 NACK、删除目标文件并上报 `BtError.TransferFailed`，避免发送方在校验前误判成功。发送 `Uri` 可调用 `link.sendFile(uri, progress)`。

---

## 7. 认证与加密

`AuthMode.PIN` / `AuthMode.PRE_SHARED_KEY` 的握手流程：`HELLO → PROOF → ACK → DONE`，使用 HMAC 证明双方持有相同秘密；通过后自动安装 AES-GCM 会话密钥，此后所有业务载荷加密并设置 `ENCRYPTED` flag。认证帧不进入业务回调，未认证时业务发送直接返回 `BtError.AuthFailed`。

- 本地判定失败（PSK 不一致、报文非法等）会回发 `AUTH_FAIL` 让对端立即失败，不再等握手超时；收到 `AUTH_FAIL` 的对端不再回发，避免乒乓。
- 认证超时/取消也会将链路置为 `Failed` 并关闭底层连接、释放线程资源。
- `DONE` 后紧邻到达的首条加密业务帧会等待会话密钥安装（最多 3s），不会把密文当明文交付。
- 发送端原始字节数超过 `maxMessageBytes` 会在压缩前直接拒绝，即使内容可压缩也不会“发出后接收端丢弃”。

```kotlin
val bt = BluetoothClient.create(applicationContext) {
    authMode(AuthMode.PIN)
    authSecret("135790")   // 两端一致；留空会立即 AuthFailed
}
```

配对开关与加密的取舍：

| 模式 | 密钥来源 | 说明 |
|---|---|---|
| `NONE`（默认） | 无 | 明文、不配对；最省事，适合局域网式近场调试 |
| `PIN` / `PRE_SHARED_KEY` | `authSecret` | 应用层 HMAC + AES-GCM，**推荐**；不触发系统配对弹框 |
| `BONDING` | 系统蓝牙配对 | 手机↔手机多为 Just Works，MITM 防护弱；需 `BLUETOOTH_CONNECT` |

---

## 8. 自定义拦截器与编解码

拦截器对齐 OkHttp：发送正序、接收逆序，可改写 `payload`、`headers` 与 `flags`。

```kotlin
import cn.panda.utils.library.BluetoothUtils.interceptor.BtInterceptor

val checksumInterceptor = BtInterceptor.create(
    onSend = { ctx ->
        ctx.headers["x-checksum"] = listOf(crc32(ctx.payload).toString())
        ctx.payload
    },
    onReceive = { ctx ->
        val expected = ctx.headers["x-checksum"]?.firstOrNull()?.toLong()
        if (expected != null && crc32(ctx.payload) != expected) {
            throw BtError.Protocol(stage = BtStage.RECEIVE, message = "checksum mismatch")
        }
        ctx.payload
    }
)

val bt = BluetoothClient.create(applicationContext) {
    addInterceptor(checksumInterceptor)
}
```

注册自定义内容类型的编解码器：

```kotlin
bt.config.codecRegistry.register(BtCodec.json(MyModel::class.java))
```

日志复用 `LogSinks.default`，输出中的 MAC 地址自动脱敏；可通过 `LogSinks.default` 挂载自定义 sink 或替换 `BtLog` 使用的全局 sink。

---

## 9. 错误处理与诊断

预期错误通过 `BtResult` / `SendTicket.awaitResult()` 返回，不向调用方抛异常：

```kotlin
when (val r = link.sendString("hello").awaitResult(3_000L)) {
    is BtResult.Success -> println("sent in ${r.elapsedMs}ms")
    is BtResult.Canceled -> println("canceled")
    is BtResult.Failure -> when (r.error?.code) {
        BtError.Code.PERMISSION_DENIED -> /* 申请权限 */
        BtError.Code.BLUETOOTH_DISABLED -> /* 打开蓝牙 */
        BtError.Code.AUTH_FAILED -> /* PIN 不匹配 */
        BtError.Code.TIMEOUT -> /* 重试 */
        else -> println(r.error)
    }
}
```

错误码对照表：

| code | 类型 | 阶段 | 常见处理 |
|---|---|---|---|
| 1001 | `PermissionDenied` | PERMISSION | App 弹权限框后 `reconnect()` |
| 1002 | `BluetoothDisabled` | PERMISSION | 引导开启系统蓝牙 |
| 1003 | `Unsupported` | PERMISSION | 设备不支持 BLE 广播 |
| 1004 | `ScanFailed` | SCAN | 检查扫描状态/权限，稍后重试 |
| 2001 | `ConnectionFailed` | CONNECT | 含 GATT 133/143/201，退避重连 |
| 2002 | `InitFailed` | INIT | 服务发现/MTU/CCCD 失败，保留 `gattStatus` |
| 2003 | `AuthFailed` | AUTH | PIN/PSK 或配对失败 |
| 3001 | `Timeout` | SEND/INIT | ACK/GATT/等待超时，可重试 |
| 3002 | `Protocol` | RECEIVE | CRC、重组超限、解密失败 |
| 3003 | `TransferFailed` | TRANSFER | 文件不存在、SHA-256 不符、磁盘满 |
| 4001 | `InvalidState` | SEND | 链路未 Ready 就发送 |
| 4002 | `Canceled` | 任意 | 用户主动取消 |
| 4003 | `Closed` | CLOSE | 客户端已关闭 |
| 5001 | `Io` | SEND/RECEIVE | 底层读写失败，可按 `recoverable` 重试 |
| 9999 | `Unknown` | 任意 | 兜底，附 `diagnostics()` 上报 |

诊断信息：

```kotlin
val d = bt.diagnostics()
println("state=${d.state} mtu=${d.currentMtu} peer=${d.peerDeviceId} " +
    "queue=${d.queueDepth} fail=${d.failureCount} last=${d.lastError}")
```

---

## 10. 配置速查与限制

| Builder 方法 | 默认值 | 说明 |
|---|---|---|
| `requestMtu(mtu)` | 517 | 实际值由协商决定，最低 23 |
| `ackTimeoutMs(ms)` | 3000 | 每次 GATT 写与 ACK 看门狗超时 |
| `maxRetries(n)` | 2 | 写帧与退避重试次数 |
| `autoReconnect(bool)` | true | 断线后按 `RetryPolicy` 自动重连 |
| `requireBonding(bool)` | false | 系统配对开关 |
| `maxMessageBytes` / `maxHeaderBytes` | 64KB / 256B | 防超长帧与 Header 滥用 |
| `maxTransferBytes` | 64MB | 单文件大小上限 |
| `compressMode` / `compressThreshold` | AUTO / 64B | 自动压缩与阈值 |
| `deviceIdPolicy` | EPHEMERAL | EPHEMERAL / PERSISTENT / EXPLICIT |
| `defaultHeader(name, value)` | 空 | 初始化设一次，每条消息自动携带 |
| `authMode` / `authSecret` | NONE / null | PIN/PSK 需两端秘密一致 |
| `addInterceptor` | 空 | 发送正序、接收逆序 |
| `retryPolicy` | 指数退避+抖动 | 500ms 起步，上限 8s |

**已知限制**
1. BLE 吞吐受 MTU、连接间隔与系统调度影响，实际速率通常为数 KB/s～数十 KB/s；大文件请走 Wi‑Fi Direct / Nearby / 局域网。
2. 默认明文且无配对：同一物理空间内的设备可被嗅探；敏感数据请启用 `AuthMode.PIN` 或 `AuthMode.PRE_SHARED_KEY`。
3. 部分低端机型不支持 BLE Peripheral 广播，`startServer()` 会返回 `BtError.Unsupported`。
4. 双端 App 需同时运行并开启蓝牙；不支持后台常驻唤醒对端。
5. 仅支持单机自检与双机互发（每端一条活跃链路），不支持多设备会话、设备列表/黑白名单/广播群发。
6. JVM 单测覆盖协议、队列、认证、文件传输与错误注入；双机流程已在两台真机上验证通过（握手、文本/JSON 收发、请求应答、文件传输、断线重连）。仍建议对目标机型做一次专项回归。

---

## 11. 载荷上限与超限行为

### 11.1 各层上限

| 层级 | 默认/上限 | 说明 |
|---|---|---|
| BLE ATT 单次写入/通知 | `MTU - 3` | 双机测试请求 MTU 185 → 单帧最大 182B；实际以协商结果为准 |
| 单帧固定开销 | 15B | 11B 固定头 + 2B payloadLen + 2B CRC16 |
| 单帧可承载 payload | `min(512B, 当前MTU预算 - 15B - 首片Header)` | `MessageFramer.maxChunkPayload` 默认 512B |
| Header 上限 | 256B（`maxHeaderBytes` 可配） | `BtHeaderMeta` + 自定义 headers 的 MessagePack 编码 |
| 单条逻辑消息上限 | 64KB（`maxMessageBytes` 可配，最小 15B） | 压缩前原始字节数即校验；分片重组后总 payload 同样受此限制 |
| 压缩解压上限 | 原始声明长度 ≤ `maxMessageBytes` | 防解压炸弹，超限抛 `BtError.Protocol(RECEIVE)` |
| 文件传输单文件上限 | 64MB（`maxTransferBytes` 可配） | 同时受分片序号 uint16 限制：最多 65535 块 |
| 文件块大小 | 按 MTU/Header 自动计算，最大 512B | 末块 Header 需容纳 SHA-256 hex、文件名/大小，块数超限立即失败 |
| 认证握手 payload | HELLO `16 + deviceId`；PROOF `deviceId + 32B proof` | 36B UUID 时 HELLO 52B、PROOF 68B |
| BLE 广播 manufacturerData | 5B（`[appId:2][shortId:3]`） | 广播总长不超过 31B |
| 控制帧 payload | ACK 4B（msgId）等 | 同样受 MTU 帧上限约束 |

### 11.2 超过上限会怎样

**业务消息（`send` / `sendString` / `sendJson` / `request` / `reply`）：**

- 超过 `maxMessageBytes`：**不会自动拆成多条消息**。`prepareFrames()` 在压缩/加密前抛 `BtError.Protocol(stage=SEND, "Payload xxxB exceeds maxMessageBytes=...")`；`sendWithMsgId` 捕获后让 `SendTicket` 进入失败态，不发出任何帧。
  - `ticket.awaitResult()` 返回 `BtResult.Failure(error)`；
  - `request()` 返回失败结果；`requestOrThrow()` 抛出该错误。
- Header 超过 `maxHeaderBytes`：同样直接失败、不发送帧。
- 接收端保护：重组总长或压缩声明原始长度超过 `maxMessageBytes` → 丢弃/`BtError.Protocol(RECEIVE)`；CRC 错误或长度不一致直接丢弃。
- **上限以内**：自动完成压缩 → 拦截器加密（整条逻辑 payload）→ 按 MTU 分片（每帧独立 CRC16，Header 仅放首片）→ 接收端 `msgId/seq/total` 重组、去重、解密解压。分片总数由帧头 uint16 约束。

**文件传输（`sendFile`）：**

- 超过 `maxTransferBytes`：`BtTransfer` 立即失败（`BtError.TransferFailed("File xxxB exceeds maxTransferBytes=...")`），不发送任何块。
- 分片数超过 65535：立即失败。
- 接收端限制：声明 size 超过本端 `maxTransferBytes` 回 NACK；末块 SHA-256 校验失败回 NACK 并删除文件。
- 文件传输不走 64KB 逻辑消息限制，而是窗口=1 的逐块 ACK 协议。

**调大上限：** 小数据可调 `maxMessageBytes(...)`（内存占用随上限增加）；大文件用 `sendFile()` 并调 `maxTransferBytes(...)`。不要依赖“超限自动拆分”，业务层应自行分段并标注序号。
