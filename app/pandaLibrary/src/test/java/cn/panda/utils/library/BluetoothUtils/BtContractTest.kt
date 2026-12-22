package cn.panda.utils.library.BluetoothUtils

import cn.panda.utils.library.BluetoothUtils.callback.BtCallback
import cn.panda.utils.library.BluetoothUtils.callback.BtCallbackEngine
import cn.panda.utils.library.BluetoothUtils.callback.BtMessage
import cn.panda.utils.library.BluetoothUtils.callback.BtResultWaiter
import cn.panda.utils.library.BluetoothUtils.log.BtLog
import cn.panda.utils.library.BluetoothUtils.model.BtDeviceInfo
import cn.panda.utils.library.BluetoothUtils.model.BtError
import cn.panda.utils.library.BluetoothUtils.model.BtResult
import cn.panda.utils.library.BluetoothUtils.model.BtStage
import cn.panda.utils.library.BluetoothUtils.model.LinkState
import cn.panda.utils.library.HttpUtils.interceptor.LogCat
import cn.panda.utils.library.HttpUtils.interceptor.LogSink
import cn.panda.utils.library.HttpUtils.interceptor.LogSinks
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/** Step 1 契约层验收：错误模型、结果快照、消息快照、状态机、回调引擎、日志。 */
class BtContractTest {

    private val logs = CopyOnWriteArrayList<String>()
    private val memorySink = LogSink { _, _, message -> logs.add(message) }

    @Before
    fun setUp() {
        logs.clear()
        LogSinks.default = memorySink
    }

    @After
    fun tearDown() {
        LogSinks.reset()
    }

    // ------------------------------------------------------------ 模型

    @Test
    fun errorCarriesCodeStageRecoverabilityAndGattStatus() {
        val conn = BtError.ConnectionFailed("133", gattStatus = 133, recoverable = true)
        assertEquals(BtError.Code.CONNECTION_FAILED, conn.code)
        assertEquals(BtStage.CONNECT, conn.stage)
        assertEquals(133, conn.gattStatus)
        assertTrue(conn.recoverable)
        assertTrue(conn.toString().contains("gattStatus=133"))

        val perm = BtError.PermissionDenied(missingPermissions = listOf("BLUETOOTH_SCAN"))
        assertEquals(BtError.Code.PERMISSION_DENIED, perm.code)
        assertFalse(perm.recoverable)
        assertEquals(listOf("BLUETOOTH_SCAN"), perm.missingPermissions)
    }

    @Test
    fun resultSnapshotSemantics() {
        val ok = BtResult.success("pong", 42L)
        assertTrue(ok.isSuccess)
        assertFalse(ok.isFailure)
        assertFalse(ok.isCanceled)
        assertEquals(0, ok.code)
        assertEquals("pong", ok.getOrThrow())
        assertEquals(42L, ok.elapsedMs)

        val err = BtResult.failure<String>(BtError.Protocol(message = "bad crc"), 12L)
        assertTrue(err.isFailure)
        assertEquals(BtError.Code.PROTOCOL, err.code)
        assertNull(err.data)
        try {
            err.getOrThrow()
            fail("expected exception")
        } catch (e: BtError.Protocol) {
            assertEquals("bad crc", e.message)
        }

        val canceled = BtResult.canceled<String>()
        assertTrue(canceled.isCanceled)
        assertFalse(canceled.isFailure)
        assertEquals(BtError.Code.CANCELED, canceled.code)
    }

    @Test
    fun messageHeadersAreCaseInsensitive() {
        val msg = BtMessage(
            payload = "hello".toByteArray(),
            headers = mapOf("AppVersion" to listOf("1.2.3"), "X-Trace" to listOf("a", "b")),
            msgId = 7,
            replyTo = 3
        )
        assertEquals("1.2.3", msg.header("appversion"))
        assertEquals(listOf("a", "b"), msg.headerValues("x-trace"))
        assertNull(msg.header("missing"))
        assertEquals("hello", msg.asString())
        assertEquals(7, msg.msgId)
        assertEquals(3, msg.replyTo)
    }

    @Test
    fun linkStateTerminalAndKindHelpers() {
        assertFalse(LinkState.Ready.isTerminal)
        assertTrue(LinkState.Ready.isReady)
        assertTrue(LinkState.Failed(BtError.Closed()).isTerminal)
        assertTrue(LinkState.Closed.isTerminal)
        assertTrue(LinkState.sameKind(LinkState.Disconnected(100), LinkState.Disconnected(200)))
        assertFalse(LinkState.sameKind(LinkState.Ready, LinkState.Connecting))
    }

    @Test
    fun deviceInfoComparesPublicKeyByContent() {
        val a = BtDeviceInfo("id-1", "A", "1.0", 1, 3, byteArrayOf(1, 2, 3))
        val b = BtDeviceInfo("id-1", "A", "1.0", 1, 3, byteArrayOf(1, 2, 3))
        assertEquals(a, b)
        assertEquals(a.hashCode(), b.hashCode())
    }

    // ------------------------------------------------------------ 回调引擎

    @Test
    fun nestedEventsAreSerialAndNonRecursive() {
        val order = CopyOnWriteArrayList<String>()
        lateinit var engine: BtCallbackEngine
        engine = BtCallbackEngine(
            onMessageBlock = { msg ->
                order.add("message:${msg.msgId}")
                engine.message(BtMessage(ByteArray(0), msgId = msg.msgId + 1))
                order.add("after-enqueue")
            }
        )
        engine.message(BtMessage(ByteArray(0), msgId = 1))
        // 自触发回调不会递归，而是持续入队直到 MAX_EVENTS 上限截断。
        assertEquals("message:1", order[0])
        assertEquals("after-enqueue", order[1])
        assertEquals("message:2", order[2])
        assertEquals("message:${BtCallbackEngine.MAX_EVENTS}", order[order.size - 2])
        assertEquals("after-enqueue", order.last())
        assertEquals(BtCallbackEngine.MAX_EVENTS * 2, order.size)
        assertTrue(logs.any { it.contains("回调事件超过") })
    }

    @Test
    fun nestedEventsAreOrderedWithoutRecursion() {
        val order = CopyOnWriteArrayList<String>()
        lateinit var engine: BtCallbackEngine
        engine = BtCallbackEngine(
            onMessageBlock = { msg ->
                order.add("message:${msg.msgId}")
                if (msg.msgId == 1) {
                    engine.message(BtMessage(ByteArray(0), msgId = 2))
                }
                order.add("after-enqueue:${msg.msgId}")
            }
        )
        engine.message(BtMessage(ByteArray(0), msgId = 1))
        assertEquals(
            listOf("message:1", "after-enqueue:1", "message:2", "after-enqueue:2"),
            order
        )
    }

    @Test
    fun failureIsTerminalOnceAndDiscardsLateEvents() {
        val states = CopyOnWriteArrayList<LinkState>()
        val errors = CopyOnWriteArrayList<BtError>()
        val messages = CopyOnWriteArrayList<BtMessage>()
        val engine = BtCallbackEngine(
            onStateBlock = { states.add(it) },
            onMessageBlock = { messages.add(it) },
            onFailureBlock = { errors.add(it) }
        )

        engine.stateChanged(LinkState.Ready)
        engine.failure(BtError.ConnectionFailed("133", 133))
        engine.failure(BtError.Timeout())
        engine.message(BtMessage(ByteArray(0), msgId = 99))
        engine.stateChanged(LinkState.Connecting)

        assertEquals(1, errors.size)
        assertEquals(BtError.Code.CONNECTION_FAILED, errors[0].code)
        assertTrue(messages.isEmpty())
        assertEquals(listOf(LinkState.Ready), states)
    }

    @Test
    fun cancelDiscardsLateSuccessAndCallsCancelHook() {
        val invoked = AtomicInteger()
        val messages = CopyOnWriteArrayList<BtMessage>()
        val errors = CopyOnWriteArrayList<BtError>()
        val engine = BtCallbackEngine(
            onMessageBlock = { messages.add(it) },
            onFailureBlock = { errors.add(it) },
            onCancelBlock = { invoked.incrementAndGet() }
        )
        engine.cancelHook = { invoked.incrementAndGet() }

        engine.cancel()
        engine.message(BtMessage(ByteArray(0), msgId = 1))
        engine.failure(BtError.Io())

        assertEquals(2, invoked.get())
        assertTrue(messages.isEmpty())
        assertTrue(errors.isEmpty())
        assertTrue(engine.isCanceled)
    }

    @Test
    fun cancelAsFailureEmitsCanceledErrorExactlyOnce() {
        val errors = CopyOnWriteArrayList<BtError>()
        val engine = BtCallbackEngine(
            onFailureBlock = { errors.add(it) },
            cancelAsFailure = true
        )
        engine.cancel()
        engine.failure(BtError.Io())
        assertEquals(1, errors.size)
        assertEquals(BtError.Code.CANCELED, errors[0].code)
    }

    @Test
    fun userCallbackExceptionIsIsolated() {
        val errors = CopyOnWriteArrayList<BtError>()
        val engine = BtCallbackEngine(
            onMessageBlock = { throw IllegalStateException("boom") },
            onFailureBlock = { errors.add(it) }
        )
        engine.message(BtMessage(ByteArray(0), msgId = 1))
        engine.failure(BtError.Protocol())
        assertEquals(1, errors.size)
        assertTrue(logs.any { it.contains("回调抛异常") })
    }

    @Test
    fun eventOverflowIsBounded() {
        val count = AtomicInteger()
        val engine = BtCallbackEngine(onMessageBlock = { count.incrementAndGet() })
        repeat(BtCallbackEngine.MAX_EVENTS * 2) {
            engine.message(BtMessage(ByteArray(0)))
        }
        assertEquals(BtCallbackEngine.MAX_EVENTS, count.get())
        assertTrue(logs.any { it.contains("回调事件超过") })
    }

    @Test
    fun callbackExecutorIsUsedAndTerminalStateStillEmitted() {
        val executor = Executors.newSingleThreadExecutor()
        val latch = CountDownLatch(1)
        val states = CopyOnWriteArrayList<LinkState>()
        try {
            val engine = BtCallbackEngine(
                onStateBlock = { states.add(it); latch.countDown() },
                callbackExecutor = executor
            )
            engine.cancel()
            engine.stateChanged(LinkState.Closed)
            assertTrue(latch.await(2, TimeUnit.SECONDS))
            assertEquals(listOf(LinkState.Closed), states)
        } finally {
            executor.shutdownNow()
        }
    }

    @Test
    fun legacyCallbackReceivesEvents() {
        val events = CopyOnWriteArrayList<String>()
        val cb = BtCallback.create(
            onStateChanged = { events.add("state:${it::class.java.simpleName}") },
            onMessage = { events.add("msg:${it.msgId}") },
            onError = { events.add("err:${it.code}") }
        )
        val engine = BtCallbackEngine.create(cb)
        engine.stateChanged(LinkState.Ready)
        engine.message(BtMessage(ByteArray(0), msgId = 5))
        engine.failure(BtError.Protocol())
        assertEquals(listOf("state:Ready", "msg:5", "err:3002"), events)
    }

    // ------------------------------------------------------------ 等待器与日志

    @Test
    fun waiterKeepsFirstResult() {
        val waiter = BtResultWaiter<String>()
        waiter.complete(BtResult.success("first"))
        waiter.complete(BtResult.failure(BtError.Io()))
        val result = waiter.awaitResult(1_000)
        assertEquals("first", result.getOrThrow())
        assertNotNull(waiter.isCompleted)
    }

    @Test
    fun waiterTimesOutWithBtErrorTimeout() {
        val waiter = BtResultWaiter<String>()
        val result = waiter.awaitResult(50)
        assertTrue(result.isFailure)
        assertTrue(result.error is BtError.Timeout)
        assertEquals(BtError.Code.TIMEOUT, result.code)
    }

    @Test
    fun logRedactsBluetoothAddress() {
        val masked = BtLog.redact("connect AA:BB:CC:DD:EE:FF failed")
        assertEquals("connect **:**:**:**:**:** failed", masked)
        BtLog.warn("device 11:22:33:44:55:66 error")
        assertTrue(logs.any { it.contains("**:**:**:**:**:**") })
        assertFalse(logs.any { it.contains("11:22:33:44:55:66") })
    }

    @Test
    fun logNeverThrowsWhenSinkFails() {
        LogSinks.default = LogSink { _, _, _ -> throw IllegalStateException("sink down") }
        BtLog.error("safe", BtError.Io())
    }
}
