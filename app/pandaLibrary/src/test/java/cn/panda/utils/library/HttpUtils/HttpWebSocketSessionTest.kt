package cn.panda.utils.library.HttpUtils

import cn.panda.utils.library.HttpUtils.websocket.WebSocketConfig
import cn.panda.utils.library.HttpUtils.websocket.WsState
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okhttp3.mockwebserver.MockResponse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

/**
 * H3-3 验收：WebSocket 会话。
 *
 * 覆盖：
 * 1. 连接 / 发送 / 接收 / 请求头；
 * 2. 服务端正常关闭（1000）不触发重连；
 * 3. 未连接时有界发送队列（队列满返回 false）；
 * 4. shutdown 幂等并释放资源。
 */
class HttpWebSocketSessionTest : HttpTestSupport() {

    @Test(timeout = 30_000)
    fun connectsSendsReceivesAndCloses() {
        val serverListener = object : WebSocketListener() {
            override fun onMessage(webSocket: WebSocket, text: String) {
                webSocket.send("echo:$text")
            }

            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                webSocket.close(code, reason)
            }
        }
        server.enqueue(MockResponse().withWebSocketUpgrade(serverListener))

        val opened = CountDownLatch(1)
        val received = CountDownLatch(1)
        val message = AtomicReference<String>()

        val session = http.webSocketSession(wsUrl("/ws"), WebSocketConfig())
            .header("X-Test", "panda")
            .onOpen { opened.countDown() }
            .onMessage {
                message.set(it)
                received.countDown()
            }

        session.connect()
        assertTrue("连接未在 5s 内建立", opened.await(5, TimeUnit.SECONDS))
        assertEquals(WsState.CONNECTED, session.state)
        assertTrue(session.isConnected)

        assertTrue(session.send("hello"))
        assertTrue("未收到回显", received.await(5, TimeUnit.SECONDS))
        assertEquals("echo:hello", message.get())

        val handshake = takeRequest()
        assertEquals("panda", handshake.getHeader("X-Test"))

        assertTrue(session.close())
        assertTrue("关闭未完成", session.awaitClosed(10, TimeUnit.SECONDS))
        assertEquals(WsState.CLOSED, session.state)
    }

    @Test(timeout = 30_000)
    fun normalServerCloseDoesNotReconnect() {
        val serverListener = object : WebSocketListener() {
            override fun onMessage(webSocket: WebSocket, text: String) {
                webSocket.close(1000, "bye")
            }
        }
        server.enqueue(MockResponse().withWebSocketUpgrade(serverListener))

        val opened = CountDownLatch(1)
        val closing = CountDownLatch(1)
        val closingCode = AtomicInteger(-1)

        val session = http.webSocketSession(
            wsUrl("/normal-close"),
            WebSocketConfig(maxRetries = 3, retryIntervalMs = 50L)
        )
            .onOpen { opened.countDown() }
            .onClosing { code, _ ->
                closingCode.set(code)
                closing.countDown()
            }

        session.connect()
        assertTrue("连接未建立", opened.await(5, TimeUnit.SECONDS))
        assertTrue("发送失败", session.send("please-close"))

        assertTrue("未收到关闭帧", closing.await(10, TimeUnit.SECONDS))
        assertEquals(1000, closingCode.get())

        // 给潜在的重连留出时间
        Thread.sleep(300L)
        assertEquals("正常关闭不应重连", 1, server.requestCount)

        session.shutdown()
        assertTrue(session.awaitClosed(5, TimeUnit.SECONDS))
        assertEquals(WsState.CLOSED, session.state)
    }

    @Test(timeout = 30_000)
    fun queueIsBoundedBeforeConnect() {
        val session = http.webSocketSession(
            wsUrl("/queue"),
            WebSocketConfig(queueCapacity = 1)
        )

        assertTrue("第一条消息应入队", session.send("first"))
        assertFalse("队列满后应返回 false", session.send("second"))

        session.shutdown()
        assertTrue(session.awaitClosed(5, TimeUnit.SECONDS))
        assertEquals(WsState.CLOSED, session.state)
    }

    @Test(timeout = 30_000)
    fun shutdownIsIdempotent() {
        val serverListener = object : WebSocketListener() {
            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                webSocket.close(code, reason)
            }
        }
        server.enqueue(MockResponse().withWebSocketUpgrade(serverListener))

        val session = http.webSocketSession(wsUrl("/shutdown"), WebSocketConfig())
        session.connect()
        Thread.sleep(200L)

        session.shutdown()
        session.shutdown()

        assertTrue(session.awaitClosed(5, TimeUnit.SECONDS))
        assertEquals(WsState.CLOSED, session.state)
        assertFalse(session.isConnected)
    }

    private fun wsUrl(path: String): String = url(path).replaceFirst("http", "ws")
}
