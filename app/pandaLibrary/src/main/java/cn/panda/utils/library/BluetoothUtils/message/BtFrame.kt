package cn.panda.utils.library.BluetoothUtils.message

import cn.panda.utils.library.BluetoothUtils.model.BtError
import cn.panda.utils.library.BluetoothUtils.model.BtStage
import java.nio.ByteBuffer

/**
 * 蓝牙逻辑帧：
 *
 * ```
 * [ver:1 | type:1 | msgId:2 | seq:2 | total:2 | flags:1 | headerLen:2 | headerBytes | payloadLen:2 | payload | crc16:2]
 * ```
 *
 * 全部多字节字段为大端；CRC16 覆盖除末尾 2 字节以外的全部字节。
 * Header 只在 seq=0 的分片携带，后续分片 headerLen=0。
 */
data class BtFrame(
    val version: Int = VERSION,
    val type: Int,
    val msgId: Int,
    val seq: Int,
    val total: Int,
    val flags: Int,
    val headerBytes: ByteArray = ByteArray(0),
    val payload: ByteArray = ByteArray(0),
    val crc16: Int = 0
) {
    val encodedSize: Int get() = FIXED_PREFIX_SIZE + headerBytes.size + 2 + payload.size + 2

    fun toByteArray(): ByteArray {
        require(version in 0..0xFF) { "version out of range" }
        require(type in 0..0xFF) { "type out of range" }
        require(msgId in 0..0xFFFF) { "msgId out of uint16" }
        require(seq in 0..0xFFFF) { "seq out of uint16" }
        require(total in 1..0xFFFF) { "total out of uint16" }
        require(flags in 0..0xFF) { "flags out of uint8" }
        require(headerBytes.size <= 0xFFFF) { "header too large" }
        require(payload.size <= 0xFFFF) { "payload too large" }

        val buf = ByteBuffer.allocate(encodedSize)
        buf.put(version.toByte())
        buf.put(type.toByte())
        buf.putShort(msgId.toShort())
        buf.putShort(seq.toShort())
        buf.putShort(total.toShort())
        buf.put(flags.toByte())
        buf.putShort(headerBytes.size.toShort())
        buf.put(headerBytes)
        buf.putShort(payload.size.toShort())
        buf.put(payload)
        val crc = BtCrc16.compute(buf.array(), 0, buf.position())
        buf.putShort(crc.toShort())
        return buf.array()
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is BtFrame) return false
        // crc16 是其余字段的派生校验值，不参与相等性判断。
        return version == other.version && type == other.type && msgId == other.msgId &&
            seq == other.seq && total == other.total && flags == other.flags &&
            headerBytes.contentEquals(other.headerBytes) &&
            payload.contentEquals(other.payload)
    }

    override fun hashCode(): Int {
        var result = version
        result = 31 * result + type
        result = 31 * result + msgId
        result = 31 * result + seq
        result = 31 * result + total
        result = 31 * result + flags
        result = 31 * result + headerBytes.contentHashCode()
        result = 31 * result + payload.contentHashCode()
        return result
    }

    companion object {
        const val VERSION = 1
        /** ver1+type1+msgId2+seq2+total2+flags1+headerLen2 = 11B */
        const val FIXED_PREFIX_SIZE = 11
        /** payloadLen2 + crc16_2 = 4B */
        const val TAIL_SIZE = 4
        const val MIN_FRAME_SIZE = FIXED_PREFIX_SIZE + TAIL_SIZE

        @JvmStatic
        @Throws(BtError.Protocol::class)
        fun decode(bytes: ByteArray): BtFrame {
            if (bytes.size < MIN_FRAME_SIZE) {
                throw BtError.Protocol(BtStage.RECEIVE, "Frame too short: ${bytes.size}B")
            }
            val buf = ByteBuffer.wrap(bytes)
            val version = buf.get().toInt() and 0xFF
            if (version != VERSION) {
                throw BtError.Protocol(BtStage.RECEIVE, "Unsupported frame version: $version")
            }
            val type = buf.get().toInt() and 0xFF
            val msgId = buf.short.toInt() and 0xFFFF
            val seq = buf.short.toInt() and 0xFFFF
            val total = buf.short.toInt() and 0xFFFF
            val flags = buf.get().toInt() and 0xFF
            val headerLen = buf.short.toInt() and 0xFFFF
            if (total == 0) {
                throw BtError.Protocol(BtStage.RECEIVE, "Frame total must be >= 1")
            }
            if (seq >= total) {
                throw BtError.Protocol(BtStage.RECEIVE, "Frame seq=$seq >= total=$total")
            }
            val expectedCrcPos = bytes.size - 2
            if (buf.position() + headerLen + 2 > expectedCrcPos) {
                throw BtError.Protocol(BtStage.RECEIVE, "Frame header/payload length exceeds buffer")
            }
            val headerBytes = ByteArray(headerLen).also { buf.get(it) }
            val payloadLen = buf.short.toInt() and 0xFFFF
            if (buf.position() + payloadLen != expectedCrcPos) {
                throw BtError.Protocol(BtStage.RECEIVE, "Frame payload length mismatch")
            }
            val payload = ByteArray(payloadLen).also { buf.get(it) }
            val expectedCrc = buf.short.toInt() and 0xFFFF
            val actualCrc = BtCrc16.compute(bytes, 0, expectedCrcPos)
            if (expectedCrc != actualCrc) {
                throw BtError.Protocol(BtStage.RECEIVE, "Frame CRC mismatch: expected=$expectedCrc actual=$actualCrc")
            }
            return BtFrame(VERSION, type, msgId, seq, total, flags, headerBytes, payload, actualCrc)
        }
    }

    object Type {
        const val DATA = 0
        const val ACK = 1
        const val NACK = 2
        const val PING = 3
        /** 业务自定义命令码范围 4..125；126/127 保留给内建类型。 */
        const val USER_COMMAND_FIRST = 4
        const val USER_COMMAND_LAST = 125
        const val BATCH = 126
        const val FILE_CHUNK = 127
    }

    object Flags {
        const val NEED_ACK = 1 shl 0
        const val COMPRESSED = 1 shl 1
        const val TRANSFER = 1 shl 2
        const val ENCRYPTED = 1 shl 3
        const val REPLY = 1 shl 4
        const val BATCH = 1 shl 5
    }
}
