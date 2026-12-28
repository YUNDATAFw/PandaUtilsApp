# BluetoothUtils 模块

> 源码：`app/pandaLibrary/src/main/java/cn/panda/utils/library/BluetoothUtils/`
> Kotlin 文档：[USAGE_BLUETOOTH_KT.md](USAGE_BLUETOOTH_KT.md)
> Java 文档：[USAGE_BLUETOOTH_JAVA.md](USAGE_BLUETOOTH_JAVA.md)

BluetoothUtils 是基于 Nordic Android-BLE-Library `2.11.0` 封装的 Android BLE 双向通信组件，API 风格对齐 `HttpUtils`：`create(context) { Builder }`、结构化 `BtResult<BtError>`、串行回调引擎、可插拔拦截器与统一日志出口。

> 当前范围：单机自检与双机一对一互发。多设备组网、设备列表/黑白名单/广播群发等能力已移除。

---

## 1. 核心特性

| 特性 | 说明 |
|------|------|
| 双角色建链 | 每台设备同时运行 GATT Server（广播）与 Scanner（发现），按 shortId 确定性仲裁得到唯一 `BtLink` |
| 链路状态机 | `Idle / Advertising / Scanning / Connecting / Initializing / Authenticating / Ready / Closed` 等 |
| 消息类型 | 文本、JSON、字节数组、请求-应答（request/reply） |
| 自动分片/重组 | 按 ATT MTU 自动分片，单条逻辑消息上限默认 64KB |
| 文件传输 | 分块传输 + 整文件 SHA-256 校验，默认单文件上限 64MB |
| 认证加密 | `AuthMode.NONE / PIN / PRE_SHARED_KEY / BONDING`；PIN/PSK 使用 HMAC 握手 + AES-GCM 业务加密 |
| 拦截器 | 可插拔 `BtInterceptor`、自定义 `BtCodec` / 内容类型 |
| 完整性 | 每帧 CRC16；认证模式 AES-GCM 标签；文件 SHA-256 |
| 线程模型 | 传输事件与用户回调各使用独立串行线程，不在 BLE 回调线程阻塞写 |
| 诊断 | `BtDiagnostics`、帧级日志、错误码 `BtError` |

---

## 2. 通信架构

```mermaid
sequenceDiagram
    participant A as 设备 A
    participant B as 设备 B

    A->>B: GATT 连接 + MTU 协商 + CCCD
    A->>B: AUTH_HELLO nonce + deviceId
    B->>A: AUTH_PROOF deviceId + proof
    A->>B: AUTH_ACK
    B->>A: AUTH_DONE
    Note over A,B: Ready（会话密钥安装，AES-GCM 加密）

    A->>B: DATA 分片帧（CRC16）
    B->>A: ACK
    A->>B: 文件分块 + SHA-256 Header
    B->>A: ACK（末块校验落盘后回复）
```

### 2.1 数据链路分层

```mermaid
flowchart TB
    Biz["业务层 send/sendString/sendJson/request/sendFile"] --> Link["BtLink 状态机与回调"]
    Link --> Crypto["拦截器：压缩 / HMAC 认证 / AES-GCM"]
    Crypto --> Frame["BtFrame 编解码 + CRC16"]
    Frame --> Framer["MessageFramer 分片 / Reassembler 重组"]
    Framer --> Transport["BtTransport（BLE GATT / Fake）"]
    Transport --> Peer["对端设备"]
```

---

## 3. 载荷上限速查

| 层级 | 上限 | 说明 |
|------|------|------|
| BLE ATT 单次写入/通知 | `MTU - 3` | 双机测试配置 `requestMtu(185)`，实际单帧上限约 182B |
| 单帧 payload | `min(512B, MTU 预算 - 开销)` | 首片需扣除 Header |
| 单条逻辑消息 | 默认 `64KB`（`maxMessageBytes`） | 超限直接失败，不会拆分多条消息；上限内自动分片 |
| 文件传输 | 默认 `64MB`（`maxTransferBytes`） | 分块数上限 `65535` |
| Header | 默认 `256B`（`maxHeaderBytes`） | 超限直接失败 |

> 超过 `maxMessageBytes` 时发送接口返回失败（`BtError.Protocol(stage=SEND)`），不会发送任何帧；详见 Kotlin 文档 §11 与 Java 文档 §10。

---

## 4. 权限与依赖

`pandaLibrary` 已通过 `api(libs.nordic.ble)` 引入 Nordic 2.11.0，使用方无需重复声明。

使用方 `AndroidManifest.xml` 需要：

```xml
<!-- Android 12+ (API 31+) -->
<uses-permission android:name="android.permission.BLUETOOTH_SCAN"
    android:usesPermissionFlags="neverForLocation" />
<uses-permission android:name="android.permission.BLUETOOTH_CONNECT" />
<uses-permission android:name="android.permission.BLUETOOTH_ADVERTISE" />

<!-- Android 6.0-11 (API 24-30) -->
<uses-permission android:name="android.permission.BLUETOOTH" />
<uses-permission android:name="android.permission.BLUETOOTH_ADMIN" />
<uses-permission android:name="android.permission.ACCESS_FINE_LOCATION" />

<uses-feature android:name="android.hardware.bluetooth_le" android:required="true" />
```

权限申请与蓝牙开关弹框由业务 App 负责，库提供 `BtPermissions.missing/check` 做判定。

---

## 5. 相关文档

- [Kotlin 使用文档](USAGE_BLUETOOTH_KT.md)：完整 API、示例、配置、错误处理、载荷上限与超限行为。
- [Java 使用文档](USAGE_BLUETOOTH_JAVA.md)：`BluetoothClientJava` 门面、同步/回调调用方式。
- [蓝牙模块设计与实施记录](BLUETOOTH_PLAN.md)：历史设计与任务拆解。
- [AAR 升级迁移指南](../migration/AAR_MIGRATION_GUIDE.md)：v3.2 之后蓝牙稳定化修复摘要。
- 返回 [文档总索引](../README.md)。
