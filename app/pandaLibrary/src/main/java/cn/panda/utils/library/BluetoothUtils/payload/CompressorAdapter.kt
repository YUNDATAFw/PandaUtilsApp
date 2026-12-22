package cn.panda.utils.library.BluetoothUtils.payload

import cn.panda.utils.library.BluetoothUtils.model.BtError
import cn.panda.utils.library.BluetoothUtils.model.BtStage
import cn.panda.utils.library.Registry.Compressor
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** 压缩/解压结果。 */
data class CompressedPayload(
    val bytes: ByteArray,
    val compressed: Boolean,
    val originalLength: Int
)

/**
 * 复用 Registry.Compressor 的压缩适配层。
 *
 * 压缩格式：`[originalLength:4 大端 | deflate bytes]`；压缩不划算时返回原数组。
 * 解压前强制校验 originalLength <= maxOriginalBytes，防解压炸弹。
 */
object CompressorAdapter {

    fun shouldCompress(
        size: Int,
        contentType: BtContentType,
        mode: CompressMode,
        threshold: Int
    ): Boolean {
        if (mode == CompressMode.NONE || !contentType.compressible) return false
        return mode == CompressMode.ALWAYS || size >= threshold
    }

    @JvmOverloads
    fun encode(
        payload: ByteArray,
        mode: CompressMode = CompressMode.AUTO,
        threshold: Int = Compressor.COMPRESS_THRESHOLD
    ): CompressedPayload {
        if (mode == CompressMode.NONE) {
            return CompressedPayload(payload, false, payload.size)
        }
        val compressed = Compressor.compress(payload, if (mode == CompressMode.ALWAYS) 1 else threshold)
        val didCompress = compressed !== payload
        return CompressedPayload(compressed, didCompress, payload.size)
    }

    fun decode(
        payload: ByteArray,
        compressed: Boolean,
        maxOriginalBytes: Int
    ): ByteArray {
        if (!compressed) {
            if (payload.size > maxOriginalBytes) {
                throw BtError.Protocol(BtStage.RECEIVE, "Payload ${payload.size}B exceeds maxMessageBytes=$maxOriginalBytes")
            }
            return payload
        }
        if (payload.size < 4) {
            throw BtError.Protocol(BtStage.RECEIVE, "Compressed payload too short")
        }
        val declared = ByteBuffer.wrap(payload, 0, 4).order(ByteOrder.BIG_ENDIAN).int
        if (declared < 0 || declared > maxOriginalBytes) {
            throw BtError.Protocol(
                BtStage.RECEIVE,
                "Decompressed length $declared out of allowed [0, $maxOriginalBytes]"
            )
        }
        return try {
            Compressor.decompress(payload, true)
        } catch (t: Throwable) {
            throw BtError.Protocol(BtStage.RECEIVE, "Decompression failed: ${t.message}", t)
        }
    }
}
