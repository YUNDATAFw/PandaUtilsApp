package cn.panda.utils.library.HttpUtils.upload

import cn.panda.utils.library.HttpUtils.response.ProgressListener
import okhttp3.MediaType
import okhttp3.RequestBody
import okio.Buffer
import okio.BufferedSink
import okio.ForwardingSink
import okio.buffer
import java.io.File
import java.io.IOException
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/**
 * H3-4：通用上传进度包装器。
 *
 * 与旧实现的区别：
 * 1. 可以包装**任意** [RequestBody]（文件 / 表单 / JSON / 分段流），不需要知道底层类型；
 * 2. 在 okio 的 `Sink` 层统计字节，`writeUtf8` / `writeAll` 等所有写入方式都能覆盖；
 * 3. 进度回调节流（默认 100ms），并额外提供速度 / 剩余时间；
 * 4. [cancel] 后在下一次写块时抛 [IOException]，OkHttp 会把请求标记为失败；
 * 5. 回调异常被隔离，不会污染上传结果；完成回调恰好一次。
 *
 * 用法：
 * ```
 * val body = ProgressRequestBody(
 *     RequestBody.create(mediaType, file),
 *     ProgressListener.create { current, total, done -> ... }
 * )
 * ```
 */
class ProgressRequestBody(
    private val delegate: RequestBody,
    private val listener: ProgressListener,
    private val throttleMs: Long = DEFAULT_THROTTLE_MS
) : RequestBody() {

    private val canceled = AtomicBoolean(false)
    private val written = AtomicLong(0L)
    private val doneNotified = AtomicBoolean(false)

    private var lastNotifyAt = 0L
    private var lastSpeedAt = 0L
    private var lastSpeedBytes = 0L

    /** 取消上传：下一次写块时抛出 [IOException]。 */
    fun cancel() {
        canceled.set(true)
    }

    /** 是否已取消。 */
    val isCanceled: Boolean get() = canceled.get()

    /** 当前已上传字节数。 */
    val uploadedBytes: Long get() = written.get()

    override fun contentType(): MediaType? = delegate.contentType()

    override fun contentLength(): Long = delegate.contentLength()

    override fun isOneShot(): Boolean = delegate.isOneShot()

    override fun writeTo(sink: BufferedSink) {
        resetState()
        val total = contentLength()
        val countingSink = object : ForwardingSink(sink) {
            override fun write(source: Buffer, byteCount: Long) {
                if (canceled.get()) throw IOException("上传已取消")
                super.write(source, byteCount)
                val current = written.addAndGet(byteCount)
                notifyProgress(current, total, false)
            }
        }
        val buffered = countingSink.buffer()
        delegate.writeTo(buffered)
        // 把缓冲区里剩余的数据刷到 countingSink，保证字节统计完整
        buffered.flush()
        notifyProgress(written.get().coerceAtLeast(0L), total, true)
    }

    private fun resetState() {
        written.set(0L)
        doneNotified.set(false)
        lastNotifyAt = 0L
        lastSpeedAt = 0L
        lastSpeedBytes = 0L
    }

    private fun notifyProgress(current: Long, total: Long, finished: Boolean) {
        val now = System.currentTimeMillis()
        if (!finished && now - lastNotifyAt < throttleMs) return
        lastNotifyAt = now

        if (now - lastSpeedAt >= SPEED_SAMPLE_MS) {
            val elapsed = now - lastSpeedAt
            if (lastSpeedAt > 0L && elapsed > 0L) {
                val speed = (current - lastSpeedBytes) * 1000L / elapsed
                safeInvoke { listener.onSpeed(speed) }
                if (!finished && speed > 0L && total > current) {
                    safeInvoke { listener.onRemainingTime((total - current) / speed) }
                }
            }
            lastSpeedAt = now
            lastSpeedBytes = current
        }

        if (finished) {
            if (!doneNotified.compareAndSet(false, true)) return
            val reported = if (total > 0L) total else current
            safeInvoke { listener.onProgress(reported, reported, true) }
        } else {
            safeInvoke { listener.onProgress(current, total, false) }
        }
    }

    private inline fun safeInvoke(block: () -> Unit) {
        try {
            block()
        } catch (_: Throwable) {
            // 进度回调异常不影响上传
        }
    }

    companion object {
        const val DEFAULT_THROTTLE_MS = 100L
        private const val SPEED_SAMPLE_MS = 1000L
    }
}

/**
 * 分段上传请求体（H3-4）。
 *
 * 适合大文件：按 [segmentSize] 读取，避免一次性申请大缓冲；每段可检查取消。
 * 如果只是想在普通文件上传时看进度，直接用 [ProgressRequestBody] 包装即可。
 */
class SegmentedRequestBody(
    private val file: File,
    private val mediaType: MediaType,
    private val listener: ProgressListener,
    private val segmentSize: Int = DEFAULT_SEGMENT_SIZE,
    private val throttleMs: Long = ProgressRequestBody.DEFAULT_THROTTLE_MS
) : RequestBody() {

    init {
        require(segmentSize > 0) { "segmentSize 必须 > 0" }
    }

    private val canceled = AtomicBoolean(false)
    private val written = AtomicLong(0L)
    private var lastNotifyAt = 0L

    /** 取消上传：下一次读文件前抛 [IOException]。 */
    fun cancel() {
        canceled.set(true)
    }

    override fun contentType(): MediaType = mediaType

    override fun contentLength(): Long = file.length()

    override fun isOneShot(): Boolean = false

    override fun writeTo(sink: BufferedSink) {
        val total = file.length()
        written.set(0L)
        lastNotifyAt = 0L

        file.inputStream().use { input ->
            val buffer = ByteArray(segmentSize)
            while (true) {
                if (canceled.get()) throw IOException("上传已取消")
                val read = input.read(buffer)
                if (read == -1) break
                sink.write(buffer, 0, read)
                val current = written.addAndGet(read.toLong())
                val now = System.currentTimeMillis()
                if (now - lastNotifyAt >= throttleMs) {
                    lastNotifyAt = now
                    safeInvoke { listener.onProgress(current, total, false) }
                }
            }
        }
        sink.flush()
        safeInvoke { listener.onProgress(total, total, true) }
    }

    private inline fun safeInvoke(block: () -> Unit) {
        try {
            block()
        } catch (_: Throwable) {
            // ignore
        }
    }

    companion object {
        const val DEFAULT_SEGMENT_SIZE = 1024 * 1024
    }
}
