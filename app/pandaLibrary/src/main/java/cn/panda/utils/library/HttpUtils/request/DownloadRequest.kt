package cn.panda.utils.library.HttpUtils.request

import cn.panda.utils.library.HttpUtils.response.ProgressListener
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Request
import java.io.File
import java.io.RandomAccessFile
import java.security.MessageDigest
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference

/**
 * 下载请求实现（无废弃 API）
 */
class DownloadRequestImpl(
    client: okhttp3.OkHttpClient,
    url: String
) : BaseRequestBuilder<DownloadRequest>(client, url), DownloadRequest {
    private var targetFile: File? = null
    private var resumeEnabled = false
    private var threadCount = Runtime.getRuntime().availableProcessors()
    private var progressListener: ProgressListener? = null
    private var speedLimit = 0L
    private var expectedMd5: String? = null
    private var overwrite = false

    // 下载特有方法
    override fun to(file: File): DownloadRequest {
        this.targetFile = file
        file.parentFile?.mkdirs()
        return this
    }

    override fun to(path: String): DownloadRequest {
        return to(File(path))
    }

    override fun resume(enabled: Boolean): DownloadRequest {
        this.resumeEnabled = enabled
        return this
    }

    override fun multiThread(threadCount: Int): DownloadRequest {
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

    // 构建下载请求（核心）
    override fun buildRequest(): Request {
        // 解析 URL（最新 API）
        val httpUrl = try {
            url.toHttpUrl()
        } catch (e: IllegalArgumentException) {
            "https://$url".toHttpUrl()
        }

        // 添加查询参数
        val urlBuilder = httpUrl.newBuilder()
        queries.forEach { (k, v) -> urlBuilder.addQueryParameter(k, v) }

        // 构建请求
        val requestBuilder = Request.Builder()
            .url(urlBuilder.build())
            // 直接添加 headers（无废弃 API）
            .apply { headers.forEach { (k, v) -> header(k, v) } }
            .tag(tag)
            .get()

        // 断点续传：添加 Range 请求头
        if (resumeEnabled && targetFile?.exists() == true) {
            val start = targetFile!!.length()
            requestBuilder.header("Range", "bytes=$start-")
        }

        return requestBuilder.build()
    }

    // 执行下载（单/多线程）
    override fun execute() {
        val target = targetFile ?: throw IllegalArgumentException("Download target not set")

        // 检查文件是否已存在
        if (target.exists() && !overwrite) {
            onFailureBlock?.invoke(-2, "File exists: ${target.path}")
            callback?.onFailure(-2, "File exists: ${target.path}")
            onCompleteBlock?.invoke()
            return
        }

        if (threadCount <= 1) {
            singleThreadDownload(target)
        } else {
            multiThreadDownload(target)
        }
    }

    // 单线程下载
    private fun singleThreadDownload(target: File) {
        executor.execute {
            try {
                onStartBlock?.invoke()
                val request = buildRequest()
                val call = client.newCall(request)
                currentCall.set(call)
                val response = call.execute()

                if (!response.isSuccessful) {
                    throw Exception("Download failed: ${response.code} ${response.message}")
                }

                val inputStream = response.body?.byteStream() ?: throw Exception("Empty response")
                val outputStream = if (resumeEnabled) java.io.FileOutputStream(target, true) else java.io.FileOutputStream(target)
                val buffer = ByteArray(8192)
                var bytesRead: Int
                var totalDownloaded = if (resumeEnabled) target.length() else 0L
                val totalSize = (response.body?.contentLength() ?: -1) + totalDownloaded

                val startTime = System.currentTimeMillis()
                var lastSpeedUpdate = startTime

                // 读取数据
                while (inputStream.read(buffer).also { bytesRead = it } != -1) {
                    // 速度限制
                    if (speedLimit > 0) {
                        val sleepTime = (buffer.size * 1000L) / speedLimit - (System.currentTimeMillis() - lastSpeedUpdate)
                        if (sleepTime > 0) Thread.sleep(sleepTime)
                    }

                    outputStream.write(buffer, 0, bytesRead)
                    totalDownloaded += bytesRead

                    // 进度回调
                    progressListener?.onProgress(totalDownloaded, totalSize, false)

                    // 速度计算
                    val currentTime = System.currentTimeMillis()
                    if (currentTime - lastSpeedUpdate >= 1000) {
                        val speed = (totalDownloaded - (if (resumeEnabled) target.length() else 0)) / ((currentTime - startTime) / 1000.0)
                        progressListener?.onSpeed(speed.toLong())
                        val remaining = if (speed > 0) (totalSize - totalDownloaded) / speed else 0
                        progressListener?.onRemainingTime(remaining.toLong())
                        lastSpeedUpdate = currentTime
                    }
                }

                outputStream.flush()
                outputStream.close()
                inputStream.close()

                // MD5 校验
                if (expectedMd5 != null && !verifyFileMd5(target, expectedMd5!!)) {
                    throw Exception("MD5 verification failed")
                }

                // 成功回调
                onSuccessBlock?.invoke(response.code, "Downloaded: ${target.path}")
                callback?.onSuccess(response.code, "Downloaded: ${target.path}")
                progressListener?.onProgress(totalDownloaded, totalSize, true)

            } catch (e: Exception) {
                onFailureBlock?.invoke(-1, e.message ?: "Download error")
                callback?.onFailure(-1, e.message ?: "Download error")
            } finally {
                currentCall.set(null)
                onCompleteBlock?.invoke()
            }
        }
    }

    // 多线程下载
    private fun multiThreadDownload(target: File) {
        executor.execute {
            try {
                onStartBlock?.invoke()

                // 获取文件总大小
                val headRequest = Request.Builder().url(url.toHttpUrl()).head().build()
                val headCall = client.newCall(headRequest)
                currentCall.set(headCall)
                val headResponse = headCall.execute()
                if (!headResponse.isSuccessful) {
                    throw Exception("Get file size failed: ${headResponse.code}")
                }
                val totalSize = headResponse.header("Content-Length")?.toLong() ?: throw Exception("Unknown file size")
                headResponse.close()

                // 计算分片大小
                val chunkSize = totalSize / threadCount
                val threadPool = Executors.newFixedThreadPool(threadCount)
                val totalDownloaded = AtomicLong(0L)
                val errors = AtomicReference<Exception?>(null)

                // 启动分片下载
                for (i in 0 until threadCount) {
                    val start = i * chunkSize
                    val end = if (i == threadCount - 1) totalSize - 1 else (i + 1) * chunkSize - 1

                    threadPool.submit {
                        try {
                            val chunkFile = File(target.parent, "${target.name}.part$i")
                            if (resumeEnabled && chunkFile.exists()) {
                                totalDownloaded.addAndGet(chunkFile.length())
                                return@submit
                            }

                            // 构建分片请求
                            val request = Request.Builder()
                                .url(url.toHttpUrl())
                                .header("Range", "bytes=$start-$end")
                                .build()

                            val response = client.newCall(request).execute()
                            try {
                                if (!response.isSuccessful) {
                                    throw Exception("Chunk $i failed: ${response.code}")
                                }

                                val input = response.body?.byteStream() ?: throw Exception("Empty chunk")
                                try {
                                    val output = RandomAccessFile(chunkFile, "rw")
                                    try {
                                        val buffer = ByteArray(8192)
                                        var bytesRead: Int

                                        while (input.read(buffer).also { bytesRead = it } != -1) {
                                            if (speedLimit > 0) {
                                                Thread.sleep((buffer.size * 1000L) / speedLimit)
                                            }

                                            output.write(buffer, 0, bytesRead)
                                            totalDownloaded.addAndGet(bytesRead.toLong())
                                            progressListener?.onProgress(totalDownloaded.get(), totalSize, false)
                                        }
                                    } finally {
                                        output.close()
                                    }
                                } finally {
                                    input.close()
                                }
                            } finally {
                                response.close()
                            }
                        } catch (e: Exception) {
                            errors.set(e)
                        }
                    }
                }

                // 等待所有分片完成
                threadPool.shutdown()
                while (!threadPool.isTerminated) {
                    Thread.sleep(100)
                }

                // 检查是否有分片下载失败
                errors.get()?.let { throw it }

                // 合并分片
                val output = RandomAccessFile(target, "rw")
                try {
                    for (i in 0 until threadCount) {
                        val chunkFile = File(target.parent, "${target.name}.part$i")
                        val input = RandomAccessFile(chunkFile, "r")
                        try {
                            val buffer = ByteArray(8192)
                            var bytesRead: Int
                            while (input.read(buffer).also { bytesRead = it } != -1) {
                                output.write(buffer, 0, bytesRead)
                            }
                        } finally {
                            input.close()
                        }
                        chunkFile.delete()
                    }
                } finally {
                    output.close()
                }

                // MD5 校验
                if (expectedMd5 != null && !verifyFileMd5(target, expectedMd5!!)) {
                    throw Exception("MD5 verification failed")
                }

                // 成功回调
                onSuccessBlock?.invoke(200, "Multi-thread download: ${target.path}")
                callback?.onSuccess(200, "Multi-thread download: ${target.path}")
                progressListener?.onProgress(totalSize, totalSize, true)

            } catch (e: Exception) {
                onFailureBlock?.invoke(-1, e.message ?: "Multi-thread download error")
                callback?.onFailure(-1, e.message ?: "Multi-thread download error")
            } finally {
                currentCall.set(null)
                onCompleteBlock?.invoke()
            }
        }
    }

    // MD5 校验
    private fun verifyFileMd5(file: File, expectedMd5: String): Boolean {
        val digest = MessageDigest.getInstance("MD5")
        val inputStream = file.inputStream()
        val buffer = ByteArray(8192)
        var bytesRead: Int

        while (inputStream.read(buffer).also { bytesRead = it } != -1) {
            digest.update(buffer, 0, bytesRead)
        }
        inputStream.close()

        val md5 = digest.digest().joinToString("") { "%02x".format(it) }
        return md5.equals(expectedMd5, ignoreCase = true)
    }

    override fun self(): DownloadRequest = this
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