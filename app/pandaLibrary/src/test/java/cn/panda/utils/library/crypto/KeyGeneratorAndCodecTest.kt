package cn.panda.utils.library.crypto

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.security.PrivateKey
import java.security.PublicKey
import javax.crypto.SecretKey
import javax.crypto.spec.SecretKeySpec

class KeyGeneratorAndCodecTest {

    @Test
    fun secretKeyExportImportRoundTrip() {
        val aes128 = CryptoKeyGenerator.generateAesKey(128).requireValue()
        val aes256 = CryptoKeyGenerator.generateAesKey(256).requireValue()
        val hmac = CryptoKeyGenerator.generateHmacKey(256).requireValue()

        val aes128Text = CryptoKeyCodec.exportSecretKey(aes128).requireValue()
        val aes256Text = CryptoKeyCodec.exportSecretKey(aes256).requireValue()
        val hmacText = CryptoKeyCodec.exportSecretKey(hmac).requireValue()
        assertTrue(aes128Text.startsWith("AES-128:"))
        assertTrue(aes256Text.startsWith("AES-256:"))
        assertTrue(hmacText.startsWith("HMAC-SHA256:"))

        val imported128 = CryptoKeyCodec.importSecretKey(aes128Text).requireValue()
        val imported256 = CryptoKeyCodec.importSecretKey("  $aes256Text \n").requireValue()
        val importedHmac = CryptoKeyCodec.importSecretKey(hmacText).requireValue()
        assertEquals("AES", imported128.algorithm)
        assertEquals("AES", imported256.algorithm)
        assertEquals("HmacSHA256", importedHmac.algorithm)
        assertArrayEquals(aes128.encoded, imported128.encoded)
        assertArrayEquals(aes256.encoded, imported256.encoded)
        assertArrayEquals(hmac.encoded, importedHmac.encoded)

        val shortHmac = CryptoKeyGenerator.generateHmacKey(128).requireValue()
        val longHmac = CryptoKeyGenerator.generateHmacKey(512).requireValue()
        assertArrayEquals(
            shortHmac.encoded,
            CryptoKeyCodec.importSecretKey(CryptoKeyCodec.exportSecretKey(shortHmac).requireValue())
                .requireValue().encoded
        )
        assertArrayEquals(
            longHmac.encoded,
            CryptoKeyCodec.importSecretKey(CryptoKeyCodec.exportSecretKey(longHmac).requireValue())
                .requireValue().encoded
        )
    }

    @Test
    fun secretKeyImportRejectsMalformedInput() {
        val badInputs = listOf(
            "",
            "AES-128",
            "AES-128:",
            "AES-256:AAAA",
            "AES-128:" + CryptoEncoding.toBase64(ByteArray(32)),
            "HMAC-SHA256:" + CryptoEncoding.toBase64(ByteArray(4)),
            "UNKNOWN:" + CryptoEncoding.toBase64(ByteArray(16)),
            "AES-128:not-base64!!",
            "AES-128:" + CryptoEncoding.toBase64(ByteArray(16)).trimEnd('=')
        )
        for (input in badInputs) {
            assertEquals(
                "Input should fail: $input",
                CryptoErrorCode.KEY_ENCODING_ERROR,
                CryptoKeyCodec.importSecretKey(input).requireErrorCode()
            )
        }
    }

    @Test
    fun secretKeyExportRejectsUnsupportedKeys() {
        assertEquals(
            CryptoErrorCode.UNSUPPORTED_ALGORITHM,
            CryptoKeyCodec.exportSecretKey(SecretKeySpec(ByteArray(16), "DES")).requireErrorCode()
        )
        assertEquals(
            CryptoErrorCode.INVALID_KEY,
            CryptoKeyCodec.exportSecretKey(SecretKeySpec(ByteArray(24), "AES")).requireErrorCode()
        )
        val hidden = object : SecretKey {
            override fun getAlgorithm(): String = "AES"
            override fun getFormat(): String? = null
            override fun getEncoded(): ByteArray? = null
        }
        assertEquals(
            CryptoErrorCode.INVALID_KEY,
            CryptoKeyCodec.exportSecretKey(hidden).requireErrorCode()
        )
    }

    @Test
    fun rsaAndEcKeyPemRoundTrip() {
        val rsa = CryptoKeyGenerator.generateRsaKeyPair(2048).requireValue()
        val ec = CryptoKeyGenerator.generateEcKeyPair(EcCurve.P256).requireValue()
        for (pair in listOf(rsa, ec)) {
            val publicPem = CryptoKeyCodec.exportPublicKeyPem(pair.public).requireValue()
            val privatePem = CryptoKeyCodec.exportPrivateKeyPem(pair.private).requireValue()
            assertTrue(publicPem.startsWith("-----BEGIN PUBLIC KEY-----\n"))
            assertTrue(publicPem.endsWith("\n-----END PUBLIC KEY-----"))
            assertTrue(privatePem.startsWith("-----BEGIN PRIVATE KEY-----\n"))
            assertTrue(privatePem.endsWith("\n-----END PRIVATE KEY-----"))

            val publicBase64 = CryptoKeyCodec.exportPublicKeyBase64(pair.public).requireValue()
            val privateBase64 = CryptoKeyCodec.exportPrivateKeyBase64(pair.private).requireValue()
            assertEquals(
                publicBase64,
                publicPem.lines().drop(1).dropLast(1).joinToString("")
            )
            assertEquals(
                privateBase64,
                privatePem.lines().drop(1).dropLast(1).joinToString("")
            )

            val importedPublicFromPem = CryptoKeyCodec.importPublicKey(publicPem).requireValue()
            val importedPublicFromBase64 = CryptoKeyCodec.importPublicKey(publicBase64).requireValue()
            val importedPublicFromCrlf = CryptoKeyCodec.importPublicKey(
                publicPem.replace("\n", "\r\n") + "\r\n"
            ).requireValue()
            val importedPrivateFromPem = CryptoKeyCodec.importPrivateKey(privatePem).requireValue()
            val importedPrivateFromBase64 = CryptoKeyCodec.importPrivateKey(privateBase64).requireValue()

            assertEquals(pair.public.algorithm, importedPublicFromPem.algorithm)
            assertEquals(pair.private.algorithm, importedPrivateFromPem.algorithm)
            assertArrayEquals(pair.public.encoded, importedPublicFromPem.encoded)
            assertArrayEquals(pair.public.encoded, importedPublicFromBase64.encoded)
            assertArrayEquals(pair.public.encoded, importedPublicFromCrlf.encoded)
            assertArrayEquals(pair.private.encoded, importedPrivateFromPem.encoded)
            assertArrayEquals(pair.private.encoded, importedPrivateFromBase64.encoded)

            // 编码数组导入
            assertArrayEquals(
                pair.public.encoded,
                CryptoKeyCodec.importPublicKey(pair.public.encoded!!).requireValue().encoded
            )
            assertArrayEquals(
                pair.private.encoded,
                CryptoKeyCodec.importPrivateKey(pair.private.encoded!!).requireValue().encoded
            )
        }
    }

    @Test
    fun keyImportRejectsMalformedPemAndDer() {
        val rsa = CryptoKeyGenerator.generateRsaKeyPair(2048).requireValue()
        val publicPem = CryptoKeyCodec.exportPublicKeyPem(rsa.public).requireValue()
        val privatePem = CryptoKeyCodec.exportPrivateKeyPem(rsa.private).requireValue()

        val badPublic = listOf(
            "",
            "   ",
            "-----BEGIN PUBLIC KEY-----",
            "-----BEGIN PUBLIC KEY-----\nAAAA\n-----END PRIVATE KEY-----",
            "-----BEGIN PRIVATE KEY-----\nAAAA\n-----END PRIVATE KEY-----",
            "-----BEGIN ENCRYPTED PRIVATE KEY-----\nAAAA\n-----END ENCRYPTED PRIVATE KEY-----",
            publicPem + "\n" + publicPem,
            "-----BEGIN PUBLIC KEY-----\n!!!!\n-----END PUBLIC KEY-----",
            "-----BEGIN PUBLIC KEY-----\n" + CryptoEncoding.toBase64(ByteArray(32)) + "\n-----END PUBLIC KEY-----",
            "-----END PUBLIC KEY-----"
        )
        for (input in badPublic) {
            assertEquals(
                "Input should fail: $input",
                CryptoErrorCode.KEY_ENCODING_ERROR,
                CryptoKeyCodec.importPublicKey(input).requireErrorCode()
            )
        }
        val badPrivate = listOf(
            "",
            "-----BEGIN PRIVATE KEY-----\nAAAA\n-----END PRIVATE KEY-----",
            "-----BEGIN PUBLIC KEY-----\nAAAA\n-----END PUBLIC KEY-----",
            "-----BEGIN ENCRYPTED PRIVATE KEY-----\nAAAA\n-----END ENCRYPTED PRIVATE KEY-----",
            "-----BEGIN PRIVATE KEY-----\n!!!!\n-----END PRIVATE KEY-----",
            privatePem + "\n" + privatePem
        )
        for (input in badPrivate) {
            assertEquals(
                "Input should fail: $input",
                CryptoErrorCode.KEY_ENCODING_ERROR,
                CryptoKeyCodec.importPrivateKey(input).requireErrorCode()
            )
        }
        assertEquals(
            CryptoErrorCode.KEY_ENCODING_ERROR,
            CryptoKeyCodec.importPublicKey(ByteArray(0)).requireErrorCode()
        )
        assertEquals(
            CryptoErrorCode.KEY_ENCODING_ERROR,
            CryptoKeyCodec.importPrivateKey(ByteArray(0)).requireErrorCode()
        )
        assertEquals(
            CryptoErrorCode.KEY_ENCODING_ERROR,
            CryptoKeyCodec.importPublicKey(ByteArray(100) { 7 }).requireErrorCode()
        )
        assertEquals(
            CryptoErrorCode.KEY_ENCODING_ERROR,
            CryptoKeyCodec.importPrivateKey(ByteArray(100) { 7 }).requireErrorCode()
        )
    }

    @Test
    fun keyImportRejectsWeakRsaKey() {
        val generator = java.security.KeyPairGenerator.getInstance("RSA")
        generator.initialize(1024)
        val weak = generator.generateKeyPair()
        assertEquals(
            CryptoErrorCode.KEY_ENCODING_ERROR,
            CryptoKeyCodec.importPublicKey(weak.public.encoded!!).requireErrorCode()
        )
        assertEquals(
            CryptoErrorCode.KEY_ENCODING_ERROR,
            CryptoKeyCodec.importPrivateKey(weak.private.encoded!!).requireErrorCode()
        )
    }

    @Test
    fun keyExportRejectsUnsupportedOrNonExportableKeys() {
        val unsupportedPublic = object : PublicKey {
            override fun getAlgorithm(): String = "DSA"
            override fun getFormat(): String = "X.509"
            override fun getEncoded(): ByteArray = ByteArray(4)
        }
        val unsupportedPrivate = object : PrivateKey {
            override fun getAlgorithm(): String = "DSA"
            override fun getFormat(): String = "PKCS#8"
            override fun getEncoded(): ByteArray = ByteArray(4)
        }
        val hiddenPublic = object : PublicKey {
            override fun getAlgorithm(): String = "EC"
            override fun getFormat(): String? = null
            override fun getEncoded(): ByteArray? = null
        }
        val hiddenPrivate = object : PrivateKey {
            override fun getAlgorithm(): String = "RSA"
            override fun getFormat(): String? = null
            override fun getEncoded(): ByteArray? = null
        }
        assertEquals(
            CryptoErrorCode.UNSUPPORTED_ALGORITHM,
            CryptoKeyCodec.exportPublicKeyPem(unsupportedPublic).requireErrorCode()
        )
        assertEquals(
            CryptoErrorCode.UNSUPPORTED_ALGORITHM,
            CryptoKeyCodec.exportPublicKeyBase64(unsupportedPublic).requireErrorCode()
        )
        assertEquals(
            CryptoErrorCode.UNSUPPORTED_ALGORITHM,
            CryptoKeyCodec.exportPrivateKeyPem(unsupportedPrivate).requireErrorCode()
        )
        assertEquals(
            CryptoErrorCode.UNSUPPORTED_ALGORITHM,
            CryptoKeyCodec.exportPrivateKeyBase64(unsupportedPrivate).requireErrorCode()
        )
        assertEquals(
            CryptoErrorCode.INVALID_KEY,
            CryptoKeyCodec.exportPublicKeyPem(hiddenPublic).requireErrorCode()
        )
        assertEquals(
            CryptoErrorCode.INVALID_KEY,
            CryptoKeyCodec.exportPrivateKeyPem(hiddenPrivate).requireErrorCode()
        )
    }
}
