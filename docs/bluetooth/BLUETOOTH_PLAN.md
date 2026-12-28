# BluetoothUtils（Android BLE 双向通信组件）最终规划

> **文档版本**：v1.0  
> **创建日期**：2026-12-22  
> **负责模块**：`app/pandaLibrary/src/main/java/cn/panda/utils/library/BluetoothUtils/`（新增）  
> **目标**：在 `pandaLibrary` 中新增与 `HttpUtils` 风格一致的蓝牙工具组件，使两台安装同一 App 的 Android 设备互为服务端/发送端，交换文本、JSON、自定义二进制与文件载荷。  
> **状态**：设计决策已全部冻结并进入实施收尾；`BtTransfer` 流式文件传输确定落在 **P3**（窗口=1 保守实现）。代码已完成 P0–P3 与 P5 文档；真机验证留待后续专项执行。

---

## 1. 核心决策摘要

| 项目 | 结论 |
|---|---|
| **底座** | Nordic Android-BLE-Library **2.11.0**（BSD-3-Clause，Maven Central，活跃稳定） |
| **传输层** | 首版 **BLE GATT**；RFCOMM/L2CAP 为 P4 可选 `BtTransport` 实现 |
| **minSdk** | **保持 24**，不升不降 |
| **配对** | **默认不配对**（`requireBonding = false`），链路明文；认证/加密由拦截器补 |
| **平台** | **仅 Android**，不为 iOS 增加约束 |
| **角色模型** | **每台设备双角色**（同时 Server + Client），确定性仲裁出唯一 `BtLink` |
| **身份标识** | 默认 **EPHEMERAL**（`create()` 时随机 UUID，进程内稳定），可切 `PERSISTENT`/`EXPLICIT` |
| **软件信息** | **默认 Header**：初始化填一次，每条消息自动携带（类 HTTP 默认请求头） |
| **数据载荷** | `ByteArray` 一等公民 + 类型化 `BtBody`/`BtCodec` + 自动压缩 + 请求/应答 + 窗口流式文件 |
| **认证/加密** | 可插拔 `BtInterceptor` 链；P2 明文跑通，P3 补 PIN / PRE_SHARED_KEY |
| **错误处理** | 统一 `BtError` / `BtResult`，`BtCallbackEngine` 串行非递归、完成一次、异常隔离、取消丢弃迟到 |
| **发现前提** | 两端 App 需同时打开蓝牙功能；不支持对面未启动 App 时唤醒/发现 |

---

## 2. 目标与非目标

**目标**
- 两台安装同一 App 的 Android 设备可**互为收发端**交换数据；任一台既能主动发起连接，也能被连接。
- API 风格对齐现有 `HttpUtils`：`create { Builder }`、`Callback`、`CallbackEngine` 串行回调、`LogSink`、`ByteArrayUtils`、`JsonCodec`、`ProgressListener`。
- Kotlin / Java 双友好，公开 API 不强制 suspend。

**非目标**
- 不用蓝牙传 MB 级大文件（走 Wi‑Fi Direct / Nearby / 局域网）；流式载荷定位为 KB～几 MB 偶发传输。
- 不做 iOS 适配；不改动现有 `HttpUtils` 与 `Registry`。
- 不弹权限框（库只提供判定）；不做常驻后台广播唤醒对面 App。

---

## 3. 现状基线与构建约束

| 维度 | 现状 |
|---|---|
| 模块配置 | `compileSdk = 35`、`minSdk = 24`、`source/targetCompatibility = VERSION_11`、`jvmTarget = "11"` |
| 现有依赖 | `api(libs.okhttp)`、`implementation(libs.msgpack.core)`、`androidx.core.ktx` 等 |
| 可复用能力 | `HttpUtils.json.JsonCodec`、`HttpUtils.request.CallbackEngine`、`HttpUtils.response.ProgressListener`、`HttpUtils.interceptor.LogSink/LogSinks`、`ByteArrayUtils`、`Registry.MsgPackCodec`、`Registry.Compressor` |
| 蓝牙代码 | 无；Manifest 为空清单，无蓝牙权限声明 |
| `@JvmStatic` 惯例 | `HttpClient.create`、`HttpCallback.create`、`ProgressListener.create` |

约束：Nordic 2.11.0 的 `ble` 模块以 **compileSdk 36 + Java 17** 编译；本模块为 Java 11 / compileSdk 35，AGP 8.10.1 通常可消费更高字节码的库，但 **P0 必须实测**。若报错，仅提升本模块 `compileSdk`/编译目标到 36/17，**不动 minSdk 24**。

---

## 4. 架构分层与包结构

```text
App 调用层       BluetoothClient.create(context) { Builder }
API 层           BluetoothClient / BtLink / BtServer / BtScanner / BtPermissions / BtBody / BtTransfer
会话层           BtCallbackEngine（串行、非递归、完成一次、异常隔离、msgId 等待者）
载荷层           BtBody / BtCodec / BtCodecRegistry / BtSendRequest / CompressorAdapter
消息层           BtFrame / MessageFramer / Reassembler / SendTicket（分包、CRC、ACK、Header）
拦截器链         BtInterceptor（认证、加密、日志、Header 注入/脱敏）
传输层           BtTransport → BleGattTransport（Server 路径 + Client 路径 + GattQueue）
                            → RfcommTransport / L2capTransport（P4 可选）
平台层           Nordic BleManager / Android BLE API / BtPermissions / LogSink
```

```text
app/pandaLibrary/src/main/java/cn/panda/utils/library/BluetoothUtils/
├── client/       BluetoothClient.kt, BtConfig.kt, BtServer.kt
├── scan/         BtScanner.kt, BtDevice.kt, ScanFilter.kt
├── payload/      BtBody.kt, BtCodec.kt, BtCodecRegistry.kt, BtSendRequest.kt, BtTransfer.kt
├── transport/    BtTransport.kt, BleGattTransport.kt, RfcommTransport.kt(可选)
├── message/      BtFrame.kt, MessageFramer.kt, Reassembler.kt, SendTicket.kt
├── callback/     BtCallback.kt, BtCallbackEngine.kt, BtContext.kt, BtMessage.kt
├── model/        LinkState.kt, BtStage.kt, BtError.kt, BtResult.kt, BtRole.kt,
│                 GattProfile.kt, LinkOptions.kt, BtDeviceInfo.kt
├── permission/   BtPermissions.kt
├── interceptor/  BtInterceptor.kt
├── java/         BluetoothClientJava.kt
└── log/          BtLog.kt
```

### 与 `HttpUtils` 封装风格的映射

| 现有范式 | 蓝牙对应 |
|---|---|
| `HttpClient` 私有构造 + `@JvmStatic create { Builder }` + `shutdown()` | `BluetoothClient.create(context) { Builder }` + 幂等 `close()` |
| `RequestBuilder` + `CallbackEngine` 串行队列 | `BtSendRequest` + `BtCallbackEngine`：串行、非递归、取消丢弃迟到、异常隔离 |
| `HttpCallback` / `CallbackContext` | `BtLink.Callback` / `BtContext`（cancel / confirm） |
| `HttpResponse` 不可变快照 | `BtMessage`（payload、headers、contentType、msgId、replyTo、from、type、elapsedMs） |
| `RequestBody` / `JsonCodec` / `ProgressListener` | `BtBody` / `BtCodec` / 复用 `ProgressListener` 做文件进度 |
| `LogSink` + `LogSinks.default/reset` | **直接复用**，`BtLog` 只做格式化 |
| `ByteArrayUtils` / `MsgPackCodec` / `Compressor` | 直接用于帧封包、Header/类型编码、自动压缩、SHA-256 校验 |
| `addInterceptor` / `defaultHeaders` | `BtInterceptor` 链 + `defaultHeader`/`defaultHeaders` 合并语义 |
| `USAGE_*.md`、`consumer-rules.pro` | 补 `USAGE_BLUETOOTH_KT.md` / `USAGE_BLUETOOTH_JAVA.md` |

---

## 5. 初始化与权限

```kotlin
// Application.onCreate() 中一次，使用 applicationContext
val bt = BluetoothClient.create(applicationContext) {
    // 服务/特征值 UUID
    serviceUuid(SERVICE_UUID)
    writeCharacteristic(WRITE_UUID)
    notifyCharacteristic(NOTIFY_UUID)

    // 传输参数
    requestMtu(517)                          // 实际以 onMtuChanged 为准
    ackTimeoutMs(3_000)
    maxRetries(2)
    autoReconnect(true)
    requireBonding(false)                    // 默认不配对
    maxMessageBytes(64 * 1024)               // 单条逻辑消息上限
    maxHeaderBytes(256)
    maxTransferBytes(64 * 1024 * 1024)       // 单次文件传输上限

    // 载荷与压缩
    compressMode(CompressMode.AUTO)          // NONE / AUTO / ALWAYS
    compressThreshold(64)

    // 身份策略
    deviceIdPolicy(DeviceIdPolicy.EPHEMERAL)  // 默认：create 时随机 UUID，进程内稳定

    // 默认 Header（每条消息自动携带，类 HTTP 默认请求头）
    defaultHeader("appName", "WatchGeek")
    defaultHeader("appVersion", BuildConfig.VERSION_NAME)
    defaultHeader("deviceName", "客厅手机")

    // 拦截器（P3）
    // addInterceptor(AuthInterceptor(...))
    // addInterceptor(CryptoInterceptor(...))

    logSink(LogSinks.default)
}
```

权限判定（App 用 Activity Result API 申请，库只报告所需权限）：

```kotlin
val need = BtPermissions.required(context)
// API 31+：BLUETOOTH_SCAN（+ neverForLocation）/ BLUETOOTH_CONNECT / BLUETOOTH_ADVERTISE
// API 24–30：BLUETOOTH / BLUETOOTH_ADMIN + ACCESS_FINE_LOCATION（maxSdkVersion=30）
```

> **前提说明**：对面 App 未启动则不会广播，另一台扫不到、连不上，也就谈不上认证；本方案默认两端同时打开蓝牙功能，不做常驻前台服务唤醒。

---

## 6. 双角色通信（互为收发端）

```kotlin
// 两台设备都跑同一套代码
bt.startServer()                                    // 广播 GATT Server（可被连）
val scanner = bt.scanner(ScanFilter(serviceUuid = SERVICE_UUID))

val link: BtLink = bt.awaitLink()                   // 仲裁/去重后得到唯一链路
// link.localRole = Client | Server（仅供调试，调用方无需分支）

link.addCallback(object : BtLink.Callback {
    override fun onStateChanged(state: LinkState) {}
    override fun onMessage(msg: BtMessage) {
        val ver = msg.header("appVersion")          // 大小写不敏感
        val name = msg.header("deviceName")
        val data = msg.payload
    }
    override fun onError(error: BtError) {}
})

val ticket: SendTicket = link.send(payload, needAck = true)
link.disconnect()
bt.stopServer()
bt.close()                                          // 幂等
```

| 底层方向 | 动作 |
|---|---|
| Client → Server | 写 Write Characteristic |
| Server → Client | Notify Characteristic（CCCD 已订阅） |

- **Ready 定义**：必须等 **CCCD 订阅成功**后才进入 `Ready`；未 Ready 时 `send()` 排队或报 `InvalidState`，避免 Server 的 notify 丢失。
- **双连接仲裁**：双方同时互连时按设备地址/实例 ID 确定性排序（小者只广播、大者只发起）或连后按对端 `deviceId` 去重，只保留一条 `BtLink`。

---

## 7. 数据载荷（含拓展）

### 7.1 类型化信封与编解码

保留快捷方法 `send(bytes)` / `sendString` / `sendJson` / `send(value, codec)`，同时提供带类型描述的 `BtBody`（对齐 OkHttp `RequestBody`）：

```kotlin
val ticket = link.send(BtSendRequest {
    body = BtBody.of(user, BtCodecs.json(User::class.java))
    header("traceId", uuid)
    type = 4                         // 业务命令码 4–127
    needAck = true
    compress = CompressMode.AUTO
})

// 接收侧
msg.asString()                       // TEXT / JSON
msg.decodeAs(User::class.java)       // 复用 JsonCodec
msg.asMap()                          // 复用 MsgPackCodec.unpack
msg.decode(BtCodecs.MSGPACK)
```

- `BtBody` 工厂：`raw / text / json / of(value, codec) / msgpack(map) / file(uri, progress)`，均有 `@JvmStatic`。
- `BtCodec<T>` + `BtCodecRegistry`：内置 `BYTES / STRING / JSON / MSGPACK`，Protobuf 等由调用方注册；库只做类型标记与编解码分发，不解释业务语义。
- **自动压缩**：复用 `Registry.Compressor.compress/decompress`（阈值 64B、压缩不划算回退原文、解压带 `MAX_DECOMPRESSED_SIZE` 防护），作用在**逻辑消息整体**而非每个 BLE 分片。顺序固定：`编码 → 压缩 →（P3 加密）→ 分帧 → BLE 分片`；解压前校验 `originalLength <= maxMessageBytes`。

### 7.2 请求-应答与批量

```kotlin
val reply: BtMessage = link.request(BtBody.msgpack(cmd), type = 4, timeoutMs = 3_000)
link.addCallback { msg -> if (msg.type == 4) link.reply(msg, BtBody.of(result, codec)) }
```
- 利用 `msgId` / `replyTo` 由 `BtCallbackEngine` 唤醒等待者，避免自行拼「请求 ID ↔ 响应」字符串协议。
- 可选 `BATCH` 帧：MsgPack 数组 `[{ct, bytes}, ...]`，把多条小指令合并成一次 GATT 写，降低低 MTU 下的往返开销。

### 7.3 窗口流式/文件载荷

```kotlin
val transfer: BtTransfer = link.sendFile(uri, progressListener) // 复用 ProgressListener
transfer.awaitResult(timeoutMs = 120_000)
transfer.cancel()
```

| 机制 | 设计 |
|---|---|
| 分片 | `min(实际MTU - 3 - 帧头 - 余量, 512)`，MTU 变更后重算 |
| 流控 | 滑动窗口初始 1（可配 1–4），按窗口 ACK 推进，不淹没 `GattQueue` |
| 重传 | NACK 携带缺失 `offset/位图`，单块重传 |
| 落盘 | 写临时文件 → 结束时 `ByteArrayUtils.sha256` 校验 → 原子重命名 |
| 续传 | 断点续传（P4），接收端回报已收位图 |
| 清理 | `cancel()` / 断线 / `close()` 均清理临时文件与等待者 |
| 边界 | 定位 KB～几 MB 偶发传输；BLE 真实吞吐几十 KB/s，MB 级以上仍建议 Wi‑Fi Direct / Nearby |

### 7.4 帧格式（含 Header 与元数据）

```text
[ver:1 | type:1 | msgId:2 | seq:2 | total:2 | flags:1 | headerLen:2 | headerBytes | payloadLen:2 | payload | crc16:2]
```

- `type`：0=DATA，1=ACK，2=NACK，3=PING，**4–127 为业务自定义命令码**；另有 `FILE_CHUNK / BATCH`。
- `flags`：`bit0 needAck`、`bit1 compressed`、`bit2 transfer`、`bit3 encrypted`、`bit4 reply`、`bit5 batch`。
- `headerBytes` 用 MsgPack，含默认头与标准元数据；单字符紧凑键 `c`(contentType)、`e`(encoding)、`l`(压缩原始长度)、`t`(transferId)、`o`(文件偏移)、`s`(整传校验)、`r`(replyTo)。为实现默认 MTU 23（ATT 20B，帧固定开销 15B）下可发送，`c=RAW` / `e=0` / `l=0` 省略，压缩元数据仅在压缩时写入（MTU 过小时自动退回不压缩）。
- **Header 只在第 1 个分片携带**（或由 `Reassembler` 拼回），避免每个 BLE 分片重复；`maxHeaderBytes = 256`，超限拒绝发送。
- payload 为不透明字节，库不解释业务内容。

---

## 8. 设备发现、身份与认证

| 阶段 | 来源 | 内容 |
|---|---|---|
| **扫描** | 广播包自定义 `manufacturerData/serviceData`（按 31B 上限设计） | `appId`、`shortDeviceId`、`protocolVer`、`capabilities`、RSSI |
| **连上后** | Device Info Characteristic（自定义 UUID，可读） | `deviceId`、`nickname`、`appVersion`、`publicKey`、`capabilities` |
| **每条消息** | 默认 Header | `appName`、`appVersion`、`deviceName`、`deviceId`、`traceId` 等 |

- `deviceId` 策略：`EPHEMERAL`（默认，`create()` 时随机、进程内稳定；App 应只 init 一次）/ `PERSISTENT`（首次生成存本地）/ `EXPLICIT`（调用方传入，如绑定账号）。
- 自动重连按 `deviceId` + Service UUID 匹配（不记 MAC，Android 12+ 随机地址会轮换）；EPHEMERAL 跨启动回退「重新扫描 + 用户确认/PIN」。
- **身份 ≠ 认证**：自定义 UUID、广播短 ID、Device Info、Header 都是「自称」，可被伪造。`BtConfig.authMode` + `BtInterceptor` 提供：
  - `NONE`（默认，明文）；
  - `PIN`（A 屏显 6 位随机码，B 输入，双方派生会话密钥做 HELLO/CHALLENGE HMAC）；
  - `PRE_SHARED_KEY`（已登录账号体系共享密钥/公钥校验）；
  - `BONDING`（`requireBonding = true` 调 `createBond()`；手机↔手机多为 Just Works，MITM 防护弱）。
- 握手通过后可用 AES-GCM 加密 payload；`LinkState` 增加 `Authenticating / Authenticated`，未 Authenticated 时拒绝业务数据。

---

## 9. 错误处理（专项）

### 9.1 五条原则

| 原则 | 含义 |
|---|---|
| **不崩进程** | 所有 Binder 回调入口 `try/catch` 兜底，异常只记 `LogSinks`，绝不冒泡到系统线程 |
| **一次终态** | 每条请求/传输只产生一次终态（成功 / 失败 / 取消），取消后丢弃迟到事件 |
| **错误可判定** | 统一 `BtError` 结构化错误码 + 阶段 + 可恢复性，不用裸字符串 |
| **分类处置** | 权限/关闭/协议错误立即失败；连接类可退避重试；写操作靠 `msgId` 去重 + ACK 避免「假失败真成功」 |
| **资源必回收** | 任何失败路径都出队、清等待者、关 GATT 句柄、删临时文件 |

### 9.2 错误模型

```kotlin
sealed class BtError(
    val code: Int,                 // 稳定枚举码，供 App 分支处理
    val stage: BtStage,            // PERMISSION / SCAN / CONNECT / INIT / AUTH / SEND / RECEIVE / TRANSFER / CLOSE
    message: String,
    cause: Throwable? = null,
    val recoverable: Boolean = false,
    val gattStatus: Int? = null    // 原始 Android GATT 状态码
) : Exception(message, cause) {
    class PermissionDenied(...)    // 1001：缺扫描/连接/广播/定位权限
    class BluetoothDisabled(...)   // 1002：系统蓝牙未开
    class Unsupported(...)         // 1003：无 BLE / BluetoothLeAdvertiser == null
    class ScanFailed(...)          // 1004：扫描启动失败（SCAN_FAILED_*）
    class ConnectionFailed(...)    // 2001：连接失败，含 gattStatus
    class InitFailed(...)          // 2002：Discover / MTU / CCCD / DeviceInfo 失败
    class AuthFailed(...)          // 2003：PIN/PSK 握手或验签失败、协议版本不兼容
    class Timeout(...)             // 3001：op/发送/传输超时，附 op 与 elapsedMs
    class Protocol(...)            // 3002：CRC 错、帧头非法、重组超限、Header 超限、解码失败
    class TransferFailed(...)      // 3003：文件不存在、超限、SHA-256 不符、磁盘满
    class InvalidState(...)        // 4001：未 Ready 就 send / 重复连接
    class Canceled(...)            // 4002：用户取消（对齐 HttpUtils 的 -1 "Canceled"）
    class Closed(...)              // 4003：client 已关闭
    class Io(...)                  // 5001：底层读写异常
    class Unknown(...)             // 9999：兜底
}
```

`BtResult` 沿用 `HttpResponse` 的不可变快照风格，预期错误不抛异常：

```kotlin
val result: BtResult<BtMessage> = link.send(body).awaitResult(timeoutMs = 5_000)
if (result.isFailure) when (result.error) {
    is BtError.Timeout -> /* 重发或提示弱信号 */
    is BtError.PermissionDenied -> /* 申请权限 */
    is BtError.Protocol -> /* 记录并丢弃坏帧 */
}
// Java 友好：BtResult.isSuccess() / getError() / getCode() / getMessage() / getOrThrow()
```

### 9.3 错误传播路径

| 入口 | 成功 | 失败 | 取消 |
|---|---|---|---|
| `BtLink.Callback` | `onMessage(msg)` | `onError(error)` + `onStateChanged(FAILED(error))`（终态一次） | `onCanceled()`（或 `onError(Canceled)`，与 `cancelAsFailure` 一致） |
| `SendTicket.awaitResult()` | `BtResult.success(msg)` | `BtResult.failure(error)` | `BtResult.canceled()` |
| `BtTransfer.awaitResult()` | `BtResult.success(fileInfo)` | `BtResult.failure(error)` | `BtResult.canceled()` + 删临时文件 |
| `link.request(...)` | 命中 `replyTo` 的 `BtMessage` | 超时 / `InvalidState` / `Protocol` | 移除等待者 |
| `bt.startServer()` / `scanner()` | 启动成功 | 立即返回 `BtResult` 或触发 `onError`，不静默失败 | — |

`BtCallbackEngine` 复用 `CallbackEngine` 的五条保证：**串行、非递归、完成一次、异常隔离、MAX_EVENTS 防死循环**；用户回调抛异常只经 `LogSinks.default` 记 `WARN`，不会二次触发 `onError`。

### 9.4 GATT 错误码分类与恢复策略

| 类别 | 典型 status | 处置 | 自动重试 |
|---|---|---|---|
| 连接通用错误 | **133**（GATT_ERROR） | 指数退避 500ms→1s→2s→4s（上限 8s + 抖动），超 `maxRetries` 后 `FAILED(ConnectionFailed)` | 是 |
| 对端主动/链路拥塞 | **143 / 201**（各版本含义略有差异，按实测归类） | 拉长 `GattQueue` 操作间隔、降低扫描/广播频率，退避降速重连 | 是 |
| 认证/加密不足 | 8 / 137 等 | `requireBonding=true` 时触发 `createBond()`；否则 `AuthFailed` 提示配对或应用层加密 | 条件重试 |
| 服务/特征值变更 | Discover 失败、特征未找到 | 断线 → 重发现服务 → 重协商 MTU → 重订阅 CCCD → 才回 `Ready` | 是（限次数） |
| CCCD 订阅失败 | writeDescriptor 失败/超时 | 不进入 `Ready`，禁止 `send()`；退避重试初始化三步 | 是 |
| 操作超时 | op 超时 | 出队 + 丢弃该 op 迟到回调（op token/seq 校验）；不确定的写按同 `msgId` 重发，接收端去重 | 仅幂等/去重保护下 |
| CRC / 帧错 | 接收侧校验失败 | 丢弃坏帧并发 NACK 请求重传；不崩回调线程 | 由 ACK 层处理 |
| 权限/系统开关 | 1001 / 1002 / 1003 | 立即 `FAILED`，不重试；由 App 引导 | 否 |
| 取消/关闭 | 4002 / 4003 | 丢弃队列与迟到事件，释放资源 | 否 |

**重试策略**：`RetryPolicy(maxRetries=2, initialBackoffMs=500, maxBackoffMs=8_000, jitter=true)`，支持 `retryOn { error -> ... }`；对 `PermissionDenied / Unsupported / Canceled / Closed / Protocol / InvalidState / AuthFailed` 一律不重试。

**防「假失败真成功」**：写超时不能换新 `msgId` 盲重发；沿用同一 `msgId` + 接收端 `msgId` 去重窗口（如最近 256 条）+ 应用层 ACK；超时后才让 `SendTicket` 报 `Timeout`，取消后迟到 ACK 一律丢弃。

### 9.5 状态机与清理、日志

```text
Idle → Advertising/Scanning → Connecting → Initializing(Discover→MTU→CCCD→DeviceInfo→[Auth])
     → Ready ⇄ Disconnected(backoff 重连) → FAILED(BtError) / CLOSED（终态，仅发一次）
```
- `Ready` 之前任何失败都走初始化重试或 `FAILED`，**绝不半就绪放行 `send()`**。
- 断线重连必须完整重走 `Discover → MTU → CCCD`，不依赖旧句柄。
- `FAILED` 后可由 App 显式 `bt.reconnect()` 恢复；`CLOSED` 需重新 `create()`。
- `close()` 幂等且为唯一资源总出口：取消全部 `SendTicket`/`BtTransfer`、清空 `GattQueue` 与等待者、停Advertiser/Scanner、关闭 GATT、删除临时文件；调用后所有入口返回 `Closed`。
- `BtLog` 结构化记录 `stage / op / msgId / gattStatus / elapsedMs / linkState`，默认只记错误与状态迁移（不刷 payload），地址脱敏；预留 `bt.diagnostics()` 返回 `lastError`、失败计数、当前 MTU、队列深度、活跃传输数。

---

## 10. 可靠性设计汇总

| 问题 | 对策 |
|---|---|
| MTU 默认 23→20B；Android 14 可能自动 517 | 以 `onMtuChanged` 为准，动态分包，不硬编码 |
| 同一 GATT 连接仅允许一个未完成操作 | Discover/MTU/CCCD/Write 全部入单一 FIFO `GattQueue`，回调或超时才出队 |
| 回调在 Binder 线程、旧回调晚到 | op 标签/seq 校验，非当前 op 丢弃；每 op 设超时 |
| 断线「假成功」 | 重连退避后重新发现服务 → 重协商 MTU → 重订阅 CCCD 才回 Ready |
| 取消/关闭 | `SendTicket.cancel()` / `BtTransfer.cancel()`；取消后丢弃迟到成功；`close()` 幂等、单一 GATT owner |
| 解压炸弹/超大包 | `maxMessageBytes` + `maxHeaderBytes` + `maxTransferBytes` + `Compressor` 解压长度上限 |
| 后台限制 | 短扫描窗口 + 前台服务；文档写清约束 |
| 双角色竞态 | 确定性仲裁 + 链路去重；Ready 以 CCCD 订阅为准 |
| 机型差异 | Peripheral 缺失降级提示；L2CAP/RFCOMM 实机矩阵验证 |

---

## 11. 依赖、构建与 Manifest

```toml
# gradle/libs.versions.toml
nordicBle = "2.11.0"
```
```kotlin
// app/pandaLibrary/build.gradle.kts
api("no.nordicsemi.android:ble:2.11.0")
implementation("no.nordicsemi.android:ble-ktx:2.11.0")   // 可选；引入需补协程依赖
// 已有：implementation(libs.msgpack.core)
```

- Nordic 2.11.0 自身 `minSdk = 18`，本模块 24 满足，**不改 minSdk**。
- Nordic 不负责扫描，`BtScanner` 自实现（可选 `scanner-compat`）。
- Manifest（使用方 App 声明）：
  - API 31+：`BLUETOOTH_SCAN`（加 `neverForLocation`）、`BLUETOOTH_CONNECT`、`BLUETOOTH_ADVERTISE`
  - API 24–30：`BLUETOOTH`/`BLUETOOTH_ADMIN` + `ACCESS_FINE_LOCATION`（`maxSdkVersion=30`）
  - `<uses-feature android:name="android.hardware.bluetooth_le" android:required="false" />`
- 权限弹窗 ≠ 配对；默认不配对，仅 `requireBonding=true` 时调 `createBond()`。

---

## 12. 测试策略

**单元（JVM）**
- fake `BtTransport` 测 Builder 配置、`BtCallbackEngine` 串行/取消/异常隔离/完成一次、`BtResult` 错误映射。
- 注入每一种 `BtError`，验证终态唯一性、超时与迟到 ACK 竞态、用户回调抛异常隔离、`MAX_EVENTS` 防死循环。
- `MessageFramer` 分包重组、CRC、乱序、重复 `msgId`、Header 超限、`Compressor` 边界与解压防护、`GattQueue` FIFO 与超时。

**集成（双真机）**
- 互发 100 条 JSON / ByteArray，无丢包、无乱序；双向 `request/reply`；三类载荷 + 自动压缩 + 文件传输 SHA-256 校验。
- 稳定性：杀进程重连、弱信号、并发发送、双角色同时发起连接、权限拒绝/开启、`close()` 发生在发送/传输中途（资源与临时文件全清）。

**兼容矩阵**：至少覆盖目标机型与 Android 7–14；L2CAP/RFCOMM 若做须单独实机验证。

---

## 13. 分阶段路线

| 阶段 | 内容 | 交付物 | 验收标准 |
|---|---|---|---|
| **P0 验证** | Nordic 2.11.0 + Java 11/compileSdk 35 构建；双真机跑 GATT 连接/MTU/通知/吞吐 | 验证报告 | 构建通过、MTU 行为明确、双向收发可用 |
| **P1 骨架** | `BluetoothClient` + Builder + Java 门面 + `BtBody`/`BtCodec` + `BtError`/`BtResult` + `BtCallbackEngine` + fake transport | 可编译核心 API + 单测 | fake 下跑通建连/发送/回调/取消/close + 错误注入单测 |
| **P2 BLE 主链路** | 双角色 Server+Scanner、仲裁、`BleGattTransport`、`GattQueue`、分包重组、Header、`request/reply`、类型化编解码、GATT 状态码分类与超时 | 真机双向文本/JSON/ByteArray | 100 条消息无丢失/乱序，CCCD 订阅后 Ready |
| **P3 可靠性** | 自动压缩、ACK/NACK 选择性重传、重连三步、`RetryPolicy` 退避/降速、bond 开关、`BtInterceptor`(PIN/PSK)、`BtTransfer` 窗口流式/文件（窗口=1） | 稳定性能力 | 杀进程/弱信号/并发/双角色竞态状态正确、无队列卡死、文件 SHA-256 通过 |
| **P4 可选** | 断点续传、批量帧、RFCOMM 大文件加速；L2CAP 预研与机型矩阵 | 可选实现 + 限制说明 | 达标则纳入，不达标则文档限定 |
| **P5 收尾** | `USAGE_BLUETOOTH_KT.md` / `USAGE_BLUETOOTH_JAVA.md`、consumer rules、集成用例 | 文档 + 测试 | 新 App 照文档 10 分钟跑通；含错误码对照表与权限引导 |

---

## 14. 风险、对策与待定项

| 风险 | 对策 |
|---|---|
| Java 17 / compileSdk 36 依赖与本模块 Java 11 / 35 冲突 | P0 实测，必要时仅提升本模块编译目标 |
| 权限碎片化（24–30 位置 / 31+ Nearby） | 代码分支 + 文档 |
| Peripheral 能力缺失（`BluetoothLeAdvertiser == null`） | 降级提示，标注机型要求 |
| 双角色竞态、MTU/队列死锁 | 仲裁去重、动态分包、单一 FIFO、超时 |
| 流式吞吐有限且默认明文 | 限定小文件场景；敏感数据走 PIN/PSK + AES-GCM；文档写清吞吐量级 |
| `BtError` 状态码因机型/系统版本差异 | 按实测归类 133/143/201，保留原始 `gattStatus` 与 `diagnostics()` 便于排障 |

**已决项**：`BtTransfer` 窗口流式/文件传输放 **P3**，采用窗口=1 的逐块 ACK/NACK 保守实现；RFCOMM/L2CAP、断点续传、批量帧仍为 P4 可选。其余设计无待确认项，真机联调按用户安排留待后续进行。

---

## 15. 下一步

从 **P0 构建/真机验证** 与 **P1 骨架** 开始编码；实施时同步补齐 `USAGE_BLUETOOTH_KT.md` / `USAGE_BLUETOOTH_JAVA.md` 与单元测试。
