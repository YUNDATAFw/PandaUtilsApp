package cn.panda.utils.library.HttpUtils.request

import cn.panda.utils.library.HttpUtils.response.ProgressListener
import okhttp3.HttpUrl
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.security.MessageDigest
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

/**
 * 下载请求实现。
 *
 * H1-3 修复点：
 * 1. 默认**单连接**下载（D4），`multiThread(n)` 才显式开启分片；
 * 2. 分片的 HEAD / Range 请求复用 header / query / tag / `Connection: close`；
 * 3. 断点续传必须收到 `206`，服务器忽略 `Range` 返回 `200` 时直接失败，**不污染**原文件；
 * 4. 合并前 `setLength(0)` 截断，避免覆盖更小文件时残留旧字节；
 * 5. 分片结束用 `awaitTermination`，不再忙等；失败会清理分片文件；
 * 6. 回调统一走 [CallbackEngine]（D11），支持取消、异常隔离、完成仅一次。
 */
class DownloadRequestImpl(
    client: okhttp3.OkHttpClient,
    url: String
) : BaseRequestBuilder<DownloadRequest>(client, url), DownloadRequest {

    private var targetFile: File? = null
    private var resumeEnabled = false
    private var threadCount = 1
    private var progressListener: ProgressListener? = null
    private var speedLimit = 0L
    private var expectedMd5: String? = null
    private var overwrite = false

    private val throttleAnchor: Long = System.currentTimeMillis()

    // 下载特有方法
    override fun to(file: File): DownloadRequest {
        this.targetFile = file
        file.parentFile?.mkdirs()
        return this
    }

    override fun to(path: String): DownloadRequest = to(File(path))

    override fun resume(enabled: Boolean): DownloadRequest {
        this.resumeEnabled = enabled
        return this
    }

    override fun multiThread(threadCount: Int): DownloadRequest {
        require(threadCount >= 1) { "threadCount must be >= 1" }
        this.threadCount = threadCount
        return this
    }

    override fun progress(listener: ProgressListener): DownloadRequest {
        this.progressListener = listener
        return this
    }

    override fun onProgress(block: (Long, Long, Boolean) -> Unit): DownloadRequest {
        this.progressListener = ProgressListener.create(block)
        return this
    }

    override fun speedLimit(bytesPerSecond: Long): DownloadRequest {
        this.speedLimit = bytesPerSecond
        return this
    }

    override fun verifyMd5(md5: String): DownloadRequest {
        this.expectedMd5 = md5
        return this
    }

    override fun overwrite(overwrite: Boolean): DownloadRequest {
        this.overwrite = overwrite
        return this
    }

    // ------------------------------------------------------------ 请求构建

    /** 统一的 URL（含 query）。 */
    private fun resolvedUrl(): HttpUrl {
        val builder = resolveUrl().newBuilder()
        queries.forEach { (k, v) -> builder.addQueryParameter(k, v) }
        return builder.build()
    }

    /** 所有下载请求（HEAD / 单连接 / 分片）都走这里，保证配置不丢。 */
    private fun newRequest(method: String, range: String? = null): Request {
        val builder = Request.Builder()
            .url(resolvedUrl())
            .applyCommonConfig()
        if (method == "HEAD") builder.head() else builder.get()
        range?.let { builder.header("Range", it) }
        return builder.build()
    }

    override fun buildRequest(): Request = newRequest("GET", currentRangeHeader())

    private fun currentRangeHeader(): String? {
        if (!resumeEnabled) return null
        val file = targetFile ?: return null
        if (!file.exists() || file.length() <= 0L) return null
        return "bytes=${file.length()}-"
    }

    // ------------------------------------------------------------ 执行

    override fun execute() {
        val engine = newEngine()
        activeEngine = engine
        engine.start()
        startNanos = System.nanoTime()

        val target = targetFile
        if (target == null) {
            engine.failure(-1, "Download target not set")
            engine.complete()
            return
        }
        if (target.exists() && !overwrite && !resumeEnabled) {
            engine.failure(-2, "File exists: ${target.path}")
            engine.complete()
            return
        }

        executor.execute {
            try {
                if (threadCount <= 1) {
                    downloadSingleThread(target, engine)
                } else {
                    downloadMultiThread(target, engine)
                }
            } catch (e: Exception) {
                if (engine.isCanceled) {
                    engine.emitCanceled()
                } else {
                    engine.failure(-1, e.message ?: "Download error")
                }
            } finally {
                currentCall.set(null)
                engine.complete()
            }
        }
    }

    // ------------------------------------------------------------ 单线程

    private fun downloadSingleThread(target: File, engine: CallbackEngine) {
        val startOffset = if (resumeEnabled && target.exists()) target.length() else 0L
        val range = if (startOffset > 0L) "bytes=$startOffset-" else null

        val call = client.newCall(newRequest("GET", range))
        currentCall.set(call)
        call.execute().use { response ->
            if (startOffset > 0L && response.code != 206) {
                // 服务器忽略了 Range：绝不能往已有内容后面追加。
                throw IllegalStateException(
                    "Server ignored Range (code=${response.code}); refusing to corrupt ${target.path}"
                )
            }
            if (!isSuccess(response.code)) {
                // H2-1：失败也给出完整响应快照（含错误体）
                val errorBody = readErrorBody(response)
                engine.response(snapshotOf(response, errorBody = errorBody, isSuccessful = false))
                throw IllegalStateException("Download failed: ${response.code} ${response.message}")
            }

            val body = response.body ?: throw IllegalStateException("Empty response")
            val append = startOffset > 0L
            val totalSize = if (append) {
                startOffset + body.contentLength().coerceAtLeast(0L)
            } else {
                body.contentLength()
            }

            var downloaded = startOffset
            var lastSampleTime = System.currentTimeMillis()
            var lastSampleBytes = downloaded

            try {
                FileOutputStream(target, append).use { output ->
                    body.byteStream().use { input ->
                        val buffer = ByteArray(BUFFER_SIZE)
                        while (true) {
                            if (engine.isCanceled) throw InterruptedException("Canceled")
                            val read = input.read(buffer)
                            if (read == -1) break
                            output.write(buffer, 0, read)
                            downloaded += read
                            val progressBytes = downloaded - startOffset
                            safeProgress { progressListener?.onProgress(downloaded, totalSize, false) }
                            throttle(progressBytes)

                            val now = System.currentTimeMillis()
                            if (now - lastSampleTime >= 1000) {
                                val speed = (downloaded - lastSampleBytes) * 1000.0 / (now - lastSampleTime)
                                safeProgress { progressListener?.onSpeed(speed.toLong()) }
                                if (speed > 0 && totalSize > 0) {
                                    val remaining = ((totalSize - downloaded) / speed).toLong()
                                    safeProgress { progressListener?.onRemainingTime(remaining) }
                                }
                                lastSampleTime = now
                                lastSampleBytes = downloaded
                            }
                        }
                    }
                }
            } catch (e: Exception) {
                if (!append) {
                    // 本次新建的文件属于半成品，删除；续传场景保留原内容。
                    target.delete()
                }
                throw e
            }

            verifyMd5OrThrow(target)
            safeProgress {
                progressListener?.onProgress(downloaded, if (totalSize > 0) totalSize else downloaded, true)
            }
            // H2-1：下载也给出完整响应快照（body 落盘，这里不再重复读一遍）
            engine.response(snapshotOf(response, isSuccessful = true))
            engine.success(response.code, "Downloaded: ${target.path}")
        }
    }

    // ------------------------------------------------------------ 多线程分片

    private fun downloadMultiThread(target: File, engine: CallbackEngine) {
        val totalSize = requestContentLength()
        if (totalSize <= 0L) {
            throw IllegalStateException("Unknown file size (server did not return Content-Length)")
        }

        val chunkSize = totalSize / threadCount
        val pool = Executors.newFixedThreadPool(threadCount)
        val downloaded = AtomicLong(0L)
        val futures = ArrayList<Future<*>>(threadCount)

        try {
            for (index in 0 until threadCount) {
                val start = index * chunkSize
                val end = if (index == threadCount - 1) totalSize - 1 else (index + 1) * chunkSize - 1
                futures += pool.submit {
                    downloadChunk(target, index, start, end, totalSize, downloaded, engine)
                }
            }
            pool.shutdown()
            if (!pool.awaitTermination(10, TimeUnit.MINUTES)) {
                pool.shutdownNow()
                throw IllegalStateException("Download chunks timed out")
            }
            // 让分片里的异常原样上抛
            futures.forEach { it.get() }

            mergeChunks(target, totalSize)
            verifyMd5OrThrow(target)
            safeProgress { progressListener?.onProgress(totalSize, totalSize, true) }
            engine.success(200, "Multi-thread download: ${target.path}")
        } finally {
            pool.shutdownNow()
            partFiles(target).forEach { it.delete() }
        }
    }

    private fun downloadChunk(
        target: File,
        index: Int,
        start: Long,
        endInclusive: Long,
        totalSize: Long,
        downloaded: AtomicLong,
        engine: CallbackEngine
    ) {
        val partFile = partFile(target, index)
        val expectedLength = endInclusive - start + 1
        if (resumeEnabled && partFile.exists() && partFile.length() == expectedLength) {
            downloaded.addAndGet(partFile.length())
            return
        }
        if (partFile.exists()) partFile.delete()

        val call = client.newCall(newRequest("GET", "bytes=$start-$endInclusive"))
        currentCall.set(call)
        call.execute().use { response ->
            if (response.code != 206) {
                throw IllegalStateException(
                    "Server does not support Range for chunk $index (code=${response.code})"
                )
            }
            val body = response.body ?: throw IllegalStateException("Empty chunk $index")
            RandomAccessFile(partFile, "rw").use { output ->
                output.setLength(0)
                body.byteStream().use { input ->
                    val buffer = ByteArray(BUFFER_SIZE)
                    while (true) {
                        if (engine.isCanceled) throw InterruptedException("Canceled")
                        val read = input.read(buffer)
                        if (read == -1) break
                        output.write(buffer, 0, read)
                        val done = downloaded.addAndGet(read.toLong())
                        safeProgress { progressListener?.onProgress(done, totalSize, false) }
                        throttle(read.toLong())
                    }
                }
            }
        }

        if (partFile.length() != expectedLength) {
            throw IllegalStateException(
                "Chunk $index size mismatch: expected $expectedLength, got ${partFile.length()}"
            )
        }
    }

    private fun mergeChunks(target: File, totalSize: Long) {
        RandomAccessFile(target, "rw").use { output ->
            output.setLength(0) // H1-3：先截断，避免残留旧字节
            val buffer = ByteArray(BUFFER_SIZE)
            for (index in 0 until threadCount) {
                RandomAccessFile(partFile(target, index), "r").use { input ->
                    while (true) {
                        val read = input.read(buffer)
                        if (read == -1) break
                        output.write(buffer, 0, read)
                    }
                }
            }
        }
        if (target.length() != totalSize) {
            throw IllegalStateException(
                "Merged size mismatch: expected $totalSize, got ${target.length()}"
            )
        }
    }

    private fun partFile(target: File, index: Int) = File(target.parentFile, "${target.name}.part$index")

    private fun partFiles(target: File): List<File> = (0 until threadCount).map { partFile(target, it) }

    /** HEAD 请求：复用全部公共配置，只用来拿总长度。 */
    private fun requestContentLength(): Long {
        val call = client.newCall(newRequest("HEAD"))
        currentCall.set(call)
        call.execute().use { response ->
            if (!isSuccess(response.code)) {
                throw IllegalStateException("Get file size failed: ${response.code} ${response.message}")
            }
            return response.header("Content-Length")?.toLongOrNull() ?: -1L
        }
    }

    // ------------------------------------------------------------ 工具

    /** 进度 / 速度 / 剩余时间回调不得影响下载主流程。 */
    private inline fun safeProgress(block: () -> Unit) {
        try {
            block()
        } catch (t: Throwable) {
            // ignore：进度回调异常只影响展示
        }
    }

    /** 粗略限速：按累计字节数推算应耗时，超出则睡眠。 */
    private fun throttle(bytes: Long) {
        if (speedLimit <= 0L || bytes <= 0L) return
        val expectedMillis = bytes * 1000L / speedLimit
        val actual = System.currentTimeMillis() - throttleAnchor
        val sleep = expectedMillis - actual
        if (sleep > 0L) {
            try {
                Thread.sleep(sleep)
            } catch (ignored: InterruptedException) {
                Thread.currentThread().interrupt()
            }
        }
    }

    private fun verifyMd5OrThrow(target: File) {
        val expected = expectedMd5 ?: return
        if (!verifyFileMd5(target, expected)) {
            target.delete()
            throw IllegalStateException("MD5 verification failed")
        }
    }

    private fun verifyFileMd5(file: File, expectedMd5: String): Boolean {
        val digest = MessageDigest.getInstance("MD5")
        file.inputStream().use { input ->
            val buffer = ByteArray(BUFFER_SIZE)
            while (true) {
                val read = input.read(buffer)
                if (read == -1) break
                digest.update(buffer, 0, read)
            }
        }
        val md5 = digest.digest().joinToString("") { "%02x".format(it) }
        return md5.equals(expectedMd5, ignoreCase = true)
    }

    override fun self(): DownloadRequest = this

    private companion object {
        const val BUFFER_SIZE = 8192
    }
}

// 下载请求接口（保持原有签名）
interface DownloadRequest : RequestBuilder<DownloadRequest> {
    fun to(file: File): DownloadRequest
    fun to(path: String): DownloadRequest
    fun resume(enabled: Boolean = true): DownloadRequest
    fun multiThread(threadCount: Int = Runtime.getRuntime().availableProcessors()): DownloadRequest
    fun progress(listener: ProgressListener): DownloadRequest
    fun onProgress(block: (Long, Long, Boolean) -> Unit): DownloadRequest
    fun speedLimit(bytesPerSecond: Long): DownloadRequest
    fun verifyMd5(md5: String): DownloadRequest
    fun overwrite(overwrite: Boolean = true): DownloadRequest
}
