package cn.panda.utils.library.HttpUtils

import cn.panda.utils.library.HttpUtils.client.HttpClient
import okhttp3.mockwebserver.MockResponse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

/**
 * H1-2 验收：执行器与生命周期。
 *
 * 覆盖三条语义（D1 / D10 / D12）：
 * 1. 网络执行走 OkHttp `Dispatcher`（`Call.enqueue`），不再用自定义无界线程池；
 * 2. 取消有独立回调 `onCancel`，默认不进 `onFailure`；`cancelAsFailure()` 可显式转失败；
 * 3. `callbackExecutor(...)` 能把回调切到指定线程。
 */
class HttpLifecycleTest : HttpTestSupport() {

    @Test(timeout = 20_000)
    fun onCancelIsIndependentFromOnFailure() {
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody("slow")
                .setBodyDelay(3, TimeUnit.SECONDS)
        )

        val cancels = AtomicInteger(0)
        val failures = AtomicInteger(0)
        val completes = AtomicInteger(0)
        val canceledFlag = AtomicReference<Boolean?>(null)
        val canceledLatch = CountDownLatch(1)
        val doneLatch = CountDownLatch(1)

        val request = http.get(url("/slow"))
            .onCancel { ctx ->
                canceledFlag.set(ctx.isCanceled)
                cancels.incrementAndGet()
                canceledLatch.countDown()
            }
            .onFailure { _, _ -> failures.incrementAndGet() }
            .onComplete {
                completes.incrementAndGet()
                doneLatch.countDown()
            }
        request.execute()

        takeRequest()
        request.cancel()

        assertTrue("onCancel 未触发", canceledLatch.await(5, TimeUnit.SECONDS))
        assertTrue("onComplete 未触发", doneLatch.await(10, TimeUnit.SECONDS))

        assertEquals(1, cancels.get())
        assertEquals("设置 onCancel 后取消不应再走 onFailure", 0, failures.get())
        assertEquals(1, completes.get())
        assertEquals(true, canceledFlag.get())
    }

    @Test(timeout = 20_000)
    fun cancelAsFailureEmitsCancelAndFailure() {
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody("slow")
                .setBodyDelay(3, TimeUnit.SECONDS)
        )

        val cancels = AtomicInteger(0)
        val failureCode = AtomicInteger(Int.MIN_VALUE)
        val doneLatch = CountDownLatch(1)

        val request = http.get(url("/slow"))
            .onCancel { cancels.incrementAndGet() }
            .onFailure { code, _ -> failureCode.set(code) }
            .onComplete { doneLatch.countDown() }
            .cancelAsFailure()
        request.execute()

        takeRequest()
        request.cancel()

        assertTrue("onComplete 未触发", doneLatch.await(10, TimeUnit.SECONDS))
        assertEquals(1, cancels.get())
        assertEquals("cancelAsFailure() 应同时转发为 onFailure(-1)", -1, failureCode.get())
    }

    @Test(timeout = 20_000)
    fun callbackExecutorMovesCallbacksToGivenThread() {
        enqueue(code = 200, body = "ok")

        val executor = Executors.newSingleThreadExecutor { r ->
            Thread(r, "http-callback-test-thread")
        }
        try {
            val threadName = AtomicReference<String?>(null)
            val doneLatch = CountDownLatch(1)

            http.get(url("/threaded"))
                .onSuccess { _, _ -> threadName.set(Thread.currentThread().name) }
                .onComplete {
                    threadName.compareAndSet(null, Thread.currentThread().name)
                    doneLatch.countDown()
                }
                .callbackExecutor(executor)
                .execute()

            assertTrue("回调未完成", doneLatch.await(10, TimeUnit.SECONDS))
            assertEquals("http-callback-test-thread", threadName.get())
            assertNotEquals(Thread.currentThread().name, threadName.get())
        } finally {
            executor.shutdownNow()
        }
    }

    @Test(timeout = 20_000)
    fun dispatcherRunsRequestsOffCallerThread() {
        enqueue(code = 200, body = "ok")

        val callerThread = Thread.currentThread().name
        val callbackThread = AtomicReference<String?>(null)
        val doneLatch = CountDownLatch(1)

        http.get(url("/async"))
            .onSuccess { _, _ -> callbackThread.set(Thread.currentThread().name) }
            .onComplete { doneLatch.countDown() }
            .execute()

        // execute() 必须立即返回（异步），网络与回调都在别的线程完成。
        assertFalse("execute() 不应阻塞调用线程", doneLatch.await(0, TimeUnit.SECONDS))
        assertTrue("回调未完成", doneLatch.await(10, TimeUnit.SECONDS))
        assertNotEquals(callerThread, callbackThread.get())
    }

    @Test(timeout = 20_000)
    fun contextCancelFromInsideCallbackStopsSequence() {
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody("first")
        )

        val events = CopyOnWriteArrayList<String>()
        val doneLatch = CountDownLatch(1)

        http.get(url("/ctx-cancel"))
            .onSuccess { _, _, ctx ->
                events.add("success")
                ctx.cancel()
            }
            .onCancel { events.add("cancel") }
            .onComplete {
                events.add("complete")
                doneLatch.countDown()
            }
            .execute()

        assertTrue("onComplete 未触发", doneLatch.await(10, TimeUnit.SECONDS))
        assertEquals("串行队列顺序应为 success → cancel → complete", listOf("success", "cancel", "complete"), events.toList())
    }
}
