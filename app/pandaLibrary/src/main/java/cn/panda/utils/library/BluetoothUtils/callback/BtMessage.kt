package cn.panda.utils.library.BluetoothUtils.callback

import java.nio.charset.Charset

/**
 * 收到的单条逻辑消息快照（对齐 HttpResponse 的不可变语义）。
 *
 * Header 由发送端默认头与单条覆盖头合并而来，查询时大小写不敏感。
 */
class BtMessage(
    val payload: ByteArray,
    val headers: Map<String, List<String>> = emptyMap(),
    val contentType: Int = 0,
    val msgId: Int = 0,
    val replyTo: Int? = null,
    val from: String? = null,
    val type: Int = 0,
    val elapsedMs: Long = 0L
) {
    /** 取同名头的第一个值（大小写不敏感）。 */
    fun header(name: String): String? = headerValues(name).firstOrNull()

    /** 取同名头的全部值（大小写不敏感）。 */
    fun headerValues(name: String): List<String> {
        headers.entries.firstOrNull { it.key.equals(name, ignoreCase = true) }
            ?.let { return it.value }
        return emptyList()
    }

    /** 按 UTF-8 或指定字符集解码 payload。 */
    @JvmOverloads
    fun asString(charset: Charset = Charsets.UTF_8): String = String(payload, charset)

    override fun toString(): String =
        "BtMessage(msgId=$msgId, type=$type, contentType=$contentType, from=$from, " +
            "size=${payload.size}, elapsedMs=$elapsedMs)"
}
