package cn.panda.utils.library.HttpUtils

import cn.panda.utils.library.HttpUtils.download.DownloadConfig
import cn.panda.utils.library.HttpUtils.download.DownloadState
import cn.panda.utils.library.HttpUtils.download.DownloadTask
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.RecordedRequest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * H3-1 验收：独立下载任务。
 *
 * 覆盖：
 * 1. 单连接下载 + 进度完成一次；
 * 2. 断点续传（206 + Content-Range）；
 * 3. 服务器忽略 Range 时失败且不污染原文件；
 * 4. 多连接分片下载 + 合并；
 * 5. 取消进入 CANCELED 且不产出半成品；
 * 6. MD5 校验失败删除产物；
 * 7. 目标文件已存在时默认失败，`overwrite` 可覆盖。
 */
class HttpDownloadTaskTest : HttpTestSupport() {

    @Test(timeout = 30_000)
    fun singleConnectionDownloadsAndReportsProgressOnce() {
        val payload = "single-connection".repeat(128)
        enqueue(code = 200, body = payload, contentType = "application/octet-stream")

        val target = File(tempDir, "single.bin")
        val progress = CopyOnWriteArrayList<Triple<Long, Long, Boolean>>()
        val finished = CountDownLatch(1)

        val task = http.downloadTask(url("/single.bin"), target)
            .onProgress { downloaded, total, done -> progress.add(Triple(downloaded, total, done)) }
            .onFinished { _, _ -> finished.countDown() }

        assertTrue("单连接下载应成功", task.execute())
        assertEquals(DownloadState.COMPLETED, task.state)
        assertEquals(payload, target.readText())
        assertEquals("默认单连接不应发 HEAD", 1, server.requestCount)

        assertTrue("onFinished 未触发", finished.await(5, TimeUnit.SECONDS))
        val doneEvents = progress.filter { it.third }
        assertEquals("完成进度应恰好一次", 1, doneEvents.size)
        assertEquals(payload.length.toLong(), doneEvents.first().second)
    }

    @Test(timeout = 30_000)
    fun resumeWith206AppendsRemainder() {
        val target = File(tempDir, "resume.bin").apply { writeText("abcde") }
        server.enqueue(
            MockResponse()
                .setResponseCode(206)
                .setHeader("Content-Type", "application/octet-stream")
                .setHeader("Content-Range", "bytes 5-9/10")
                .setBody("fghij")
        )

        val task = http.downloadTask(
            url("/resume.bin"),
            target,
            DownloadConfig(resume = true, overwrite = true)
        )

        assertTrue("续传应成功", task.execute())
        assertEquals("abcdefghij", target.readText())
        assertEquals("bytes=5-", takeRequest().getHeader("Range"))
    }

    @Test(timeout = 30_000)
    fun serverIgnoringRangeFailsWithoutCorruptingFile() {
        val target = File(tempDir, "ignored.bin").apply { writeText("abcde") }
        enqueue(code = 200, body = "XXXXX", contentType = "application/octet-stream")

        val task = http.downloadTask(
            url("/ignored.bin"),
            target,
            DownloadConfig(resume = true)
        )

        assertFalse("服务器忽略 Range 必须失败", task.execute())
        assertEquals(DownloadState.FAILED, task.state)
        assertEquals("原文件必须保持不变", "abcde", target.readText())
        assertNotNull(task.lastError)
    }

    @Test(timeout = 60_000)
    fun multiThreadDownloadsAndMergesChunks() {
        val payload = (0 until 256).joinToString("") { (it % 10).toString() }
        val bytes = payload.length

        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                if (request.method == "HEAD") {
                    return MockResponse()
                        .setResponseCode(200)
                        .setHeader("Content-Length", bytes)
                }
                val range = request.getHeader("Range")
                    ?: return MockResponse().setResponseCode(416)
                val match = Regex("bytes=(\\d+)-(\\d+)").find(range)
                    ?: return MockResponse().setResponseCode(416)
                val start = match.groupValues[1].toInt()
                val end = match.groupValues[2].toInt()
                val chunk = payload.substring(start, end + 1)
                return MockResponse()
                    .setResponseCode(206)
                    .setHeader("Content-Type", "application/octet-stream")
                    .setHeader("Content-Range", "bytes $start-$end/$bytes")
                    .setBody(chunk)
            }
        }

        val target = File(tempDir, "multi.bin")
        val task = http.downloadTask(
            url("/multi.bin"),
            target,
            DownloadConfig(threadCount = 4)
        )

        assertTrue("多线程下载应成功：${task.lastError?.message}", task.execute())
        assertEquals(DownloadState.COMPLETED, task.state)
        assertEquals(payload, target.readText())
        assertEquals("分片文件应清理", 0, tempDir.listFiles()!!.count { it.name.contains(".part") })
        assertFalse("元数据应清理", File(tempDir, "multi.bin.downloadmeta").exists())
    }

    @Test(timeout = 60_000)
    fun cancelStopsDownloadAndReportsCanceled() {
        val payload = "x".repeat(256 * 1024)
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                return MockResponse()
                    .setResponseCode(200)
                    .setHeader("Content-Type", "application/octet-stream")
                    .setBody(payload)
                    .throttleBody(1024, 150, TimeUnit.MILLISECONDS)
            }
        }

        val target = File(tempDir, "cancel.bin")
        val task = http.downloadTask(url("/cancel.bin"), target)
        task.start()
        Thread.sleep(400L)
        task.cancel()

        assertTrue("取消后应在 10s 内结束", task.await(10, TimeUnit.SECONDS))
        assertEquals(DownloadState.CANCELED, task.state)
        assertFalse("非续传取消应删除半成品", target.exists())
    }

    @Test(timeout = 30_000)
    fun md5MismatchFailsAndDeletesFile() {
        enqueue(code = 200, body = "hello", contentType = "text/plain")

        val target = File(tempDir, "md5.bin")
        val task = http.downloadTask(
            url("/md5.bin"),
            target,
            DownloadConfig(expectedMd5 = "00000000000000000000000000000000")
        )

        assertFalse(task.execute())
        assertEquals(DownloadState.FAILED, task.state)
        assertTrue("MD5 校验失败应删除文件", !target.exists())
        assertTrue(task.lastError?.message.orEmpty().contains("MD5"))
    }

    @Test(timeout = 30_000)
    fun existingFileFailsUnlessOverwrite() {
        val target = File(tempDir, "exists.bin").apply { writeText("old") }
        enqueue(code = 200, body = "new", contentType = "text/plain")

        val task = http.downloadTask(url("/exists.bin"), target)
        assertFalse(task.execute())
        assertEquals(DownloadState.FAILED, task.state)
        assertEquals("old", target.readText())

        val overwritten = http.downloadTask(
            url("/exists.bin"),
            target,
            DownloadConfig(overwrite = true)
        )
        assertTrue(overwritten.execute())
        assertEquals("new", target.readText())
    }

    @Test(timeout = 30_000)
    fun startTwiceThrows() {
        val target = File(tempDir, "twice.bin")
        enqueue(code = 200, body = "ok", contentType = "text/plain")
        val task: DownloadTask = http.downloadTask(url("/twice.bin"), target)
        assertTrue(task.execute())
        try {
            task.start()
            throw AssertionError("重复启动应抛 IllegalStateException")
        } catch (expected: IllegalStateException) {
            // expected
        }
    }
}
