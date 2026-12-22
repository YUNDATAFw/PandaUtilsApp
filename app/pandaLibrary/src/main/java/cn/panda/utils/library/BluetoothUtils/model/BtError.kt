package cn.panda.utils.library.BluetoothUtils.model

/**
 * 蓝牙组件结构化错误。
 *
 * 设计要点：
 * 1. 稳定的 [code] 便于 App 按错误分支处理，而非解析异常文本；
 * 2. [stage] 标明失败阶段，[gattStatus] 保留原始 Android GATT 状态码；
 * 3. [recoverable] 表示是否允许按 RetryPolicy 自动重试；
 * 4. 预期错误通过 [BtResult] 返回，不直接向调用方抛异常。
 */
sealed class BtError(
    val code: Int,
    val stage: BtStage,
    message: String,
    cause: Throwable? = null,
    val recoverable: Boolean = false,
    val gattStatus: Int? = null
) : Exception(message, cause) {

    /** 缺少扫描/连接/广播/定位权限，需要 App 弹框后重试。 */
    class PermissionDenied(
        stage: BtStage = BtStage.PERMISSION,
        message: String = "Bluetooth permission denied",
        val missingPermissions: List<String> = emptyList()
    ) : BtError(Code.PERMISSION_DENIED, stage, message)

    /** 系统蓝牙未开启。 */
    class BluetoothDisabled(
        message: String = "Bluetooth is disabled"
    ) : BtError(Code.BLUETOOTH_DISABLED, BtStage.PERMISSION, message)

    /** 设备不支持 BLE 或不支持外设广播。 */
    class Unsupported(
        stage: BtStage = BtStage.PERMISSION,
        message: String = "Bluetooth LE advertising is not supported on this device"
    ) : BtError(Code.UNSUPPORTED, stage, message)

    /** 扫描启动失败。 */
    class ScanFailed(
        message: String = "Bluetooth scan failed",
        gattStatus: Int? = null,
        cause: Throwable? = null
    ) : BtError(Code.SCAN_FAILED, BtStage.SCAN, message, cause, true, gattStatus)

    /** GATT 连接失败（含 133 / 143 / 201 等状态码）。 */
    class ConnectionFailed(
        message: String = "GATT connection failed",
        gattStatus: Int? = null,
        recoverable: Boolean = true,
        cause: Throwable? = null
    ) : BtError(Code.CONNECTION_FAILED, BtStage.CONNECT, message, cause, recoverable, gattStatus)

    /** 握手初始化阶段失败：服务发现 / MTU / CCCD 订阅 / Device Info 读取。 */
    class InitFailed(
        message: String = "GATT initialization failed",
        gattStatus: Int? = null,
        recoverable: Boolean = true,
        cause: Throwable? = null
    ) : BtError(Code.INIT_FAILED, BtStage.INIT, message, cause, recoverable, gattStatus)

    /** 身份认证或会话加密握手失败。 */
    class AuthFailed(
        message: String = "Bluetooth authentication failed",
        cause: Throwable? = null
    ) : BtError(Code.AUTH_FAILED, BtStage.AUTH, message, cause)

    /** 操作、发送或传输超时。 */
    class Timeout(
        stage: BtStage = BtStage.SEND,
        message: String = "Bluetooth operation timed out",
        val op: String? = null,
        val elapsedMs: Long = 0L
    ) : BtError(Code.TIMEOUT, stage, message, recoverable = true)

    /** 协议错误：CRC、帧头、重组超限、Header 超限、解码失败等。 */
    class Protocol(
        stage: BtStage = BtStage.RECEIVE,
        message: String = "Bluetooth protocol error",
        cause: Throwable? = null
    ) : BtError(Code.PROTOCOL, stage, message, cause)

    /** 文件传输错误：文件不存在、超限、SHA-256 不符、磁盘满等。 */
    class TransferFailed(
        message: String = "Bluetooth transfer failed",
        cause: Throwable? = null
    ) : BtError(Code.TRANSFER_FAILED, BtStage.TRANSFER, message, cause)

    /** 状态不合法：未 Ready 就发送、重复连接等。 */
    class InvalidState(
        message: String = "Invalid Bluetooth link state"
    ) : BtError(Code.INVALID_STATE, BtStage.SEND, message)

    /** 用户主动取消，语义对齐 HttpUtils 的 Canceled。 */
    class Canceled(
        stage: BtStage = BtStage.SEND,
        message: String = "Canceled"
    ) : BtError(Code.CANCELED, stage, message)

    /** 客户端已关闭，所有入口应返回该错误。 */
    class Closed(
        message: String = "BluetoothClient is closed"
    ) : BtError(Code.CLOSED, BtStage.CLOSE, message)

    /** 底层读写异常。 */
    class Io(
        stage: BtStage = BtStage.SEND,
        message: String = "Bluetooth I/O error",
        cause: Throwable? = null
    ) : BtError(Code.IO, stage, message, cause, true)

    /** 兜底未知错误。 */
    class Unknown(
        stage: BtStage = BtStage.SEND,
        message: String = "Unknown Bluetooth error",
        cause: Throwable? = null
    ) : BtError(Code.UNKNOWN, stage, message, cause)

    /** 稳定错误码，供 App 做 when 分支。 */
    object Code {
        const val SUCCESS = 0
        const val PERMISSION_DENIED = 1001
        const val BLUETOOTH_DISABLED = 1002
        const val UNSUPPORTED = 1003
        const val SCAN_FAILED = 1004
        const val CONNECTION_FAILED = 2001
        const val INIT_FAILED = 2002
        const val AUTH_FAILED = 2003
        const val TIMEOUT = 3001
        const val PROTOCOL = 3002
        const val TRANSFER_FAILED = 3003
        const val INVALID_STATE = 4001
        const val CANCELED = 4002
        const val CLOSED = 4003
        const val IO = 5001
        const val UNKNOWN = 9999
    }

    override fun toString(): String {
        val status = gattStatus?.let { ", gattStatus=$it" } ?: ""
        return "${this::class.java.simpleName}(code=$code, stage=$stage$status): $message"
    }
}
