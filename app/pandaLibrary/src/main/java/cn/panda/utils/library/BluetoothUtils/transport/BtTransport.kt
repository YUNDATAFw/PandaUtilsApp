package cn.panda.utils.library.BluetoothUtils.transport

import cn.panda.utils.library.BluetoothUtils.model.BtError
import cn.panda.utils.library.BluetoothUtils.model.BtResult
import cn.panda.utils.library.BluetoothUtils.model.BtRole
import cn.panda.utils.library.BluetoothUtils.model.LinkState

/**
 * 单条逻辑链路的字节帧传输抽象。
 *
 * 上层 `BtLink` 只依赖本接口：真实实现为 `BleGattTransport`（BLE GATT），
 * JVM 单测使用 [FakeBtTransport]，P4 可选 RFCOMM/L2CAP 也实现同一接口。
 *
 * 契约：
 * - [write] 写入一帧已编码的 BtFrame 字节，长度不超过 `mtu - 3`；
 *   实现必须保证同一连接的写操作串行（经 [GattQueue]）；
 * - [Listener.onFrame] 只在链路 Ready 后投递，回调由实现串行化；
 * - `Ready` 仅在 CCCD 订阅确认后到达，未 Ready 时 [isReady] 必须为 false。
 */
interface BtTransport : AutoCloseable {

    val role: BtRole
    val peerAddress: String?
    val mtu: Int
    val isReady: Boolean

    fun setListener(listener: Listener)

    /** 启动连接/握手流程；状态迁移通过 [Listener.onStateChanged] 通知。 */
    fun start()

    /** 断开当前链路，保留重新启动能力。 */
    fun disconnect()

    /** 释放全部资源，幂等；此后所有入口返回 [BtError.Closed]。 */
    override fun close()

    /** 写入单帧字节；[timeoutMs] <= 0 使用实现默认超时。 */
    fun write(bytes: ByteArray, timeoutMs: Long = DEFAULT_WRITE_TIMEOUT_MS): BtResult<Unit>

    /** 等待链路进入 Ready；非 Ready 时按 [timeoutMs] 超时。 */
    fun awaitReady(timeoutMs: Long): BtResult<Unit>

    interface Listener {
        fun onStateChanged(state: LinkState) {}
        fun onFrame(bytes: ByteArray)
        fun onMtuChanged(mtu: Int) {}
        fun onError(error: BtError) {}
    }

    companion object {
        const val DEFAULT_WRITE_TIMEOUT_MS = 3_000L
        const val DEFAULT_READY_TIMEOUT_MS = 10_000L
    }
}
