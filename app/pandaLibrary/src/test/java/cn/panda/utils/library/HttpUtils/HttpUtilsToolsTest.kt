package cn.panda.utils.library.HttpUtils

import cn.panda.utils.library.HttpUtils.utils.HttpUtils
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.Locale

/**
 * H4-2：`utils/HttpUtils.kt` 工具方法。
 *
 * 重点覆盖两条修复：
 * 1. `formatFileSize` / `guessMimeType` 固定 `Locale.US`，不受默认区域影响；
 * 2. `getFileNameFromUrl` 对没有 path 的 URL 返回 `"download"`，不再把 host 当文件名。
 */
class HttpUtilsToolsTest {

    // ------------------------------------------------------------ formatFileSize

    @Test
    fun formatFileSizeCoversAllUnits() {
        assertEquals("Unknown", HttpUtils.formatFileSize(-1))
        assertEquals("0 B", HttpUtils.formatFileSize(0))
        assertEquals("1023 B", HttpUtils.formatFileSize(1023))

        assertEquals("1.00 KB", HttpUtils.formatFileSize(1024))
        assertEquals("1.50 KB", HttpUtils.formatFileSize(1536))
        assertEquals("1023.00 KB", HttpUtils.formatFileSize(1024L * 1024 - 1024))

        assertEquals("1.00 MB", HttpUtils.formatFileSize(1024L * 1024))
        assertEquals("1.50 MB", HttpUtils.formatFileSize(1024L * 1024 * 3 / 2))

        assertEquals("1.00 GB", HttpUtils.formatFileSize(1024L * 1024 * 1024))
        assertEquals("2.50 GB", HttpUtils.formatFileSize(1024L * 1024 * 1024 * 5 / 2))
    }

    @Test
    fun formatFileSizeIsLocaleIndependent() {
        val original = Locale.getDefault()
        try {
            // 德语区域小数点默认是逗号；修复前会输出 "1,50 KB"
            Locale.setDefault(Locale.GERMANY)
            assertEquals("1.50 KB", HttpUtils.formatFileSize(1536))
            assertEquals("1.00 MB", HttpUtils.formatFileSize(1024L * 1024))
            assertTrue(
                "不应该出现本地化小数点",
                !HttpUtils.formatFileSize(1536).contains(',')
            )
        } finally {
            Locale.setDefault(original)
        }
    }

    // --------------------------------------------------------- getFileNameFromUrl

    @Test
    fun getFileNameFromUrlExtractsLastPathSegment() {
        assertEquals(
            "file.zip",
            HttpUtils.getFileNameFromUrl("https://example.com/a/b/file.zip")
        )
        assertEquals(
            "file.zip",
            HttpUtils.getFileNameFromUrl("https://example.com/a/file.zip?token=1")
        )
        assertEquals(
            "file.zip",
            HttpUtils.getFileNameFromUrl("https://example.com/a/file.zip#frag")
        )
        assertEquals(
            "file.zip",
            HttpUtils.getFileNameFromUrl("https://example.com:8443/a/file.zip?x=1#y")
        )
        assertEquals(
            "a.txt",
            HttpUtils.getFileNameFromUrl("example.com/dir/a.txt")
        )
    }

    @Test
    fun getFileNameFromUrlFallsBackWhenThereIsNoPath() {
        assertEquals("download", HttpUtils.getFileNameFromUrl("https://example.com"))
        assertEquals("download", HttpUtils.getFileNameFromUrl("https://example.com:8080"))
        assertEquals("download", HttpUtils.getFileNameFromUrl("https://example.com/"))
        assertEquals("download", HttpUtils.getFileNameFromUrl("https://example.com/dir/"))
        assertEquals("download", HttpUtils.getFileNameFromUrl("https://example.com?x=1"))
    }

    @Test
    fun getFileNameFromUrlKeepsLegacyBehaviourForBareNames() {
        // 无 scheme 的裸文件名：旧行为就是原样返回，保持兼容
        assertEquals("file.txt", HttpUtils.getFileNameFromUrl("file.txt"))
        assertEquals("download", HttpUtils.getFileNameFromUrl(""))
    }

    // ------------------------------------------------------------- guessMimeType

    @Test
    fun guessMimeTypeHandlesCommonExtensionsCaseInsensitively() {
        assertEquals("image/jpeg", HttpUtils.guessMimeType("photo.JPG").toString())
        assertEquals("image/jpeg", HttpUtils.guessMimeType("photo.jpeg").toString())
        assertEquals("image/png", HttpUtils.guessMimeType("a.b.png").toString())
        assertEquals("application/gzip", HttpUtils.guessMimeType("archive.tar.gz").toString())
        assertEquals("application/pdf", HttpUtils.guessMimeType("doc.pdf").toString())
        assertEquals(
            "application/vnd.android.package-archive",
            HttpUtils.guessMimeType("app.apk").toString()
        )
        assertEquals(
            "application/octet-stream",
            HttpUtils.guessMimeType("unknown.xyz").toString()
        )
        assertEquals(
            "application/octet-stream",
            HttpUtils.guessMimeType("no-extension").toString()
        )
    }

    @Test
    fun guessMimeTypeIsLocaleIndependent() {
        val original = Locale.getDefault()
        try {
            // 土耳其语区域：'I'.lowercase() 会变成 'ı'，修复前 .ICO 匹配不到
            Locale.setDefault(Locale("tr", "TR"))
            assertEquals("image/x-icon", HttpUtils.guessMimeType("favicon.ICO").toString())
            assertEquals("text/plain", HttpUtils.guessMimeType("readme.TXT").toString())
        } finally {
            Locale.setDefault(original)
        }
    }

    // ------------------------------------------------------------ create* helpers

    @Test
    fun createJsonBodySetsUtf8JsonContentType() {
        val body = HttpUtils.createJsonBody("""{"k":"v"}""")
        val contentType = body.contentType()
        assertNotNull(contentType)
        assertEquals("application", contentType!!.type)
        assertEquals("json", contentType.subtype)
        assertEquals("utf-8", contentType.charset(null)?.name()?.lowercase(Locale.US))
        assertEquals(9L, body.contentLength())
    }

    @Test
    fun createFormPartCarriesNameAndValue() {
        val part = HttpUtils.createFormPart("field", "值")
        val disposition = part.headers?.get("Content-Disposition")
        assertNotNull(disposition)
        assertTrue(disposition!!.contains("name=\"field\""))
        assertEquals("值", part.body?.let { body ->
            val sink = okio.Buffer()
            body.writeTo(sink)
            sink.readUtf8()
        })
    }

    @Test
    fun createFilePartInfersMimeTypeFromFileName() {
        val dir = File("build/tmp/http-utils-tools-" + System.nanoTime())
        dir.mkdirs()
        val file = File(dir, "photo.png")
        file.writeText("png-bytes")

        try {
            val part = HttpUtils.createFilePart("upload", file)
            val disposition = part.headers?.get("Content-Disposition")
            assertNotNull(disposition)
            assertTrue(disposition!!.contains("name=\"upload\""))
            assertTrue(disposition.contains("filename=\"photo.png\""))
            assertEquals("image/png", part.body?.contentType().toString())
            assertEquals("png-bytes".length.toLong(), part.body?.contentLength())

            val renamed = HttpUtils.createFilePart("upload", "custom.bin", file)
            val renamedDisposition = renamed.headers?.get("Content-Disposition")
            assertNotNull(renamedDisposition)
            assertTrue(renamedDisposition!!.contains("filename=\"custom.bin\""))
            // 未显式指定 mediaType 时仍按真实文件名推断
            assertEquals("image/png", renamed.body?.contentType().toString())
        } finally {
            file.delete()
            dir.delete()
        }
    }
}
