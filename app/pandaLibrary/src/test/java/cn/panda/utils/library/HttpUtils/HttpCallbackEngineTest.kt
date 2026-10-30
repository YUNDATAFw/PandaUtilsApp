package cn.panda.utils.library.HttpUtils

import cn.panda.utils.library.HttpUtils.request.CallbackEngine
import cn.panda.utils.library.HttpUtils.response.CallbackContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * H1-5 验收：回调事件队列的硬性语义（D11）。
 *
 * 直接实例化 [CallbackEngine]（不做网络），把「回调契约」与「网络实现」解耦：
 * 1. 串行 + 非递归；
 * 2. `onComplete` 恰好一次；
 * 3. 用户回调异常只记日志，不触发其它回调；
 * 4. 事件数有上限，防回调互触发死循环。
 */
class HttpCallbackEngineTest : HttpTestSupport() {

    private fun engine(
        onSuccess: ((Int, String) -> Unit)? = null,
        onSuccessCtx: ((Int, String, CallbackContext) -> Unit)? = null,
        onFailure: ((Int, String) -> Unit)? = null,
        onFailureCtx: ((Int, String, CallbackContext) -> Unit)? = null,
        onCancel: ((CallbackContext) -> Unit)? = null,
        onComplete: (() -> Unit)? = null,
        cancelAsFailure: Boolean = false
    ) = CallbackEngine(
        onStartBlock = null,
        onSuccessBlock = onSuccess,
        onSuccessWithContext = onSuccessCtx,
        onFailureBlock = onFailure,
        onFailureWithContext = onFailureCtx,
        onCancelBlock = onCancel,
        onCompleteBlock = onComplete,
        legacyCallback = null,
        cancelAsFailure = cancelAsFailure,
        callbackExecutor = null
    )

    @Test(timeout = 10_000)
    fun nestedEventsAreSerialAndNonRecursive() {
        val order = CopyOnWriteArrayList<String>()
        val threads = CopyOnWriteArrayList<String>()

        val e = engine(
            onSuccessCtx = { _, _, ctx ->
                order.add("success")
                threads.add(Thread.currentThread().name)
                ctx.failure(500, "boom")
                order.add("after-enqueue")
            },
            onFailureCtx = { code, _, _ ->
                order.add("failure:$code")
                threads.add(Thread.currentThread().name)
            },
            onComplete = { order.add("complete") }
        )

        e.start()
        e.success(200, "ok")
        e.complete()

        assertEquals(
            "嵌套事件必须排队到当前事件之后执行",
            listOf("success", "after-enqueue", "failure:500", "complete"),
            order.toList()
        )
        assertEquals("所有事件必须在同一线程串行执行", 1, threads.toSet().size)
    }

    @Test(timeout = 10_000)
    fun completeRunsExactlyOnceEvenWhenRequestedTwice() {
        val completes = AtomicInteger(0)
        val done = CountDownLatch(1)

        val e = engine(
            onSuccessCtx = { _, _, ctx ->
                ctx.complete()
                ctx.complete()
            },
            onComplete = {
                completes.incrementAndGet()
                done.countDown()
            }
        )

        e.start()
        e.success(200, "ok")
        e.complete()

        assertTrue(done.await(5, TimeUnit.SECONDS))
        assertEquals(1, completes.get())
    }

    @Test(timeout = 10_000)
    fun throwingCallbackIsIsolatedAndLogged() {
        val failures = AtomicInteger(0)
        val completes = AtomicInteger(0)
        val done = CountDownLatch(1)

        val e = engine(
            onSuccess = { _, _ -> throw IllegalStateException("user bug") },
            onFailure = { _, _ -> failures.incrementAndGet() },
            onComplete = {
                completes.incrementAndGet()
                done.countDown()
            }
        )

        e.start()
        e.success(200, "ok")
        e.complete()

        assertTrue(done.await(5, TimeUnit.SECONDS))
        assertEquals("回调异常不得被当成请求失败", 0, failures.get())
        assertEquals(1, completes.get())
        assertTrue(
            "回调异常必须留痕",
            logs.text().contains("回调抛异常")
        )
    }

    @Test(timeout = 10_000)
    fun eventCountIsBoundedToPreventCallbackLoops() {
        val invocations = AtomicInteger(0)

        lateinit var e: CallbackEngine
        e = engine(
            onSuccessCtx = { _, _, ctx ->
                invocations.incrementAndGet()
                ctx.success(200, "again")
            }
        )

        e.start()
        e.success(200, "start")

        assertTrue("事件上限必须生效", invocations.get() <= CallbackEngine.MAX_EVENTS)
        assertTrue("至少应执行一次", invocations.get() >= 1)
        assertTrue(
            "超限必须告警（实际日志：${logs.text()}）",
            logs.text().contains("超过")
        )
    }

    @Test(timeout = 10_000)
    fun cancelIsDeliveredOnlyOnceEvenWhenCallAndCancelRace() {
        val cancels = AtomicInteger(0)
        val failures = AtomicInteger(0)
        val done = CountDownLatch(1)

        val e = engine(
            onCancel = { cancels.incrementAndGet() },
            onFailure = { _, _ -> failures.incrementAndGet() },
            onComplete = { done.countDown() }
        )

        e.start()
        e.cancel()
        // 模拟 OkHttp 在 cancel 之后又回调了一次 onFailure
        e.emitCanceled()
        e.complete()

        assertTrue(done.await(5, TimeUnit.SECONDS))
        assertEquals(1, cancels.get())
        assertEquals(0, failures.get())
    }

    @Test(timeout = 10_000)
    fun cancelAfterCompletionIsNoOp() {
        val cancels = AtomicInteger(0)
        val failures = AtomicInteger(0)
        val successes = AtomicInteger(0)
        val done = CountDownLatch(1)

        val e = engine(
            onSuccess = { _, _ -> successes.incrementAndGet() },
            onFailure = { _, _ -> failures.incrementAndGet() },
            onCancel = { cancels.incrementAndGet() },
            onComplete = { done.countDown() }
        )

        e.start()
        e.success(200, "ok")
        e.complete()

        assertTrue(done.await(5, TimeUnit.SECONDS))
        // 模拟「响应刚读完 + 用户点取消」的竞态
        e.emitCanceled()

        assertEquals(1, successes.get())
        assertEquals("已完成后再取消不得追加 onCancel", 0, cancels.get())
        assertEquals("已完成后再取消不得追加 onFailure", 0, failures.get())
    }

    @Test(timeout = 10_000)
    fun lateSuccessAfterCancelIsDropped() {
        val cancels = AtomicInteger(0)
        val successes = AtomicInteger(0)
        val failures = AtomicInteger(0)

        val e = engine(
            onSuccess = { _, _ -> successes.incrementAndGet() },
            onFailure = { _, _ -> failures.incrementAndGet() },
            onCancel = { cancels.incrementAndGet() }
        )

        e.start()
        e.cancel()
        // OkHttp 取消后仍可能读到已缓冲的响应
        e.success(200, "buffered")
        e.failure(-1, "socket closed")
        e.complete()

        assertEquals(1, cancels.get())
        assertEquals(0, successes.get())
        assertEquals("取消后的失败事件已被 onCancel 代表，不应重复报告", 0, failures.get())
    }

    @Test(timeout = 10_000)
    fun callbackExecutorRunsEventsOffCallerThread() {
        val caller = Thread.currentThread().name
        val pool = Executors.newSingleThreadExecutor { r -> Thread(r, "engine-executor") }
        try {
            val threadName = java.util.concurrent.atomic.AtomicReference<String?>()
            val done = CountDownLatch(1)

            val e = CallbackEngine(
                onStartBlock = null,
                onSuccessBlock = { _, _ -> threadName.set(Thread.currentThread().name) },
                onSuccessWithContext = null,
                onFailureBlock = null,
                onFailureWithContext = null,
                onCancelBlock = null,
                onCompleteBlock = { done.countDown() },
                legacyCallback = null,
                cancelAsFailure = false,
                callbackExecutor = pool
            )

            e.success(200, "ok")
            e.complete()

            assertTrue(done.await(5, TimeUnit.SECONDS))
            assertEquals("engine-executor", threadName.get())
            assertTrue(caller != threadName.get())
        } finally {
            pool.shutdownNow()
        }
    }
}
