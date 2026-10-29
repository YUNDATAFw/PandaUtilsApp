package cn.panda.utils.library.HttpUtils.response

interface HttpCallback {
    fun onSuccess(code: Int, body: String)
    fun onFailure(code: Int, error: String)

    companion object {
        fun create(
            onSuccess: (Int, String) -> Unit = { _, _ -> },
            onFailure: (Int, String) -> Unit = { _, _ -> }
        ): HttpCallback = object : HttpCallback {
            override fun onSuccess(code: Int, body: String) = onSuccess(code, body)
            override fun onFailure(code: Int, error: String) = onFailure(code, error)
        }
    }
}