package cn.panda.utils.library.HttpUtils.request

import cn.panda.utils.library.HttpUtils.json.JsonCodec
import cn.panda.utils.library.HttpUtils.response.ProgressListener
import cn.panda.utils.library.HttpUtils.upload.ProgressRequestBody
import okhttp3.*
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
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
        // H2-4：统一走 JsonCodec，支持数组/集合/嵌套/继承/合成字段过滤/null 策略
        this.jsonBody = JsonCodec.DEFAULT.encode(body)
        clearMultipartState()
        return this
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
        val rawBody: RequestBody = when {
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

        // H3-4：全局上传进度包装整个请求体（文件级监听优先，二者不会叠加）
        val requestBody: RequestBody = if (uploadProgressListener != null && rawBody !is ProgressRequestBody) {
            ProgressRequestBody(rawBody, uploadProgressListener!!)
        } else {
            rawBody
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
            val rawBody = RequestBody.create(mediaType, part.file)
            // H3-4：文件级进度只在没有全局监听时生效，避免重复回调
            val fileBody = if (uploadProgressListener == null && part.listener != null) {
                ProgressRequestBody(rawBody, part.listener)
            } else {
                rawBody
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

    // 进度监听请求体：由 upload/ProgressRequestBody 统一实现（H3-4）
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
            val rawBody = RequestBody.create("application/octet-stream".toMediaType(), file)
            builder.addFormDataPart(name, filename, ProgressRequestBody(rawBody, listener))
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