package cn.panda.utils.library.BluetoothUtils.client

import cn.panda.utils.library.BluetoothUtils.callback.BtCallback
import cn.panda.utils.library.BluetoothUtils.callback.BtCallbackEngine
import cn.panda.utils.library.BluetoothUtils.callback.BtMessage
import cn.panda.utils.library.BluetoothUtils.callback.BtResultWaiter
import cn.panda.utils.library.BluetoothUtils.interceptor.BtCryptoInterceptor
import cn.panda.utils.library.BluetoothUtils.interceptor.BtInterceptor
import cn.panda.utils.library.BluetoothUtils.log.BtLog
import cn.panda.utils.library.BluetoothUtils.message.BtFrame
import cn.panda.utils.library.BluetoothUtils.message.MessageFramer
import cn.panda.utils.library.BluetoothUtils.message.ReassembleResult
import cn.panda.utils.library.BluetoothUtils.message.Reassembler
import cn.panda.utils.library.BluetoothUtils.message.SendTicket
import cn.panda.utils.library.BluetoothUtils.model.BtDiagnostics
import cn.panda.utils.library.BluetoothUtils.model.BtError
import cn.panda.utils.library.BluetoothUtils.model.BtResult
import cn.panda.utils.library.BluetoothUtils.model.BtRole
import cn.panda.utils.library.BluetoothUtils.model.BtStage
import cn.panda.utils.library.BluetoothUtils.model.LinkState
import cn.panda.utils.library.BluetoothUtils.payload.BtBody
import cn.panda.utils.library.BluetoothUtils.payload.BtContentType
import cn.panda.utils.library.BluetoothUtils.payload.BtHeaderCodec
import cn.panda.utils.library.BluetoothUtils.payload.BtHeaderMeta
import cn.panda.utils.library.BluetoothUtils.payload.BtIncomingFileHandler
import cn.panda.utils.library.BluetoothUtils.payload.BtSendRequest
import cn.panda.utils.library.BluetoothUtils.payload.BtTransfer
import cn.panda.utils.library.BluetoothUtils.payload.CompressMode
import cn.panda.utils.library.HttpUtils.response.ProgressListener
import android.net.Uri
import cn.panda.utils.library.BluetoothUtils.payload.CompressorAdapter
import cn.panda.utils.library.BluetoothUtils.transport.BtTransport
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/**
 * 双角色链路的统一业务入口：对调用方隐藏 Client / Server 方向差异。
 *
 * 职责：
 * - 编码 → 压缩 → 拦截器 → Header → 分帧 → [BtTransport.write]；
 * - 接收帧 → CRC → 重组 → 拦截器 → 解压 → [BtCallbackEngine] 串行回调；
 * - ACK/NACK、msgId 去重、请求-应答等待者、取消与关闭资源总出口。
 *
 * 线程约定：[BtCallbackEngine] 保证用户回调串行、非递归、一次终态、异常隔离；
 * 同一连接的写操作由 [writeLock] + 底层 GattQueue 串行化。
 */
class BtLink internal constructor(
    private val transport: BtTransport,
    private val config: BtConfig
) {

    @Volatile
    private var state: LinkState = LinkState.Idle

    /** 对端设备 ID（认证握手阶段交换）。 */
    @Volatile
    var peerDeviceId: String? = null
        private set

    @Volatile
    private var authRequired: Boolean = false

    @Volatile
    private var authenticated: Boolean = false

    @Volatile
    private var authInterceptor: BtInterceptor? = null

    private val transferSession = BtTransferSession(this, config)

    private val closed = AtomicBoolean(false)
    private val callbacks = CopyOnWriteArrayList<BtCallback>()

    /** 认证握手专用回调：认证控制帧只交给握手处理，不进入业务回调。 */
    @Volatile
    private var authMessageHandler: ((BtMessage) -> Unit)? = null

    // 回调必须离开传输层线程：BLE/Nordic 回调可能跑在主线程，若用户在 onMessage 里同步 reply/send，
    // 会在 GattQueue.awaitResult() 上阻塞主线程并卡死 Nordic 回调链路（ANR）。
    private val callbackExecutor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "bt-callback-${transport.peerAddress ?: "link"}").apply { isDaemon = true }
    }
    // 传输层回调（Android BLE/Nordic/GATT Server）可能跑在主线程；ACK/PING/文件 ACK 等
    // 帧处理需要同步写 BLE 并等待 onNotificationSent，若留在回调线程会自锁并触发 ANR。
    private val transportEventExecutor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "bt-transport-event-${transport.peerAddress ?: "link"}").apply { isDaemon = true }
    }
    private val engine = BtCallbackEngine(
        legacyCallback = object : BtCallback {
            override fun onStateChanged(state: LinkState) {
                for (cb in callbacks) {
                    try {
                        cb.onStateChanged(state)
                    } catch (t: Throwable) {
                        BtLog.warn("onStateChanged 回调抛异常（已隔离）", t)
                    }
                }
            }
            override fun onMessage(msg: BtMessage) {
                for (cb in callbacks) {
                    try {
                        cb.onMessage(msg)
                    } catch (t: Throwable) {
                        BtLog.warn("onMessage 回调抛异常（已隔离）", t)
                    }
                }
            }
            override fun onError(error: BtError) {
                for (cb in callbacks) {
                    try {
                        cb.onError(error)
                    } catch (t: Throwable) {
                        BtLog.warn("onError 回调抛异常（已隔离）", t)
                    }
                }
            }
            override fun onCanceled() {
                for (cb in callbacks) {
                    try {
                        cb.onCanceled()
                    } catch (t: Throwable) {
                        BtLog.warn("onCanceled 回调抛异常（已隔离）", t)
                    }
                }
            }
        },
        callbackExecutor = callbackExecutor
    )
    private val framer = MessageFramer()
    private val reassembler = Reassembler(config.maxMessageBytes, config.maxHeaderBytes)
    private val tickets = ConcurrentHashMap<Int, SendTicket>()
    private val ackWatchdogs = ConcurrentHashMap<Int, ScheduledFuture<*>>()
    private val replyWaiters = ConcurrentHashMap<Int, BtResultWaiter<BtMessage>>()
    private val msgIdGen = AtomicInteger(0)
    private val failureCount = AtomicInteger(0)
    private val writeLock = Any()
    @Volatile
    private var lastError: BtError? = null
    private val watchdogExecutor: ScheduledExecutorService =
        Executors.newSingleThreadScheduledExecutor { runnable ->
            Thread(runnable, "bt-ack-watchdog").apply { isDaemon = true }
        }

    val localRole: BtRole get() = transport.role
    val peerAddress: String? get() = transport.peerAddress
    val mtu: Int get() = transport.mtu
    val currentState: LinkState get() = state
    val isReady: Boolean get() = !closed.get() && state.isReady && transport.isReady
    val isClosed: Boolean get() = closed.get()

    init {
        transport.setListener(object : BtTransport.Listener {
            override fun onStateChanged(state: LinkState) = dispatchTransportEvent {
                if (!closed.get()) handleState(state)
            }
            override fun onFrame(bytes: ByteArray) = dispatchTransportEvent {
                if (!closed.get()) handleFrame(bytes)
            }
            override fun onMtuChanged(mtu: Int) = dispatchTransportEvent {
                BtLog.info("MTU 更新为 $mtu")
                engine.stateChanged(state)
            }
            override fun onError(error: BtError) = dispatchTransportEvent {
                if (!closed.get()) recordError(error)
            }
        })
    }

    private fun dispatchTransportEvent(block: () -> Unit) {
        try {
            transportEventExecutor.execute {
                try {
                    block()
                } catch (t: Throwable) {
                    BtLog.warn("传输事件处理异常（已隔离）", t)
                }
            }
        } catch (t: Throwable) {
            BtLog.warn("传输事件调度失败（链路已关闭？）", t)
        }
    }

    // ------------------------------------------------------------ 回调与状态

    fun addCallback(callback: BtCallback) {
        callbacks.add(callback)
    }

    fun removeCallback(callback: BtCallback) {
        callbacks.remove(callback)
    }

    fun awaitReady(timeoutMs: Long = BtTransport.DEFAULT_READY_TIMEOUT_MS): BtResult<Unit> {
        if (isReady) return BtResult.success(Unit)
        if (closed.get()) return BtResult.failure(BtError.Closed())
        val deadline = if (timeoutMs > 0L) System.currentTimeMillis() + timeoutMs else Long.MAX_VALUE
        // 传输层 Ready 事件经 transportEventExecutor 异步同步到 BtLink 状态机；
        // 必须等到本链路自身进入 Ready（认证模式还需认证完成），否则紧接着的 send 会误报未就绪。
        val remaining = if (timeoutMs > 0L) (deadline - System.currentTimeMillis()).coerceAtLeast(1L) else timeoutMs
        val transportResult = transport.awaitReady(remaining)
        if (transportResult.isFailure && !transport.isReady) return transportResult
        while (true) {
            if (isReady) return BtResult.success(Unit)
            if (closed.get()) return BtResult.failure(BtError.Closed())
            when (val s = state) {
                is LinkState.Failed -> return BtResult.failure(s.error)
                is LinkState.Closed -> return BtResult.failure(BtError.Closed())
                else -> Unit
            }
            if (System.currentTimeMillis() >= deadline) {
                return BtResult.failure(
                    BtError.Timeout(
                        stage = BtStage.INIT,
                        message = "Link ready timed out after ${timeoutMs}ms (state=$state)",
                        elapsedMs = timeoutMs
                    )
                )
            }
            try {
                Thread.sleep(3L)
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
                return BtResult.failure(BtError.Canceled())
            }
        }
    }

    fun diagnostics(): BtDiagnostics = BtDiagnostics(
        state = state,
        deviceId = config.deviceId,
        peerDeviceId = peerDeviceId,
        currentMtu = transport.mtu,
        queueDepth = tickets.size + replyWaiters.size,
        activeTransfers = 0,
        failureCount = failureCount.get(),
        lastError = lastError
    )

    /** 设置对端自称的设备 ID（由发现/Device Info 特征填充）。 */
    internal fun setPeerDeviceId(id: String?) {
        peerDeviceId = id
    }

    internal fun setAuthMessageHandler(handler: ((BtMessage) -> Unit)?) {
        authMessageHandler = handler
    }

    private fun handleState(next: LinkState) {
        if (closed.get()) return
        if (next is LinkState.Ready && authRequired && !authenticated) {
            state = LinkState.Authenticating
            engine.stateChanged(LinkState.Authenticating)
            return
        }
        state = next
        engine.stateChanged(next)
        when (next) {
            is LinkState.Ready -> Unit
            is LinkState.Failed -> handleTerminalFailure(next.error)
            is LinkState.Closed -> closeInternal()
            else -> Unit
        }
    }

    internal fun requireAuthentication() {
        authRequired = true
    }

    internal fun completeAuthentication(interceptor: BtInterceptor) {
        if (closed.get()) return
        authInterceptor = interceptor
        authenticated = true
        handleState(LinkState.Ready)
    }

    internal fun failAuthentication(error: BtError) {
        failLink(error)
    }

    /** 将链路置为失败终态并释放底层连接与线程资源（认证失败/心跳超时/设备下线等）。 */
    private fun failLink(error: BtError) {
        if (closed.get()) return
        state = LinkState.Failed(error)
        engine.stateChanged(state)
        handleTerminalFailure(error)
        close()
    }

    internal fun sendAuthFrame(type: Int, payload: ByteArray, timeoutMs: Long): SendTicket {
        val request = BtSendRequest.Builder()
            .body(BtBody.raw(payload))
            .type(type)
            .needAck(false)
            .compress(CompressMode.NONE)
            .header(BtCryptoInterceptor.AUTH_HEADER, "1")
            .build()
        return sendWithMsgId(request, nextMsgId(), timeoutMs, bypassAuth = true)
    }

    /** 设置接收方落盘决策；默认保存到 context.cacheDir/bt-transfers。 */
    fun setIncomingTransferHandler(handler: BtIncomingFileHandler?) {
        transferSession.incomingFileHandler = handler
    }

    /** 设置接收方进度监听。 */
    fun setIncomingTransferProgressListener(listener: ProgressListener?) {
        transferSession.incomingProgressListener = listener
    }

    /** 发送文件（窗口=1、逐块 ACK、SHA-256 校验）；返回句柄可查进度/取消。 */
    @JvmOverloads
    fun sendFile(file: File, progressListener: ProgressListener? = null): BtTransfer =
        transferSession.sendFile(file, progressListener)

    /** 从 Content Uri 发送文件，先复制到应用缓存再走 [sendFile]。 */
    @JvmOverloads
    fun sendFile(uri: Uri, progressListener: ProgressListener? = null): BtTransfer {
        val ctx = config.context ?: return transferSession.sendFile(
            File(uri.path ?: ""),
            progressListener
        )
        return try {
            val name = uri.lastPathSegment?.takeIf { it.isNotBlank() }?.replace(File.separatorChar, '_')
                ?: "bt-transfer-${System.currentTimeMillis()}.bin"
            val cache = File(File(ctx.cacheDir, "bt-uploads"), name)
            cache.parentFile?.mkdirs()
            ctx.contentResolver.openInputStream(uri)?.use { input ->
                cache.outputStream().use { output -> input.copyTo(output) }
            } ?: throw BtError.TransferFailed("Cannot open Uri: $uri")
            transferSession.sendFile(cache, progressListener)
        } catch (e: BtError) {
            val id = transferSession.nextTransferId()
            BtTransfer(id, BtResultWaiter(), {}).also { it.completeFailure(e) }
        } catch (t: Throwable) {
            val id = transferSession.nextTransferId()
            BtTransfer(id, BtResultWaiter(), {}).also {
                it.completeFailure(BtError.TransferFailed("Read Uri failed: ${t.message}", t))
            }
        }
    }

    internal fun writeTransferFrame(frame: BtFrame, timeoutMs: Long): BtResult<Unit> =
        writeFrameWithRetry(frame.toByteArray(), timeoutMs, "transfer:${frame.msgId}:${frame.seq}")

    internal fun sendControlFrame(
        type: Int,
        msgId: Int,
        payload: ByteArray = ByteArray(0),
        flags: Int = 0
    ) {
        val frame = framer.controlFrame(
            type = type,
            msgId = msgId,
            payload = payload,
            maxFrameBytes = MessageFramer.maxFrameBytesForMtu(transport.mtu)
        ).copy(flags = flags)
        val result = synchronized(writeLock) {
            transport.write(frame.toByteArray(), config.ackTimeoutMs)
        }
        if (result.isFailure) {
            BtLog.warn("控制帧 ${type} 发送失败: ${result.error}")
        }
    }

    private fun handleTerminalFailure(error: BtError) {
        recordError(error)
        engine.failure(error)
        cancelPending(error)
        transferSession.abort(error)
        reassembler.reset()
    }

    private fun recordError(error: BtError) {
        lastError = error
        failureCount.incrementAndGet()
        BtLog.error("链路错误: $error")
    }

    // ------------------------------------------------------------ 发送 API

    fun send(bytes: ByteArray, needAck: Boolean = true, type: Int = BtFrame.Type.DATA): SendTicket =
        send(BtSendRequest.Builder().body(BtBody.raw(bytes)).needAck(needAck).type(type).build())

    fun sendString(text: String, needAck: Boolean = true): SendTicket =
        send(BtSendRequest.Builder().body(BtBody.text(text)).needAck(needAck).build())

    fun sendJson(json: String, needAck: Boolean = true): SendTicket =
        send(BtSendRequest.Builder().body(BtBody.json(json)).needAck(needAck).build())

    fun send(body: BtBody): SendTicket = send(BtSendRequest.of(body))

    @JvmOverloads
    fun send(request: BtSendRequest, timeoutMs: Long = config.ackTimeoutMs): SendTicket =
        sendWithMsgId(request, nextMsgId(), timeoutMs)

    private fun sendWithMsgId(
        request: BtSendRequest,
        msgId: Int,
        timeoutMs: Long,
        bypassAuth: Boolean = false
    ): SendTicket {
        val ticket = SendTicket(msgId)
        if (closed.get()) {
            ticket.completeFailure(BtError.Closed())
            return ticket
        }
        if (!bypassAuth && authRequired && !authenticated) {
            ticket.completeFailure(BtError.AuthFailed("Link is not authenticated yet"))
            return ticket
        }
        if (!isReady && !bypassAuth) {
            ticket.completeFailure(BtError.InvalidState("Link not Ready: $state"))
            return ticket
        }
        if (bypassAuth && !transport.isReady) {
            ticket.completeFailure(BtError.InvalidState("Transport not Ready: $state"))
            return ticket
        }
        if (request.body.isStreaming) {
            ticket.completeFailure(BtError.TransferFailed("Stream body requires BtTransfer"))
            return ticket
        }
        val startMs = System.currentTimeMillis()
        val frames = try {
            prepareFrames(request, msgId)
        } catch (e: BtError) {
            ticket.completeFailure(e)
            return ticket
        } catch (t: Throwable) {
            ticket.completeFailure(BtError.Protocol(BtStage.SEND, "Encode failed: ${t.message}", t))
            return ticket
        }

        ticket.cancelHook = {
            tickets.remove(msgId)
            ackWatchdogs.remove(msgId)?.cancel(false)
        }
        // 必须在写帧前登记：fake/低延迟链路可能于 write() 返回前就收到 ACK。
        if (request.needAck) {
            tickets[msgId] = ticket
        }

        // 写帧过程按帧重试（沿用同一 msgId，接收端去重，避免假失败真成功）。
        for (frame in frames) {
            if (ticket.isCanceled || closed.get()) break
            val bytes = frame.toByteArray()
            val writeResult = writeFrameWithRetry(bytes, timeoutMs, "write:$msgId:${frame.seq}")
            if (writeResult.isFailure) {
                val error = writeResult.error ?: BtError.Io(BtStage.SEND, "Write failed")
                tickets.remove(msgId)
                ackWatchdogs.remove(msgId)?.cancel(false)
                ticket.completeFailure(error)
                return ticket
            }
        }
        if (ticket.isCanceled || closed.get()) return ticket
        if (ticket.isCompleted) return ticket

        if (!request.needAck) {
            val elapsed = System.currentTimeMillis() - startMs
            ticket.completeSuccess(BtMessage(ByteArray(0), msgId = msgId, type = request.type, elapsedMs = elapsed))
            return ticket
        }

        val ackBudget = config.ackTimeoutMs * (config.retryPolicy.maxRetries + 1L)
        val watchdog = watchdogExecutor.schedule({
            val current = tickets.remove(msgId) ?: return@schedule
            if (!current.isCompleted) {
                current.completeFailure(
                    BtError.Timeout(
                        stage = BtStage.SEND,
                        message = "ACK timeout after ${ackBudget}ms for msgId=$msgId",
                        op = "ack:$msgId",
                        elapsedMs = System.currentTimeMillis() - startMs
                    )
                )
            }
        }, ackBudget, TimeUnit.MILLISECONDS)
        ackWatchdogs[msgId] = watchdog
        return ticket
    }

    /** 请求-应答：等待携带 replyTo = 本请求 msgId 的响应消息。 */
    @JvmOverloads
    fun request(
        body: BtBody,
        type: Int = BtFrame.Type.DATA,
        timeoutMs: Long = config.ackTimeoutMs,
        headers: Map<String, List<String>> = emptyMap()
    ): BtResult<BtMessage> {
        if (closed.get()) return BtResult.failure(BtError.Closed())
        if (!isReady) return BtResult.failure(BtError.InvalidState("Link not Ready: $state"))
        // 先登记等待者再发送：内存或低延迟链路可能在 write() 返回前就收到应答。
        val waiter = BtResultWaiter<BtMessage>()
        val msgId = nextMsgId()
        replyWaiters[msgId] = waiter
        try {
            val ticket = sendWithMsgId(
                BtSendRequest.Builder()
                    .body(body)
                    .type(type)
                    .needAck(false)
                    .headers(headers)
                    .build(),
                msgId,
                timeoutMs
            )
            val sent = ticket.awaitResult(timeoutMs)
            if (!sent.isSuccess) return sent
            return waiter.awaitResult(timeoutMs)
        } finally {
            replyWaiters.remove(msgId)
        }
    }

    /** Java / 不期望异常风格：[request] 的抛异常版本。 */
    @JvmOverloads
    fun requestOrThrow(
        body: BtBody,
        type: Int = BtFrame.Type.DATA,
        timeoutMs: Long = config.ackTimeoutMs,
        headers: Map<String, List<String>> = emptyMap()
    ): BtMessage = request(body, type, timeoutMs, headers).getOrThrow()

    /** 对收到的消息发送响应；响应自动带上 replyTo = [msg.msgId]。 */
    @JvmOverloads
    fun reply(
        msg: BtMessage,
        body: BtBody,
        type: Int = BtFrame.Type.DATA,
        needAck: Boolean = false
    ): SendTicket = send(
        BtSendRequest.Builder()
            .body(body)
            .type(type)
            .needAck(needAck)
            .replyTo(msg.msgId)
            .build()
    )

    // ------------------------------------------------------------ 编码与写帧

    private fun prepareFrames(request: BtSendRequest, msgId: Int): List<BtFrame> {
        val body = request.body
        val raw = body.toBytes()
        if (raw.size > config.maxMessageBytes) {
            throw BtError.Protocol(
                BtStage.SEND,
                "Payload ${raw.size}B exceeds maxMessageBytes=${config.maxMessageBytes}"
            )
        }
        // 默认 MTU 23（ATT 20B）下固定帧头已占 15B，仅留 5B 给 Header+载荷；
        // 压缩元数据需约 7B，此时自动退回不压缩以保证可发送。
        val headerBudget = MessageFramer.maxFrameBytesForMtu(transport.mtu) - BtFrame.MIN_FRAME_SIZE
        val effectiveMode = if (headerBudget >= 12) request.compress else CompressMode.NONE
        val compressed = CompressorAdapter.encode(raw, effectiveMode, config.compressThreshold)
        var payload = compressed.bytes
        var flags = if (request.needAck) BtFrame.Flags.NEED_ACK else 0
        if (compressed.compressed) flags = flags or BtFrame.Flags.COMPRESSED
        val headers = request.mergedHeaders(config.defaultHeaders).toMutableMap()

        val interceptors = config.interceptors + listOfNotNull(authInterceptor)
        for (interceptor in interceptors) {
            val ctx = BtInterceptor.Context(
                direction = BtInterceptor.Context.Direction.SEND,
                stage = BtStage.SEND,
                msgId = msgId,
                payload = payload,
                headers = headers,
                flags = flags,
                peerDeviceId = peerDeviceId
            )
            payload = interceptor.onSend(ctx)
            flags = ctx.flags
        }
        BtLog.info(
            "编码 msgId=$msgId type=${request.type} flags=0x${flags.toString(16)} " +
                "payload=${payload.size}B needAck=${request.needAck} auth=${authInterceptor != null}"
        )

        val meta = BtHeaderMeta(
            contentType = body.contentType.code,
            contentEncoding = if (compressed.compressed) 1 else 0,
            // cl 仅压缩时写入；未压缩时重组总长检查已足够，省下默认 MTU 的首片空间。
            originalLength = if (compressed.compressed) raw.size.toLong() else 0L,
            replyTo = request.replyTo
        )
        val headerBytes = BtHeaderCodec.encode(headers, meta, config.maxHeaderBytes)
        return framer.split(
            msgId = msgId,
            type = request.type,
            flags = flags,
            headerBytes = headerBytes,
            payload = payload,
            maxFrameBytes = MessageFramer.maxFrameBytesForMtu(transport.mtu),
            maxMessageBytes = config.maxMessageBytes
        )
    }

    private fun writeFrameWithRetry(bytes: ByteArray, timeoutMs: Long, op: String): BtResult<Unit> {
        var last: BtResult<Unit> = BtResult.failure(BtError.Io(BtStage.SEND, "Write did not execute"))
        for (attempt in 0..config.retryPolicy.maxRetries) {
            last = synchronized(writeLock) {
                transport.write(bytes, timeoutMs)
            }
            if (last.isSuccess || closed.get() || last.error?.recoverable != true) return last
            if (attempt < config.retryPolicy.maxRetries) {
                try {
                    Thread.sleep(config.retryPolicy.backoffMs(attempt + 1))
                } catch (_: InterruptedException) {
                    Thread.currentThread().interrupt()
                    return BtResult.failure(BtError.Canceled())
                }
            }
        }
        return last
    }

    private fun sendControl(type: Int, msgId: Int, payload: ByteArray = ByteArray(0)) {
        val frame = framer.controlFrame(
            type = type,
            msgId = msgId,
            payload = payload,
            maxFrameBytes = MessageFramer.maxFrameBytesForMtu(transport.mtu)
        )
        val result = synchronized(writeLock) {
            transport.write(frame.toByteArray(), config.ackTimeoutMs)
        }
        if (result.isFailure) {
            BtLog.warn("控制帧 ${type} 发送失败: ${result.error}")
        }
    }

    // ------------------------------------------------------------ 接收处理

    private fun handleFrame(bytes: ByteArray) {
        if (closed.get()) return
        val frame = try {
            BtFrame.decode(bytes)
        } catch (e: BtError.Protocol) {
            recordError(e)
            BtLog.warn("丢弃坏帧: ${e.message}")
            return
        }
        when (frame.type) {
            BtFrame.Type.FILE_CHUNK -> {
                transferSession.handleDataChunk(frame)
                return
            }
            BtFrame.Type.ACK,
            BtFrame.Type.NACK -> {
                if (transferSession.handleControl(frame)) return
            }
            else -> Unit
        }
        when (frame.type) {
            BtFrame.Type.ACK -> {
                val ticket = tickets.remove(frame.msgId)
                ackWatchdogs.remove(frame.msgId)?.cancel(false)
                if (ticket != null && !ticket.isCanceled) {
                    ticket.completeSuccess(
                        BtMessage(
                            payload = frame.payload,
                            msgId = frame.msgId,
                            type = BtFrame.Type.ACK,
                            from = peerDeviceId
                        )
                    )
                }
            }
            BtFrame.Type.NACK -> {
                val error = BtError.Protocol(
                    BtStage.SEND,
                    "NACK received for msgId=${frame.msgId}"
                )
                val ticket = tickets.remove(frame.msgId)
                ackWatchdogs.remove(frame.msgId)?.cancel(false)
                ticket?.completeFailure(error)
                recordError(error)
            }
            BtFrame.Type.PING -> sendControl(BtFrame.Type.ACK, frame.msgId, frame.payload)
            else -> handleDataFragment(frame)
        }
    }

    private fun handleDataFragment(frame: BtFrame) {
        val result = try {
            reassembler.feed(frame)
        } catch (e: BtError.Protocol) {
            recordError(e)
            return
        }
        when (result) {
            is ReassembleResult.NeedMore,
            is ReassembleResult.Duplicate,
            is ReassembleResult.Ignored -> Unit
            is ReassembleResult.Complete -> deliverMessage(result.message)
        }
    }

    private fun deliverMessage(reassembled: cn.panda.utils.library.BluetoothUtils.message.ReassembledMessage) {
        val msgId = reassembled.msgId
        var payload = reassembled.payload
        val headers = reassembled.header.headers.toMutableMap()
        var flags = reassembled.flags
        BtLog.info(
            "收帧 msgId=$msgId type=${reassembled.type} flags=0x${reassembled.flags.toString(16)} " +
                "payload=${payload.size}B auth=${authInterceptor != null} headers=${headers.keys}"
        )
        val encrypted = (flags and BtFrame.Flags.ENCRYPTED) != 0
        if (encrypted && authInterceptor == null && !BtCryptoInterceptor.isAuthControl(headers)) {
            // 认证握手 DONE 由握手线程异步安装会话密钥；紧随 DONE 到达的首条加密业务消息
            // 可能先被传输事件线程处理，此时必须等待密钥安装，不能把密文当明文交付业务层。
            val interceptor = awaitAuthInterceptor()
            if (interceptor == null) {
                val error = BtError.AuthFailed("加密消息到达时会话密钥尚未安装 msgId=$msgId")
                recordError(error)
                sendControl(BtFrame.Type.NACK, msgId)
                return
            }
        }
        try {
            val interceptors = (config.interceptors + listOfNotNull(authInterceptor)).asReversed()
            for (interceptor in interceptors) {
                val ctx = BtInterceptor.Context(
                    direction = BtInterceptor.Context.Direction.RECEIVE,
                    stage = BtStage.RECEIVE,
                    msgId = msgId,
                    payload = payload,
                    headers = headers,
                    flags = flags,
                    peerDeviceId = peerDeviceId
                )
                payload = interceptor.onReceive(ctx)
                flags = ctx.flags
            }
            val compressed = (flags and BtFrame.Flags.COMPRESSED) != 0 ||
                reassembled.header.meta.contentEncoding == 1
            payload = CompressorAdapter.decode(payload, compressed, config.maxMessageBytes)
            BtLog.info("解码完成 msgId=$msgId flags=0x${flags.toString(16)} payload=${payload.size}B")
        } catch (e: BtError) {
            recordError(e)
            sendControl(BtFrame.Type.NACK, msgId)
            return
        } catch (t: Throwable) {
            val error = BtError.Protocol(BtStage.RECEIVE, "Decode failed: ${t.message}", t)
            recordError(error)
            sendControl(BtFrame.Type.NACK, msgId)
            return
        }

        val msg = BtMessage(
            payload = payload,
            headers = headers.toMap(),
            contentType = reassembled.header.meta.contentType,
            msgId = msgId,
            replyTo = reassembled.replyTo,
            from = peerDeviceId,
            type = reassembled.type,
            elapsedMs = 0L
        )
        if ((flags and BtFrame.Flags.NEED_ACK) != 0) {
            sendControl(BtFrame.Type.ACK, msgId, ackPayload(msgId))
        }
        if (BtCryptoInterceptor.isAuthControl(headers)) {
            authMessageHandler?.invoke(msg)
            return
        }
        reassembled.replyTo?.let { replyId ->
            replyWaiters.remove(replyId)?.complete(BtResult.success(msg))
        }
        engine.message(msg)
    }

    private fun ackPayload(msgId: Int): ByteArray =
        ByteBuffer.allocate(4).order(ByteOrder.BIG_ENDIAN).putInt(msgId).array()

    /** 在传输事件线程上短等认证握手安装会话密钥（正常只需几毫秒）。 */
    private fun awaitAuthInterceptor(timeoutMs: Long = 3_000L): BtInterceptor? {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (true) {
            authInterceptor?.let { return it }
            if (closed.get()) return null
            if (state is LinkState.Failed || state is LinkState.Closed) return null
            if (!authRequired) return null
            if (System.currentTimeMillis() >= deadline) return null
            try {
                Thread.sleep(5L)
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
                return null
            }
        }
    }

    // ------------------------------------------------------------ 生命周期

    fun disconnect() {
        if (closed.get()) return
        cancelPending(BtError.InvalidState("Link disconnected"))
        reassembler.reset()
        transport.disconnect()
    }

    fun close() {
        if (!closed.compareAndSet(false, true)) return
        transport.close()
        closeInternal()
    }

    private fun closeInternal() {
        closed.set(true)
        cancelPending(BtError.Closed())
        transferSession.abort(BtError.Closed())
        reassembler.reset()
        ackWatchdogs.values.forEach { it.cancel(false) }
        ackWatchdogs.clear()
        replyWaiters.clear()
        watchdogExecutor.shutdownNow()
        state = LinkState.Closed
        engine.stateChanged(LinkState.Closed)
        engine.complete()
        callbackExecutor.shutdown()
        transportEventExecutor.shutdown()
    }

    private fun cancelPending(error: BtError) {
        for (ticket in tickets.values) {
            if (error is BtError.Closed) ticket.completeCanceled()
            else ticket.completeFailure(error)
        }
        tickets.clear()
        ackWatchdogs.values.forEach { it.cancel(false) }
        ackWatchdogs.clear()
        val replyFailure = BtResult.failure<BtMessage>(error)
        for (waiter in replyWaiters.values) waiter.complete(replyFailure)
        replyWaiters.clear()
    }

    private fun nextMsgId(): Int {
        while (true) {
            val id = (msgIdGen.incrementAndGet() and 0xFFFF)
            if (id != 0) return id
        }
    }

}
