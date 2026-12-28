# BluetoothUtils Java 使用文档

Java 调用指南；Kotlin 版本见 [USAGE_BLUETOOTH_KT.md](USAGE_BLUETOOTH_KT.md)。核心 API 均提供 `@JvmStatic` / `@JvmOverloads` 或专门门面 `BluetoothClientJava`，无需 Kotlin 默认参数即可调用。

- 基于 Nordic Android-BLE-Library `2.11.0`，`minSdk 24`，仅 Android。
- 双角色（Server + Client）确定性仲裁出唯一 `BtLink`；默认不配对、明文传输。
- 仅支持单机自检与双机互发（每端一条活跃链路），不提供多设备会话/广播群发接口。

---

## 目录

- [1. 权限与前置检查](#1-权限与前置检查)
- [2. 创建客户端](#2-创建客户端)
- [3. 建连与回调](#3-建连与回调)
- [4. 发送、请求与应答](#4-发送-请求与应答)
- [5. 文件传输](#5-文件传输)
- [6. PIN / PSK 认证与加密](#6-pin--psk-认证与加密)
- [7. 拦截器与自定义编解码](#7-拦截器与自定义编解码)
- [8. 错误码与诊断](#8-错误码与诊断)
- [9. 配置速查与限制](#9-配置速查与限制)
- [10. 载荷上限与超限行为](#10-载荷上限与超限行为)

---

## 1. 权限与前置检查

Manifest（按 `minSdk` 同时声明）。

```xml
<!-- API 31+ -->
<uses-permission android:name="android.permission.BLUETOOTH_SCAN"
    android:usesPermissionFlags="neverForLocation" />
<uses-permission android:name="android.permission.BLUETOOTH_CONNECT" />
<uses-permission android:name="android.permission.BLUETOOTH_ADVERTISE" />

<!-- API 24–30 -->
<uses-permission android:name="android.permission.BLUETOOTH" />
<uses-permission android:name="android.permission.BLUETOOTH_ADMIN" />
<uses-permission android:name="android.permission.ACCESS_FINE_LOCATION" />

<uses-feature android:name="android.hardware.bluetooth_le" android:required="true" />
```

库只做判定，不弹权限框：

```java
import cn.panda.utils.library.BluetoothUtils.permission.BtPermissions;
import cn.panda.utils.library.BluetoothUtils.model.BtError;
import cn.panda.utils.library.BluetoothUtils.model.BtResult;

List<String> missing = BtPermissions.missing(context);
if (!missing.isEmpty()) {
    requestPermissions(missing.toArray(new String[0]), 100);
    return;
}
BtResult<Unit> check = BtPermissions.check(context);
if (check.isFailure()) {
    BtError error = check.getError();
    // PermissionDenied / BluetoothDisabled / Unsupported
}
```

---

## 2. 创建客户端

```java
import android.content.Context;
import cn.panda.utils.library.BluetoothUtils.client.BluetoothClient;
import cn.panda.utils.library.BluetoothUtils.client.BtConfig;
import cn.panda.utils.library.BluetoothUtils.java.BluetoothClientJava;
import cn.panda.utils.library.BluetoothUtils.model.DeviceIdPolicy;

BtConfig config = BtConfig.builder(context)
        .requestMtu(517)
        .ackTimeoutMs(3000L)
        .maxRetries(2)
        .autoReconnect(true)
        .deviceIdPolicy(DeviceIdPolicy.EPHEMERAL) // 默认：进程内随机 UUID
        .deviceNickname("Panda Phone")
        .appVersion("1.0.0")
        .defaultHeader("x-app-name", "PandaDemo")
        .build();

BluetoothClient bt = BluetoothClientJava.withConfig(config);
// 或默认配置：BluetoothClient bt = BluetoothClientJava.create(context);
```

`BluetoothClientJava` 消除了 Kotlin 默认参数在 Java 侧的调用障碍；释放请使用 `bt.close()`（幂等）。

---

## 3. 建连与回调

**两台设备都执行启动流程**；确定性仲裁（短 ID 小者广播、大者发起）去重后得到唯一 `BtLink`。

```java
import cn.panda.utils.library.BluetoothUtils.callback.BtCallback;
import cn.panda.utils.library.BluetoothUtils.callback.BtMessage;
import cn.panda.utils.library.BluetoothUtils.client.BtLink;
import cn.panda.utils.library.BluetoothUtils.model.BtResult;
import cn.panda.utils.library.BluetoothUtils.model.LinkState;
import cn.panda.utils.library.BluetoothUtils.scan.BtScanner;

BtResult<Unit> serverResult = bt.startServer();
BtScanner scanner = bt.scanner();
scanner.start(device -> { /* 发现对端 */ }, error -> { /* 扫描失败 */ });

// awaitLink 会阻塞：请在后台线程调用，勿放在主线程
BtResult<BtLink> linkResult = bt.awaitLink(10000L);
if (linkResult.isSuccess()) {
    BtLink link = linkResult.getOrThrow();
    link.addCallback(new BtCallback() {
        @Override
        public void onStateChanged(LinkState state) {
            // Ready 需完成 Discover → MTU → CCCD 订阅（认证模式再加 Authenticated）
            runOnUiThread(() -> updateStatus(state.toString()));
        }

        @Override
        public void onMessage(BtMessage msg) {
            String text = msg.asString();
            String app = msg.header("x-app-name");
            handleMessage(text, app);
        }

        @Override
        public void onError(BtError error) {
            showError(error.getCode(), error.getMessage());
        }
    });
}
```

断线时按 `RetryPolicy` 退避自动重连并完整重走三步；也可手动调用 `bt.reconnect()`。停止时调用 `scanner.stop()`、`bt.stopServer()`、`bt.close()`。

回调在 `BtLink` 专属单线程（非主线程、非 BLE 传输线程）串行派发，已脱离 Android 主线程与 Nordic 回调链路；可在 `onMessage` 内直接调用 `reply()`/`send()`，更新 UI 需自行 `runOnUiThread`。`link.getPeerDeviceId()` 在认证握手后提供对端设备 ID（未认证时为 `null`）。

---

## 4. 发送、请求与应答

```java
import cn.panda.utils.library.BluetoothUtils.java.BluetoothClientJava;
import cn.panda.utils.library.BluetoothUtils.message.BtFrame;
import cn.panda.utils.library.BluetoothUtils.message.SendTicket;
import cn.panda.utils.library.BluetoothUtils.model.BtResult;
import cn.panda.utils.library.BluetoothUtils.payload.BtBody;
import cn.panda.utils.library.BluetoothUtils.payload.BtContentType;
import cn.panda.utils.library.BluetoothUtils.payload.BtSendRequest;
import cn.panda.utils.library.BluetoothUtils.payload.CompressMode;

// ByteArray / 文本
SendTicket ticket = BluetoothClientJava.sendBytes(link, new byte[]{1, 2, 3});
BtResult<BtMessage> sent = ticket.awaitResult(3000L);
BluetoothClientJava.sendText(link, "你好，Panda");

// JSON / MsgPack
link.send(BtBody.json("{\"cmd\":\"ping\"}"));
link.send(BtBody.msgpack(Collections.singletonMap("cmd", "sync")));

// 精细控制：Header、压缩、ACK、业务 type
BtSendRequest request = new BtSendRequest.Builder()
        .body(BtBody.json("{\"msg\":\"hello\"}"))
        .header("x-trace-id", "trace-001")
        .compress(CompressMode.ALWAYS)
        .needAck(true)
        .type(BtFrame.Type.DATA)
        .build();
link.send(request);
```

接收端按 `msg.getContentType()` 解码：

```java
@Override
public void onMessage(BtMessage msg) {
    BtContentType type = BtContentType.fromCode(msg.getContentType());
    if (type == BtContentType.JSON) {
        handleJson(msg.asString());
    } else if (type == BtContentType.MSGPACK) {
        Map<String, Object> map = BtCodec.msgpackMap().deserialize(msg.getPayload());
    } else {
        handleBytes(msg.getPayload());
    }
}
```

请求-应答：

```java
// 发起方（后台线程）
BtResult<BtMessage> reply = BluetoothClientJava.requestText(link, "{\"cmd\":\"time\"}", 3000L);
if (reply.isSuccess()) {
    String answer = reply.getOrThrow().asString();
}

// 应答方（在 onMessage 中）
@Override
public void onMessage(BtMessage msg) {
    if (msg.asString().contains("time")) {
        link.reply(msg, BtBody.json("{\"ts\":" + System.currentTimeMillis() + "}"));
    }
}
```

---

## 5. 文件传输

窗口=1、逐块 ACK/NACK、SHA-256 校验，失败自动清理 `.part`。

```java
import java.io.File;
import cn.panda.utils.library.BluetoothUtils.payload.BtFileInfo;
import cn.panda.utils.library.BluetoothUtils.payload.BtTransfer;
import cn.panda.utils.library.BluetoothUtils.payload.BtTransferInfo;
import cn.panda.utils.library.HttpUtils.response.ProgressListener;

File source = new File(getExternalFilesDir(null), "photo.jpg");
BtTransfer transfer = link.sendFile(source, new ProgressListener() {
    @Override
    public void onProgress(long current, long total, boolean done) {
        updateSendProgress(current, total, done);
    }
});
BtResult<BtFileInfo> result = transfer.awaitResult(120000L); // 后台线程
if (result.isSuccess()) {
    BtFileInfo info = result.getOrThrow();
    Log.d("BT", info.getName() + " " + info.getSize() + "B sha256=" + info.getSha256());
}
// transfer.cancel();
```

接收方默认保存到 `context.cacheDir/bt-transfers`，可自定义落盘位置与进度监听：

```java
link.setIncomingTransferHandler(info -> {
    File target = new File(getExternalFilesDir("received"), info.getName());
    File parent = target.getParentFile();
    if (parent != null) parent.mkdirs();
    return target; // 返回 null 表示拒收
});
link.setIncomingTransferProgressListener(new ProgressListener() {
    @Override
    public void onProgress(long current, long total, boolean done) {
        updateReceiveProgress(current, total, done);
    }
});
```

---

## 6. PIN / PSK 认证与加密

两端配置相同 `authSecret` 后自动执行 `HELLO → PROOF → ACK → DONE` HMAC 握手并安装 AES-GCM 会话密钥；认证帧不进业务回调，未认证的业务发送返回 `BtError.AuthFailed`。

```java
BtConfig secureConfig = BtConfig.builder(context)
        .authMode(AuthMode.PIN)      // 或 AuthMode.PRE_SHARED_KEY
        .authSecret("135790")
        .build();
BluetoothClient secureBt = BluetoothClientJava.withConfig(secureConfig);
```

默认 `AuthMode.NONE` 明文且不配对；`AuthMode.BONDING` 或 `requireBonding(true)` 会触发系统蓝牙配对（手机间多为 Just Works，MITM 防护弱）。

---

## 7. 拦截器与自定义编解码

```java
import cn.panda.utils.library.BluetoothUtils.interceptor.BtInterceptor;
import cn.panda.utils.library.BluetoothUtils.model.BtStage;

BtInterceptor checksum = BtInterceptor.create(
        ctx -> {
            ctx.getHeaders().put("x-checksum", Collections.singletonList(String.valueOf(crc32(ctx.getPayload()))));
            return ctx.getPayload();
        },
        ctx -> {
            List<String> values = ctx.getHeaders().get("x-checksum");
            if (values != null && !values.isEmpty() &&
                    crc32(ctx.getPayload()) != Long.parseLong(values.get(0))) {
                throw new BtError.Protocol(BtStage.RECEIVE, "checksum mismatch");
            }
            return ctx.getPayload();
        }
);

BtConfig config = BtConfig.builder(context).addInterceptor(checksum).build();
```

注册 POJO 编解码器后，用 `BtBody.of(value, BtCodec.json(MyModel.class))` 发送：

```java
config.getCodecRegistry().register(BtCodec.json(MyModel.class));
```

> 若使用 `JsonCodec` 反射读写自有 POJO，请在 App 的混淆规则中保留对应模型包字段名与无参构造（详见 `consumer-rules.pro` 注释）。

---

## 8. 错误码与诊断

```java
BtResult<BtMessage> sent = link.sendString("hello").awaitResult(3000L);
if (sent.isCanceled()) {
    // 用户取消
} else if (sent.isFailure()) {
    BtError error = sent.getError();
    switch (error.getCode()) {
        case BtError.Code.PERMISSION_DENIED: break;   // 1001
        case BtError.Code.BLUETOOTH_DISABLED: break;  // 1002
        case BtError.Code.AUTH_FAILED: break;         // 2003
        case BtError.Code.TIMEOUT: break;             // 3001
        default: Log.w("BT", error.toString());
    }
}
```

| code | 类型 | 说明 |
|---|---|---|
| 1001 / 1002 / 1003 | `PermissionDenied` / `BluetoothDisabled` / `Unsupported` | 权限、开关、BLE 广播能力 |
| 1004 | `ScanFailed` | 扫描启动或系统扫描失败 |
| 2001 / 2002 / 2003 | `ConnectionFailed` / `InitFailed` / `AuthFailed` | GATT 建连、MTU/CCCD 初始化、认证 |
| 3001 / 3002 / 3003 | `Timeout` / `Protocol` / `TransferFailed` | 超时、CRC/重组/解密、文件与 SHA-256 |
| 4001 / 4002 / 4003 | `InvalidState` / `Canceled` / `Closed` | 状态非法、主动取消、客户端已关闭 |
| 5001 / 9999 | `Io` / `Unknown` | 底层读写与兜底 |

`BtError` 同时带 `getStage()`（`PERMISSION/SCAN/CONNECT/INIT/AUTH/SEND/RECEIVE/TRANSFER/CLOSE`）、`isRecoverable()` 与 `getGattStatus()`（保留原始 Android GATT 状态码，如 133/143/201）。

```java
BtDiagnostics d = bt.diagnostics();
Log.d("BT", "state=" + d.getState() + " mtu=" + d.getCurrentMtu()
        + " queue=" + d.getQueueDepth() + " fail=" + d.getFailureCount()
        + " last=" + d.getLastError());
```

---

## 9. 配置速查与限制

| Builder 方法 | 默认值 |
|---|---|
| `requestMtu` / `ackTimeoutMs` / `maxRetries` | 517 / 3000ms / 2 |
| `autoReconnect` / `requireBonding` | true / false |
| `maxMessageBytes` / `maxHeaderBytes` / `maxTransferBytes` | 64KB / 256B / 64MB |
| `compressMode` / `compressThreshold` | AUTO / 64B |
| `deviceIdPolicy` | EPHEMERAL（另支持 PERSISTENT / EXPLICIT） |
| `defaultHeader` / `addInterceptor` | 空 / 空 |
| `authMode` / `authSecret` | NONE / null |

限制与 Kotlin 版一致：BLE 吞吐有限、默认明文不配对、需两端 App 同时开启蓝牙、部分机型不支持 Peripheral 广播；仅单机/双机场景；JVM 单测覆盖协议与错误注入，双机流程已在两台真机上验证通过。

---

## 10. 载荷上限与超限行为

| 层级 | 默认/上限 | 说明 |
|---|---|---|
| ATT 单次写入/通知 | `MTU - 3` | 双机测试请求 MTU 185 → 单帧最大 182B |
| 单帧固定开销 | 15B | 固定头 + payloadLen + CRC16 |
| 单帧 payload | `min(512B, MTU预算 - 15B - 首片Header)` | 自动分片 |
| Header 上限 | 256B（`maxHeaderBytes`） | MessagePack 编码 |
| 单条逻辑消息上限 | 64KB（`maxMessageBytes`） | 压缩前原始字节数即校验；接收端重组/解压同样限制 |
| 文件单文件上限 | 64MB（`maxTransferBytes`） | 最多 65535 个分块，块大小最大 512B |
| 文件块大小 | 按 MTU/文件名/SHA-256 Header 计算 | 超限立即失败 |
| 广播 manufacturerData | 5B（appId 2B + shortId 3B） | 广播总长 ≤31B |

**超限行为：**

- 单条消息超过 `maxMessageBytes`：**不会自动拆成多条消息**，立即以 `BtError.Protocol(stage=SEND)` 失败，不发送任何帧；`SendTicket.awaitResult()` 返回失败，`requestOrThrow()` 抛出该错误。Header 超过 `maxHeaderBytes` 同理。
- 上限以内：自动压缩 → 拦截器加密 → 按 MTU 分片（每帧独立 CRC16）→ 接收端按 `msgId/seq/total` 重组去重、解密解压。
- 文件超过 `maxTransferBytes` 或分块数 > 65535：`BtTransfer` 立即失败；接收端末块先校验 SHA-256 成功才回 ACK，失败回 NACK 并删除目标文件。
- 调大上限：小数据调 `maxMessageBytes(...)`；大文件用 `sendFile()` 并调 `maxTransferBytes(...)`；超限数据请在业务层自行分段编号。
