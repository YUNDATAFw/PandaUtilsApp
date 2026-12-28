package cn.panda.utils.library.BluetoothUtils.client

import android.bluetooth.BluetoothDevice
import android.content.Context
import cn.panda.utils.library.BluetoothUtils.callback.BtCallback
import cn.panda.utils.library.BluetoothUtils.callback.BtResultWaiter
import cn.panda.utils.library.BluetoothUtils.log.BtLog
import cn.panda.utils.library.BluetoothUtils.interceptor.BtAuthHandshake
import cn.panda.utils.library.BluetoothUtils.model.AuthMode
import cn.panda.utils.library.BluetoothUtils.model.BtDiagnostics
import cn.panda.utils.library.BluetoothUtils.model.BtError
import cn.panda.utils.library.BluetoothUtils.model.BtResult
import cn.panda.utils.library.BluetoothUtils.model.BtRole
import cn.panda.utils.library.BluetoothUtils.model.LinkState
import cn.panda.utils.library.BluetoothUtils.permission.BtPermissions
import cn.panda.utils.library.BluetoothUtils.scan.BtDevice
import cn.panda.utils.library.BluetoothUtils.scan.BtScanner
import cn.panda.utils.library.BluetoothUtils.scan.ScanFilter
import cn.panda.utils.library.BluetoothUtils.transport.BleGattServerManager
import cn.panda.utils.library.BluetoothUtils.transport.BleGattTransport
import cn.panda.utils.library.BluetoothUtils.transport.BtServerStats
import cn.panda.utils.library.BluetoothUtils.transport.BtTransport
import no.nordicsemi.android.ble.observer.ServerObserver
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 蓝牙组件总入口，风格对齐 `HttpClient.create(context) { Builder }` + 幂等 `close()`。
 *
 * 双角色：每台设备都会 `startServer()` 广播 GATT Server，同时可用 `scanner()` 发现对端；
 * 确定性仲裁（deviceId 短 ID 小者只广播、大者只发起）去重后通过 [awaitLink] 取得唯一 [BtLink]，
 * 调用方无需区分 Client / Server。
 */
class BluetoothClient internal constructor(
    val config: BtConfig
) : AutoCloseable {

    private val closed = AtomicBoolean(false)
    private val serverStarted = AtomicBoolean(false)
    private val links = ConcurrentHashMap<String, BtLink>()
    private val pending = ConcurrentHashMap<String, BtTransport>()
    private val knownDevices = ConcurrentHashMap<String, BtDevice>()
    private val scanners = CopyOnWriteArrayList<BtScanner>()
    private val linkWaiter = BtResultWaiter<BtLink>()
    private val authExecutor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "bt-auth").apply { isDaemon = true }
    }
    @Volatile
    private var serverManager: BleGattServerManager? = null

    val deviceId: String get() = config.deviceId
    val isClosed: Boolean get() = closed.get()
    val isServerStarted: Boolean get() = serverStarted.get()
    val activeLinks: List<BtLink> get() = links.values.toList()

    /** 启动 GATT Server 并广播（同 App 双端均调用）。 */
    fun startServer(): BtResult<Unit> {
        if (closed.get()) return BtResult.failure(BtError.Closed())
        val ctx = config.context ?: return BtResult.failure(BtError.Unsupported(message = "Context required"))
        val check = BtPermissions.check(ctx)
        if (check.isFailure) return check
        if (serverStarted.get()) return BtResult.success(Unit)

        val manager = serverManager ?: BleGattServerManager(ctx, config).also { serverManager = it }
        manager.attachObserver(object : ServerObserver {
            override fun onServerReady() {}
            override fun onDeviceConnectedToServer(dev: BluetoothDevice) = onIncomingServerConnection(dev)
            override fun onDeviceDisconnectedFromServer(dev: BluetoothDevice) {}
        })
        if (!manager.open()) {
            return BtResult.failure(BtError.Unsupported(message = "GATT Server open failed"))
        }
        val adv = manager.startAdvertising()
        if (adv.isFailure) {
            manager.close()
            return adv
        }
        serverStarted.set(true)
        BtLog.info("GATT Server 已启动, deviceId=$deviceId, shortId=${BleGattServerManager.shortIdHex(deviceId)}")
        return adv
    }

    fun stopServer() {
        if (!serverStarted.compareAndSet(true, false)) return
        val manager = serverManager
        manager?.shutdown()
        // Server 角色链路依赖本端 GATT Server，停止广播时一并释放。
        for ((address, transport) in pending) {
            if (transport.role == BtRole.SERVER) {
                transport.close()
                pending.remove(address, transport)
            }
        }
        BtLog.info("GATT Server 已停止")
    }

    fun scanner(
        filter: ScanFilter = ScanFilter(),
        serviceUuid: java.util.UUID? = config.profile.serviceUuid
    ): BtScanner {
        val effective = if (filter.serviceUuid == null && serviceUuid != null) {
            filter.copy(serviceUuid = serviceUuid)
        } else {
            filter
        }
        val effectiveAppId = if (effective.appId == null) BleGattServerManager.DEFAULT_APP_ID else effective.appId
        val scanner = BtScanner(config, effective.copy(appId = effectiveAppId))
        scanner.onPeerDiscovered = { device -> onPeerDiscovered(device) }
        scanners.add(scanner)
        return scanner
    }

    /** 显式重连：清理失败链路并按仲裁对已知设备重新发起连接。 */
    fun reconnect(): BtResult<Unit> {
        if (closed.get()) return BtResult.failure(BtError.Closed())
        for ((address, link) in links) {
            if (link.currentState is LinkState.Failed || link.isClosed) {
                links.remove(address, link)
                pending.remove(address)
                link.close()
            }
        }
        startServer()
        for (device in knownDevices.values) onPeerDiscovered(device)
        return BtResult.success(Unit)
    }

    /** 等待仲裁去重后的唯一可用链路。 */
    fun awaitLink(timeoutMs: Long = BtTransport.DEFAULT_READY_TIMEOUT_MS): BtResult<BtLink> {
        if (closed.get()) return BtResult.failure(BtError.Closed())
        links.values.firstOrNull { it.isReady }?.let { return BtResult.success(it) }
        return linkWaiter.awaitResult(timeoutMs)
    }

    /** 由传输层在 CCCD 订阅完成、链路 Ready 后注册。 */
    internal fun attachLink(transport: BtTransport): BtLink {
        if (closed.get()) throw BtError.Closed()
        val key = transport.peerAddress ?: transport.toString()
        links[key]?.let { existing ->
            if (existing.isClosed || existing.currentState is LinkState.Failed) {
                links.remove(key, existing)
            } else {
                return existing
            }
        }
        val link = BtLink(transport, config)
        links[key] = link
        link.addCallback(object : BtCallback {
            override fun onStateChanged(state: LinkState) {
                if (state.isReady) {
                    // 确定性仲裁 + 去重后保留唯一链路。
                    val current = links[key]
                    if (current === link) linkWaiter.complete(BtResult.success(link))
                } else if (state is LinkState.Failed || state is LinkState.Closed) {
                    // 终态失败立即唤醒 awaitLink，避免一直等到超时且看不到真实错误。
                    if (links.values.none { it.isReady }) {
                        val error = (state as? LinkState.Failed)?.error ?: BtError.Closed()
                        linkWaiter.complete(BtResult.failure(error))
                    }
                }
            }
        })
        return link
    }

    /** Server 角色：对端按仲裁发起连接并接入本端 GATT Server。 */
    private fun onIncomingServerConnection(device: BluetoothDevice) {
        if (closed.get() || !serverStarted.get()) return
        val ctx = config.context ?: return
        val address = device.address
        val existing = pending[address]
        if (existing is BleGattTransport && existing.role == BtRole.SERVER) {
            // 对端重连时复用原 Server 传输对象，仅重新挂接回调。
            existing.onServerReconnected()
            return
        }
        // Android 在本端作为 GATT Client 连上对端时，也会对本端 BluetoothGattServer
        // 回调 onConnectionStateChange(CONNECTED)（同一 ACL 产生的伪 Server 连接）。
        // 若本端正持有/已建立到该地址的 Client 链路，必须忽略该回调，否则会误关
        // 正在建立的 Client 并创建一条永远等不到认证的幽灵 Server 链路。
        if (existing != null && existing.role == BtRole.CLIENT) {
            BtLog.info("忽略本端 Client 连接产生的伪 GATT Server 连接回调: ${BtLog.redact(address)}")
            return
        }
        val existingLink = links[address]
        if (existingLink != null && existingLink.localRole == BtRole.CLIENT) {
            BtLog.info("已存在 Client 链路，忽略重复 Server 接入: ${BtLog.redact(address)}")
            return
        }
        if (existing != null || existingLink != null) {
            BtLog.info("已有 Server 链路/传输，忽略重复接入: ${BtLog.redact(address)}")
            return
        }
        val transport = BleGattTransport(ctx, config, BtRole.SERVER, device, serverManager)
        registerTransport(transport, address)
    }

    /** Client 角色：扫描发现对端，仅当本地短 ID 较大时发起连接。 */
    private fun onPeerDiscovered(device: BtDevice) {
        if (closed.get()) return
        val address = device.address
        knownDevices[address] = device
        if (links.containsKey(address) || pending.containsKey(address)) return
        if (!shouldInitiate(device)) return
        val ctx = config.context ?: return
        val nativeDevice = BtPermissions.adapter(ctx)?.getRemoteDevice(address) ?: return
        val transport = BleGattTransport(ctx, config, BtRole.CLIENT, nativeDevice)
        registerTransport(transport, address)
    }

    /**
     * 确定性仲裁：deviceId 派生的 24-bit 短 ID 小者只广播，大者只发起。
     * 广播未携带短 ID 时退回本机蓝牙地址比较；仍不可得则由较大者发起并依赖链路去重。
     */
    internal fun shouldInitiate(device: BtDevice): Boolean =
        shouldInitiateAddress(device.address, device.shortDeviceId)

    private fun shouldInitiateAddress(address: String, remoteShortId: String? = null): Boolean {
        val short = remoteShortId ?: knownDevices[address]?.shortDeviceId
        val localShortId = BleGattServerManager.shortIdHex(config.deviceId)
        if (short != null && short.length == 6) {
            return localShortId.compareTo(short.uppercase(), ignoreCase = true) > 0
        }
        val localAddress = config.context?.let { BtPermissions.adapter(it)?.address }
        if (localAddress != null && localAddress != "02:00:00:00:00:00") {
            return localAddress.compareTo(address, ignoreCase = true) > 0
        }
        return true
    }

    private fun registerTransport(transport: BtTransport, address: String) {
        if (pending.putIfAbsent(address, transport) != null) return
        val link = attachLink(transport)
        val useAuth = config.authMode == AuthMode.PIN || config.authMode == AuthMode.PRE_SHARED_KEY
        if (useAuth) link.requireAuthentication()
        link.addCallback(object : BtCallback {
            override fun onStateChanged(state: LinkState) {
                when (state) {
                    is LinkState.Ready -> {
                        // Server 角色保留传输对象：断线后对端重连会复用同一 transport 重新挂接回调。
                        if (transport.role == BtRole.CLIENT) pending.remove(address, transport)
                    }
                    is LinkState.Authenticating -> if (useAuth && !closed.get()) {
                        try {
                            authExecutor.execute {
                                try {
                                    val secret = config.authSecret ?: ""
                                    val result = BtAuthHandshake(
                                        link = link,
                                        config = config,
                                        secret = secret,
                                        initiator = transport.role == BtRole.CLIENT
                                    ).execute()
                                    if (result.isFailure) {
                                        pending.remove(address, transport)
                                        links.remove(address, link)
                                    }
                                } catch (t: Throwable) {
                                    BtLog.warn("认证握手异常（已隔离）", t)
                                    pending.remove(address, transport)
                                    links.remove(address, link)
                                }
                            }
                        } catch (t: Throwable) {
                            BtLog.warn("认证调度失败", t)
                        }
                    }
                    is LinkState.Disconnected -> {
                        // Server 角色保留传输对象等待对端重连；Client 角色释放后由重连逻辑重建。
                        if (transport.role == BtRole.CLIENT) pending.remove(address, transport)
                    }
                    is LinkState.Failed,
                    is LinkState.Closed -> {
                        pending.remove(address, transport)
                        links.remove(address, link)
                    }
                    else -> Unit
                }
            }
        })
        transport.start()
    }

    /** 本端 GATT Server 调试统计（联调 JSON 使用）。 */
    fun serverStats(): BtServerStats = serverManager?.stats() ?: BtServerStats()

    fun diagnostics(): BtDiagnostics {
        val ready = links.values.firstOrNull { it.isReady }
        val base = ready?.diagnostics()
            ?: BtDiagnostics(state = LinkState.Idle)
        return base.copy(
            deviceId = deviceId,
            queueDepth = links.values.sumOf { it.diagnostics().queueDepth },
            failureCount = links.values.sumOf { it.diagnostics().failureCount },
            lastError = links.values.mapNotNull { it.diagnostics().lastError }.lastOrNull()
        )
    }

    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        stopServer()
        authExecutor.shutdownNow()
        for (scanner in scanners) scanner.close()
        scanners.clear()
        for (transport in pending.values) transport.close()
        pending.clear()
        for (link in links.values) link.close()
        links.clear()
        linkWaiter.complete(BtResult.failure(BtError.Closed()))
        BtLog.info("BluetoothClient 已关闭")
    }

    companion object {
        /** Application.onCreate() 中调用一次，传入 applicationContext。 */
        @JvmStatic
        @JvmOverloads
        fun create(context: Context, block: BtConfig.Builder.() -> Unit = {}): BluetoothClient {
            val appContext = context.applicationContext
            return BluetoothClient(BtConfig.Builder(appContext).apply(block).build())
        }
    }
}

/** Kotlin DSL：`BluetoothClient.create(context) { requestMtu(517) }` 的等价配置入口。 */
fun createBluetoothClient(context: Context, block: BtConfig.Builder.() -> Unit): BluetoothClient =
    BluetoothClient.create(context, block)
