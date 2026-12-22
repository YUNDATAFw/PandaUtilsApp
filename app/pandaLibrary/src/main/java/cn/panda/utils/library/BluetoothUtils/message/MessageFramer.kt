package cn.panda.utils.library.BluetoothUtils.message

import cn.panda.utils.library.BluetoothUtils.model.BtError
import cn.panda.utils.library.BluetoothUtils.model.BtStage

/**
 * 逻辑消息 -> BLE 帧列表。
 *
 * 分片预算按实际 ATT MTU 计算：`maxFrameBytes = mtu - 3`，不得硬编码 20/517。
 * Header 仅放在 seq=0 的首片，避免每个 BLE 分片重复。
 */
class MessageFramer @JvmOverloads constructor(
    private val maxChunkPayload: Int = 512,
    private val maxHeaderBytes: Int = 256
) {

    @JvmOverloads
    fun split(
        msgId: Int,
        type: Int = BtFrame.Type.DATA,
        flags: Int = 0,
        headerBytes: ByteArray = ByteArray(0),
        payload: ByteArray,
        maxFrameBytes: Int,
        maxMessageBytes: Int = 64 * 1024
    ): List<BtFrame> {
        if (payload.size > maxMessageBytes) {
            throw BtError.Protocol(
                BtStage.SEND,
                "Payload ${payload.size}B exceeds maxMessageBytes=$maxMessageBytes"
            )
        }
        if (headerBytes.size > maxHeaderBytes) {
            throw BtError.Protocol(
                BtStage.SEND,
                "Header ${headerBytes.size}B exceeds maxHeaderBytes=$maxHeaderBytes"
            )
        }
        // maxFrameBytes 已是 ATT MTU - 3 后的单帧上限，无需再减 3。
        val budget = maxFrameBytes.coerceIn(BtFrame.MIN_FRAME_SIZE, 0xFFFF)
        val firstBudget = budget - BtFrame.MIN_FRAME_SIZE - headerBytes.size
        val nextBudget = budget - BtFrame.MIN_FRAME_SIZE
        if (firstBudget < 1 || nextBudget < 1) {
            throw BtError.Protocol(
                BtStage.SEND,
                "MTU too small for frame header: maxFrameBytes=$budget, header=${headerBytes.size}B"
            )
        }
        val chunkSize = minOf(firstBudget, nextBudget, maxChunkPayload).coerceAtLeast(1)
        val total = if (payload.isEmpty()) 1 else (payload.size + chunkSize - 1) / chunkSize
        if (total > 0xFFFF) {
            throw BtError.Protocol(BtStage.SEND, "Too many fragments: $total")
        }

        val frames = ArrayList<BtFrame>(total)
        var offset = 0
        for (seq in 0 until total) {
            val end = minOf(offset + chunkSize, payload.size)
            val chunk = if (offset < end) payload.copyOfRange(offset, end) else ByteArray(0)
            frames.add(
                BtFrame(
                    version = BtFrame.VERSION,
                    type = type,
                    msgId = msgId,
                    seq = seq,
                    total = total,
                    flags = flags,
                    headerBytes = if (seq == 0) headerBytes.copyOf() else ByteArray(0),
                    payload = chunk
                )
            )
            offset = end
        }
        return frames
    }

    /** 控制帧（ACK / NACK / PING），不携带自定义 Header。 */
    @JvmOverloads
    fun controlFrame(
        type: Int,
        msgId: Int,
        payload: ByteArray = ByteArray(0),
        maxFrameBytes: Int = 0xFFFF
    ): BtFrame = split(
        msgId = msgId,
        type = type,
        flags = 0,
        headerBytes = ByteArray(0),
        payload = payload,
        maxFrameBytes = maxFrameBytes,
        maxMessageBytes = 0xFFFF
    ).single()

    companion object {
        /** 从 ATT MTU 推导单帧上限，最小不能小于帧固定开销。 */
        @JvmStatic
        fun maxFrameBytesForMtu(mtu: Int): Int = (mtu - 3).coerceIn(BtFrame.MIN_FRAME_SIZE, 0xFFFF)
    }
}
