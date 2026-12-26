@file:Suppress("DEPRECATION", "OVERRIDE_DEPRECATION")

package cn.panda.utils.library.BluetoothUtils.transport

import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattServer
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothGattService
import android.bluetooth.le.AdvertiseCallback
import android.bluetooth.le.AdvertiseData
import android.bluetooth.le.AdvertiseSettings
import android.content.Context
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
import no.nordicsemi.android.ble.BleServerManager
import no.nordicsemi.android.ble.Request
import no.nordicsemi.android.ble.observer.ServerObserver
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/**
 * 基于 Nordic Android-BLE-Library 2.11.0 的双向 GATT 传输实现。
 *
 * 角色方向（对上层 BtLink 透明）：
 * - [BtRole.CLIENT]：写 Write Characteristic，收 Notify Characteristic，主动写 CCCD 订阅；
 * - [BtRole.SERVER]：收对端对 Write Characteristic 的写，向 Notify Characteristic 发 Notification；
 *   CCCD 订阅由对端 Client 写入，本端在收到 CCCD 订阅后才进入 Ready。
 *
 * 所有帧写经单一 [GattQueue] 串行（Nordic 自身亦维护 GATT 请求队列）；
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
    private val readyWaiter = BtResultWaiter<Unit>()
    private val closed = AtomicBoolean(false)
    private val manager = ClientManager(context, handler)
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
    override val isReady: Boolean get() = !closed.get() && state is LinkState.Ready && manager.isReady

    private val serverObserver = object : ServerObserver {
        override fun onServerReady() {}
        override fun onDeviceConnectedToServer(dev: BluetoothDevice) {
            if (dev.address == device.address) attachToServerConnection()
        }

        override fun onDeviceDisconnectedFromServer(dev: BluetoothDevice) {
            if (dev.address == device.address) handleDisconnected()
        }
    }

    init {
        serverManager?.attachObserver(serverObserver)
    }

    override fun setListener(listener: BtTransport.Listener) {
        this.listener = listener
    }

    override fun start() {
        if (closed.get() || state != LinkState.Idle) return
        explicitDisconnect.set(false)
        updateState(LinkState.Connecting)
        when (role) {
            BtRole.CLIENT -> manager.connect(device)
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
            BtRole.SERVER -> {
                // 由 ServerObserver 回调创建时，对端已连上，直接附着 Nordic 连接。
                BtLog.info("对端已接入 GATT Server: ${BtLog.redact(device.address)}")
                attachToServerConnection()
            }
        }
    }

    /** Server 角色：对端已连上本端 GATT Server，附着 ClientManager 以复用 Nordic 请求队列。 */
    private fun attachToServerConnection() {
        if (closed.get() || state is LinkState.Ready) return
        try {
            manager.attachClientConnection(device)
        } catch (t: Throwable) {
            failConnect(BtError.ConnectionFailed("Attach server connection failed: ${t.message}", cause = t))
        }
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
            manager.performWrite(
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
        manager.disconnect().enqueue()
        handleDisconnected()
    }

    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        serverManager?.detachObserver(serverObserver)
        queue.close()
        reconnectExecutor.shutdownNow()
        initExecutor.shutdownNow()
        manager.close()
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
        if (cccdSubscribed) return
        cccdSubscribed = true
        reconnectAttempts.set(0)
        updateState(LinkState.Ready)
    }

    private fun handleDisconnected() {
        if (closed.get()) return
        queue.cancelAll(BtError.InvalidState("BLE link disconnected"))
        cccdSubscribed = false
        val attempt = reconnectAttempts.getAndIncrement()
        val backoff = config.retryPolicy.backoffMs(attempt + 1)
        synchronized(this) {
            if (state.isTerminal || state is LinkState.Disconnected) return
            state = LinkState.Disconnected(backoffMs = backoff)
        }
        listener?.onStateChanged(state)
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

    /** Nordic BleManager 子类：所有 protected GATT API 在此封装。 */
    @Suppress("DEPRECATION")
    private inner class ClientManager(
        ctx: Context,
        h: Handler
    ) : BleManager(ctx, h) {

        @Volatile
        private var writeCharacteristic: BluetoothGattCharacteristic? = null

        @Volatile
        private var notifyCharacteristic: BluetoothGattCharacteristic? = null

        init {
            serverManager?.let { useServer(it) }
        }

        override fun isRequiredServiceSupported(gatt: BluetoothGatt): Boolean {
            val service: BluetoothGattService = gatt.getService(config.profile.serviceUuid) ?: return false
            writeCharacteristic = service.getCharacteristic(config.profile.writeCharacteristic)
            notifyCharacteristic = service.getCharacteristic(config.profile.notifyCharacteristic)
            return writeCharacteristic != null && notifyCharacteristic != null
        }

        override fun getGattCallback(): BleManagerGattCallback = GattCallback()

        /** 写帧：Client 写 Write 特征值；Server 向 Notify 特征值发 Notification。 */
        fun performWrite(
            bytes: ByteArray,
            timeoutMs: Long,
            onDone: () -> Unit,
            onFail: (Int) -> Unit
        ) {
            val req = when (role) {
                BtRole.CLIENT -> {
                    val ch = writeCharacteristic
                    if (ch == null) {
                        onFail(-1)
                        return
                    }
                    writeCharacteristic(ch, bytes, BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT)
                }
                BtRole.SERVER -> {
                    val ch = notifyCharacteristic
                    if (ch == null) {
                        onFail(-1)
                        return
                    }
                    sendNotification(ch, bytes)
                }
            }
            req.timeout(timeoutMs)
                .done { onDone() }
                .fail { _, status -> onFail(status) }
                .enqueue()
        }

        @Suppress("DEPRECATION")
        private inner class GattCallback : BleManagerGattCallback() {

            override fun isRequiredServiceSupported(gatt: BluetoothGatt): Boolean =
                this@ClientManager.isRequiredServiceSupported(gatt)

            /**
             * Server 角色由 Nordic `attachClientConnection()` 调用 `onServerReady(server)` 初始化，
             * 不会走 `initGatt()`（后者只在 Client 服务发现完成后触发）。
             * 此处的特征值实例与 `BluetoothGattServerCallback` 回调中的实例保持一致，
             * 因此 Nordic 按对象标识索引的 `setWriteCallback` 才能命中。
             */
            override fun onServerReady(server: BluetoothGattServer) {
                if (role != BtRole.SERVER) return
                val service = server.getService(config.profile.serviceUuid) ?: run {
                    BtLog.warn("GATT Server 未找到服务 ${config.profile.serviceUuid}")
                    return
                }
                val write = service.getCharacteristic(config.profile.writeCharacteristic)
                val notify = service.getCharacteristic(config.profile.notifyCharacteristic)
                writeCharacteristic = write
                notifyCharacteristic = notify
                if (notify != null) {
                    notify.getDescriptor(config.profile.cccdUuid)?.let { cccd ->
                        setWriteCallback(cccd).with { _, data ->
                            val value = data.value
                            if (value != null &&
                                (value.contentEquals(BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE) ||
                                    value.contentEquals(BluetoothGattDescriptor.ENABLE_INDICATION_VALUE))
                            ) {
                                BtLog.info("对端已订阅 CCCD")
                                markCccdSubscribed()
                            }
                        }
                    }
                }
                if (write != null) {
                    setWriteCallback(write).with { _, data ->
                        data.value?.let { onIncomingFrame(it) }
                    }
                }
                BtLog.info("GATT Server 写/订阅回调已注册")
            }

            override fun initGatt(gatt: BluetoothGatt): java.util.Deque<Request> {
                if (role == BtRole.CLIENT) {
                    notifyCharacteristic?.let { notify ->
                        setNotificationCallback(notify).with { _, data ->
                            data.value?.let { onIncomingFrame(it) }
                        }
                    }
                }
                return java.util.ArrayDeque()
            }

            override fun onDeviceReady() {
                updateState(LinkState.Initializing)
                if (role == BtRole.CLIENT) {
                    initExecutor.execute { initializeClientLink() }
                } else {
                    BtLog.info("GATT Server 链路已就绪，等待对端订阅 CCCD")
                }
            }

            /** Client 角色三步初始化：MTU → CCCD 订阅 →（可选）Device Info。 */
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
                    fun startMtuAndCccd() {
                        beginAtomicRequestQueue()
                            .add(requestMtu(config.requestMtu))
                            .add(enableNotifications(notify).timeout(config.ackTimeoutMs))
                            .done {
                                val negotiated = getMtu()
                                if (negotiated > currentMtu) {
                                    currentMtu = negotiated
                                    listener?.onMtuChanged(negotiated)
                                }
                                // CCCD 订阅完成后通知对端：避免 Server 端 CCCD 回调因特征实例不匹配而漏判。
                                manager.performWrite(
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
                            .fail { _, status ->
                                val isAuthStatus = status == 8 || status == 137 || status == 134
                                op.fail(
                                    if (isAuthStatus) {
                                        BtError.AuthFailed(message = "Bond / auth required, status=$status")
                                    } else {
                                        BtError.InitFailed(
                                            message = "MTU / CCCD init failed, status=$status",
                                            gattStatus = status
                                        )
                                    }
                                )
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
 * 本端 GATT Server：提供 Write / Notify / DeviceInfo 三个特征值，并负责 BLE 广播。
 *
 * 需与 [BleGattTransport] 搭配使用；双角色仲裁由 BluetoothClient 完成。
 */
class BleGattServerManager internal constructor(
    context: Context,
    private val config: BtConfig
) : BleServerManager(context) {

    private val observers = CopyOnWriteArrayList<ServerObserver>()
    private var advertising = false
    private var advertiseWaiter = BtResultWaiter<Unit>()

    init {
        super.setServerObserver(object : ServerObserver {
            override fun onServerReady() {
                for (o in observers) runCatching { o.onServerReady() }
            }

            override fun onDeviceConnectedToServer(dev: BluetoothDevice) {
                for (o in observers) runCatching { o.onDeviceConnectedToServer(dev) }
            }

            override fun onDeviceDisconnectedFromServer(dev: BluetoothDevice) {
                for (o in observers) runCatching { o.onDeviceDisconnectedFromServer(dev) }
            }
        })
    }

    private val advertiseCallback = object : AdvertiseCallback() {
        override fun onStartSuccess(settingsInEffect: AdvertiseSettings?) {
            BtLog.info("BLE 广播已启动, deviceId=${config.deviceId}")
            advertiseWaiter.complete(BtResult.success(Unit))
        }

        override fun onStartFailure(errorCode: Int) {
            advertising = false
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

    override fun initializeServer(): List<BluetoothGattService> {
        val write = characteristic(
            config.profile.writeCharacteristic,
            BluetoothGattCharacteristic.PROPERTY_WRITE or BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE,
            BluetoothGattCharacteristic.PERMISSION_WRITE
        )
        val notify = characteristic(
            config.profile.notifyCharacteristic,
            BluetoothGattCharacteristic.PROPERTY_NOTIFY,
            BluetoothGattCharacteristic.PERMISSION_READ,
            cccd()
        )
        val characteristics = mutableListOf(write, notify)
        config.profile.deviceInfoCharacteristic?.let { uuid ->
            characteristics.add(
                characteristic(
                    uuid,
                    BluetoothGattCharacteristic.PROPERTY_READ,
                    BluetoothGattCharacteristic.PERMISSION_READ,
                    config.deviceId.toByteArray(Charsets.UTF_8)
                )
            )
        }
        return listOf(service(config.profile.serviceUuid, *characteristics.toTypedArray()))
    }

    fun startAdvertising(): BtResult<Unit> {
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
            advertiser.startAdvertising(settings, data, advertiseCallback)
            advertising = true
            advertiseWaiter.awaitResult(1_500L)
        } catch (t: Throwable) {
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

    fun shutdown() {
        stopAdvertising()
        close()
    }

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
        fun advertiseManufacturerData(deviceId: String): ByteArray =
            byteArrayOf(
                (DEFAULT_APP_ID ushr 8).toByte(),
                DEFAULT_APP_ID.toByte()
            ) + shortIdBytes(deviceId)

        fun randomServiceUuid(): UUID = UUID.randomUUID()
    }
}
