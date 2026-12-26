package cn.panda.utils.library.BluetoothUtils

import cn.panda.utils.library.BluetoothUtils.message.BtFrame
import cn.panda.utils.library.BluetoothUtils.model.BtError
import cn.panda.utils.library.BluetoothUtils.model.BtResult
import cn.panda.utils.library.BluetoothUtils.model.BtRole
import cn.panda.utils.library.BluetoothUtils.model.BtStage
import cn.panda.utils.library.BluetoothUtils.model.LinkState
import cn.panda.utils.library.BluetoothUtils.transport.BtTransport
import cn.panda.utils.library.BluetoothUtils.transport.FakeBtNetwork
import cn.panda.utils.library.BluetoothUtils.transport.FakeBtTransport
import cn.panda.utils.library.BluetoothUtils.transport.GattQueue
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/** Step 3 验收：GattQueue FIFO/超时/异常隔离，以及 FakeBtTransport 的握手与帧投递。 */
class BtTransportQueueTest {

    // ------------------------------------------------------------ GattQueue

    @Test
    fun gattQueueRunsOperationsInStrictFifoOrder() {
        val queue = GattQueue(defaultTimeoutMs = 2_000L)
        val order = mutableListOf<Int>()
        try {
            for (i in 0 until 30) {
                val seq = i
                val result = queue.submit("op-$seq") { op ->
                    order.add(seq)
                    op.complete(byteArrayOf(seq.toByte()))
                }
                assertTrue(result.isSuccess)
                assertEquals(byteArrayOf(seq.toByte()).toList(), result.data?.toList())
            }
            assertEquals((0 until 30).toList(), order)
            assertEquals(0, queue.pendingCount)
        } finally {
            queue.close()
        }
    }

    @Test
    fun gattQueueAllowsOnlyOneActiveOperationAndTimesOut() {
        val queue = GattQueue(defaultTimeoutMs = 2_000L)
        val activePeak = AtomicInteger(0)
        val activeNow = AtomicInteger(0)
        val lateOp = arrayOfNulls<GattQueue.Operation>(1)
        val secondRan = CountDownLatch(1)
        try {
            // 异步提交：第一个操作持有队列，故意超时后才释放。
            val firstFuture = java.util.concurrent.Executors.newSingleThreadExecutor().submit<BtResult<ByteArray>> {
                queue.submit("stalled", timeoutMs = 80L) { op ->
                    val peak = activeNow.incrementAndGet()
                    activePeak.updateAndGet { maxOf(it, peak) }
                    lateOp[0] = op
                    // 不立刻 complete，等待队列超时
                    Thread.sleep(160L)
                    activeNow.decrementAndGet()
                }
            }
            Thread.sleep(30L)
            val second = queue.submit("second", timeoutMs = 1_000L) { op ->
                val peak = activeNow.incrementAndGet()
                activePeak.updateAndGet { maxOf(it, peak) }
                secondRan.countDown()
                op.complete()
            }
            assertTrue(second.isSuccess)
            assertTrue(secondRan.await(1, TimeUnit.SECONDS))

            val first = firstFuture.get(2, TimeUnit.SECONDS)
            assertTrue(first.isFailure)
            assertEquals(BtError.Code.TIMEOUT, first.code)
            assertEquals("stalled", (first.error as BtError.Timeout).op)
            assertEquals(1, activePeak.get())
            // 超时后迟到 complete 必须被丢弃，不能二次结算。
            lateOp[0]!!.complete(byteArrayOf(42))
            assertTrue(lateOp[0]!!.isCompleted)
        } finally {
            queue.close()
        }
    }

    @Test
    fun gattQueueSupportsNordicStyleAsyncCompletion() {
        val queue = GattQueue(defaultTimeoutMs = 2_000L)
        val caller = java.util.concurrent.Executors.newSingleThreadExecutor { r ->
            Thread(r, "bt-queue-caller").apply { isDaemon = true }
        }
        val callback = java.util.concurrent.Executors.newSingleThreadScheduledExecutor { r ->
            Thread(r, "bt-queue-callback").apply { isDaemon = true }
        }
        try {
            val future = caller.submit<BtResult<ByteArray>> {
                queue.submit("async-init", timeoutMs = 1_000L) { op ->
                    // 模拟 Nordic beginAtomicRequestQueue().enqueue()：回调稍后到达。
                    callback.schedule({ op.complete(byteArrayOf(9)) }, 60L, TimeUnit.MILLISECONDS)
                }
            }
            val result = future.get(2L, TimeUnit.SECONDS)
            assertTrue(result.isSuccess)
            assertArrayEquals(byteArrayOf(9), result.data)
            assertEquals(0, queue.pendingCount)
            // 后续操作仍按 FIFO 正常执行。
            assertTrue(queue.submit("after") { it.complete(byteArrayOf(10)) }.isSuccess)
        } finally {
            queue.close()
            caller.shutdownNow()
            callback.shutdownNow()
        }
    }

    @Test
    fun gattQueueIsolatesThrowingExecuteBlock() {
        val queue = GattQueue()
        try {
            val bad = queue.submit("boom") {
                throw IllegalStateException("native GATT crashed")
            }
            assertTrue(bad.isFailure)
            assertEquals(BtError.Code.IO, bad.code)

            val good = queue.submit("after") { it.complete(byteArrayOf(7)) }
            assertTrue(good.isSuccess)
            assertArrayEquals(byteArrayOf(7), good.data)
        } finally {
            queue.close()
        }
    }

    @Test
    fun gattQueueCancelAllAndCloseAreIdempotent() {
        val queue = GattQueue()
        val executor = java.util.concurrent.Executors.newSingleThreadExecutor { r ->
            Thread(r, "bt-queue-test").apply { isDaemon = true }
        }
        val started = CountDownLatch(1)
        val release = CountDownLatch(1)
        val opRef = arrayOfNulls<GattQueue.Operation>(1)
        val pending = executor.submit<BtResult<ByteArray>> {
            queue.submit("waiting", timeoutMs = 10_000L) { op ->
                opRef[0] = op
                started.countDown()
                release.await(2, TimeUnit.SECONDS)
            }
        }
        assertTrue(started.await(1, TimeUnit.SECONDS))
        queue.cancelAll(BtError.Canceled())
        release.countDown()
        val result = pending.get(2, TimeUnit.SECONDS)
        assertTrue(result.isCanceled)
        // 迟到回调不得改变终态
        opRef[0]!!.complete(byteArrayOf(1))
        assertTrue(result.isCanceled)

        queue.close()
        queue.close()
        val afterClose = queue.submit("closed") { it.complete() }
        assertEquals(BtError.Code.CLOSED, afterClose.code)
        executor.shutdownNow()
    }

    // ------------------------------------------------------------ FakeBtTransport

    @Test
    fun fakePairTransfersFramesAfterReady() {
        val network = FakeBtNetwork().apply { mtu = 64 }
        val client = FakeBtTransport(BtRole.CLIENT, "02:00:00:00:00:01", network)
        val server = FakeBtTransport(BtRole.SERVER, "02:00:00:00:00:02", network)
        val received = mutableListOf<ByteArray>()
        val states = mutableListOf<LinkState>()
        server.setListener(object : BtTransport.Listener {
            override fun onStateChanged(state: LinkState) { states.add(state) }
            override fun onFrame(bytes: ByteArray) { received.add(bytes) }
        })
        client.start()
        server.start()

        assertTrue(client.awaitReady(500).isSuccess)
        assertTrue(server.awaitReady(500).isSuccess)
        assertTrue(states.contains(LinkState.Ready))

        val frame = BtFrame(type = 4, msgId = 1, seq = 0, total = 1, flags = 0, payload = "hi".toByteArray())
        val bytes = frame.toByteArray()
        assertTrue(bytes.size <= client.mtu - 3)
        assertTrue(client.write(bytes).isSuccess)
        assertEquals(1, received.size)
        assertEquals(frame, BtFrame.decode(received.first()))
        assertArrayEquals(bytes, received.first())

        val oversize = ByteArray(client.mtu)
        val error = client.write(oversize)
        assertEquals(BtError.Code.PROTOCOL, error.code)
        client.close()
        server.close()
    }

    @Test
    fun fakeTransportRejectsWriteBeforeCccdReady() {
        val network = FakeBtNetwork().apply { readyDelayMs = 120L; mtu = 64 }
        val client = FakeBtTransport(role = BtRole.CLIENT, address = "02:00:00:00:00:11", network = network)
        val server = FakeBtTransport(role = BtRole.SERVER, address = "02:00:00:00:00:12", network = network)
        client.start()
        server.start()
        assertFalse(client.isReady)

        val frame = BtFrame(type = 0, msgId = 1, seq = 0, total = 1, flags = 0, payload = byteArrayOf(1))
        val early = client.write(frame.toByteArray())
        assertEquals(BtError.Code.INVALID_STATE, early.code)

        assertTrue(client.awaitReady(1_000L).isSuccess)
        assertTrue(client.write(frame.toByteArray()).isSuccess)
        client.close()
        server.close()
        network.shutdown()
    }

    @Test
    fun fakeTransportInjectsWriteFailureAndCorruptFrame() {
        val (client, server) = FakeBtNetwork.pair(mtu = 64)
        val received = mutableListOf<ByteArray>()
        server.setListener(object : BtTransport.Listener {
            override fun onFrame(bytes: ByteArray) { received.add(bytes) }
        })
        val frame = BtFrame(type = 0, msgId = 5, seq = 0, total = 1, flags = 0, payload = "payload".toByteArray()).toByteArray()

        client.network.writeInterceptor = { _, _ -> BtError.Io(BtStage.SEND, "GATT write failed, status=133") }
        val failed = client.write(frame)
        assertEquals(BtError.Code.IO, failed.code)
        assertEquals(0, received.size)

        client.network.writeInterceptor = null
        client.network.corruptNextFrame = true
        assertTrue(client.write(frame).isSuccess)
        assertEquals(1, received.size)
        try {
            BtFrame.decode(received.first())
            fail("expected CRC failure on corrupted frame")
        } catch (e: BtError.Protocol) {
            assertTrue(e.message!!.contains("CRC"))
        }
        client.close()
        server.close()
    }

    @Test
    fun fakeTransportPropagatesHandshakeErrorAndClose() {
        val network = FakeBtNetwork().apply {
            mtu = 64
            connectError = BtError.InitFailed("CCCD subscribe failed", gattStatus = 133)
        }
        val client = FakeBtTransport(role = BtRole.CLIENT, address = "02:00:00:00:00:21", network = network)
        val server = FakeBtTransport(role = BtRole.SERVER, address = "02:00:00:00:00:22", network = network)
        client.start()
        server.start()

        val wait = client.awaitReady(200)
        assertTrue(wait.isFailure)
        assertEquals(BtError.Code.INIT_FAILED, wait.code)
        assertFalse(client.isReady)

        network.connectError = null
        client.close()
        server.close()
        assertEquals(BtError.Code.CLOSED, client.write(ByteArray(1)).code)
        network.shutdown()
    }

    @Test
    fun fakeTransportDisconnectNotifiesPeer() {
        val (client, server) = FakeBtNetwork.pair(mtu = 64)
        val peerStates = mutableListOf<LinkState>()
        server.setListener(object : BtTransport.Listener {
            override fun onStateChanged(state: LinkState) { peerStates.add(state) }
            override fun onFrame(bytes: ByteArray) {}
        })
        client.disconnect()
        assertTrue(peerStates.any { it is LinkState.Disconnected })
        assertFalse(server.isReady)
        client.close()
        server.close()
    }
}
