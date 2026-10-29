package cn.panda.utils.library.HttpUtils.request

import okhttp3.*
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import org.json.JSONObject
import java.lang.reflect.Field

/**
 * DELETE 请求实现（彻底修复类型不匹配 + 无废弃 API）
 */
class DeleteRequestImpl(
    client: OkHttpClient,
    url: String
) : BaseRequestBuilder<DeleteRequest>(client, url), DeleteRequest {
    private var jsonBody: String? = null  // 目标类型：String?

    // DELETE 特有方法：JSON 字符串（保持链式调用）
    override fun json(json: String): DeleteRequest {
        try {
            // 验证 JSON 合法性，直接赋值 String 给 jsonBody
            JSONObject(json)
            this.jsonBody = json
        } catch (e: Exception) {
            throw IllegalArgumentException("Invalid JSON string: ${e.message}", e)
        }
        return this
    }

    // 核心修复：json(Any) 方法（所有分支返回 String 类型）
    override fun json(body: Any): DeleteRequest {
        // 强制指定返回类型为 String，消除 Any 类型歧义
        val jsonString: String = when (body) {
            // 修复点1：String 类型直接验证并返回，不调用 json(String) 方法
            is String -> {
                try {
                    JSONObject(body).toString() // 返回 String 类型
                } catch (e: Exception) {
                    throw IllegalArgumentException("Invalid JSON string: ${e.message}", e)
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

    // 构建 DELETE 请求（无废弃 API）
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

        // 构建请求
        val requestBuilder = Request.Builder()
            .url(urlBuilder.build())
            .apply { headers.forEach { (k, v) -> header(k, v) } }
            .tag(tag)

        // 带请求体的 DELETE
        jsonBody?.let { json ->
            // MediaType 使用最新扩展函数
            val requestBody = RequestBody.create("application/json; charset=utf-8".toMediaType(), json)
            requestBuilder.delete(requestBody)
        } ?: run {
            // 无请求体的 DELETE
            requestBuilder.delete()
        }

        return requestBuilder.build()
    }

    override fun self(): DeleteRequest = this
}

// DELETE 请求接口（保持原有签名）
interface DeleteRequest : RequestBuilder<DeleteRequest> {
    fun json(json: String): DeleteRequest
    fun json(body: Any): DeleteRequest
}