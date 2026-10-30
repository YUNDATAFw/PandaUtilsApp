package cn.panda.utils.library.HttpUtils

import okhttp3.mockwebserver.MockResponse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit

/**
 * H1-3 验收：下载语义。
 *
 * 覆盖：
 * 1. 默认单连接（不额外发 HEAD）；
 * 2. 断点续传必须 206 才追加，正常 206 场景数据正确；
 * 3. MD5 校验失败会删除产物；
 * 4. 目标已存在且未 `overwrite()` 时以 `-2` 失败；
 * 5. 服务器不支持 Range 时多线程下载失败且不产出损坏文件。
 */
class HttpDownloadTest : HttpTestSupport() {

    @Test(timeout = 20_000)
    fun defaultDownloadUsesSingleConnection() {
        val payload = "single-connection".repeat(64)
        enqueue(code = 200, body = payload, contentType = "application/octet-stream")

        val target = File(tempDir, "single.bin")
        val probe = CallbackProbe()
        http.download(url("/single.bin"))
            .to(target)
            .record(probe)
            .execute()
        probe.requireComplete(15)

        assertEquals(200, probe.successCode)
        assertEquals(payload, target.readText())
        assertEquals("默认应只用单连接，不应发 HEAD", 1, server.requestCount)
    }

    @Test(timeout = 20_000)
    fun resumeWith206AppendsRemainder() {
        val target = File(tempDir, "resume-ok.bin").apply { writeText("abcde") }

        server.enqueue(
            MockResponse()
                .setResponseCode(206)
                .setHeader("Content-Type", "application/octet-stream")
                .setHeader("Content-Range", "bytes 5-9/10")
                .setBody("fghij")
        )

        val progress = CopyOnWriteArrayList<Triple<Long, Long, Boolean>>()
        val probe = CallbackProbe()
        http.download(url("/resume-ok.bin"))
            .resume()
            .overwrite()
            .to(target)
            .onProgress { done, total, finished -> progress.add(Triple(done, total, finished)) }
            .record(probe)
            .execute()
        probe.requireComplete(15)

        assertEquals(206, probe.successCode)
        assertEquals("abcdefghij", target.readText())

        val recorded = takeRequest()
        assertEquals("bytes=5-", recorded.getHeader("Range"))

        val finished = progress.filter { it.third }
        assertEquals("finished 进度应恰好一次", 1, finished.size)
        assertEquals(10L, finished.first().second)
    }

    @Test(timeout = 20_000)
    fun md5MismatchFailsAndDeletesFile() {
        enqueue(code = 200, body = "hello", contentType = "text/plain")

        val target = File(tempDir, "md5.bin")
        val probe = CallbackProbe()
        http.download(url("/md5.bin"))
            .to(target)
            .verifyMd5("00000000000000000000000000000000")
            .record(probe)
            .execute()
        probe.requireComplete(15)

        assertTrue("MD5 不匹配必须失败", probe.failed)
        assertFalse(probe.succeeded)
        assertFalse("校验失败的文件必须删除", target.exists())
    }

    @Test(timeout = 20_000)
    fun existingTargetWithoutOverwriteFailsWithMinusTwo() {
        val target = File(tempDir, "exists.bin").apply { writeText("keep-me") }

        val probe = CallbackProbe()
        http.download(url("/exists.bin"))
            .to(target)
            .record(probe)
            .execute()
        probe.requireComplete(10)

        assertEquals(-2, probe.failureCode)
        assertEquals("keep-me", target.readText())
        assertEquals("不应发出任何网络请求", 0, server.requestCount)
    }

    @Test(timeout = 25_000)
    fun multiThreadFailsWhenServerIgnoresRange() {
        val total = 10
        server.enqueue(MockResponse().setResponseCode(200).setHeader("Content-Length", total))
        // 服务器忽略 Range：分片请求返回 200 + 全量 body
        server.enqueue(MockResponse().setResponseCode(200).setBody("0123456789"))
        server.enqueue(MockResponse().setResponseCode(200).setBody("0123456789"))

        val target = File(tempDir, "norange.bin")
        val probe = CallbackProbe()
        http.download(url("/norange.bin"))
            .multiThread(2)
            .to(target)
            .record(probe)
            .execute()
        probe.requireComplete(20)

        assertTrue("Range 不被支持时必须失败", probe.failed)
        assertFalse("不得产出损坏文件", target.exists())
    }
}
