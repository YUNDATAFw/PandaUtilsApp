package cn.panda.utils.library.crypto.internal

internal object CryptoConstants {
    const val ENVELOPE_PREFIX = "PDCR1."
    const val ENVELOPE_VERSION = 1
    val ENVELOPE_MAGIC = byteArrayOf('P'.code.toByte(), 'D'.code.toByte(), 'C'.code.toByte(), 'R'.code.toByte())

    val FILE_MAGIC = byteArrayOf('P'.code.toByte(), 'N'.code.toByte(), 'D'.code.toByte(), 'F'.code.toByte())
    const val FILE_VERSION = 1
    const val FILE_VERSION_COMPRESSED = 2
    const val FILE_CHUNK_SIZE = 64 * 1024

    const val MAX_MESSAGE_BYTES = 64 * 1024 * 1024
    const val MAX_AAD_BYTES = 64 * 1024

    const val SALT_BYTES = 16
    const val MIN_SALT_BYTES = 16
    const val MAX_SALT_BYTES = 64

    const val DEFAULT_PBKDF2_ITERATIONS = 600_000
    const val MIN_PBKDF2_ITERATIONS = 100_000
    const val MAX_PBKDF2_ITERATIONS = 2_000_000
    const val MIN_DERIVED_KEY_BITS = 128
    const val MAX_DERIVED_KEY_BITS = 512

    const val GCM_IV_BYTES = 12
    const val GCM_TAG_BYTES = 16
    const val GCM_TAG_BITS = 128
    const val CBC_IV_BYTES = 16
    const val CBC_HMAC_BYTES = 32

    const val DEFAULT_AES_BITS = 256
    const val DEFAULT_HMAC_BITS = 256
    const val MIN_HMAC_BITS = 128
    const val MAX_HMAC_BITS = 512

    const val DEFAULT_RSA_BITS = 3072
    const val MIN_RSA_BITS = 2048
    const val MAX_RSA_BITS = 4096
}
