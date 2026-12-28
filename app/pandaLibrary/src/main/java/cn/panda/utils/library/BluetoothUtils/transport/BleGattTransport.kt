@file:Suppress("DEPRECATION", "OVERRIDE_DEPRECATION")

package cn.panda.utils.library.BluetoothUtils.transport

import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothGattServer
import android.bluetooth.BluetoothGattServerCallback
import android.bluetooth.BluetoothGattService
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.le.AdvertiseCallback
import android.bluetooth.le.AdvertiseData
import android.bluetooth.le.AdvertiseSettings
import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.ParcelUuid
import cn.panda.utils.library.BluetoothUtils.callback.BtResultWaiter
import cn.panda.utils.library.BluetoothUtils.client.BtConfig
import cn.panda.utils.library.BluetoothUtils.log.BtLog
import cn.panda.utils.library.BluetoothUtils.model.AuthMode
import cn.panda.utils.library.BluetoothUtils.model.BtError
import cn.panda.utils.library.BluetoothUtils.model.BtResult
import cn.panda.utils.library.BluetoothUtils.model.BtRole
import cn.panda.utils.library.BluetoothUtils.model.BtStage
import cn.panda.utils.library.BluetoothUtils.model.LinkState
import cn.panda.utils.library.BluetoothUtils.permission.BtPermissions
import no.nordicsemi.android.ble.BleManager
import no.nordicsemi.android.ble.Request
import no.nordicsemi.android.ble.observer.ServerObserver
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/** 服务端调试统计（用于双机联调 JSON 输出）。 */
data class BtServerStats(
    val open: Boolean = false,
    val serviceAdded: Boolean = false,
    val advertising: Boolean = false,
    val connectionEvents: Int = 0,
    val connectedCount: Int = 0,
    val descriptorWriteRequests: Int = 0,
    val characteristicWriteRequests: Int = 0,
    val lastError: String? = null
)

/**
 * 基于 GATT 的双向字节传输实现。
 *
 * 角色方向（对上层 BtLink 透明）：
 * - [BtRole.CLIENT]：经 Nordic BleManager 发现服务、协商 MTU、写 CCCD 订阅，
 *   写 Write Characteristic、收 Notify Characteristic；
 * - [BtRole.SERVER]：直接使用原生 [BluetoothGattServer] 回调收发（不依赖 Nordic 的
 *   server handler 匹配），收到对端 Write 特征值写后交付业务层，向 Notify 特征值发通知。
 *
 * 所有帧写经单一 [GattQueue] 串行；
 * 断线重连必须完整重走 Discover → MTU/CCCD，不复用旧句柄。
 */
class BleGattTransport internal constructor(
    private val context: Context,
    private val config: BtConfig,
    override val role: BtRole,
    private val device: BluetoothDevice,
    private val serverManager: BleGattServerManager? = null,
    private val handler: Handler = Handler(Looper.getMainLooper())
) : BtTransport {

    private val queue = GattQueue(config.ackTimeoutMs)
    @Volatile
    private var readyWaiter = BtResultWaiter<Unit>()
    private val closed = AtomicBoolean(false)

    /** 仅 Client 角色需要 Nordic BleManager；Server 角色完全走原生 GATT Server 回调。 */
    private val manager: ClientManager? =
        if (role == BtRole.CLIENT) ClientManager(context, handler) else null

    private val reconnectAttempts = AtomicInteger(0)
    private val explicitDisconnect = AtomicBoolean(false)
    private val reconnectExecutor: ScheduledExecutorService =
        Executors.newSingleThreadScheduledExecutor { r ->
            Thread(r, "bt-reconnect").apply { isDaemon = true }
        }
    /** Nordic 回调运行在 handler 线程，MTU/CCCD 初始化必须异步派发，避免阻塞 GATT 回调。 */
    private val initExecutor: ScheduledExecutorService =
        Executors.newSingleThreadScheduledExecutor { r ->
            Thread(r, "bt-gatt-init").apply { isDaemon = true }
        }

    @Volatile
    private var state: LinkState = LinkState.Idle

    @Volatile
    private var currentMtu: Int = 23

    @Volatile
    private var cccdSubscribed: Boolean = false

    @Volatile
    private var listener: BtTransport.Listener? = null

    override val peerAddress: String get() = device.address
    override val mtu: Int get() = currentMtu
    override val isReady: Boolean
        get() = !closed.get() && state is LinkState.Ready &&
            (role == BtRole.SERVER || manager?.isReady == true)

    /** 原生 GATT Server 回调到对应 Server 角色传输层的桥接。 */
    private val serverCallback = object : BleGattServerManager.TransportCallback {
        override fun onCharacteristicWrite(device: BluetoothDevice, value: ByteArray) {
            if (closed.get()) return
            onIncomingFrame(value)
        }

        override fun onCccdChanged(device: BluetoothDevice, enabled: Boolean, value: ByteArray) {
            if (closed.get()) return
            if (enabled) markCccdSubscribed()
        }

        override fun onNotificationSent(device: BluetoothDevice, status: Int) = Unit

        override fun onMtuChanged(device: BluetoothDevice, mtu: Int) {
            if (mtu > currentMtu) {
                currentMtu = mtu
                listener?.onMtuChanged(mtu)
            }
        }

        override fun onServerConnectionLost(device: BluetoothDevice) {
            if (!closed.get()) handleDisconnected()
        }
    }

    override fun setListener(listener: BtTransport.Listener) {
        this.listener = listener
    }

    override fun start() {
        if (closed.get() || state != LinkState.Idle) return
        explicitDisconnect.set(false)
        // 新连接/重连使用新的等待器，避免断线后 awaitReady() 返回旧的成功结果。
        readyWaiter = BtResultWaiter()
        updateState(LinkState.Connecting)
        when (role) {
            BtRole.CLIENT -> {
                val m = manager ?: run {
                    failConnect(BtError.InvalidState("Client BLE manager unavailable"))
                    return
                }
                m.connect(device)
                    .timeout(config.ackTimeoutMs * (config.retryPolicy.maxRetries + 1L))
                    .retry(config.retryPolicy.maxRetries)
                    .done { BtLog.info("GATT 连接成功: ${BtLog.redact(device.address)}") }
                    .fail { _, status ->
                        failConnect(
                            BtError.ConnectionFailed(
                                message = "GATT connect failed, status=$status",
                                gattStatus = status,
                                recoverable = status == 133 || status == 143 || status == 201
                            )
                        )
                    }
                    .enqueue()
            }
            BtRole.SERVER -> {
                // 由 ServerObserver 回调创建时，对端已连上，直接挂接原生 GATT Server 回调。
                BtLog.info("对端已接入 GATT Server: ${BtLog.redact(device.address)}")
                attachToServerConnection()
            }
        }
    }

    /** 对端重新连接后，复用已有 Server 传输对象重新挂接回调。 */
    internal fun onServerReconnected() {
        if (closed.get() || role != BtRole.SERVER) return
        if (state.isTerminal) return
        cccdSubscribed = false
        readyWaiter = BtResultWaiter()
        synchronized(this) {
            if (!state.isTerminal) state = LinkState.Connecting
        }
        listener?.onStateChanged(LinkState.Connecting)
        BtLog.info("对端重新接入 GATT Server: ${BtLog.redact(device.address)}")
        attachToServerConnection()
    }

    /** Server 角色：登记到原生 GATT Server，等待对端 CCCD 订阅/控制帧。 */
    private fun attachToServerConnection() {
        val mgr = serverManager ?: run {
            failConnect(BtError.Unsupported(message = "GATT server manager unavailable"))
            return
        }
        mgr.registerTransport(device.address, serverCallback)
        val mtu = mgr.mtuFor(device.address)
        if (mtu > currentMtu) {
            currentMtu = mtu
            listener?.onMtuChanged(mtu)
        }
        if (mgr.isSubscribed(device.address)) markCccdSubscribed()
    }

    override fun write(bytes: ByteArray, timeoutMs: Long): BtResult<Unit> {
        if (closed.get()) return BtResult.failure(BtError.Closed())
        if (!isReady) return BtResult.failure(BtError.InvalidState("BLE transport not Ready: $state"))
        val budget = currentMtu - 3
        if (bytes.size > budget) {
            return BtResult.failure(
                BtError.Protocol(BtStage.SEND, "Frame ${bytes.size}B exceeds ATT budget $budget")
            )
        }
        val effectiveTimeout = if (timeoutMs > 0L) timeoutMs else config.ackTimeoutMs
        return queue.submit("write", BtStage.SEND, effectiveTimeout) { op ->
            if (role == BtRole.CLIENT) {
                val m = manager
                if (m == null) {
                    op.fail(BtError.InvalidState("Client BLE manager unavailable"))
                    return@submit
                }
                m.performWrite(
                    bytes = bytes,
                    timeoutMs = effectiveTimeout,
                    onDone = { op.complete() },
                    onFail = { status ->
                        op.fail(
                            BtError.Io(
                                stage = BtStage.SEND,
                                message = "GATT write failed, status=$status",
                                cause = null
                            )
                        )
                    }
                )
            } else {
                val mgr = serverManager
                if (mgr == null) {
                    op.fail(BtError.InvalidState("GATT server manager unavailable"))
                    return@submit
                }
                mgr.sendNotification(
                    address = device.address,
                    bytes = bytes,
                    onDone = { op.complete() },
                    onFail = { status ->
                        op.fail(
                            BtError.Io(
                                stage = BtStage.SEND,
                                message = "GATT notify failed, status=$status",
                                cause = null
                            )
                        )
                    }
                )
            }
        }.let { result ->
            if (result.isSuccess) BtResult.success(Unit, result.elapsedMs)
            else BtResult.failure(result.error ?: BtError.Unknown(), result.elapsedMs)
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

    override fun disconnect() {
        if (closed.get()) return
        explicitDisconnect.set(true)
        queue.cancelAll(BtError.InvalidState("BLE transport disconnected"))
        if (role == BtRole.CLIENT) {
            manager?.disconnect()?.enqueue()
        } else {
            serverManager?.unregisterTransport(device.address, serverCallback)
            // 必须真正断开 GATT 连接，否则对端收不到断开回调且仍可继续写入。
            serverManager?.disconnect(device.address)
        }
        handleDisconnected()
    }

    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        if (role == BtRole.SERVER) {
            serverManager?.unregisterTransport(device.address, serverCallback)
            // 主动 cancelConnection：通知对端断链并释放本端连接槽位。
            serverManager?.disconnect(device.address)
        }
        queue.close()
        reconnectExecutor.shutdownNow()
        initExecutor.shutdownNow()
        if (role == BtRole.CLIENT) {
            runCatching { manager?.disconnect()?.enqueue() }
        }
        manager?.close()
        updateState(LinkState.Closed)
        readyWaiter.complete(BtResult.failure(BtError.Closed()))
        listener = null
    }

    // ------------------------------------------------------------ 状态与握手

    private fun updateState(next: LinkState) {
        synchronized(this) {
            if (state.isTerminal || state == next) return
            state = next
        }
        listener?.onStateChanged(next)
        when (next) {
            is LinkState.Ready -> readyWaiter.complete(BtResult.success(Unit))
            is LinkState.Failed -> readyWaiter.complete(BtResult.failure(next.error))
            else -> Unit
        }
    }

    private fun failConnect(error: BtError) {
        queue.cancelAll(error)
        synchronized(this) {
            if (state.isTerminal) return
            state = LinkState.Failed(error)
        }
        listener?.onStateChanged(state)
        listener?.onError(error)
        readyWaiter.complete(BtResult.failure(error))
    }

    private fun markCccdSubscribed() {
        if (closed.get()) return
        val current = state
        if (current.isTerminal || current is LinkState.Disconnected || current is LinkState.Idle) return
        if (cccdSubscribed) return
        cccdSubscribed = true
        reconnectAttempts.set(0)
        updateState(LinkState.Ready)
    }

    private fun handleDisconnected() {
        if (closed.get()) return
        val current = synchronized(this) { state }
        if (current.isTerminal || current is LinkState.Disconnected) return
        queue.cancelAll(BtError.InvalidState("BLE link disconnected"))
        cccdSubscribed = false
        val attempt = reconnectAttempts.getAndIncrement()
        val backoff = config.retryPolicy.backoffMs(attempt + 1)
        val disconnected = LinkState.Disconnected(backoffMs = backoff)
        val transitioned = synchronized(this) {
            if (state.isTerminal || state is LinkState.Disconnected) {
                false
            } else {
                state = disconnected
                true
            }
        }
        if (!transitioned) return
        // 旧 readyWaiter 可能仍持有上一次 Ready 成功结果；断线后必须失效。
        readyWaiter.complete(BtResult.failure(BtError.ConnectionFailed("BLE link disconnected", recoverable = true)))
        readyWaiter = BtResultWaiter()
        listener?.onStateChanged(disconnected)
        // Server 角色由对端重新发起连接驱动，不主动重连；等待下一次 onDeviceConnectedToServer。
        if (role == BtRole.SERVER) return
        if (explicitDisconnect.get() || !config.autoReconnect || !config.retryPolicy.shouldRetry(
                BtError.ConnectionFailed("BLE link disconnected", recoverable = true),
                attempt
            )
        ) {
            return
        }
        // 重连必须完整重走 Discover → MTU → CCCD，不复用旧句柄。
        BtLog.info("${backoff}ms 后重连 (attempt=${attempt + 1})")
        try {
            reconnectExecutor.schedule({
                if (closed.get()) return@schedule
                synchronized(this) {
                    if (state.isTerminal) return@schedule
                    state = LinkState.Idle
                }
                start()
            }, backoff, TimeUnit.MILLISECONDS)
        } catch (t: Throwable) {
            BtLog.warn("重连调度失败", t)
        }
    }

    private fun onIncomingFrame(value: ByteArray) {
        // Client 在 CCCD 订阅完成后发送控制帧；Server 据此确认对端已可接收 Notification。
        // 该帧首字节 0xB1 不属于 BtFrame.VERSION，必须在进入 BtLink 前消费掉。
        if (value.contentEquals(SUBSCRIBED_CONTROL_FRAME)) {
            BtLog.info("收到对端 CCCD 订阅确认帧")
            markCccdSubscribed()
            return
        }
        try {
            listener?.onFrame(value.copyOf())
        } catch (t: Throwable) {
            listener?.onError(BtError.Protocol(BtStage.RECEIVE, "Frame listener failed", t))
        }
    }

    /** Nordic BleManager 子类：Client 角色所有 protected GATT API 在此封装。 */
    @Suppress("DEPRECATION")
    private inner class ClientManager(
        ctx: Context,
        h: Handler
    ) : BleManager(ctx, h) {

        @Volatile
        private var writeCharacteristic: BluetoothGattCharacteristic? = null

        @Volatile
        private var notifyCharacteristic: BluetoothGattCharacteristic? = null

        override fun isRequiredServiceSupported(gatt: BluetoothGatt): Boolean {
            val service: BluetoothGattService = gatt.getService(config.profile.serviceUuid) ?: return false
            writeCharacteristic = service.getCharacteristic(config.profile.writeCharacteristic)
            notifyCharacteristic = service.getCharacteristic(config.profile.notifyCharacteristic)
            return writeCharacteristic != null && notifyCharacteristic != null
        }

        override fun getGattCallback(): BleManagerGattCallback = GattCallback()

        /** Client 写帧：写对端 Write 特征值。 */
        fun performWrite(
            bytes: ByteArray,
            timeoutMs: Long,
            onDone: () -> Unit,
            onFail: (Int) -> Unit
        ) {
            val ch = writeCharacteristic
            if (ch == null) {
                onFail(-1)
                return
            }
            writeCharacteristic(ch, bytes, BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT)
                .timeout(timeoutMs)
                .done { onDone() }
                .fail { _, status -> onFail(status) }
                .enqueue()
        }

        @Suppress("DEPRECATION")
        private inner class GattCallback : BleManagerGattCallback() {

            override fun isRequiredServiceSupported(gatt: BluetoothGatt): Boolean =
                this@ClientManager.isRequiredServiceSupported(gatt)

            override fun initGatt(gatt: BluetoothGatt): java.util.Deque<Request> {
                notifyCharacteristic?.let { notify ->
                    setNotificationCallback(notify).with { _, data ->
                        data.value?.let { onIncomingFrame(it) }
                    }
                }
                return java.util.ArrayDeque()
            }

            override fun onDeviceReady() {
                updateState(LinkState.Initializing)
                initExecutor.execute { initializeClientLink() }
            }

            /** Client 角色初始化：MTU（可选） → CCCD 订阅（失败降级） → 订阅确认控制帧。 */
            private fun initializeClientLink() {
                val result = queue.submit(
                    "init",
                    BtStage.INIT,
                    config.ackTimeoutMs * (config.retryPolicy.maxRetries + 3L)
                ) { op ->
                    val notify = notifyCharacteristic
                    if (notify == null) {
                        op.fail(BtError.InitFailed("Notify characteristic not found"))
                        return@submit
                    }
                    fun sendSubscribedControl() {
                        // CCCD 订阅完成后通知对端：避免 Server 端漏判订阅状态。
                        this@ClientManager.performWrite(
                            bytes = SUBSCRIBED_CONTROL_FRAME,
                            timeoutMs = config.ackTimeoutMs,
                            onDone = {
                                markCccdSubscribed()
                                op.complete()
                            },
                            onFail = { status ->
                                op.fail(
                                    BtError.InitFailed(
                                        message = "Subscribed control write failed, status=$status",
                                        gattStatus = status
                                    )
                                )
                            }
                        )
                    }
                    fun startMtuAndCccd() {
                        // Step 1: MTU 交换（可选优化，失败不致命，降级到默认 MTU 继续走 CCCD）。
                        beginAtomicRequestQueue()
                            .add(requestMtu(config.requestMtu))
                            .done {
                                val negotiated = getMtu()
                                if (negotiated > currentMtu) {
                                    currentMtu = negotiated
                                    listener?.onMtuChanged(negotiated)
                                }
                                BtLog.info("MTU 协商完成: $currentMtu")
                            }
                            .fail { _, status ->
                                BtLog.warn("MTU 协商失败, status=$status，降级使用默认 MTU $currentMtu")
                            }
                            .enqueue()
                        // Step 2: CCCD 订阅（Nordic 内部请求队列会在 MTU 请求完成后串行执行）。
                        val cccdTimeout = maxOf(config.ackTimeoutMs, 6_000L)
                        beginAtomicRequestQueue()
                            .add(enableNotifications(notify).timeout(cccdTimeout))
                            .done { sendSubscribedControl() }
                            .fail { _, status ->
                                val isAuthStatus = status == 8 || status == 137 || status == 134
                                if (isAuthStatus) {
                                    op.fail(BtError.AuthFailed(message = "Bond / auth required, status=$status"))
                                    return@fail
                                }
                                // CCCD 写入超时/失败时降级：直接写确认帧通知 Server 继续，
                                // 不因单个可选订阅步骤失败而中断整条链路。
                                BtLog.warn("CCCD 订阅失败, status=$status，尝试降级继续")
                                sendSubscribedControl()
                            }
                            .enqueue()
                    }
                    if ((config.requireBonding || config.authMode == AuthMode.BONDING) && !isBonded()) {
                        ensureBond()
                            .done { startMtuAndCccd() }
                            .fail { _, status ->
                                op.fail(BtError.AuthFailed(message = "Bonding failed, status=$status"))
                            }
                            .enqueue()
                    } else {
                        startMtuAndCccd()
                    }
                }
                if (result.isFailure && result.error != null) {
                    failConnect(result.error)
                }
            }

            override fun onMtuChanged(gatt: BluetoothGatt, mtu: Int) {
                if (mtu > currentMtu) {
                    currentMtu = mtu
                    listener?.onMtuChanged(mtu)
                }
            }

            override fun onServicesInvalidated() {
                writeCharacteristic = null
                notifyCharacteristic = null
                cccdSubscribed = false
            }

            override fun onDeviceDisconnected() {
                handleDisconnected()
            }
        }
    }

    companion object {
        /** Client 完成 CCCD 订阅后发送的传输层控制帧（非 BtFrame，Server 消费后不交付业务层）。 */
        internal val SUBSCRIBED_CONTROL_FRAME = byteArrayOf(0xB1.toByte(), 0x42, 0x54, 0x01)
    }
}

/**
 * 本端 GATT Server：直接基于 Android [BluetoothGattServer] 提供 Write / Notify / DeviceInfo
 * 三个特征值与 BLE 广播，自行响应所有 ATT 请求（不依赖 Nordic 的 server handler 匹配）。
 *
 * 需与 [BleGattTransport] 搭配使用；双角色仲裁由 BluetoothClient 完成。
 */
class BleGattServerManager internal constructor(
    context: Context,
    private val config: BtConfig
) {

    /** Server 角色传输层回调。 */
    interface TransportCallback {
        fun onCharacteristicWrite(device: BluetoothDevice, value: ByteArray)
        fun onCccdChanged(device: BluetoothDevice, enabled: Boolean, value: ByteArray)
        fun onNotificationSent(device: BluetoothDevice, status: Int)
        fun onMtuChanged(device: BluetoothDevice, mtu: Int)
        fun onServerConnectionLost(device: BluetoothDevice)
    }

    private val appContext: Context = context.applicationContext ?: context
    private val observers = CopyOnWriteArrayList<ServerObserver>()
    private val transports = ConcurrentHashMap<String, TransportCallback>()
    private val connections = ConcurrentHashMap<String, BluetoothDevice>()
    private val mtus = ConcurrentHashMap<String, Int>()
    private val subscribed = ConcurrentHashMap<String, Boolean>()
    private val pendingNotifications = ConcurrentHashMap<String, (Int) -> Unit>()

    private val lock = Any()
    @Volatile
    private var gattServer: BluetoothGattServer? = null
    @Volatile
    private var writeCharacteristic: BluetoothGattCharacteristic? = null
    @Volatile
    private var notifyCharacteristic: BluetoothGattCharacteristic? = null
    @Volatile
    private var cccdDescriptor: BluetoothGattDescriptor? = null
    @Volatile
    private var serviceAdded = false
    @Volatile
    private var opened = false
    @Volatile
    private var advertising = false
    @Volatile
    private var lastError: String? = null

    private val connectionEvents = AtomicInteger(0)
    private val descriptorWriteRequests = AtomicInteger(0)
    private val characteristicWriteRequests = AtomicInteger(0)

    private var advertiseWaiter = BtResultWaiter<Unit>()
    private var serviceWaiter = BtResultWaiter<Unit>()

    private val gattCallback = object : BluetoothGattServerCallback() {
        override fun onServiceAdded(status: Int, service: BluetoothGattService?) {
            if (status == BluetoothGatt.GATT_SUCCESS) {
                serviceAdded = true
                BtLog.info("GATT Server 服务已添加")
                serviceWaiter.complete(BtResult.success(Unit))
            } else {
                val msg = "GATT Server addService failed, status=$status"
                lastError = msg
                BtLog.warn(msg)
                serviceWaiter.complete(BtResult.failure(BtError.InitFailed(message = msg, gattStatus = status)))
            }
        }

        override fun onConnectionStateChange(device: BluetoothDevice, status: Int, newState: Int) {
            connectionEvents.incrementAndGet()
            if (newState == BluetoothProfile.STATE_CONNECTED) {
                connections[device.address] = device
                BtLog.info("GATT Server 对端已连接: ${BtLog.redact(device.address)}")
                for (o in observers) {
                    runCatching { o.onDeviceConnectedToServer(device) }
                        .onFailure {
                            lastError = "onDeviceConnectedToServer: ${it.javaClass.simpleName}: ${it.message}"
                            BtLog.warn("ServerObserver 连接回调异常", it)
                        }
                }
            } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                connections.remove(device.address)
                subscribed.remove(device.address)
                mtus.remove(device.address)
                pendingNotifications.remove(device.address)?.invoke(BluetoothGatt.GATT_FAILURE)
                transports[device.address]?.onServerConnectionLost(device)
                BtLog.info("GATT Server 对端已断开: ${BtLog.redact(device.address)}, status=$status")
                for (o in observers) {
                    runCatching { o.onDeviceDisconnectedFromServer(device) }
                        .onFailure { BtLog.warn("ServerObserver 断开回调异常", it) }
                }
            }
        }

        override fun onCharacteristicReadRequest(
            device: BluetoothDevice,
            requestId: Int,
            offset: Int,
            characteristic: BluetoothGattCharacteristic
        ) {
            val full: ByteArray = try {
                when (characteristic.uuid) {
                    config.profile.deviceInfoCharacteristic -> config.deviceId.toByteArray(Charsets.UTF_8)
                    config.profile.notifyCharacteristic ->
                        cccdDescriptor?.value ?: BluetoothGattDescriptor.DISABLE_NOTIFICATION_VALUE
                    else -> characteristic.value ?: ByteArray(0)
                }
            } catch (t: Throwable) {
                ByteArray(0)
            }
            if (offset > full.size) {
                sendResponse(device, requestId, BluetoothGatt.GATT_INVALID_OFFSET, offset, null)
                return
            }
            val slice = if (offset == 0) full else full.copyOfRange(offset, full.size)
            sendResponse(device, requestId, BluetoothGatt.GATT_SUCCESS, offset, slice)
        }

        override fun onDescriptorReadRequest(
            device: BluetoothDevice,
            requestId: Int,
            offset: Int,
            descriptor: BluetoothGattDescriptor
        ) {
            val full: ByteArray = if (descriptor.uuid == config.profile.cccdUuid) {
                descriptor.value ?: cccdDescriptor?.value ?: BluetoothGattDescriptor.DISABLE_NOTIFICATION_VALUE
            } else {
                descriptor.value ?: ByteArray(0)
            }
            if (offset > full.size) {
                sendResponse(device, requestId, BluetoothGatt.GATT_INVALID_OFFSET, offset, null)
                return
            }
            val slice = if (offset == 0) full else full.copyOfRange(offset, full.size)
            sendResponse(device, requestId, BluetoothGatt.GATT_SUCCESS, offset, slice)
        }

        override fun onDescriptorWriteRequest(
            device: BluetoothDevice,
            requestId: Int,
            descriptor: BluetoothGattDescriptor,
            preparedWrite: Boolean,
            responseNeeded: Boolean,
            offset: Int,
            value: ByteArray?
        ) {
            descriptorWriteRequests.incrementAndGet()
            val data = value ?: ByteArray(0)
            if (responseNeeded) {
                sendResponse(device, requestId, BluetoothGatt.GATT_SUCCESS, offset, data)
            }
            if (descriptor.uuid == config.profile.cccdUuid) {
                descriptor.value = data
                cccdDescriptor?.value = data
                val enabled = data.isNotEmpty() && (data[0].toInt() and 0x03) != 0
                subscribed[device.address] = enabled
                BtLog.info("收到对端 CCCD 写入: enabled=$enabled, ${data.size}B")
                transports[device.address]?.onCccdChanged(device, enabled, data)
            }
        }

        override fun onCharacteristicWriteRequest(
            device: BluetoothDevice,
            requestId: Int,
            characteristic: BluetoothGattCharacteristic,
            preparedWrite: Boolean,
            responseNeeded: Boolean,
            offset: Int,
            value: ByteArray?
        ) {
            characteristicWriteRequests.incrementAndGet()
            val data = value ?: ByteArray(0)
            if (responseNeeded) {
                sendResponse(device, requestId, BluetoothGatt.GATT_SUCCESS, offset, data)
            }
            if (characteristic.uuid == config.profile.writeCharacteristic && data.isNotEmpty()) {
                transports[device.address]?.onCharacteristicWrite(device, data.copyOf())
            }
        }

        override fun onNotificationSent(device: BluetoothDevice, status: Int) {
            pendingNotifications.remove(device.address)?.invoke(status)
        }

        override fun onMtuChanged(device: BluetoothDevice, mtu: Int) {
            mtus[device.address] = mtu
            transports[device.address]?.onMtuChanged(device, mtu)
        }
    }

    private val advertiseCallback = object : AdvertiseCallback() {
        override fun onStartSuccess(settingsInEffect: AdvertiseSettings?) {
            BtLog.info("BLE 广播已启动, deviceId=${config.deviceId}")
            advertiseWaiter.complete(BtResult.success(Unit))
        }

        override fun onStartFailure(errorCode: Int) {
            advertising = false
            lastError = "BLE advertising failed, errorCode=$errorCode"
            BtLog.warn("BLE 广播启动失败: errorCode=$errorCode")
            advertiseWaiter.complete(
                BtResult.failure(BtError.Unsupported(message = "BLE advertising failed, errorCode=$errorCode"))
            )
        }
    }

    fun attachObserver(observer: ServerObserver) {
        if (observer !in observers) observers.add(observer)
    }

    fun detachObserver(observer: ServerObserver) {
        observers.remove(observer)
    }

    fun open(): Boolean {
        synchronized(lock) {
            if (gattServer != null && opened) return true
            val manager = appContext.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
                ?: run {
                    lastError = "BluetoothManager unavailable"
                    return false
                }
            val server = manager.openGattServer(appContext, gattCallback) ?: run {
                lastError = "openGattServer failed"
                return false
            }
            val service = buildService()
            writeCharacteristic = service.getCharacteristic(config.profile.writeCharacteristic)
            notifyCharacteristic = service.getCharacteristic(config.profile.notifyCharacteristic)
            cccdDescriptor = notifyCharacteristic?.getDescriptor(config.profile.cccdUuid)
            // 先更新本地状态再 addService：onServiceAdded 回调可能从 binder 线程先到达。
            serviceAdded = false
            serviceWaiter = BtResultWaiter()
            connections.clear()
            subscribed.clear()
            mtus.clear()
            pendingNotifications.clear()
            transports.clear()
            gattServer = server
            opened = true
            val added = try {
                server.addService(service)
            } catch (t: Throwable) {
                lastError = "addService threw: ${t.javaClass.simpleName}: ${t.message}"
                BtLog.warn("GATT Server addService 异常", t)
                false
            }
            if (!added) {
                opened = false
                gattServer = null
                runCatching { server.close() }
                if (lastError == null) lastError = "GATT Server addService returned false"
                return false
            }
            BtLog.info("GATT Server 已打开")
            return true
        }
    }

    private fun buildService(): BluetoothGattService {
        val service = BluetoothGattService(
            config.profile.serviceUuid,
            BluetoothGattService.SERVICE_TYPE_PRIMARY
        )
        val write = BluetoothGattCharacteristic(
            config.profile.writeCharacteristic,
            BluetoothGattCharacteristic.PROPERTY_WRITE or
                BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE,
            BluetoothGattCharacteristic.PERMISSION_WRITE
        )
        val notify = BluetoothGattCharacteristic(
            config.profile.notifyCharacteristic,
            BluetoothGattCharacteristic.PROPERTY_NOTIFY,
            BluetoothGattCharacteristic.PERMISSION_READ
        )
        val cccd = BluetoothGattDescriptor(
            config.profile.cccdUuid,
            BluetoothGattDescriptor.PERMISSION_READ or BluetoothGattDescriptor.PERMISSION_WRITE
        )
        cccd.value = BluetoothGattDescriptor.DISABLE_NOTIFICATION_VALUE
        notify.addDescriptor(cccd)
        service.addCharacteristic(write)
        service.addCharacteristic(notify)
        config.profile.deviceInfoCharacteristic?.let { uuid ->
            val info = BluetoothGattCharacteristic(
                uuid,
                BluetoothGattCharacteristic.PROPERTY_READ,
                BluetoothGattCharacteristic.PERMISSION_READ
            )
            info.value = config.deviceId.toByteArray(Charsets.UTF_8)
            service.addCharacteristic(info)
        }
        return service
    }

    /** 登记某地址的 Server 传输回调；若连接/订阅已发生则立即回放当前状态。 */
    fun registerTransport(address: String, callback: TransportCallback) {
        transports[address] = callback
        connections[address]?.let { device ->
            callback.onMtuChanged(device, mtus[address] ?: 23)
            if (subscribed[address] == true) {
                callback.onCccdChanged(
                    device,
                    true,
                    cccdDescriptor?.value ?: BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
                )
            }
        }
    }

    fun unregisterTransport(address: String, callback: TransportCallback) {
        transports.remove(address, callback)
    }

    fun isConnected(address: String): Boolean = connections.containsKey(address)

    fun isSubscribed(address: String): Boolean = subscribed[address] == true

    fun mtuFor(address: String): Int = mtus[address] ?: 23

    /** 主动断开某个已接入的 GATT 客户端（用于超过最大连接数时拒绝接入）。 */
    fun disconnect(address: String) {
        val device = connections[address] ?: return
        try {
            gattServer?.cancelConnection(device)
        } catch (t: Throwable) {
            lastError = "cancelConnection: ${t.javaClass.simpleName}: ${t.message}"
            BtLog.warn("GATT Server 断开连接失败", t)
        }
    }

    /** 向指定设备发送 Notification（经原生 BluetoothGattServer，API 33+ 传值版本）。 */
    fun sendNotification(
        address: String,
        bytes: ByteArray,
        onDone: () -> Unit,
        onFail: (Int) -> Unit
    ) {
        val server = gattServer
        val device = connections[address]
        val characteristic = notifyCharacteristic
        if (server == null || device == null || characteristic == null) {
            onFail(-1)
            return
        }
        val callback: (Int) -> Unit = { status ->
            if (status == BluetoothGatt.GATT_SUCCESS) onDone() else onFail(status)
        }
        pendingNotifications[address] = callback
        val ok = try {
            if (Build.VERSION.SDK_INT >= 33) {
                server.notifyCharacteristicChanged(device, characteristic, false, bytes) == 0
            } else {
                characteristic.value = bytes
                @Suppress("DEPRECATION")
                server.notifyCharacteristicChanged(device, characteristic, false)
            }
        } catch (t: Throwable) {
            lastError = "notifyCharacteristicChanged: ${t.javaClass.simpleName}: ${t.message}"
            BtLog.warn("发送 Notification 异常", t)
            false
        }
        if (!ok) {
            pendingNotifications.remove(address, callback)
            onFail(-1)
        }
    }

    private fun sendResponse(
        device: BluetoothDevice,
        requestId: Int,
        status: Int,
        offset: Int,
        value: ByteArray?
    ) {
        try {
            gattServer?.sendResponse(device, requestId, status, offset, value)
        } catch (t: Throwable) {
            lastError = "sendResponse: ${t.javaClass.simpleName}: ${t.message}"
            BtLog.warn("GATT Server sendResponse 异常", t)
        }
    }

    fun startAdvertising(): BtResult<Unit> {
        if (gattServer == null) return BtResult.failure(BtError.Unsupported(message = "GATT server not open"))
        if (!serviceAdded) {
            val ready = serviceWaiter.awaitResult(1_500L)
            if (ready.isFailure) {
                BtLog.warn("等待 GATT 服务添加超时/失败: ${ready.error}")
                return ready
            }
        }
        val advertiser = BtPermissions.adapter(
            config.context ?: return BtResult.failure(BtError.Unsupported(message = "Context required"))
        )?.bluetoothLeAdvertiser
            ?: return BtResult.failure(BtError.Unsupported(message = "BluetoothLeAdvertiser unavailable"))
        if (advertising) return BtResult.success(Unit)
        return try {
            val settings = AdvertiseSettings.Builder()
                .setAdvertiseMode(AdvertiseSettings.ADVERTISE_MODE_LOW_LATENCY)
                .setConnectable(true)
                .setTimeout(0)
                .build()
            // 128-bit Service UUID 已占 18B，广播总长上限 31B：
            // manufacturerData = [appId:2][shortDeviceId:3]，共 5B + 头部 4B，留足余量。
            val data = AdvertiseData.Builder()
                .setIncludeDeviceName(false)
                .addServiceUuid(ParcelUuid(config.profile.serviceUuid))
                .addManufacturerData(MANUFACTURER_ID, advertiseManufacturerData(config.deviceId))
                .build()
            advertiseWaiter = BtResultWaiter()
            advertising = true
            advertiser.startAdvertising(settings, data, advertiseCallback)
            val result = advertiseWaiter.awaitResult(1_500L)
            if (result.isFailure) advertising = false
            result
        } catch (t: Throwable) {
            advertising = false
            BtResult.failure(BtError.Unsupported(message = "Start advertising failed: ${t.message}"))
        }
    }

    fun stopAdvertising() {
        if (!advertising) return
        advertising = false
        try {
            BtPermissions.adapter(config.context ?: return)?.bluetoothLeAdvertiser
                ?.stopAdvertising(advertiseCallback)
        } catch (t: Throwable) {
            BtLog.warn("停止 BLE 广播失败（已忽略）", t)
        }
    }

    fun close() {
        synchronized(lock) {
            if (!opened) return
            opened = false
            serviceAdded = false
            connections.clear()
            subscribed.clear()
            mtus.clear()
            pendingNotifications.clear()
            transports.clear()
            runCatching { gattServer?.close() }.onFailure { BtLog.warn("关闭 GATT Server 失败（已忽略）", it) }
            gattServer = null
        }
    }

    fun shutdown() {
        stopAdvertising()
        close()
    }

    fun stats(): BtServerStats = BtServerStats(
        open = opened,
        serviceAdded = serviceAdded,
        advertising = advertising,
        connectionEvents = connectionEvents.get(),
        connectedCount = connections.size,
        descriptorWriteRequests = descriptorWriteRequests.get(),
        characteristicWriteRequests = characteristicWriteRequests.get(),
        lastError = lastError
    )

    companion object {
        /** BLE Manufacturer Specific Data 的 16-bit 标识（Bluetooth SIG 测试/自定义用途）。 */
        const val MANUFACTURER_ID = 0xFFFF

        /** manufacturerData 中的 App 标识，用于扫描时快速过滤同 App 设备。 */
        const val DEFAULT_APP_ID = 0x5041 // "PA"
        const val SHORT_ID_BYTES = 3

        /** 由 deviceId 确定性派生 24-bit 短 ID（广播与仲裁共用）。 */
        fun shortIdBytes(deviceId: String): ByteArray {
            val uuid = runCatching { UUID.fromString(deviceId) }.getOrNull()
            val msb = uuid?.mostSignificantBits ?: deviceId.hashCode().toLong() shl 32
            return byteArrayOf(
                (msb shr 40).toByte(),
                (msb shr 32).toByte(),
                (msb shr 24).toByte()
            )
        }

        fun shortIdHex(deviceId: String): String = shortIdBytes(deviceId).joinToString("") {
            "%02X".format(it.toInt() and 0xFF)
        }

        /** 广播载荷：[appId:2][shortDeviceId:3]，与 BtScanner.parse 的解析约定一致。 */
        @JvmStatic
        fun advertiseManufacturerData(deviceId: String): ByteArray =
            byteArrayOf(
                (DEFAULT_APP_ID ushr 8).toByte(),
                DEFAULT_APP_ID.toByte()
            ) + shortIdBytes(deviceId)

        fun randomServiceUuid(): UUID = UUID.randomUUID()
    }
}
