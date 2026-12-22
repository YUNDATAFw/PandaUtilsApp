package cn.panda.utils.library.BluetoothUtils.payload

import cn.panda.utils.library.BluetoothUtils.model.BtError
import cn.panda.utils.library.BluetoothUtils.model.BtStage
import cn.panda.utils.library.Registry.MsgPackCodec
import java.io.IOException

/** 帧 Header 中的标准元数据（其余键为用户自定义头）。 */
data class BtHeaderMeta(
    val contentType: Int = BtContentType.RAW.code,
    val contentEncoding: Int = 0,
    val originalLength: Long = 0L,
    val transferId: Int? = null,
    val offset: Long? = null,
    val sha256: String? = null,
    val replyTo: Int? = null
)

/** 解码后的帧 Header。 */
data class BtHeader(
    val meta: BtHeaderMeta,
    val headers: Map<String, List<String>>
)

/**
 * 帧 Header 编解码（MessagePack，复用 Registry.MsgPackCodec）。
 *
 * 紧凑键：`ct / ce / cl / tid / off / sha / rid`；用户头按原键写入，
 * 多值用 List<String>，单值用 String 以省字节。
 */
object BtHeaderCodec {

    // 单字符紧凑键：默认 MTU 23（ATT 20B）下 15B 帧头仅余 5B，
    // 单键 MsgPack map 仅 4B，保证首片至少能携带 1B 载荷。
    private const val KEY_CT = "c"
    private const val KEY_CE = "e"
    private const val KEY_CL = "l"
    private const val KEY_TID = "t"
    private const val KEY_OFF = "o"
    private const val KEY_SHA = "s"
    private const val KEY_RID = "r"

    private val RESERVED_KEYS = setOf(KEY_CT, KEY_CE, KEY_CL, KEY_TID, KEY_OFF, KEY_SHA, KEY_RID)

    @JvmOverloads
    fun encode(
        headers: Map<String, List<String>> = emptyMap(),
        meta: BtHeaderMeta = BtHeaderMeta(),
        maxHeaderBytes: Int = 256
    ): ByteArray {
        val map = LinkedHashMap<String, Any?>()
        // 省略默认值，最小化默认 MTU 23 下的首片 Header 开销。
        if (meta.contentType != BtContentType.RAW.code) map[KEY_CT] = meta.contentType
        if (meta.contentEncoding != 0) map[KEY_CE] = meta.contentEncoding
        if (meta.originalLength > 0) map[KEY_CL] = meta.originalLength
        meta.transferId?.let { map[KEY_TID] = it }
        meta.offset?.let { map[KEY_OFF] = it }
        meta.sha256?.let { map[KEY_SHA] = it }
        meta.replyTo?.let { map[KEY_RID] = it }

        for ((key, values) in headers) {
            if (key in RESERVED_KEYS) continue
            when (values.size) {
                0 -> Unit
                1 -> map[key] = values[0]
                else -> map[key] = values.toList()
            }
        }

        val encoded = try {
            MsgPackCodec.pack(map)
        } catch (e: IOException) {
            throw BtError.Protocol(BtStage.SEND, "Header encode failed: ${e.message}", e)
        }
        if (encoded.size > maxHeaderBytes) {
            throw BtError.Protocol(
                BtStage.SEND,
                "Header size ${encoded.size}B exceeds maxHeaderBytes=$maxHeaderBytes"
            )
        }
        return encoded
    }

    fun decode(bytes: ByteArray): BtHeader {
        if (bytes.isEmpty()) return BtHeader(BtHeaderMeta(), emptyMap())
        val unpacked = try {
            MsgPackCodec.unpack(bytes)
        } catch (e: IOException) {
            throw BtError.Protocol(BtStage.RECEIVE, "Header decode failed: ${e.message}", e)
        }
        if (unpacked !is Map<*, *>) {
            throw BtError.Protocol(BtStage.RECEIVE, "Header is not a MessagePack map")
        }
        val custom = LinkedHashMap<String, List<String>>()
        var meta = BtHeaderMeta()
        for ((rawKey, rawValue) in unpacked) {
            val key = rawKey?.toString() ?: continue
            when (key) {
                KEY_CT -> meta = meta.copy(contentType = toInt(rawValue, KEY_CT))
                KEY_CE -> meta = meta.copy(contentEncoding = toInt(rawValue, KEY_CE))
                KEY_CL -> meta = meta.copy(originalLength = toLong(rawValue, KEY_CL))
                KEY_TID -> meta = meta.copy(transferId = toInt(rawValue, KEY_TID))
                KEY_OFF -> meta = meta.copy(offset = toLong(rawValue, KEY_OFF))
                KEY_SHA -> meta = meta.copy(sha256 = rawValue?.toString())
                KEY_RID -> meta = meta.copy(replyTo = toInt(rawValue, KEY_RID))
                else -> custom[key] = toStringList(rawValue)
            }
        }
        return BtHeader(meta, custom)
    }

    /** 合并默认头与单条覆盖头：同名覆盖，其它追加，大小写不敏感。 */
    @JvmStatic
    fun mergeHeaders(
        defaultHeaders: Map<String, List<String>>,
        overrideHeaders: Map<String, List<String>>
    ): Map<String, List<String>> {
        val result = LinkedHashMap<String, List<String>>()
        val index = HashMap<String, String>()
        for ((key, value) in defaultHeaders) {
            if (value.isEmpty()) continue
            result[key] = value.toList()
            index[key.lowercase()] = key
        }
        for ((key, value) in overrideHeaders) {
            if (value.isEmpty()) continue
            val existing = index[key.lowercase()]
            if (existing == null) {
                result[key] = value.toList()
                index[key.lowercase()] = key
            } else {
                result[existing] = value.toList()
            }
        }
        return result
    }

    private fun toInt(value: Any?, key: String): Int = when (value) {
        is Number -> value.toInt()
        is String -> value.toIntOrNull() ?: throw BtError.Protocol(BtStage.RECEIVE, "Invalid header $key")
        else -> throw BtError.Protocol(BtStage.RECEIVE, "Invalid header $key")
    }

    private fun toLong(value: Any?, key: String): Long = when (value) {
        is Number -> value.toLong()
        is String -> value.toLongOrNull() ?: throw BtError.Protocol(BtStage.RECEIVE, "Invalid header $key")
        else -> throw BtError.Protocol(BtStage.RECEIVE, "Invalid header $key")
    }

    private fun toStringList(value: Any?): List<String> = when (value) {
        null -> emptyList()
        is Collection<*> -> value.map { it.toString() }
        else -> listOf(value.toString())
    }
}
