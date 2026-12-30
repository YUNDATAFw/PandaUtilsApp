package cn.panda.utils.library.crypto

/**
 * 加密工具统一返回类型：成功携带结果，失败携带结构化错误。
 *
 * 公共 API 不会向调用方抛出加解密或参数异常。
 */
sealed class CryptoResult<out T> {
    abstract val isSuccess: Boolean

    data class Success<T>(val value: T) : CryptoResult<T>() {
        override val isSuccess: Boolean get() = true
    }

    data class Failure(val error: CryptoError) : CryptoResult<Nothing>() {
        override val isSuccess: Boolean get() = false
        val code: CryptoErrorCode get() = error.code
    }

    fun getOrNull(): T? = (this as? Success)?.value

    fun errorOrNull(): CryptoError? = (this as? Failure)?.error

    companion object {
        @JvmStatic
        fun <T> success(value: T): CryptoResult<T> = Success(value)

        @JvmStatic
        fun failure(error: CryptoError): CryptoResult<Nothing> = Failure(error)

        @JvmStatic
        fun failure(code: CryptoErrorCode, message: String): CryptoResult<Nothing> =
            Failure(CryptoError(code, message))
    }
}
