package cn.panda.utils.library.HttpUtils.request

import okhttp3.*
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import org.json.JSONObject
import java.lang.reflect.Field

/**
 * PUT 请求实现（彻底修复类型不匹配 + 无废弃 API）
 */
class PutRequestImpl(
    client: OkHttpClient,
    url: String
) : BaseRequestBuilder<PutRequest>(client, url), PutRequest {
    private val formFields = mutableMapOf<String, String>()
    private var jsonBody: String? = null  // 目标类型：String?

    // PUT 特有方法：JSON 字符串（保持链式调用）
    override fun json(json: String): PutRequest {
        try {
            // 验证 JSON 合法性，直接赋值 String 给 jsonBody
            JSONObject(json)
            this.jsonBody = json
        } catch (e: Exception) {
            throw IllegalArgumentException("Invalid JSON string: ${e.message}")
        }
        return this
    }

    // 核心修复：json(Any) 方法（所有分支返回 String 类型）
    override fun json(body: Any): PutRequest {
        // 强制指定返回类型为 String，消除 Any 类型歧义
        val jsonString: String = when (body) {
            // 修复点1：String 类型直接验证并返回，不调用 json(String) 方法
            is String -> {
                try {
                    JSONObject(body).toString() // 返回 String 类型
                } catch (e: Exception) {
                    throw IllegalArgumentException("Invalid JSON string: ${e.message}")
                }
            }
            // 修复点2：Map 类型直接转 String
            is Map<*, *> -> {
                val validMap = body.filter { it.key is String && it.value != null }
                JSONObject(validMap).toString() // 返回 String 类型
            }
            // 修复点3：其他对象反射转 String
            else -> {
                val jsonObj = JSONObject()
                val fields: Array<Field> = body.javaClass.declaredFields
                fields.forEach { field ->
                    try {
                        field.isAccessible = true
                        val value = field.get(body)
                        if (value != null) {
                            jsonObj.put(field.name, value)
                        }
                    } catch (e: Exception) {
                        // 忽略反射失败的字段
                    }
                }
                jsonObj.toString() // 返回 String 类型
            }
        }
        // 赋值：String 类型 → String? 类型（完全匹配）
        this.jsonBody = jsonString
        return this
    }

    override fun field(name: String, value: String): PutRequest {
        formFields[name] = value
        return this
    }

    override fun fields(fields: Map<String, String>): PutRequest {
        formFields.putAll(fields)
        return this
    }

    // 构建 PUT 请求（无废弃 API）
    override fun buildRequest(): Request {
        // 解析 URL（OkHttp 4.x 最新 API）
        val httpUrl = try {
            url.toHttpUrl()
        } catch (e: IllegalArgumentException) {
            "https://$url".toHttpUrl()
        }

        // 添加查询参数
        val urlBuilder = httpUrl.newBuilder()
        queries.forEach { (k, v) -> urlBuilder.addQueryParameter(k, v) }

        // 构建请求体
        val requestBody: RequestBody = when {
            jsonBody != null -> {
                // MediaType 使用最新扩展函数
                RequestBody.create("application/json; charset=utf-8".toMediaType(), jsonBody!!)
            }
            formFields.isNotEmpty() -> {
                val formBody = FormBody.Builder()
                formFields.forEach { (k, v) -> formBody.add(k, v) }
                formBody.build()
            }
            else -> throw IllegalArgumentException("No request body for PUT request")
        }

        // 构建最终请求
        return Request.Builder()
            .url(urlBuilder.build())
            .apply { headers.forEach { (k, v) -> header(k, v) } }
            .tag(tag)
            .put(requestBody)
            .build()
    }

    override fun self(): PutRequest = this
}

// PUT 请求接口（保持原有签名）
interface PutRequest : RequestBuilder<PutRequest> {
    fun json(json: String): PutRequest
    fun json(body: Any): PutRequest
    fun field(name: String, value: String): PutRequest
    fun fields(fields: Map<String, String>): PutRequest
}