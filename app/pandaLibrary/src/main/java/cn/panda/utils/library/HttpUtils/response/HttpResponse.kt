package cn.panda.utils.library.HttpUtils.response

import java.nio.charset.Charset

/**
 * 完整响应快照（D3 / H2-1）。
 *
 * 旧回调只能拿到 `(code, body)`，拿不到：
 * - 响应头（`Set-Cookie` / `Content-Type` / 分片信息等）；
 * - 二进制 body；
 * - 非 2xx 时的错误体（服务端返回的 JSON 错误信息）。
 *
 * 这里把响应**一次性读完并快照**（不再持有 `okhttp3.Response`），
 * 回调拿到的是不可变数据，线程安全。
 *
 * @param code HTTP 状态码
 * @param message HTTP reason phrase（如 `OK` / `Not Found`）
 * @param headers 响应头（大小写不敏感查询，见 [header] / [headerValues]）
 * @param contentType 原始 `Content-Type`（可能带 charset）
 * @param bytes 成功响应体原始字节（失败时为 `null`）
 * @param errorBody 失败响应体文本（最多 1MB，超出截断；成功时为 `null`）
 * @param elapsedMs 本次请求耗时（毫秒）
 * @param isSuccessful 是否命中「成功判定」（默认 200..299，见 `strictSuccess()` / `successCodes()`）
 */
class HttpResponse(
    val code: Int,
    val message: String,
    val headers: Map<String, List<String>>,
    val contentType: String?,
    val bytes: ByteArray?,
    val errorBody: String?,
    val elapsedMs: Long,
    val isSuccessful: Boolean
) {

    /** 响应体文本：成功时是 body，失败时是 errorBody。 */
    val string: String?
        get() = when {
            bytes != null -> decode(bytes, contentType)
            errorBody != null -> errorBody
            else -> null
        }

    /** 取单个响应头（大小写不敏感）。 */
    fun header(name: String): String? = headerValues(name).firstOrNull()

    /** 取同名响应头的全部值（大小写不敏感）。 */
    fun headerValues(name: String): List<String> {
        headers.entries.firstOrNull { it.key.equals(name, ignoreCase = true) }
            ?.let { return it.value }
        return emptyList()
    }

    override fun toString(): String {
        return "HttpResponse(code=$code, message=$message, isSuccessful=$isSuccessful, " +
            "contentType=$contentType, elapsedMs=$elapsedMs)"
    }

    companion object {
        /** 按 `Content-Type` 里的 charset 解码；没有则用 UTF-8。 */
        fun decode(bytes: ByteArray, contentType: String?): String {
            return try {
                String(bytes, charsetOf(contentType))
            } catch (t: Throwable) {
                String(bytes, Charsets.UTF_8)
            }
        }

        /** 解析 `Content-Type` 里的 charset；没有或非法则返回 UTF-8。 */
        fun charsetOf(contentType: String?): Charset {
            val raw = contentType ?: return Charsets.UTF_8
            val index = raw.indexOf("charset=", ignoreCase = true)
            if (index < 0) return Charsets.UTF_8
            var value = raw.substring(index + "charset=".length).trim()
            val separator = value.indexOf(';')
            if (separator >= 0) value = value.substring(0, separator).trim()
            value = value.removeSurrounding("\"").removeSurrounding("'")
            return try {
                Charset.forName(value)
            } catch (t: Throwable) {
                Charsets.UTF_8
            }
        }
    }
}
