package cn.panda.utils.library.HttpUtils.response

/**
 * 请求回调上下文（D10 / D11 / D12）。
 *
 * 在任意回调里拿到它之后，可以：
 * - **转发到别的回调**：`ctx.failure(...)` / `ctx.success(...)`（事件会排队，不会递归）；
 * - **主动取消**：`ctx.cancel()`；
 * - **查询状态**：`ctx.isCanceled`。
 *
 * 设计约束（为 Java 友好，J3）：**不使用默认参数**，全部写成显式重载，
 * Kotlin / Java 都能直接调用。
 */
interface CallbackContext {

    /** 触发一次成功回调。 */
    fun success(code: Int, body: String)

    /** 等价于 `success(200, body)`。 */
    fun success(body: String)

    /** 触发一次失败回调。 */
    fun failure(code: Int, error: String)

    /** 触发一次带响应体的失败回调（H2-1 起 errorBody 走这里）。 */
    fun failure(code: Int, error: String, body: String?)

    /** 立即结束本次请求的回调序列（`onComplete` 只会再触发一次）。 */
    fun complete()

    /** 取消本次请求（等价于 `RequestBuilder.cancel()`）。 */
    fun cancel()

    /** 本次请求是否已被取消。 */
    val isCanceled: Boolean
}
