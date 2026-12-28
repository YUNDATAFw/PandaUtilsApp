package cn.panda.utils.library.BluetoothUtils.client

import cn.panda.utils.library.BluetoothUtils.callback.BtResultWaiter
import cn.panda.utils.library.BluetoothUtils.log.BtLog
import cn.panda.utils.library.BluetoothUtils.message.BtFrame
import cn.panda.utils.library.BluetoothUtils.message.MessageFramer
import cn.panda.utils.library.BluetoothUtils.model.BtError
import cn.panda.utils.library.BluetoothUtils.model.BtResult
import cn.panda.utils.library.BluetoothUtils.model.BtStage
import cn.panda.utils.library.BluetoothUtils.payload.BtFileInfo
import cn.panda.utils.library.BluetoothUtils.payload.BtHeaderCodec
import cn.panda.utils.library.BluetoothUtils.payload.BtHeaderMeta
import cn.panda.utils.library.BluetoothUtils.payload.BtIncomingFileHandler
import cn.panda.utils.library.BluetoothUtils.payload.BtTransfer
import cn.panda.utils.library.BluetoothUtils.payload.BtTransferInfo
import cn.panda.utils.library.HttpUtils.response.ProgressListener
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/**
 * 窗口=1 的文件传输会话（发送与接收共用，挂在单条 [BtLink] 上）。
 *
 * 帧类型 [BtFrame.Type.FILE_CHUNK]，每个分片由接收方 ACK/NACK（flags 带 TRANSFER、
 * payload 为大端 4 字节 seq），发送方按窗口逐块推进，超时/NACK 只重传当前块。
 * 接收方写 `.part` 临时文件，结束时校验 SHA-256 并原子重命名；任何失败/取消都删临时文件。
 */
class BtTransferSession internal constructor(
    private val link: BtLink,
    private val config: BtConfig
) {
    private val idGen = AtomicInteger(0)
    private val executor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "bt-transfer").apply { isDaemon = true }
    }
    private val closed = AtomicBoolean(false)
    @Volatile
    private var outgoing: Outgoing? = null
    @Volatile
    private var incoming: Incoming? = null

    @Volatile
    var incomingFileHandler: BtIncomingFileHandler? = null

    @Volatile
    var incomingProgressListener: ProgressListener? = null

    fun nextTransferId(): Int {
        while (true) {
            val id = (idGen.incrementAndGet() and 0xFFFF) or 0x8000
            if (outgoing?.transferId != id && incoming?.transferId != id) return id
        }
    }

    fun sendFile(file: File, progressListener: ProgressListener? = null): BtTransfer {
        val waiter = BtResultWaiter<BtFileInfo>()
        val transferId = nextTransferId()
        if (closed.get() || link.isClosed) {
            return BtTransfer(transferId, waiter, {}).also {
                it.completeFailure(BtError.Closed())
            }
        }
        if (!file.isFile) {
            return BtTransfer(transferId, waiter, {}).also {
                it.completeFailure(BtError.TransferFailed("File not found: ${file.path}"))
            }
        }
        if (file.length() > config.maxTransferBytes) {
            return BtTransfer(transferId, waiter, {}).also {
                it.completeFailure(
                    BtError.TransferFailed("File ${file.length()}B exceeds maxTransferBytes=${config.maxTransferBytes}")
                )
            }
        }
        if (!link.isReady) {
            return BtTransfer(transferId, waiter, {}).also {
                it.completeFailure(BtError.InvalidState("Link not Ready for transfer"))
            }
        }

        val maxFrameBytes = MessageFramer.maxFrameBytesForMtu(link.mtu)
        val budget = maxFrameBytes - BtFrame.MIN_FRAME_SIZE
        // 末块 Header 需携带 64B SHA-256 十六进制串 + 紧凑键；空间不足时明确失败。
        val probeHeader = encodeHeader(
            transferId = transferId,
            offset = 0L,
            sha256 = "0".repeat(64),
            fileName = file.name,
            fileSize = file.length()
        )
        if (probeHeader.size + 1 > budget) {
            return BtTransfer(transferId, waiter, {}).also {
                it.completeFailure(
                    BtError.TransferFailed(
                        "MTU too small for file transfer: ATT payload=$budget, header=${probeHeader.size}B"
                    )
                )
            }
        }
        val chunkSize = (budget - probeHeader.size).coerceIn(1, 512)
        val sha = sha256Hex(file)
        val totalChunks = maxOf(1, ((file.length() + chunkSize - 1) / chunkSize).toInt())
        if (totalChunks > 0xFFFF) {
            return BtTransfer(transferId, waiter, {}).also {
                it.completeFailure(BtError.TransferFailed("Too many chunks: $totalChunks"))
            }
        }

        val transfer = BtTransfer(transferId, waiter) { cancelOutgoing(transferId) }
        val state = Outgoing(
            transferId = transferId,
            file = file,
            size = file.length(),
            sha256 = sha,
            chunkSize = chunkSize,
            totalChunks = totalChunks,
            progressListener = progressListener,
            transfer = transfer,
            chunkWaiter = BtResultWaiter()
        )
        outgoing = state
        try {
            executor.execute { runOutgoing(state) }
        } catch (t: Throwable) {
            outgoing = null
            transfer.completeFailure(BtError.TransferFailed("Start transfer failed: ${t.message}", t))
        }
        return transfer
    }

    /** 接收分片，返回 true 表示已由传输层消费。 */
    fun handleDataChunk(frame: BtFrame): Boolean {
        if ((frame.flags and BtFrame.Flags.TRANSFER) == 0) return false
        val header = try {
            BtHeaderCodec.decode(frame.headerBytes)
        } catch (e: BtError.Protocol) {
            sendControl(BtFrame.Type.NACK, frame.msgId, frame.seq, e)
            return true
        }
        val meta = header.meta
        val transferId = meta.transferId ?: frame.msgId
        val offset = meta.offset ?: (frame.seq.toLong() * frame.payload.size)
        val current = incoming?.takeIf { it.transferId == transferId }
        val state = current ?: createIncoming(transferId, frame, header.headers, offset) ?: return true

        // 首块 Header 最大、后续块可携带更多载荷，因此按连续接收字节校验 offset。
        if (frame.seq != state.nextSeq || offset != state.receivedBytes) {
            val err = BtError.Protocol(BtStage.RECEIVE, "Unexpected transfer chunk seq=${frame.seq}, offset=$offset")
            state.abort(err)
            sendControl(BtFrame.Type.NACK, transferId, frame.seq, err)
            return true
        }
        try {
            state.file.seek(offset)
            state.file.write(frame.payload)
            state.receivedBytes += frame.payload.size
            state.nextSeq++
            state.progressListener?.onProgress(state.receivedBytes, state.size, state.receivedBytes >= state.size)
            if (meta.sha256 != null) {
                state.expectedSha = meta.sha256
            }
            if (state.nextSeq >= frame.total) {
                // 末块先校验 SHA-256 并原子落盘，成功后才回 ACK；失败由 finishIncoming 回 NACK，
                // 避免发送方在接收方校验失败前就误判传输成功（甚至提前关链）。
                if (finishIncoming(state)) {
                    sendControl(BtFrame.Type.ACK, transferId, frame.seq)
                }
            } else {
                sendControl(BtFrame.Type.ACK, transferId, frame.seq)
            }
        } catch (t: Throwable) {
            val err = BtError.TransferFailed("Write transfer chunk failed: ${t.message}", t)
            state.abort(err)
            sendControl(BtFrame.Type.NACK, transferId, frame.seq, err)
        }
        return true
    }

    /** 处理 ACK/NACK；返回 true 表示已被当前文件传输消费。 */
    fun handleControl(frame: BtFrame): Boolean {
        if ((frame.flags and BtFrame.Flags.TRANSFER) == 0) return false
        val state = outgoing ?: return false
        if (frame.msgId != state.transferId) return false
        val ackSeq = ByteBuffer.wrap(frame.payload).order(ByteOrder.BIG_ENDIAN).int
        if (ackSeq != state.currentSeq) return true
        if (frame.type == BtFrame.Type.ACK) {
            state.chunkWaiter.complete(BtResult.success(Unit))
        } else {
            state.chunkWaiter.complete(
                BtResult.failure(BtError.Protocol(BtStage.SEND, "NACK for transfer seq=$ackSeq"))
            )
        }
        return true
    }

    fun abort(error: BtError) {
        closed.set(true)
        outgoing?.abort(error)
        outgoing = null
        incoming?.abort(error)
        incoming = null
        executor.shutdownNow()
    }

    // ------------------------------------------------------------ 发送

    private fun cancelOutgoing(transferId: Int) {
        val state = outgoing ?: return
        if (state.transferId != transferId) return
        outgoing = null
        state.abort(BtError.Canceled())
    }

    private fun runOutgoing(state: Outgoing) {
        val maxRetries = config.retryPolicy.maxRetries
        val timeout = config.ackTimeoutMs * (maxRetries + 1L)
        try {
            for (seq in 0 until state.totalChunks) {
                if (closed.get() || state.transfer.transferId != outgoing?.transferId) return
                state.currentSeq = seq
                val offset = seq.toLong() * state.chunkSize
                val len = minOf(state.chunkSize.toLong(), state.size - offset).toInt()
                val bytes = readChunk(state.file, offset, len)
                val sha = if (seq == state.totalChunks - 1) state.sha256 else null
                val header = encodeHeader(
                    transferId = state.transferId,
                    offset = offset,
                    sha256 = sha,
                    fileName = state.file.name,
                    fileSize = state.size
                )
                var lastError: BtError? = null
                var delivered = false
                val maxAttempts = maxRetries + 1
                for (attempt in 0 until maxAttempts) {
                    if (closed.get() || state.transfer.isCanceled) return
                    state.chunkWaiter = BtResultWaiter()
                    val frame = BtFrame(
                        type = BtFrame.Type.FILE_CHUNK,
                        msgId = state.transferId,
                        seq = seq,
                        total = state.totalChunks,
                        flags = BtFrame.Flags.NEED_ACK or BtFrame.Flags.TRANSFER,
                        headerBytes = header,
                        payload = bytes
                    )
                    val write = link.writeTransferFrame(frame, timeout)
                    if (write.isFailure) {
                        lastError = write.error ?: BtError.Io(BtStage.SEND, "Transfer write failed")
                        if (!lastError.recoverable || attempt == maxAttempts - 1) break
                        try {
                            Thread.sleep(config.retryPolicy.backoffMs(attempt + 1))
                        } catch (_: InterruptedException) {
                            Thread.currentThread().interrupt()
                            state.abort(BtError.Canceled())
                            return
                        }
                        continue
                    }
                    val ack = state.chunkWaiter.awaitResult(timeout)
                    if (ack.isSuccess) {
                        delivered = true
                        break
                    }
                    lastError = ack.error ?: BtError.Timeout(BtStage.TRANSFER, "Transfer ACK timeout")
                    if (attempt < maxAttempts - 1) {
                        try {
                            Thread.sleep(config.retryPolicy.backoffMs(attempt + 1))
                        } catch (_: InterruptedException) {
                            Thread.currentThread().interrupt()
                            state.abort(BtError.Canceled())
                            return
                        }
                    }
                }
                if (!delivered) {
                    val err = lastError ?: BtError.Timeout(BtStage.TRANSFER, "Transfer failed at seq=$seq")
                    state.abort(err)
                    return
                }
                state.progressListener?.onProgress(
                    offset + len,
                    state.size,
                    seq == state.totalChunks - 1
                )
            }
            if (outgoing === state) outgoing = null
            state.transfer.completeSuccess(
                BtFileInfo(state.file.name, state.size, state.sha256, state.file.path)
            )
        } catch (t: Throwable) {
            state.abort(BtError.TransferFailed("Transfer failed: ${t.message}", t))
        }
    }

    // ------------------------------------------------------------ 接收

    private fun createIncoming(
        transferId: Int,
        frame: BtFrame,
        headers: Map<String, List<String>>,
        offset: Long
    ): Incoming? {
        val name = headers["fn"]?.firstOrNull()?.takeIf { it.isNotBlank() }
            ?: "bt-transfer-$transferId.bin"
        val size = headers["fs"]?.firstOrNull()?.toLongOrNull() ?: -1L
        if (size < 0L || size > config.maxTransferBytes) {
            val err = BtError.TransferFailed("Invalid transfer size: $size")
            sendControl(BtFrame.Type.NACK, transferId, frame.seq, err)
            incoming?.abort(err)
            incoming = null
            return null
        }
        val dest = try {
            incomingFileHandler?.accept(BtTransferInfo(transferId, name, size, link.peerAddress))
                ?: defaultDestination(name)
        } catch (t: Throwable) {
            val err = BtError.TransferFailed("Incoming transfer rejected: ${t.message}", t)
            sendControl(BtFrame.Type.NACK, transferId, frame.seq, err)
            return null
        }
        if (dest == null) {
            val err = BtError.TransferFailed("Incoming transfer rejected")
            sendControl(BtFrame.Type.NACK, transferId, frame.seq, err)
            return null
        }
        val partFile = File(dest.parentFile, dest.name + ".part")
        incoming?.abort(BtError.Canceled(message = "Replaced by new transfer"))
        return try {
            dest.parentFile?.mkdirs()
            if (partFile.exists()) partFile.delete()
            val state = Incoming(
                transferId = transferId,
                destination = dest,
                partFile = partFile,
                file = RandomAccessFile(partFile, "rws"),
                size = size,
                total = frame.total,
                nextSeq = 0,
                receivedBytes = 0L,
                progressListener = incomingProgressListener
            )
            incoming = state
            state
        } catch (t: Throwable) {
            val err = BtError.TransferFailed("Create temp file failed: ${t.message}", t)
            sendControl(BtFrame.Type.NACK, transferId, frame.seq, err)
            null
        }
    }

    private fun defaultDestination(name: String): File? {
        val dir = config.context?.cacheDir ?: return null
        val safe = name.replace(File.separatorChar, '_').replace('/', '_').takeIf { it.isNotBlank() }
            ?: return null
        return File(File(dir, "bt-transfers"), safe)
    }

    /** 校验并提交接收文件；成功返回 true（由调用方回 ACK），失败回 NACK 并返回 false。 */
    private fun finishIncoming(state: Incoming): Boolean {
        try {
            state.file.close()
            val actual = sha256Hex(state.partFile)
            if (state.expectedSha != null && !actual.equals(state.expectedSha, ignoreCase = true)) {
                throw BtError.TransferFailed(
                    "SHA-256 mismatch: expected=${state.expectedSha}, actual=$actual"
                )
            }
            if (state.receivedBytes != state.size) {
                throw BtError.TransferFailed("Size mismatch: ${state.receivedBytes} != ${state.size}")
            }
            if (state.destination.exists()) state.destination.delete()
            if (!state.partFile.renameTo(state.destination)) {
                throw BtError.TransferFailed("Rename temp file failed")
            }
            if (incoming === state) incoming = null
            state.progressListener?.onProgress(state.size, state.size, true)
            BtLog.info("文件传输完成: ${state.destination.name}, size=${state.size}")
            return true
        } catch (e: BtError) {
            state.abort(e)
            sendControl(BtFrame.Type.NACK, state.transferId, state.nextSeq - 1, e)
            return false
        } catch (t: Throwable) {
            val err = BtError.TransferFailed("Finish transfer failed: ${t.message}", t)
            state.abort(err)
            sendControl(BtFrame.Type.NACK, state.transferId, state.nextSeq - 1, err)
            return false
        }
    }

    private fun sendControl(type: Int, transferId: Int, seq: Int, error: BtError? = null) {
        val payload = ByteBuffer.allocate(4).order(ByteOrder.BIG_ENDIAN).putInt(seq).array()
        link.sendControlFrame(
            type = type,
            msgId = transferId,
            payload = payload,
            flags = BtFrame.Flags.TRANSFER
        )
        if (error != null) BtLog.warn("传输控制帧 $type: $error")
    }

    // ------------------------------------------------------------ 工具

    private fun encodeHeader(
        transferId: Int,
        offset: Long,
        sha256: String?,
        fileName: String,
        fileSize: Long
    ): ByteArray {
        val headers = if (offset == 0L) {
            mapOf("fn" to listOf(fileName), "fs" to listOf(fileSize.toString()))
        } else {
            emptyMap()
        }
        return BtHeaderCodec.encode(
            headers = headers,
            meta = BtHeaderMeta(transferId = transferId, offset = offset, sha256 = sha256),
            maxHeaderBytes = config.maxHeaderBytes
        )
    }

    private fun readChunk(file: File, offset: Long, length: Int): ByteArray {
        RandomAccessFile(file, "r").use { raf ->
            raf.seek(offset)
            val buf = ByteArray(length)
            var read = 0
            while (read < length) {
                val n = raf.read(buf, read, length - read)
                if (n < 0) break
                read += n
            }
            return if (read == length) buf else buf.copyOf(read)
        }
    }

    internal fun sha256Hex(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        RandomAccessFile(file, "r").use { raf ->
            val buf = ByteArray(8192)
            while (true) {
                val n = raf.read(buf)
                if (n < 0) break
                digest.update(buf, 0, n)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it.toInt() and 0xFF) }
    }

    private class Outgoing(
        val transferId: Int,
        val file: File,
        val size: Long,
        val sha256: String,
        val chunkSize: Int,
        val totalChunks: Int,
        val progressListener: ProgressListener?,
        val transfer: BtTransfer,
        @Volatile var chunkWaiter: BtResultWaiter<Unit>,
        @Volatile var currentSeq: Int = 0
    ) {
        fun abort(error: BtError) {
            if (error is BtError.Canceled) transfer.cancel()
            else transfer.completeFailure(error)
        }
    }

    private class Incoming(
        val transferId: Int,
        val destination: File,
        val partFile: File,
        val file: RandomAccessFile,
        val size: Long,
        val total: Int,
        var nextSeq: Int,
        var receivedBytes: Long,
        val progressListener: ProgressListener?,
        @Volatile var expectedSha: String? = null,
        @Volatile var closed: Boolean = false
    ) {
        fun abort(error: BtError) {
            if (closed) return
            closed = true
            runCatching { file.close() }
            if (partFile.exists()) runCatching { partFile.delete() }
        }
    }
}
