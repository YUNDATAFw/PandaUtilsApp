package cn.panda.utils.library.HttpUtils.response

interface HttpCallback {
    fun onSuccess(code: Int, body: String)
    fun onFailure(code: Int, error: String)

    companion object {
        /** Java 友好工厂（J2）：`HttpCallback.create(...)` 可直接静态调用。 */
        @JvmStatic
        @JvmOverloads
        fun create(
            onSuccess: (Int, String) -> Unit = { _, _ -> },
            onFailure: (Int, String) -> Unit = { _, _ -> }
        ): HttpCallback = object : HttpCallback {
            override fun onSuccess(code: Int, body: String) = onSuccess(code, body)
            override fun onFailure(code: Int, error: String) = onFailure(code, error)
        }
    }
}