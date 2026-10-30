package cn.panda.utils.library.HttpUtils.request

import cn.panda.utils.library.HttpUtils.response.ProgressListener
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.Request
import okhttp3.RequestBody
import org.json.JSONObject
import java.io.File

/**
 * PATCH 请求实现（H2-3）。
 *
 * PATCH 请求通常需要请求体（JSON / 表单 / 文件），
 * 这里复用 POST 的构建逻辑，只是 HTTP 方法改为 PATCH。
 */
class PatchRequestImpl(
    client: okhttp3.OkHttpClient,
    url: String
) : BaseRequestBuilder<PatchRequest>(client, url), PatchRequest {

    override fun buildRequest(): Request {
        val urlBuilder = resolveUrl().newBuilder()
        queries.forEach { (k, v) -> urlBuilder.addQueryParameter(k, v) }

        val requestBody: RequestBody = when {
            jsonBody != null -> {
                val mediaType = "application/json; charset=utf-8".toMediaType()
                RequestBody.create(mediaType, jsonBody!!)
            }
            formFields.isNotEmpty() -> {
                val formBody = okhttp3.FormBody.Builder()
                formFields.forEach { (k, v) -> formBody.add(k, v) }
                formBody.build()
            }
            files.isNotEmpty() -> buildMultipartBody()
            else -> throw IllegalArgumentException("No request body for PATCH")
        }

        return Request.Builder()
            .url(urlBuilder.build())
            .applyCommonConfig()
            .patch(requestBody)
            .build()
    }

    // PATCH 特有字段（复用 PostRequest 的实现）
    private var jsonBody: String? = null
    private val formFields = mutableMapOf<String, String>()
    private val files = mutableListOf<FilePart>()

    override fun json(json: String): PatchRequest {
        this.jsonBody = json
        return this
    }

    override fun json(body: Any): PatchRequest {
        // 复用 PostRequest 的 JSON 编码逻辑
        this.jsonBody = when (body) {
            is String -> {
                try { JSONObject(body).toString() }
                catch (e: Exception) { throw IllegalArgumentException("Invalid JSON string: ${e.message}") }
            }
            is Map<*, *> -> JSONObject(body as Map<*, *>).toString()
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
        return this
    }

    override fun field(name: String, value: String): PatchRequest {
        formFields[name] = value
        return this
    }

    override fun fields(fields: Map<String, String>): PatchRequest {
        formFields.putAll(fields)
        return this
    }

    override fun file(name: String, file: File): PatchRequest {
        files += FilePart(name, file.name, file, "application/octet-stream".toMediaType())
        return this
    }

    override fun fileWithFilename(name: String, filename: String, file: File): PatchRequest {
        files += FilePart(name, filename, file, "application/octet-stream".toMediaType())
        return this
    }

    override fun fileWithProgress(name: String, file: File, progress: ProgressListener): PatchRequest {
        files += FilePart(name, file.name, file, "application/octet-stream".toMediaType(), progress)
        return this
    }

    override fun fileWithFilenameAndProgress(name: String, filename: String, file: File, progress: ProgressListener): PatchRequest {
        files += FilePart(name, filename, file, "application/octet-stream".toMediaType(), progress)
        return this
    }

    override fun multipart(body: okhttp3.MultipartBody): PatchRequest {
        throw UnsupportedOperationException("Use file/field/json instead of raw multipart for PATCH")
    }

    override fun uploadProgress(listener: ProgressListener): PatchRequest {
        // PATCH 进度暂不支持
        return this
    }

    private fun buildMultipartBody(): okhttp3.RequestBody {
        val builder = okhttp3.MultipartBody.Builder().setType(okhttp3.MultipartBody.FORM)
        formFields.forEach { (k, v) -> builder.addFormDataPart(k, v) }
        files.forEach { part ->
            val fileBody = okhttp3.RequestBody.create(part.mediaType, part.file)
            builder.addFormDataPart(part.name, part.filename, fileBody)
        }
        return builder.build()
    }

    override fun self(): PatchRequest = this

    private data class FilePart(
        val name: String,
        val filename: String,
        val file: File,
        val mediaType: okhttp3.MediaType,
        val progress: ProgressListener? = null
    )
}

// PATCH 请求接口
interface PatchRequest : RequestBuilder<PatchRequest> {
    fun json(json: String): PatchRequest
    fun json(body: Any): PatchRequest
    fun field(name: String, value: String): PatchRequest
    fun fields(fields: Map<String, String>): PatchRequest
    fun file(name: String, file: File): PatchRequest
    fun fileWithFilename(name: String, filename: String, file: File): PatchRequest
    fun fileWithProgress(name: String, file: File, progress: ProgressListener): PatchRequest
    fun fileWithFilenameAndProgress(name: String, filename: String, file: File, progress: ProgressListener): PatchRequest
    fun multipart(body: okhttp3.MultipartBody): PatchRequest
    fun uploadProgress(listener: ProgressListener): PatchRequest
}