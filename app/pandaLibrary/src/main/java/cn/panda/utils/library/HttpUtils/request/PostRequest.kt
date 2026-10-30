package cn.panda.utils.library.HttpUtils.request

import cn.panda.utils.library.HttpUtils.response.ProgressListener
import okhttp3.*
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okio.BufferedSink
import org.json.JSONObject
import java.io.File

/**
 * POST 请求实现（包含表单/JSON/文件上传，无废弃 API + 修复类型不匹配）
 */
class PostRequestImpl(
    client: OkHttpClient,
    url: String
) : BaseRequestBuilder<PostRequest>(client, url), PostRequest {
    private val formFields = mutableMapOf<String, String>()
    private var jsonBody: String? = null  // 目标类型：String?
    private val files = mutableListOf<FilePart>()
    private var multipartBody: MultipartBody? = null
    private var multipartBuilder: MultipartBody.Builder? = null
    private var uploadProgressListener: ProgressListener? = null

    // 文件上传辅助类
    private data class FilePart(
        val name: String,
        val file: File,
        val filename: String? = null,
        val mediaType: MediaType? = null,
        val listener: ProgressListener? = null
    )

    // POST 特有方法
    override fun field(name: String, value: String): PostRequest {
        formFields[name] = value
        return this
    }

    override fun fields(fields: Map<String, String>): PostRequest {
        formFields.putAll(fields)
        return this
    }

    // 修复点1：拆分 JSON 验证逻辑，避免返回值类型错误
    override fun json(json: String): PostRequest {
        // 验证 JSON 合法性（仅验证，不修改返回值类型）
        try {
            JSONObject(json)
            this.jsonBody = json  // 直接赋值 String 类型
        } catch (e: Exception) {
            throw IllegalArgumentException("Invalid JSON string: ${e.message}")
        }
        // 切换为 JSON 类型，清除 multipart 状态
        clearMultipartState()
        return this  // 保持链式调用，返回 PostRequest
    }

    override fun json(body: Any): PostRequest {
        // 修复点2：分类型转换为 String，再赋值给 jsonBody
        this.jsonBody = when (body) {
            is String -> {
                // 直接验证 String 类型的 JSON
                try {
                    JSONObject(body).toString()
                } catch (e: Exception) {
                    throw IllegalArgumentException("Invalid JSON string: ${e.message}")
                }
            }
            is Map<*, *> -> {
                // Map 转 JSON String
                JSONObject(body as Map<*, *>).toString()
            }
            else -> {
                // 自定义对象反射转 JSON String
                JSONObject().apply {
                    val fields = body.javaClass.declaredFields
                    fields.forEach { field ->
                        field.isAccessible = true
                        val value = field.get(body)
                        if (value != null) put(field.name, value)
                    }
                }.toString()
            }
        }
        // 切换为 JSON 类型，清除 multipart 状态
        clearMultipartState()
        return this  // 保持链式调用
    }

    override fun file(name: String, file: File, mediaType: MediaType?): PostRequest {
        clearJsonBody()
        files.add(FilePart(name, file, mediaType = mediaType))
        return this
    }

    override fun fileWithProgress(name: String, file: File, listener: ProgressListener): PostRequest {
        clearJsonBody()
        files.add(FilePart(name, file, listener = listener))
        return this
    }

    override fun fileWithFilename(name: String, filename: String, file: File, mediaType: MediaType?): PostRequest {
        clearJsonBody()
        files.add(FilePart(name, file, filename, mediaType))
        return this
    }

    override fun fileWithFilenameAndProgress(name: String, filename: String, file: File, listener: ProgressListener): PostRequest {
        clearJsonBody()
        files.add(FilePart(name, file, filename, listener = listener))
        return this
    }

    override fun bytes(name: String, filename: String, bytes: ByteArray): PostRequest {
        clearJsonBody()
        val requestBody = RequestBody.create("application/octet-stream".toMediaType(), bytes)
        multipartBuilder()
            .addFormDataPart(name, filename, requestBody)
        return this
    }

    override fun multipart(body: MultipartBody): PostRequest {
        clearJsonBody()
        this.multipartBody = body
        return this
    }

    override fun multipart(block: MultipartBuilder.() -> Unit): PostRequest {
        clearJsonBody()
        val builder = MultipartBuilderImpl()
        builder.block()
        this.multipartBuilder = builder.build()
        return this
    }

    override fun uploadProgress(listener: ProgressListener): PostRequest {
        this.uploadProgressListener = listener
        return this
    }

    private fun clearJsonBody() {
        this.jsonBody = null
    }

    private fun clearMultipartState() {
        this.multipartBody = null
        this.multipartBuilder = null
        this.files.clear()
    }

    // 构建 POST 请求（核心：无废弃 API）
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

        // 构建请求体（优先级：multipart > 文件 > JSON > 表单）
        val requestBody: RequestBody = when {
            multipartBody != null -> multipartBody!!
            multipartBuilder != null -> multipartBuilder!!.build()
            files.isNotEmpty() -> buildMultipartBody()
            jsonBody != null -> {
                // 使用最新 MediaType 扩展函数
                RequestBody.create("application/json; charset=utf-8".toMediaType(), jsonBody!!)
            }
            formFields.isNotEmpty() -> buildFormBody()
            else -> throw IllegalArgumentException("No request body for POST")
        }

        // 构建最终请求
        return Request.Builder()
            .url(urlBuilder.build())
            .applyCommonConfig()
            .post(requestBody)
            .build()
    }

    // 构建表单请求体
    private fun buildFormBody(): FormBody {
        val formBody = FormBody.Builder()
        formFields.forEach { (k, v) -> formBody.add(k, v) }
        return formBody.build()
    }

    // 构建文件上传请求体
    private fun buildMultipartBody(): MultipartBody {
        val builder = MultipartBody.Builder().setType(MultipartBody.FORM)
        // 添加表单字段
        formFields.forEach { (k, v) -> builder.addFormDataPart(k, v) }
        // 添加文件
        files.forEach { part ->
            // 使用最新 MediaType 扩展函数
            val mediaType = part.mediaType ?: "application/octet-stream".toMediaType()
            val fileBody = if (part.listener != null || uploadProgressListener != null) {
                ProgressRequestBody(part.file, mediaType, part.listener ?: uploadProgressListener!!)
            } else {
                RequestBody.create(mediaType, part.file)
            }
            val fileName = part.filename ?: part.file.name
            builder.addFormDataPart(part.name, fileName, fileBody)
        }
        return builder.build()
    }

    // 获取 MultipartBuilder
    private fun multipartBuilder(): MultipartBody.Builder {
        return multipartBuilder ?: MultipartBody.Builder()
            .setType(MultipartBody.FORM)
            .also { multipartBuilder = it }
    }

    // 进度监听请求体（内部类）
    private class ProgressRequestBody(
        private val file: File,
        private val mediaType: MediaType,
        private val listener: ProgressListener
    ) : RequestBody() {
        override fun contentType(): MediaType = mediaType
        override fun contentLength(): Long = file.length()

        override fun writeTo(sink: BufferedSink) {
            val buffer = ByteArray(8192)
            val inputStream = file.inputStream()
            var uploaded = 0L
            var bytesRead: Int

            val startTime = System.currentTimeMillis()
            var lastSpeedUpdate = startTime

            while (inputStream.read(buffer).also { bytesRead = it } != -1) {
                uploaded += bytesRead
                sink.write(buffer, 0, bytesRead)

                // 进度回调
                listener.onProgress(uploaded, contentLength(), uploaded == contentLength())

                // 速度计算
                val currentTime = System.currentTimeMillis()
                if (currentTime - lastSpeedUpdate >= 1000) {
                    val speed = uploaded / ((currentTime - startTime) / 1000.0)
                    listener.onSpeed(speed.toLong())
                    val remaining = if (speed > 0) (contentLength() - uploaded) / speed else 0
                    listener.onRemainingTime(remaining.toLong())
                    lastSpeedUpdate = currentTime
                }
            }
            inputStream.close()
        }
    }

    // MultipartBuilder 实现类
    class MultipartBuilderImpl : MultipartBuilder {
        private val builder = MultipartBody.Builder().setType(MultipartBody.FORM)

        override fun field(name: String, value: String) {
            builder.addFormDataPart(name, value)
        }

        override fun file(name: String, filename: String, file: File, mediaType: MediaType?) {
            val body = RequestBody.create(mediaType ?: "application/octet-stream".toMediaType(), file)
            builder.addFormDataPart(name, filename, body)
        }

        override fun fileWithProgress(name: String, filename: String, file: File, listener: ProgressListener) {
            val body = ProgressRequestBody(file, "application/octet-stream".toMediaType(), listener)
            builder.addFormDataPart(name, filename, body)
        }

        override fun bytes(name: String, filename: String, bytes: ByteArray, mediaType: MediaType?) {
            val body = RequestBody.create(mediaType ?: "application/octet-stream".toMediaType(), bytes)
            builder.addFormDataPart(name, filename, body)
        }

        fun build(): MultipartBody.Builder = builder
    }

    override fun self(): PostRequest = this
}

// POST 请求接口（保持原有签名）
interface PostRequest : RequestBuilder<PostRequest> {
    fun field(name: String, value: String): PostRequest
    fun fields(fields: Map<String, String>): PostRequest
    fun json(json: String): PostRequest
    fun json(body: Any): PostRequest
    fun file(name: String, file: File, mediaType: MediaType? = null): PostRequest
    fun fileWithProgress(name: String, file: File, listener: ProgressListener): PostRequest
    fun fileWithFilename(name: String, filename: String, file: File, mediaType: MediaType? = null): PostRequest
    fun fileWithFilenameAndProgress(name: String, filename: String, file: File, listener: ProgressListener): PostRequest
    fun bytes(name: String, filename: String, bytes: ByteArray): PostRequest
    fun multipart(body: MultipartBody): PostRequest
    fun multipart(block: MultipartBuilder.() -> Unit): PostRequest
    fun uploadProgress(listener: ProgressListener): PostRequest
}

// Multipart 构建器接口
interface MultipartBuilder {
    fun field(name: String, value: String)
    fun file(name: String, filename: String, file: File, mediaType: MediaType? = null)
    fun fileWithProgress(name: String, filename: String, file: File, listener: ProgressListener)
    fun bytes(name: String, filename: String, bytes: ByteArray, mediaType: MediaType? = null)
}