package cn.panda.utils.library.BluetoothUtils.payload

/** 单条发送请求描述（对齐 RequestBuilder 的链式配置）。 */
class BtSendRequest internal constructor(
    val body: BtBody,
    val headers: Map<String, List<String>>,
    val type: Int,
    val needAck: Boolean,
    val compress: CompressMode,
    val replyTo: Int?
) {
    fun mergedHeaders(defaultHeaders: Map<String, List<String>>): Map<String, List<String>> =
        BtHeaderCodec.mergeHeaders(defaultHeaders, headers)

    class Builder {
        private var body: BtBody? = null
        private val headers = LinkedHashMap<String, List<String>>()
        private var type: Int = 0
        private var needAck: Boolean = true
        private var compress: CompressMode = CompressMode.AUTO
        private var replyTo: Int? = null

        fun body(body: BtBody) = apply { this.body = body }
        fun header(name: String, value: String) = apply { headers[name] = listOf(value) }
        fun header(name: String, values: List<String>) = apply { headers[name] = values.toList() }
        fun headers(map: Map<String, List<String>>) = apply {
            for ((k, v) in map) headers[k] = v.toList()
        }
        fun type(type: Int) = apply { this.type = type }
        fun needAck(needAck: Boolean) = apply { this.needAck = needAck }
        fun compress(mode: CompressMode) = apply { this.compress = mode }
        fun replyTo(msgId: Int?) = apply { this.replyTo = msgId }

        fun build(): BtSendRequest = BtSendRequest(
            body = body ?: throw IllegalArgumentException("BtSendRequest.body is required"),
            headers = headers.toMap(),
            type = type,
            needAck = needAck,
            compress = compress,
            replyTo = replyTo
        )
    }

    companion object {
        @JvmStatic
        fun builder(): Builder = Builder()

        @JvmStatic
        fun of(body: BtBody): BtSendRequest = Builder().body(body).build()
    }
}

/** Kotlin DSL 入口：`link.send(btSendRequest { body = ...; header("k", "v") })`。 */
inline fun btSendRequest(block: BtSendRequest.Builder.() -> Unit): BtSendRequest =
    BtSendRequest.Builder().apply(block).build()
