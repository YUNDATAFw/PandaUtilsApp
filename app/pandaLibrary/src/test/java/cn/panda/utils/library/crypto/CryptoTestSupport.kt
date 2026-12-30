package cn.panda.utils.library.crypto

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue

internal fun <T> CryptoResult<T>.requireValue(): T {
    assertTrue("Expected success but was failure: ${errorOrNull()}", isSuccess)
    return getOrNull() as T
}

internal fun CryptoResult<*>.requireError(): CryptoError {
    assertFalse("Expected failure but was success: ${getOrNull()}", isSuccess)
    return errorOrNull()!!
}

internal fun CryptoResult<*>.requireErrorCode(): CryptoErrorCode = requireError().code

internal fun ByteArray.toHex(): String = CryptoEncoding.toHex(this)

internal fun hexToBytes(hex: String): ByteArray = CryptoEncoding.fromHex(hex).requireValue()
