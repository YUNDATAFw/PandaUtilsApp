package cn.panda.utils.library.HttpUtils

import cn.panda.utils.library.HttpUtils.response.ProgressListener
import cn.panda.utils.library.HttpUtils.upload.ProgressRequestBody
import cn.panda.utils.library.HttpUtils.upload.SegmentedRequestBody
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.io.IOException
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * H3-4 验收：上传进度。
 *
 * 覆盖：
 * 1. [ProgressRequestBody] 覆盖任意 RequestBody，完成回调恰好一次；
 * 2. 取消后写块抛 IOException；
 * 3. `PostRequest.bytes()` 的 multipart 类型是 `multipart/form-data`（不是 `mixed`）；
 * 4. 文件上传 / 全局 JSON 上传都能拿到进度；
 * 5. [SegmentedRequestBody] 分段写入字节完整。
 */
class HttpUploadProgressTest : HttpTestSupport() {

    private val octet = "application/octet-stream".toMediaType()

    @Test
    fun wrapperReportsMonotonicProgressAndDoneOnce() {
        val payload = ByteArray(256 * 1024) { (it % 251).toByte() }
        val events = CopyOnWriteArrayList<Triple<Long, Long, Boolean>>()
        val body = ProgressRequestBody(
            payload.toRequestBody(octet),
            ProgressListener.create { current, total, done ->
                events.add(Triple(current, total, done))
            },
            throttleMs = 0L
        )

        val sink = Buffer()
        body.writeTo(sink)

        assertEquals(payload.size.toLong(), sink.size)
        assertTrue("应至少有一次进度回调", events.isNotEmpty())
        val done = events.filter { it.third }
        assertEquals("完成回调应恰好一次", 1, done.size)
        assertEquals(payload.size.toLong(), done.first().second)

        var previous = 0L
        events.filter { !it.third }.forEach {
            assertTrue("进度必须单调递增", it.first >= previous)
            previous = it.first
        }
    }

    @Test
    fun cancelAbortsWrite() {
        val body = ProgressRequestBody("payload".toRequestBody(octet), progressNoop())
        body.cancel()

        try {
            body.writeTo(Buffer())
            throw AssertionError("取消后写入应抛 IOException")
        } catch (expected: IOException) {
            assertTrue(expected.message.orEmpty().contains("取消"))
        }
    }

    @Test(timeout = 30_000)
    fun bytesMultipartUsesFormContentType() {
        enqueue(code = 200, body = "ok", contentType = "text/plain")
        val probe = CallbackProbe()
        http.post(url("/bytes"))
            .bytes("file", "a.bin", byteArrayOf(1, 2, 3, 4))
            .record(probe)
            .execute()
        probe.requireComplete(15)

        val recorded = takeRequest()
        val contentType = recorded.getHeader("Content-Type").orEmpty()
        assertTrue("multipart 类型错误：$contentType", contentType.startsWith("multipart/form-data"))
        assertFalse(contentType.contains("multipart/mixed"))
        assertTrue(recorded.body.readUtf8().contains("a.bin"))
        assertTrue(probe.succeeded)
    }

    @Test(timeout = 30_000)
    fun fileUploadProgressReachesDone() {
        val file = File(tempDir, "upload.bin").apply { writeBytes(ByteArray(64 * 1024) { 7 }) }
        enqueue(code = 200, body = "ok", contentType = "text/plain")

        val events = CopyOnWriteArrayList<Triple<Long, Long, Boolean>>()
        val probe = CallbackProbe()
        http.post(url("/upload"))
            .fileWithProgress(
                "file",
                file,
                ProgressListener.create { current, total, done ->
                    events.add(Triple(current, total, done))
                }
            )
            .record(probe)
            .execute()
        probe.requireComplete(15)

        assertTrue(probe.succeeded)
        val done = events.filter { it.third }
        assertEquals("完成回调应恰好一次", 1, done.size)
        assertEquals(file.length(), done.first().second)
        val bodySize = takeRequest().body.size
        assertTrue(
            "上传体应包含 multipart 头，实际 $bodySize",
            bodySize > file.length()
        )
    }

    @Test(timeout = 30_000)
    fun globalUploadProgressWrapsJsonBody() {
        enqueue(code = 200, body = "ok", contentType = "text/plain")

        val doneCount = AtomicInteger(0)
        val probe = CallbackProbe()
        http.post(url("/json"))
            .json("""{"name":"panda"}""")
            .uploadProgress(
                ProgressListener.create { current, total, done ->
                    if (done) {
                        doneCount.incrementAndGet()
                        assertEquals(total, current)
                    }
                }
            )
            .record(probe)
            .execute()
        probe.requireComplete(15)

        assertEquals(1, doneCount.get())
    }

    @Test
    fun segmentedBodyWritesCompleteFile() {
        val file = File(tempDir, "segmented.bin").apply { writeBytes(ByteArray(100_000) { 3 }) }
        val events = CopyOnWriteArrayList<Triple<Long, Long, Boolean>>()
        val body = SegmentedRequestBody(
            file,
            octet,
            ProgressListener.create { current, total, done ->
                events.add(Triple(current, total, done))
            },
            segmentSize = 8192,
            throttleMs = 0L
        )

        val sink = Buffer()
        body.writeTo(sink)

        assertEquals(file.length(), sink.size)
        val done = events.filter { it.third }
        assertEquals(1, done.size)
        assertEquals(file.length(), done.first().second)
    }

    @Test
    fun wrapperPreservesContentTypeAndLength() {
        val payload = "hello".toByteArray()
        val body = ProgressRequestBody(payload.toRequestBody(octet), progressNoop())
        assertEquals(octet, body.contentType())
        assertEquals(payload.size.toLong(), body.contentLength())
    }

    private fun progressNoop() =
        ProgressListener.create { _, _, _ -> }
}
