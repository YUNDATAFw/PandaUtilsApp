package cn.panda.utils.library.BluetoothUtils.transport

import cn.panda.utils.library.BluetoothUtils.callback.BtResultWaiter
import cn.panda.utils.library.BluetoothUtils.model.BtError
import cn.panda.utils.library.BluetoothUtils.model.BtResult
import cn.panda.utils.library.BluetoothUtils.model.BtRole
import cn.panda.utils.library.BluetoothUtils.model.BtStage
import cn.panda.utils.library.BluetoothUtils.model.LinkState
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors

/**
 * 内存中的双端蓝牙网络，供 JVM 单元测试替代真实 BLE。
 *
 * 支持注入连接失败、写失败、丢帧、坏帧与 Ready 延迟，便于覆盖 GATT 队列超时、
 * 迟到回调、CCCd 未就绪等异常路径。
 */
class FakeBtNetwork {

    @Volatile
    var mtu: Int = 23

    /** 非 null 时，下次 start() 双端都以该错误进入 Failed。 */
    @Volatile
    var connectError: BtError? = null

    /** false 时静默丢弃所有写帧，用于模拟无 ACK / 超时。 */
    @Volatile
    var deliverFrames: Boolean = true

    /** true 时翻转下一帧的最后一个字节，用于触发 CRC 校验失败。 */
    @Volatile
    var corruptNextFrame: Boolean = false

    /** 写操作拦截器：返回非 null 错误即模拟该次 GATT 写失败。 */
    @Volatile
    var writeInterceptor: ((ByteArray, FakeBtTransport) -> BtError?)? = null

    /** > 0 时异步延迟 [readyDelayMs] 后才完成握手进入 Ready。 */
    @Volatile
    var readyDelayMs: Long = 0L

    internal val endpoints = CopyOnWriteArrayList<FakeBtTransport>()
    private val handshakeExecutor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "bt-fake-handshake").apply { isDaemon = true }
    }

    internal fun attach(transport: FakeBtTransport) {
        endpoints.add(transport)
    }

    internal fun detach(transport: FakeBtTransport) {
        endpoints.remove(transport)
    }

    /** 两端都 start() 后触发连接握手。 */
    internal fun onStart(transport: FakeBtTransport) {
        val peer = endpoints.firstOrNull { it !== transport && it.isStarted } ?: return
        val error = connectError
        val delay = readyDelayMs
        val currentMtu = mtu
        val handshake = Runnable {
            if (error != null) {
                transport.failConnect(error)
                peer.failConnect(error)
                return@Runnable
            }
            transport.moveTo(LinkState.Connecting)
            peer.moveTo(LinkState.Connecting)
            transport.moveTo(LinkState.Initializing)
            peer.moveTo(LinkState.Initializing)
            transport.notifyMtu(currentMtu)
            peer.notifyMtu(currentMtu)
            transport.moveTo(LinkState.Ready)
            peer.moveTo(LinkState.Ready)
        }
        if (delay > 0L) {
            handshakeExecutor.execute {
                try {
                    Thread.sleep(delay)
                } catch (_: InterruptedException) {
                    Thread.currentThread().interrupt()
                    return@execute
                }
                handshake.run()
            }
        } else {
            handshake.run()
        }
    }

    internal fun onDisconnect(transport: FakeBtTransport) {
        val peer = endpoints.firstOrNull { it !== transport } ?: return
        peer.onPeerDisconnected()
    }

    internal fun deliver(from: FakeBtTransport, bytes: ByteArray) {
        if (!deliverFrames) return
        val peer = endpoints.firstOrNull { it !== from } ?: return
        val frame = if (corruptNextFrame) {
            corruptNextFrame = false
            bytes.copyOf().also { it[it.size - 1] = (it[it.size - 1].toInt() xor 0xFF).toByte() }
        } else {
            bytes.copyOf()
        }
        peer.deliverFrame(frame)
    }

    fun changeMtu(value: Int) {
        mtu = value.coerceAtLeast(23)
        for (endpoint in endpoints) endpoint.notifyMtu(mtu)
    }

    fun shutdown() {
        handshakeExecutor.shutdownNow()
    }

    companion object {
        /** 快速构造一对已建立 Ready 链路的 fake 传输端。 */
        @JvmStatic
        @JvmOverloads
        fun pair(mtu: Int = 23): Pair<FakeBtTransport, FakeBtTransport> {
            val network = FakeBtNetwork().apply { this.mtu = mtu.coerceAtLeast(23) }
            val client = FakeBtTransport(BtRole.CLIENT, "02:00:00:00:00:01", network)
            val server = FakeBtTransport(BtRole.SERVER, "02:00:00:00:00:02", network)
            client.start()
            server.start()
            return client to server
        }
    }
}

/**
 * [BtTransport] 的内存实现：每个写入都经自己的 [GattQueue] 串行，
 * 通过共享 [FakeBtNetwork] 把帧投递给对端。
 */
class FakeBtTransport @JvmOverloads constructor(
    override val role: BtRole = BtRole.CLIENT,
    val address: String = "02:00:00:00:00:01",
    val network: FakeBtNetwork = FakeBtNetwork(),
    val queue: GattQueue = GattQueue()
) : BtTransport {

    @Volatile
    private var listener: BtTransport.Listener? = null

    @Volatile
    private var state: LinkState = LinkState.Idle

    @Volatile
    private var currentMtu: Int = network.mtu

    @Volatile
    private var readyWaiter = BtResultWaiter<Unit>()

    internal val isStarted: Boolean get() = state != LinkState.Idle && state !is LinkState.Closed
    val isClosed: Boolean get() = state is LinkState.Closed

    override val peerAddress: String?
        get() = network.endpoints.firstOrNull { it !== this }?.address

    override val mtu: Int get() = currentMtu
    override val isReady: Boolean get() = state is LinkState.Ready

    init {
        network.attach(this)
    }

    override fun setListener(listener: BtTransport.Listener) {
        this.listener = listener
    }

    override fun start() {
        if (state is LinkState.Closed || state is LinkState.Failed) return
        if (state != LinkState.Idle) return
        synchronized(this) {
            if (state != LinkState.Idle) return
            state = LinkState.Advertising
        }
        listener?.onStateChanged(LinkState.Advertising)
        network.onStart(this)
    }

    override fun disconnect() {
        queue.cancelAll(BtError.InvalidState("Transport disconnected"))
        synchronized(this) {
            if (state is LinkState.Closed || state is LinkState.Failed) return
            state = LinkState.Disconnected()
            readyWaiter = BtResultWaiter()
        }
        listener?.onStateChanged(state)
        network.onDisconnect(this)
    }

    override fun close() {
        if (state is LinkState.Closed) return
        queue.close()
        synchronized(this) {
            if (state is LinkState.Closed) return
            state = LinkState.Closed
        }
        listener?.onStateChanged(LinkState.Closed)
        readyWaiter.complete(BtResult.failure(BtError.Closed()))
        listener = null
        network.detach(this)
    }

    override fun write(bytes: ByteArray, timeoutMs: Long): BtResult<Unit> {
        if (state is LinkState.Closed) return BtResult.failure(BtError.Closed())
        if (!isReady) {
            return BtResult.failure(BtError.InvalidState("Transport not ready: $state"))
        }
        val maxFrame = currentMtu - 3
        if (bytes.size > maxFrame) {
            return BtResult.failure(
                BtError.Protocol(
                    BtStage.SEND,
                    "Frame ${bytes.size}B exceeds ATT payload budget $maxFrame"
                )
            )
        }
        val result = queue.submit("write", BtStage.SEND, timeoutMs) { op ->
            val injected = network.writeInterceptor?.invoke(bytes, this)
            if (injected != null) {
                op.fail(injected)
            } else {
                network.deliver(this, bytes)
                op.complete()
            }
        }
        return if (result.isSuccess) {
            BtResult.success(Unit, result.elapsedMs)
        } else {
            BtResult.failure(result.error ?: BtError.Unknown(), result.elapsedMs)
        }
    }

    override fun awaitReady(timeoutMs: Long): BtResult<Unit> {
        if (isReady) return BtResult.success(Unit)
        when (val s = state) {
            is LinkState.Failed -> return BtResult.failure(s.error)
            is LinkState.Closed -> return BtResult.failure(BtError.Closed())
            else -> Unit
        }
        return readyWaiter.awaitResult(timeoutMs)
    }

    // ------------------------------------------------------------ 网络事件

    internal fun moveTo(next: LinkState) {
        synchronized(this) {
            if (state.isTerminal || state == next) return
            state = next
        }
        listener?.onStateChanged(next)
        if (next is LinkState.Ready) {
            readyWaiter.complete(BtResult.success(Unit))
        }
    }

    internal fun failConnect(error: BtError) {
        synchronized(this) {
            if (state.isTerminal) return
            state = LinkState.Failed(error)
        }
        listener?.onStateChanged(state)
        listener?.onError(error)
        readyWaiter.complete(BtResult.failure(error))
    }

    internal fun onPeerDisconnected() {
        synchronized(this) {
            if (state.isTerminal || state is LinkState.Disconnected) return
            state = LinkState.Disconnected()
            readyWaiter = BtResultWaiter()
        }
        listener?.onStateChanged(state)
    }

    internal fun notifyMtu(value: Int) {
        if (state is LinkState.Closed) return
        currentMtu = value
        listener?.onMtuChanged(value)
    }

    internal fun deliverFrame(bytes: ByteArray) {
        if (!isReady) return
        try {
            listener?.onFrame(bytes)
        } catch (t: Throwable) {
            listener?.onError(BtError.Protocol(BtStage.RECEIVE, "Fake transport listener failed", t))
        }
    }
}
