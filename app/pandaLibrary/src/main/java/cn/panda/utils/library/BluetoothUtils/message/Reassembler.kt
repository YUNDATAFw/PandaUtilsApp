package cn.panda.utils.library.BluetoothUtils.message

import cn.panda.utils.library.BluetoothUtils.model.BtError
import cn.panda.utils.library.BluetoothUtils.model.BtStage
import cn.panda.utils.library.BluetoothUtils.payload.BtHeader
import cn.panda.utils.library.BluetoothUtils.payload.BtHeaderCodec
import java.util.LinkedHashMap
import java.util.LinkedHashSet

/** 重组后的完整逻辑消息。 */
data class ReassembledMessage(
    val msgId: Int,
    val type: Int,
    val flags: Int,
    val header: BtHeader,
    val payload: ByteArray,
    val from: String? = null,
    val elapsedMs: Long = 0L
) {
    val replyTo: Int? get() = header.meta.replyTo
    val transferId: Int? get() = header.meta.transferId
}

/** 重组状态机输出。 */
sealed class ReassembleResult {
    data class NeedMore(val msgId: Int, val received: Int, val total: Int) : ReassembleResult()
    data class Complete(val message: ReassembledMessage) : ReassembleResult()
    data class Duplicate(val msgId: Int) : ReassembleResult()
    data class Ignored(val reason: String) : ReassembleResult()
}

/**
 * BLE 分片重组器：支持乱序到达、重复帧去重、CRC 已由 [BtFrame.decode] 校验。
 *
 * 非线程安全，由单条链路的串行接收队列独占调用；断线时调 [reset]。
 */
class Reassembler @JvmOverloads constructor(
    private val maxMessageBytes: Int = 64 * 1024,
    private val maxHeaderBytes: Int = 256,
    private val dedupeWindow: Int = 256,
    private val maxPendingMessages: Int = 32
) {
    private val pending = LinkedHashMap<Int, MutableMap<Int, BtFrame>>()
    private val completedIds = LinkedHashSet<Int>()

    @Throws(BtError.Protocol::class)
    fun feed(frame: BtFrame): ReassembleResult {
        if (frame.total < 1 || frame.seq >= frame.total) {
            return ReassembleResult.Ignored("invalid seq=${frame.seq}/total=${frame.total}")
        }
        if (completedIds.contains(frame.msgId)) {
            return ReassembleResult.Duplicate(frame.msgId)
        }
        if (frame.seq > 0 && frame.headerBytes.isNotEmpty()) {
            return ReassembleResult.Ignored("header on non-first fragment msgId=${frame.msgId}")
        }
        if (frame.headerBytes.size > maxHeaderBytes) {
            return ReassembleResult.Ignored("header exceeds maxHeaderBytes")
        }

        val fragments = pending.getOrPut(frame.msgId) { LinkedHashMap() }
        if (fragments.isNotEmpty() && (fragments.values.first().total != frame.total ||
                fragments.values.first().type != frame.type)
        ) {
            return ReassembleResult.Ignored("inconsistent metadata for msgId=${frame.msgId}")
        }
        fragments[frame.seq] = frame

        if (fragments.size < frame.total) {
            if (pending.size > maxPendingMessages) {
                pending.remove(pending.keys.first())
                return ReassembleResult.Ignored("too many pending messages")
            }
            return ReassembleResult.NeedMore(frame.msgId, fragments.size, frame.total)
        }

        var totalLength = 0
        for (seq in 0 until frame.total) {
            val part = fragments[seq] ?: return ReassembleResult.NeedMore(frame.msgId, fragments.size, frame.total)
            totalLength += part.payload.size
            if (totalLength > maxMessageBytes) {
                pending.remove(frame.msgId)
                return ReassembleResult.Ignored("reassembled payload exceeds maxMessageBytes")
            }
        }

        val headerBytes = fragments[0]!!.headerBytes
        val header = BtHeaderCodec.decode(headerBytes)
        if (header.meta.originalLength > 0 && header.meta.originalLength > maxMessageBytes) {
            pending.remove(frame.msgId)
            return ReassembleResult.Ignored("declared originalLength exceeds maxMessageBytes")
        }

        val payload = ByteArray(totalLength)
        var offset = 0
        for (seq in 0 until frame.total) {
            val part = fragments[seq]!!.payload
            part.copyInto(payload, offset)
            offset += part.size
        }
        pending.remove(frame.msgId)
        markCompleted(frame.msgId)
        return ReassembleResult.Complete(
            ReassembledMessage(
                msgId = frame.msgId,
                type = frame.type,
                flags = fragments[0]!!.flags,
                header = header,
                payload = payload
            )
        )
    }

    fun reset() {
        pending.clear()
        completedIds.clear()
    }

    private fun markCompleted(msgId: Int) {
        completedIds.add(msgId)
        while (completedIds.size > dedupeWindow) {
            completedIds.remove(completedIds.first())
        }
    }
}
