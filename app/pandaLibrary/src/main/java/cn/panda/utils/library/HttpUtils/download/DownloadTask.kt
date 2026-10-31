package cn.panda.utils.library.HttpUtils.download

import cn.panda.utils.library.HttpUtils.json.JsonCodec
import cn.panda.utils.library.HttpUtils.response.ProgressListener
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.RandomAccessFile
import java.security.MessageDigest
import java.util.concurrent.CountDownLatch
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.ThreadFactory
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference

/**
 * H3-1：独立下载任务。
 *
 * 与 `DownloadRequest`（请求构建器版本）的区别：
 * - 不依赖请求构建器的可变配置，创建后配置固定，可安全地放进队列 / 重试；
 * - 单连接与多连接共用同一套状态机、限速器、进度回调；
 * - 断点续传元数据 (`.downloadmeta`) 持久化，进程被杀后仍可续传；
 * - 取消、失败、完成都只有一次终态，[state] 可随时查询；
 * - 不吞异常：失败原因通过 [lastError] 暴露。
 *
 * 使用方式：
 * ```
 * DownloadTask(client, url, File(dir, "a.apk"), DownloadConfig(threadCount = 4, resume = true))
 *     .onProgress { downloaded, total, done -> ... }
 *     .onFinished { state, error -> ... }
 *     .start()
 * ```
 *
 * 注意：进度回调在下载线程上执行，不要在里面做耗时操作。
 */
class DownloadTask(
    private val client: OkHttpClient,
    private val url: String,
    private val targetFile: File,
    private val config: DownloadConfig = DownloadConfig()
) {

    private val stateRef = AtomicReference(DownloadState.IDLE)
    private val lastErrorRef = AtomicReference<Throwable?>(null)
    private val startedRef = AtomicBoolean(false)
    private val canceled = AtomicBoolean(false)
    private val done = CountDownLatch(1)

    private val progressListenerRef = AtomicReference<ProgressListener?>(null)
    private val stateListenerRef = AtomicReference<((DownloadState, DownloadState) -> Unit)?>(null)
    private val finishedListenerRef = AtomicReference<((DownloadState, Throwable?) -> Unit)?>(null)

    private val callRef = AtomicReference<okhttp3.Call?>(null)
    private val executorRef = AtomicReference<ExecutorService?>(null)

    private val totalBytes = AtomicLong(-1L)
    private val downloadedBytes = AtomicLong(0L)

    private val rateLimiter =
        if (config.speedLimitBytesPerSecond > 0L) TokenBucket(config.speedLimitBytesPerSecond) else null

    private val metaFile: File =
        File(targetFile.parentFile ?: File("."), targetFile.name + METADATA_SUFFIX)

    private val progressLock = Any()
    private var lastNotifyAt = 0L
    private var lastSpeedAt = 0L
    private var lastSpeedBytes = 0L

    @Volatile
    private var metadata: DownloadMetadata? = null

    /** 是否真正开始写过目标文件（失败清理时不能误删用户原有文件）。 */
    @Volatile
    private var targetOpened = false

    /** 当前状态。 */
    val state: DownloadState get() = stateRef.get()

    /** 失败原因（成功 / 取消时为 `null`）。 */
    val lastError: Throwable? get() = lastErrorRef.get()

    /** 已下载字节数。 */
    val downloadedSize: Long get() = downloadedBytes.get()

    /** 文件总大小；未知时为 `-1`。 */
    val totalSize: Long get() = totalBytes.get()

    /** 断点续传元数据文件。 */
    fun metadataFile(): File = metaFile

    // ------------------------------------------------------------ 回调注册

    /** 进度回调（含速度 / 剩余时间）。 */
    fun progress(listener: ProgressListener): DownloadTask {
        progressListenerRef.set(listener)
        return this
    }

    /** 进度回调的 lambda 简写。 */
    fun onProgress(block: (downloaded: Long, total: Long, done: Boolean) -> Unit): DownloadTask {
        return progress(ProgressListener.create(block))
    }

    /** 状态变更回调。 */
    fun onStateChange(block: (old: DownloadState, new: DownloadState) -> Unit): DownloadTask {
        stateListenerRef.set(block)
        return this
    }

    /** 终态回调（完成 / 失败 / 取消都会触发一次）。 */
    fun onFinished(block: (state: DownloadState, error: Throwable?) -> Unit): DownloadTask {
        finishedListenerRef.set(block)
        return this
    }

    // ------------------------------------------------------------ 生命周期

    /**
     * 异步启动下载。
     *
     * @throws IllegalStateException 同一个任务被启动两次
     */
    fun start(): DownloadTask {
        checkStartable()
        setState(DownloadState.RUNNING)
        val executor = Executors.newSingleThreadExecutor(daemonFactory("PandaDownload"))
        executorRef.set(executor)
        executor.execute {
            try {
                runDownload()
            } finally {
                executor.shutdown()
            }
        }
        return this
    }

    /**
     * 在当前线程同步下载。
     *
     * @return `true` 表示下载完成；失败 / 取消返回 `false`（原因见 [lastError] / [state]）
     */
    fun execute(): Boolean {
        checkStartable()
        setState(DownloadState.RUNNING)
        runDownload()
        return state == DownloadState.COMPLETED
    }

    /** 取消下载。已完成或已取消时为 no-op（H1-2 语义）。 */
    fun cancel() {
        if (state.isTerminal) return
        canceled.set(true)
        callRef.getAndSet(null)?.cancel()
    }

    /** 等待终态。 */
    fun await(timeout: Long, unit: TimeUnit): Boolean = done.await(timeout, unit)

    /** 等待终态（默认 10 分钟）。 */
    fun await(): Boolean = done.await(config.timeoutMinutes, TimeUnit.MINUTES)

    /** 释放线程资源（不会取消正在进行的下载，请先 [cancel]）。 */
    fun shutdown() {
        executorRef.getAndSet(null)?.shutdownNow()
    }

    // ------------------------------------------------------------ 执行主体

    private fun checkStartable() {
        if (!startedRef.compareAndSet(false, true)) {
            throw IllegalStateException("DownloadTask 已经启动过，不能重复启动")
        }
    }

    private fun runDownload() {
        var terminal: DownloadState = DownloadState.FAILED
        try {
            prepareTarget()
            if (canceled.get()) throw CanceledException()
            if (config.threadCount <= 1) {
                downloadSingleConnection()
            } else {
                downloadMultiConnection()
            }
            terminal = DownloadState.COMPLETED
        } catch (e: Throwable) {
            if (canceled.get() || e is CanceledException || e is InterruptedException) {
                lastErrorRef.set(null)
                terminal = DownloadState.CANCELED
            } else {
                lastErrorRef.set(e)
                terminal = DownloadState.FAILED
            }
        } finally {
            callRef.set(null)
            if (terminal == DownloadState.FAILED || terminal == DownloadState.CANCELED) {
                // 非续传场景下失败 / 取消即清理，避免留下看似完整的半成品。
                if (!config.resume) {
                    cleanupArtifacts(deleteTarget = targetOpened && !targetFileCompleted())
                }
            }
            if (terminal == DownloadState.COMPLETED) {
                cleanupArtifacts(deleteTarget = false)
            }
            setState(terminal)
            done.countDown()
            notifyFinished(terminal, lastErrorRef.get())
        }
    }

    private fun targetFileCompleted(): Boolean {
        val expected = config.expectedFileSize
        return expected > 0L && targetFile.length() == expected
    }

    private fun prepareTarget() {
        targetFile.parentFile?.mkdirs()
        if (targetFile.exists()) {
            when {
                // 续传优先：保留已有内容，不能因为 overwrite 把续传起点删掉
                config.resume -> Unit
                config.overwrite -> {
                    targetFile.delete()
                    metaFile.delete()
                }
                else -> throw IOException("文件已存在：${targetFile.path}")
            }
        }
        if (!config.resume) metaFile.delete()
    }

    // ------------------------------------------------------------ 单连接

    private fun downloadSingleConnection() {
        val offset = if (config.resume && targetFile.exists()) targetFile.length() else 0L
        val request = newRequest(if (offset > 0L) "bytes=$offset-" else null)
        val call = client.newCall(request)
        callRef.set(call)

        call.execute().use { response ->
            if (!response.isSuccessful) {
                throw IOException("下载失败：HTTP ${response.code} ${response.message}")
            }
            if (offset > 0L && response.code != 206) {
                // 服务器忽略了 Range，继续追加会污染原文件。
                throw IOException("服务器不支持断点续传（返回 ${response.code}），已保留原文件")
            }
            if (offset > 0L) {
                val rangeStart = parseContentRangeStart(response.header("Content-Range"))
                if (rangeStart != null && rangeStart != offset) {
                    throw IOException("Content-Range 起点 $rangeStart 与续传偏移 $offset 不一致")
                }
            }

            val body = response.body ?: throw IOException("响应体为空")
            val contentLength = body.contentLength()
            val total = when {
                offset > 0L && contentLength >= 0L -> offset + contentLength
                else -> contentLength
            }
            totalBytes.set(total)
            downloadedBytes.set(offset)
            validateExpectedSize(total)

            targetOpened = true
            FileOutputStream(targetFile, offset > 0L).use { output ->
                body.byteStream().use { input ->
                    copyStream(input, output, offset, total)
                }
            }
        }

        ensureNotCanceled()
        verifyMd5()
        notifyDone()
        if (config.resume && metadata != null) metaFile.delete()
    }

    private fun copyStream(
        input: java.io.InputStream,
        output: java.io.OutputStream,
        startOffset: Long,
        total: Long
    ) {
        val buffer = ByteArray(config.bufferSize)
        var downloaded = startOffset
        while (true) {
            ensureNotCanceled()
            val read = input.read(buffer)
            if (read == -1) break
            output.write(buffer, 0, read)
            downloaded += read
            downloadedBytes.set(downloaded)
            rateLimiter?.acquire(read.toLong())
            notifyProgress(downloaded, total, false)
        }
        // 长度可校验时必须严格一致
        if (total >= 0L && downloaded != total) {
            throw IOException("下载长度不一致：期望 $total，实际 $downloaded")
        }
    }

    // ------------------------------------------------------------ 多连接

    private fun downloadMultiConnection() {
        val total = resolveTotalSize()
        if (total <= 0L) throw IOException("无法获取文件大小，不能分片下载")
        totalBytes.set(total)
        validateExpectedSize(total)

        val chunkCount = config.threadCount
        val bounds = computeChunkBounds(total, chunkCount)
        val meta = loadOrCreateMetadata(total, bounds)
        metadata = meta

        val pool = Executors.newFixedThreadPool(chunkCount, daemonFactory("PandaDownload-chunk"))
        val futures = ArrayList<Future<*>>(chunkCount)
        var success = false

        try {
            for (index in 0 until chunkCount) {
                futures += pool.submit { downloadChunk(index, bounds[index], total) }
            }
            pool.shutdown()
            if (!pool.awaitTermination(config.timeoutMinutes, TimeUnit.MINUTES)) {
                pool.shutdownNow()
                throw IOException("分片下载超时")
            }
            // 传播分片异常
            futures.forEach { future ->
                try {
                    future.get()
                } catch (e: java.util.concurrent.ExecutionException) {
                    throw e.cause ?: e
                }
            }

            ensureNotCanceled()
            mergeChunks(total)
            verifyMd5()
            notifyDone()
            success = true
        } finally {
            pool.shutdownNow()
            if (success) {
                bounds.indices.forEach { partFile(it).delete() }
                metaFile.delete()
            }
        }
    }

    private fun downloadChunk(index: Int, bound: ChunkBound, total: Long) {
        ensureNotCanceled()
        val part = partFile(index)
        val expectedLength = bound.end - bound.start + 1L

        var offset = if (config.resume && part.exists()) {
            part.length().coerceIn(0L, expectedLength)
        } else {
            if (part.exists() && !config.resume) part.delete()
            0L
        }
        if (offset == expectedLength) {
            downloadedBytes.addAndGet(expectedLength)
            return
        }
        if (part.exists() && part.length() != offset) {
            RandomAccessFile(part, "rw").use { it.setLength(offset) }
        }

        val rangeStart = bound.start + offset
        val request = newRequest("bytes=$rangeStart-${bound.end}")
        val call = client.newCall(request)
        callRef.set(call)

        call.execute().use { response ->
            if (response.code != 206) {
                throw IOException("分片 $index 不支持 Range（返回 ${response.code}）")
            }
            val actualStart = parseContentRangeStart(response.header("Content-Range"))
            if (actualStart != null && actualStart != rangeStart) {
                throw IOException("分片 $index Content-Range 起点 $actualStart 与请求 $rangeStart 不一致")
            }
            val body = response.body ?: throw IOException("分片 $index 响应体为空")

            RandomAccessFile(part, "rw").use { output ->
                output.seek(offset)
                body.byteStream().use { input ->
                    val buffer = ByteArray(config.bufferSize)
                    while (true) {
                        ensureNotCanceled()
                        val read = input.read(buffer)
                        if (read == -1) break
                        output.write(buffer, 0, read)
                        offset += read
                        downloadedBytes.addAndGet(read.toLong())
                        rateLimiter?.acquire(read.toLong())
                        notifyProgress(downloadedBytes.get(), total, false)
                    }
                }
            }
        }

        if (part.length() != expectedLength) {
            throw IOException("分片 $index 长度不一致：期望 $expectedLength，实际 ${part.length()}")
        }
        updateChunkMetadata(index, bound, offset)
    }

    private fun mergeChunks(total: Long) {
        targetOpened = true
        RandomAccessFile(targetFile, "rw").use { output ->
            output.setLength(0)
            val buffer = ByteArray(config.bufferSize)
            for (index in 0 until config.threadCount) {
                RandomAccessFile(partFile(index), "r").use { input ->
                    while (true) {
                        ensureNotCanceled()
                        val read = input.read(buffer)
                        if (read == -1) break
                        output.write(buffer, 0, read)
                    }
                }
            }
        }
        if (targetFile.length() != total) {
            throw IOException("合并后大小不一致：期望 $total，实际 ${targetFile.length()}")
        }
    }

    private fun resolveTotalSize(): Long {
        ensureNotCanceled()
        val headCall = client.newCall(newRequest(null).newBuilder().head().build())
        callRef.set(headCall)
        headCall.execute().use { response ->
            if (response.isSuccessful) {
                val length = response.header("Content-Length")?.toLongOrNull() ?: -1L
                if (length > 0L) return length
            }
        }

        ensureNotCanceled()
        val probeCall = client.newCall(newRequest("bytes=0-0"))
        callRef.set(probeCall)
        probeCall.execute().use { response ->
            if (response.code == 206) {
                parseContentRangeTotal(response.header("Content-Range"))?.let { total ->
                    if (total > 0L) return total
                }
            }
            val length = response.header("Content-Length")?.toLongOrNull() ?: -1L
            if (response.isSuccessful && length > 0L) return length
        }
        return -1L
    }

    // ------------------------------------------------------------ 元数据

    private fun loadOrCreateMetadata(total: Long, bounds: List<ChunkBound>): DownloadMetadata {
        if (config.resume) {
            val loaded = DownloadMetadata.load(metaFile)
            if (loaded != null && loaded.url == url && loaded.totalSize == total) {
                if (loaded.chunks.size == config.threadCount) return loaded
            }
        }
        val meta = DownloadMetadata(
            url = url,
            totalSize = total,
            chunks = MutableList(config.threadCount) { index ->
                ChunkMeta(
                    index = index,
                    start = bounds[index].start,
                    end = bounds[index].end,
                    downloaded = 0L
                )
            }
        )
        saveMetadata(meta)
        return meta
    }

    private fun updateChunkMetadata(index: Int, bound: ChunkBound, downloaded: Long) {
        val meta = metadata ?: return
        if (index !in meta.chunks.indices) return
        meta.chunks[index] = ChunkMeta(index, bound.start, bound.end, downloaded)
        saveMetadata(meta)
    }

    private fun saveMetadata(meta: DownloadMetadata) {
        if (!config.resume) return
        synchronized(meta) {
            meta.updatedAt = System.currentTimeMillis()
            try {
                metaFile.parentFile?.mkdirs()
                metaFile.writeText(JsonCodec.DEFAULT.encode(meta))
            } catch (_: Throwable) {
                // 元数据写入失败不影响下载本身
            }
        }
    }

    // ------------------------------------------------------------ 校验 / 收尾

    private fun validateExpectedSize(actual: Long) {
        val expected = config.expectedFileSize
        if (expected > 0L && actual > 0L && expected != actual) {
            throw IOException("文件大小校验失败：期望 $expected，实际 $actual")
        }
    }

    private fun verifyMd5() {
        val expected = config.expectedMd5 ?: return
        if (!verifyFileMd5(targetFile, expected)) {
            targetFile.delete()
            metaFile.delete()
            throw IOException("MD5 校验失败：${targetFile.path}")
        }
    }

    private fun verifyFileMd5(file: File, expectedMd5: String): Boolean {
        val digest = MessageDigest.getInstance("MD5")
        file.inputStream().use { input ->
            val buffer = ByteArray(config.bufferSize)
            while (true) {
                val read = input.read(buffer)
                if (read == -1) break
                digest.update(buffer, 0, read)
            }
        }
        val md5 = digest.digest().joinToString("") { "%02x".format(it) }
        return md5.equals(expectedMd5, ignoreCase = true)
    }

    private fun notifyDone() {
        val downloaded = downloadedBytes.get().let { if (it > 0L) it else targetFile.length() }
        downloadedBytes.set(downloaded)
        val total = totalBytes.get().let { if (it > 0L) it else downloaded }
        totalBytes.set(total)
        notifyProgress(downloaded, total, true)
    }

    private fun cleanupArtifacts(deleteTarget: Boolean) {
        (0 until config.threadCount).forEach { partFile(it).delete() }
        metaFile.delete()
        if (deleteTarget && targetFile.exists()) targetFile.delete()
    }

    // ------------------------------------------------------------ 网络请求

    private fun newRequest(range: String?): Request {
        val builder = Request.Builder().url(resolvedUrl()).get()
        range?.let { builder.header("Range", it) }
        return builder.build()
    }

    private fun resolvedUrl(): okhttp3.HttpUrl {
        val raw = try {
            url.toHttpUrl()
        } catch (e: IllegalArgumentException) {
            "https://$url".toHttpUrl()
        }
        return raw
    }

    private fun partFile(index: Int): File =
        File(targetFile.parentFile ?: File("."), "${targetFile.name}.part$index")

    // ------------------------------------------------------------ 进度

    private fun notifyProgress(downloaded: Long, total: Long, finished: Boolean) {
        val listener = progressListenerRef.get() ?: return
        val now = System.currentTimeMillis()
        synchronized(progressLock) {
            if (!finished && now - lastNotifyAt < config.progressThrottleMs) return
            lastNotifyAt = now
            if (now - lastSpeedAt >= SPEED_SAMPLE_MS || finished) {
                val elapsed = now - lastSpeedAt
                if (lastSpeedAt > 0L && elapsed > 0L) {
                    val speed = (downloaded - lastSpeedBytes) * 1000L / elapsed
                    safeInvoke { listener.onSpeed(speed) }
                    if (!finished && speed > 0L && total > downloaded) {
                        safeInvoke { listener.onRemainingTime((total - downloaded) / speed) }
                    }
                }
                lastSpeedAt = now
                lastSpeedBytes = downloaded
            }
        }
        safeInvoke { listener.onProgress(downloaded, total, finished) }
    }

    private inline fun safeInvoke(block: () -> Unit) {
        try {
            block()
        } catch (_: Throwable) {
            // 进度 / 速度回调异常只影响展示
        }
    }

    // ------------------------------------------------------------ 状态

    private fun setState(newState: DownloadState) {
        while (true) {
            val old = stateRef.get()
            if (old == newState) return
            if (!stateRef.compareAndSet(old, newState)) continue
            val listener = stateListenerRef.get()
            if (listener != null) {
                try {
                    listener(old, newState)
                } catch (_: Throwable) {
                    // 回调异常不影响状态机
                }
            }
            return
        }
    }

    private fun notifyFinished(state: DownloadState, error: Throwable?) {
        val listener = finishedListenerRef.get() ?: return
        try {
            listener(state, error)
        } catch (_: Throwable) {
            // ignore
        }
    }

    private fun ensureNotCanceled() {
        if (canceled.get() || Thread.currentThread().isInterrupted) throw CanceledException()
    }

    // ------------------------------------------------------------ 工具类

    private fun daemonFactory(prefix: String): ThreadFactory = ThreadFactory { runnable ->
        Thread(runnable, "$prefix-${THREAD_SEQ.incrementAndGet()}").apply { isDaemon = true }
    }

    companion object {
        private const val METADATA_SUFFIX = ".downloadmeta"
        private const val SPEED_SAMPLE_MS = 1000L
        private val THREAD_SEQ = AtomicLong(0L)
    }
}

/** 下载状态。 */
enum class DownloadState {
    IDLE,
    RUNNING,
    COMPLETED,
    FAILED,
    CANCELED;

    /** 是否为终态。 */
    val isTerminal: Boolean get() = this == COMPLETED || this == FAILED || this == CANCELED
}

/** 下载配置。 */
data class DownloadConfig(
    /** 连接数，`1` 表示单连接（默认）。 */
    val threadCount: Int = 1,
    /** 是否断点续传（默认关闭，与旧 `DownloadRequest` 保持一致）。 */
    val resume: Boolean = false,
    /** 目标文件已存在时是否覆盖。 */
    val overwrite: Boolean = false,
    /** 限速（字节/秒），`0` 表示不限速。 */
    val speedLimitBytesPerSecond: Long = 0L,
    /** 期望文件大小（字节），`<0` 表示不校验。 */
    val expectedFileSize: Long = -1L,
    /** 期望 MD5，`null` 表示不校验。 */
    val expectedMd5: String? = null,
    /** 缓冲区大小。 */
    val bufferSize: Int = 8192,
    /** 进度回调节流（毫秒）。 */
    val progressThrottleMs: Long = 100L,
    /** 单次下载超时（分钟）。 */
    val timeoutMinutes: Long = 10L
) {
    init {
        require(threadCount >= 1) { "threadCount 必须 >= 1" }
        require(bufferSize > 0) { "bufferSize 必须 > 0" }
    }
}

/**
 * 断点续传元数据。
 *
 * 字段全部给默认值，[JsonCodec] 通过无参构造创建实例后逐字段回填。
 */
data class DownloadMetadata(
    var url: String = "",
    var totalSize: Long = -1L,
    var chunks: MutableList<ChunkMeta> = mutableListOf(),
    var updatedAt: Long = 0L
) {
    companion object {
        fun load(file: File): DownloadMetadata? {
            if (!file.exists()) return null
            return try {
                JsonCodec.DEFAULT.decode(file.readText(), DownloadMetadata::class.java)
            } catch (_: Throwable) {
                null
            }
        }
    }
}

/** 单个分片的续传进度（仅用于持久化，实际偏移以分片文件长度为准）。 */
data class ChunkMeta(
    var index: Int = 0,
    var start: Long = 0L,
    var end: Long = 0L,
    var downloaded: Long = 0L
)

internal data class ChunkBound(val start: Long, val end: Long)

internal fun computeChunkBounds(total: Long, count: Int): List<ChunkBound> {
    require(count >= 1) { "count 必须 >= 1" }
    if (total <= 0L) return emptyList()
    val chunkSize = total / count
    return (0 until count).map { index ->
        val start = index * chunkSize
        val end = if (index == count - 1) total - 1L else (index + 1) * chunkSize - 1L
        ChunkBound(start, end)
    }
}

/** `Content-Range: bytes 100-199/1000` → `100`。 */
internal fun parseContentRangeStart(value: String?): Long? {
    val raw = value ?: return null
    val prefix = raw.substringBefore(' ')
    if (!prefix.equals("bytes", ignoreCase = true)) return null
    val range = raw.substringAfter(' ').substringBefore('/')
    return range.substringBefore('-').toLongOrNull()
}

/** `Content-Range: bytes 100-199/1000` → `1000`。 */
internal fun parseContentRangeTotal(value: String?): Long? {
    val raw = value ?: return null
    val slash = raw.indexOf('/')
    if (slash < 0 || slash == raw.lastIndex) return null
    return raw.substring(slash + 1).trim().toLongOrNull()
}

internal class CanceledException : IOException("下载已取消")

/**
 * 平滑令牌桶限速器（字节/秒）。
 *
 * 按「下一次可发送时间」排队，避免按块 sleep 造成的抖动。
 */
internal class TokenBucket(private val bytesPerSecond: Long) {

    private var nextFreeNanos = System.nanoTime()

    fun acquire(bytes: Long) {
        if (bytesPerSecond <= 0L || bytes <= 0L) return
        val now = System.nanoTime()
        val waitNanos = synchronized(this) {
            val start = maxOf(now, nextFreeNanos)
            nextFreeNanos = start + bytes * 1_000_000_000L / bytesPerSecond
            start - now
        }
        if (waitNanos > 0L) {
            try {
                Thread.sleep(waitNanos / 1_000_000L, (waitNanos % 1_000_000L).toInt())
            } catch (e: InterruptedException) {
                Thread.currentThread().interrupt()
                throw CanceledException()
            }
        }
    }
}
