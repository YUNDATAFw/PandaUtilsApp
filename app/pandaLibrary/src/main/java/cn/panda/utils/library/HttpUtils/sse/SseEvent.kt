package cn.panda.utils.library.HttpUtils.sse

import java.util.concurrent.ExecutorService

/**
 * Server-Sent Events 事件模型（H3-2）。
 *
 * @param data 事件数据；多行 `data:` 会用 `\n` 连接
 * @param event 事件类型（`event:` 字段），默认 `message`
 * @param id 事件 ID（`id:` 字段），用于断线续传的 `Last-Event-ID`
 * @param retryMillis 服务端建议的重连间隔（`retry:` 字段，毫秒）
 */
data class SseEvent(
    val data: String,
    val event: String = DEFAULT_EVENT,
    val id: String? = null,
    val retryMillis: Long? = null
) {
    /** 是否为 OpenAI 风格的 `[DONE]` 结束哨兵。 */
    fun isDone(): Boolean = data.trim() == DONE_SENTINEL

    companion object {
        const val DEFAULT_EVENT = "message"
        const val DONE_SENTINEL = "[DONE]"
    }
}

/** SSE 客户端配置。 */
data class SseConfig(
    /** 最大重连次数；`-1` 表示无限重连。 */
    val maxRetries: Int = 3,
    /** 首次重连间隔（毫秒），服务端 `retry:` 字段会覆盖它。 */
    val retryIntervalMs: Long = 3000L,
    /** 重连间隔上限（毫秒）。 */
    val maxRetryIntervalMs: Long = 60_000L,
    /** 心跳超时（毫秒）：超过该时间没收到任何数据就断开重连；`0` 表示关闭。 */
    val heartbeatTimeoutMs: Long = 0L,
    /** 初始 `Last-Event-ID`（断点续传起点）。 */
    val lastEventId: String? = null,
    /** 自定义执行器；`null` 表示由客户端自建单线程执行器（并在关闭时回收）。 */
    val executor: ExecutorService? = null
) {
    init {
        require(retryIntervalMs >= 0L) { "retryIntervalMs 不能为负数" }
        require(maxRetryIntervalMs >= 0L) { "maxRetryIntervalMs 不能为负数" }
    }
}

/** SSE 连接状态。 */
enum class SseState {
    IDLE,
    CONNECTING,
    CONNECTED,
    RECONNECTING,
    CLOSED,
    FAILED;

    /** 是否为终态。 */
    val isTerminal: Boolean get() = this == CLOSED || this == FAILED
}

/**
 * SSE 行解析器（H3-2）。
 *
 * 按 WHATWG 规范处理：
 * - 空行分发事件；
 * - `data:` 多行拼接（用 `\n`）；
 * - `event:` / `id:` / `retry:`；
 * - `:` 开头的注释行（常被用作心跳）忽略；
 * - 单行字段（没有冒号）等价于空值字段。
 *
 * 解析器有状态，可逐行 [feedLine]，流结束时调用 [finish] 分发最后一条事件。
 */
class SseParser {

    private val dataLines = ArrayList<String>()
    private var eventType: String? = null
    private var lastId: String? = null
    private var retryMillis: Long? = null

    /** 喂入一行（不含换行符）；返回本次分发的事件，未分发时返回 `null`。 */
    fun feedLine(line: String): SseEvent? {
        if (line.isEmpty()) return dispatch()

        // 注释行 / 心跳
        if (line[0] == ':') return null

        val colon = line.indexOf(':')
        val field = if (colon < 0) line else line.substring(0, colon)
        var value = if (colon < 0) "" else line.substring(colon + 1)
        if (value.startsWith(" ")) value = value.substring(1)

        when (field) {
            "data" -> dataLines.add(value)
            "event" -> eventType = value
            "id" -> if (!value.contains('\u0000')) lastId = value
            "retry" -> value.toLongOrNull()?.let { if (it >= 0L) retryMillis = it }
            // 未知字段按规范忽略
        }
        return null
    }

    /** 流结束时调用：把尚未以空行结尾的最后一条事件分发出去。 */
    fun finish(): SseEvent? = dispatch()

    private fun dispatch(): SseEvent? {
        if (dataLines.isEmpty()) {
            // 没有 data 的字段组不产生事件（例如只有 event:/id: 的块）
            eventType = null
            return null
        }
        val event = SseEvent(
            data = dataLines.joinToString("\n"),
            event = eventType ?: SseEvent.DEFAULT_EVENT,
            id = lastId,
            retryMillis = retryMillis
        )
        dataLines.clear()
        eventType = null
        return event
    }

    companion object {
        /** 一次性解析整段 SSE 文本（主要用于测试 / 调试）。 */
        fun parseAll(text: String): List<SseEvent> {
            val parser = SseParser()
            val result = mutableListOf<SseEvent>()
            text.split('\n').forEach { raw ->
                val line = raw.removeSuffix("\r")
                parser.feedLine(line)?.let(result::add)
            }
            parser.finish()?.let(result::add)
            return result
        }
    }
}
