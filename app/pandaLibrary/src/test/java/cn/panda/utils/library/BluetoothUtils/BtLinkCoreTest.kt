package cn.panda.utils.library.BluetoothUtils

import cn.panda.utils.library.BluetoothUtils.callback.BtCallback
import cn.panda.utils.library.BluetoothUtils.callback.BtMessage
import cn.panda.utils.library.BluetoothUtils.client.BtConfig
import cn.panda.utils.library.BluetoothUtils.client.BtLink
import cn.panda.utils.library.BluetoothUtils.interceptor.BtInterceptor
import cn.panda.utils.library.BluetoothUtils.model.BtError
import cn.panda.utils.library.BluetoothUtils.model.BtRole
import cn.panda.utils.library.BluetoothUtils.model.DeviceIdPolicy
import cn.panda.utils.library.BluetoothUtils.model.LinkState
import cn.panda.utils.library.BluetoothUtils.payload.BtBody
import cn.panda.utils.library.BluetoothUtils.payload.BtContentType
import cn.panda.utils.library.BluetoothUtils.payload.BtSendRequest
import cn.panda.utils.library.BluetoothUtils.payload.CompressMode
import cn.panda.utils.library.BluetoothUtils.transport.FakeBtNetwork
import cn.panda.utils.library.BluetoothUtils.transport.FakeBtTransport
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/** Step 4 验收：BtConfig、BtLink 编解码/Header/ACK/请求应答/拦截器/生命周期。 */
class BtLinkCoreTest {

    private data class PairLinks(val client: BtLink, val server: BtLink, val network: FakeBtNetwork)

    private fun makePair(
        mtu: Int = 64,
        block: BtConfig.Builder.() -> Unit = {}
    ): PairLinks {
        val network = FakeBtNetwork().apply { this.mtu = mtu }
        val config = BtConfig.builder().apply(block).build()
        val a = FakeBtTransport(BtRole.CLIENT, "02:00:00:00:00:01", network)
        val b = FakeBtTransport(BtRole.SERVER, "02:00:00:00:00:02", network)
        val client = BtLink(a, config)
        val server = BtLink(b, config)
        a.start()
        b.start()
        assertTrue(client.awaitReady(500).isSuccess)
        assertTrue(server.awaitReady(500).isSuccess)
        return PairLinks(client, server, network)
    }

    // ------------------------------------------------------------ 配置

    @Test
    fun configBuilderAppliesDefaultsAndPolicies() {
        val a = BtConfig.builder().build()
        val b = BtConfig.builder().build()
        assertNotEquals(a.deviceId, b.deviceId)
        assertEquals(DeviceIdPolicy.EPHEMERAL, a.deviceIdPolicy)
        assertFalse(a.requireBonding)
        assertEquals(517, a.requestMtu)
        assertEquals(2, a.maxRetries)

        val c = BtConfig.builder()
            .explicitDeviceId("user-42")
            .defaultHeader("AppVersion", "1.0")
            .defaultHeader("Device", "Panda")
            .ackTimeoutMs(1200)
            .maxRetries(3)
            .compressMode(CompressMode.ALWAYS)
            .build()
        assertEquals("user-42", c.deviceId)
        assertEquals(DeviceIdPolicy.EXPLICIT, c.deviceIdPolicy)
        assertEquals(listOf("1.0"), c.defaultHeaders["AppVersion"])
        assertEquals(1200L, c.ackTimeoutMs)
        assertEquals(3, c.retryPolicy.maxRetries)
    }

    // ------------------------------------------------------------ 发送与回调

    @Test
    fun sendCarriesDefaultHeadersAndAck() {
        val (client, server, _) = makePair(mtu = 64) {
            defaultHeader("AppVersion", "2.1")
            defaultHeader("deviceName", "Panda-Phone")
        }
        val received = mutableListOf<BtMessage>()
        server.addCallback(object : BtCallback {
            override fun onMessage(msg: BtMessage) { received.add(msg) }
        })

        val ticket = client.send(bytes = "hello BLE".toByteArray())
        assertTrue(ticket.awaitResult(1_000).isSuccess)
        assertEquals(1, received.size)
        val msg = received.first()
        assertEquals("hello BLE", msg.asString())
        assertEquals(BtContentType.RAW.code, msg.contentType)
        assertEquals("2.1", msg.header("appversion"))
        assertEquals("Panda-Phone", msg.header("DEVICENAME"))
        assertEquals(ticket.msgId, msg.msgId)
        client.close()
        server.close()
    }

    @Test
    fun sendJsonTextAndBytesOverDefaultMtuFragments() {
        val (client, server, _) = makePair(mtu = 23)
        val latch = CountDownLatch(3)
        val received = mutableListOf<BtMessage>()
        server.addCallback(object : BtCallback {
            override fun onMessage(msg: BtMessage) {
                received.add(msg)
                latch.countDown()
            }
        })
        val big = ByteArray(220) { (it % 251).toByte() }
        val r1 = client.send(big, needAck = true).awaitResult(3_000)
        val r2 = client.sendString("你好 BLE", needAck = false).awaitResult(1_000)
        val r3 = client.sendJson("""{"k":7}""", needAck = false).awaitResult(1_000)
        assertTrue("r1=$r1", r1.isSuccess)
        assertTrue("r2=$r2", r2.isSuccess)
        assertTrue("r3=$r3", r3.isSuccess)
        assertTrue(latch.await(3, TimeUnit.SECONDS))

        assertEquals(big.toList(), received[0].payload.toList())
        assertEquals("你好 BLE", received[1].asString())
        assertEquals(BtContentType.TEXT.code, received[1].contentType)
        assertEquals("""{"k":7}""", received[2].asString())
        assertEquals(BtContentType.JSON.code, received[2].contentType)
        client.close()
        server.close()
    }

    @Test
    fun largeCompressiblePayloadIsCompressedAndRestored() {
        val (client, server, _) = makePair(mtu = 64) {
            compressMode(CompressMode.AUTO)
            compressThreshold(64)
        }
        val payload = "panda-ble-compression-test ".repeat(100).toByteArray()
        val latch = CountDownLatch(1)
        var got: BtMessage? = null
        server.addCallback(object : BtCallback {
            override fun onMessage(msg: BtMessage) { got = msg; latch.countDown() }
        })
        assertTrue(client.send(payload).awaitResult(3_000).isSuccess)
        assertTrue(latch.await(2, TimeUnit.SECONDS))
        assertEquals(payload.toList(), got!!.payload.toList())
        client.close()
        server.close()
    }

    // ------------------------------------------------------------ 请求/应答

    @Test
    fun requestReplyMatchesReplyTo() {
        val (client, server, _) = makePair(mtu = 64)
        server.addCallback(object : BtCallback {
            override fun onMessage(msg: BtMessage) {
                server.reply(msg, BtBody.text("echo:${msg.asString()}"))
            }
        })
        val reply = client.request(BtBody.text("ping"), timeoutMs = 2_000)
        assertTrue(reply.isSuccess)
        assertEquals("echo:ping", reply.data!!.asString())
        assertEquals(BtContentType.TEXT.code, reply.data!!.contentType)
        client.close()
        server.close()
    }

    // ------------------------------------------------------------ 拦截器

    @Test
    fun interceptorsCanTransformPayloadAndHeaders() {
        val xorInterceptor = BtInterceptor.create(
            onSend = { ctx ->
                ctx.headers["X-Crypto"] = listOf("xor")
                ctx.flags = ctx.flags or 8
                ctx.payload.map { (it.toInt() xor 0x5A).toByte() }.toByteArray()
            },
            onReceive = { ctx ->
                ctx.payload.map { (it.toInt() xor 0x5A).toByte() }.toByteArray()
            }
        )
        val (client, server, _) = makePair(mtu = 64) { addInterceptor(xorInterceptor) }
        val latch = CountDownLatch(1)
        var got: BtMessage? = null
        server.addCallback(object : BtCallback {
            override fun onMessage(msg: BtMessage) { got = msg; latch.countDown() }
        })
        assertTrue(client.sendString("secret").awaitResult(1_000).isSuccess)
        assertTrue(latch.await(2, TimeUnit.SECONDS))
        assertEquals("secret", got!!.asString())
        assertEquals("xor", got!!.header("x-crypto"))
        client.close()
        server.close()
    }

    @Test
    fun failingInterceptorProducesStructuredError() {
        val bad = BtInterceptor.create(
            onSend = { throw BtError.AuthFailed("missing PIN") }
        )
        val (client, server, _) = makePair(mtu = 64) { addInterceptor(bad) }
        val result = client.sendString("blocked").awaitResult(500)
        assertTrue(result.isFailure)
        assertEquals(BtError.Code.AUTH_FAILED, result.code)
        client.close()
        server.close()
    }

    // ------------------------------------------------------------ 异常与生命周期

    @Test
    fun sendBeforeReadyOrAfterCloseReturnsError() {
        val network = FakeBtNetwork().apply { mtu = 64; readyDelayMs = 120L }
        val config = BtConfig.builder().build()
        val a = FakeBtTransport(BtRole.CLIENT, "02:00:00:00:00:31", network)
        val b = FakeBtTransport(BtRole.SERVER, "02:00:00:00:00:32", network)
        val client = BtLink(a, config)
        val server = BtLink(b, config)
        a.start()
        b.start()

        assertEquals(BtError.Code.INVALID_STATE, client.sendString("early").awaitResult(500).code)
        assertTrue(client.awaitReady(1_000).isSuccess)
        client.close()
        assertEquals(BtError.Code.CLOSED, client.sendString("late").awaitResult(500).code)
        server.close()
        network.shutdown()
    }

    @Test
    fun ackTimeoutAndCancelAreReportedOnce() {
        val (client, server, network) = makePair(mtu = 64) { ackTimeoutMs(200).maxRetries(0) }
        network.deliverFrames = false
        val ticket = client.sendString("lost")
        val timeout = ticket.awaitResult(2_000)
        assertTrue(timeout.isFailure)
        assertEquals(BtError.Code.TIMEOUT, timeout.code)
        assertTrue(ticket.awaitResult(100).isFailure)

        val canceled = client.sendString("will-cancel")
        canceled.cancel()
        assertTrue(canceled.awaitResult(100).isCanceled)
        network.deliverFrames = true
        client.close()
        server.close()
    }

    @Test
    fun corruptFrameLogsProtocolErrorWithoutKillingLink() {
        val (client, server, network) = makePair(mtu = 64)
        val received = mutableListOf<BtMessage>()
        server.addCallback(object : BtCallback {
            override fun onMessage(msg: BtMessage) { received.add(msg) }
        })
        network.corruptNextFrame = true
        client.sendString("bad", needAck = false).awaitResult(500)
        assertTrue(received.isEmpty())
        assertTrue(server.diagnostics().failureCount >= 1)
        assertEquals(BtError.Code.PROTOCOL, server.diagnostics().lastError?.code)

        assertTrue(client.sendString("good", needAck = false).awaitResult(500).isSuccess)
        assertEquals(1, received.size)
        assertEquals("good", received.first().asString())
        client.close()
        server.close()
    }

    @Test
    fun callbackExceptionIsIsolatedAndFailureTerminalOnce() {
        val (client, server, _) = makePair(mtu = 64)
        val errorCount = AtomicInteger(0)
        val stateCount = AtomicInteger(0)
        val good = CountDownLatch(1)
        server.addCallback(object : BtCallback {
            override fun onMessage(msg: BtMessage) {
                if (msg.asString() == "boom") throw RuntimeException("user callback bug")
                good.countDown()
            }
            override fun onError(error: BtError) { errorCount.incrementAndGet() }
            override fun onStateChanged(state: LinkState) { stateCount.incrementAndGet() }
        })
        client.sendString("boom", needAck = false).awaitResult(500)
        client.sendString("ok", needAck = false).awaitResult(500)
        assertTrue(good.await(1, TimeUnit.SECONDS))
        assertEquals(0, errorCount.get())
        server.disconnect()
        assertTrue(stateCount.get() >= 1)
        client.close()
        server.close()
    }

    @Test
    fun sendRequestBuilderCustomTypeAndOverrideHeaders() {
        val (client, server, _) = makePair(mtu = 64) {
            defaultHeader("App", "base")
            defaultHeader("Trace", "default")
        }
        val latch = CountDownLatch(1)
        var got: BtMessage? = null
        server.addCallback(object : BtCallback {
            override fun onMessage(msg: BtMessage) { got = msg; latch.countDown() }
        })
        val req = BtSendRequest.builder()
            .body(BtBody.text("cmd"))
            .type(9)
            .header("trace", "override")
            .build()
        assertTrue(client.send(req).awaitResult(1_000).isSuccess)
        assertTrue(latch.await(1, TimeUnit.SECONDS))
        assertEquals(9, got!!.type)
        assertEquals("base", got!!.header("app"))
        assertEquals("override", got!!.header("TRACE"))
        client.close()
        server.close()
    }
}
