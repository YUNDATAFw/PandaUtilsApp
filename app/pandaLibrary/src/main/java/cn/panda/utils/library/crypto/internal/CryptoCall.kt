package cn.panda.utils.library.crypto.internal

import cn.panda.utils.library.crypto.CryptoError
import cn.panda.utils.library.crypto.CryptoErrorCode
import cn.panda.utils.library.crypto.CryptoResult
import java.io.IOException

internal class CryptoFailureException(val error: CryptoError) : Exception(error.message)

internal fun fail(code: CryptoErrorCode, message: String): Nothing =
    throw CryptoFailureException(CryptoError(code, message))

/**
 * 公共 API 的统一异常边界：内部可以抛异常，但对外全部转换为 CryptoResult。
 * 只捕获 Exception，不吞掉 OutOfMemoryError 等 Error。
 */
internal inline fun <T> cryptoCall(
    defaultCode: CryptoErrorCode,
    defaultMessage: String,
    block: () -> T
): CryptoResult<T> {
    return try {
        CryptoResult.Success(block())
    } catch (e: CryptoFailureException) {
        CryptoResult.Failure(e.error)
    } catch (e: IOException) {
        CryptoResult.Failure(
            CryptoError(CryptoErrorCode.IO_ERROR, "$defaultMessage: ${reason(e)}")
        )
    } catch (e: Exception) {
        CryptoResult.Failure(CryptoError(defaultCode, "$defaultMessage: ${reason(e)}"))
    }
}

private fun reason(e: Exception): String =
    e.message?.takeIf { it.isNotBlank() } ?: e.javaClass.simpleName
