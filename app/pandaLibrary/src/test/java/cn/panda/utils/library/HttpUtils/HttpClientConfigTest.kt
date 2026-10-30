package cn.panda.utils.library.HttpUtils

import cn.panda.utils.library.HttpUtils.client.HttpClient
import cn.panda.utils.library.HttpUtils.client.MemoryCookieJar
import okhttp3.Authenticator
import okhttp3.Interceptor
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.RecordedRequest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * H2-2 验收：客户端级配置。
 *
 * 覆盖：cookieJar / authenticator / callTimeout / networkInterceptors /
 * dispatcher（并发上限）/ baseUrl / defaultHeaders。
 */
class HttpClientConfigTest : HttpTestSupport() {

    private fun newClient(configure: HttpClient.Builder.() -> Unit): HttpClient =
        HttpClient.Builder().apply(configure).build()

    @Test(timeout = 20_000)
    fun cookieIsPersistedAcrossRequests() {
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .addHeader("Set-Cookie", "sid=abc123; Path=/")
                .setBody("login")
        )
        server.enqueue(MockResponse().setResponseCode(200).setBody("profile"))

        val jar = MemoryCookieJar()
        val client = newClient { cookieJar(jar) }
        try {
            val first = CallbackProbe()
            client.get(url("/login")).record(first).execute()
            first.requireComplete(10)

            val second = CallbackProbe()
            client.get(url("/profile")).record(second).execute()
            second.requireComplete(10)

            assertTrue(first.succeeded)
            assertTrue(second.succeeded)
            assertEquals(1, jar.size())

            takeRequest()
            val profile = takeRequest()
            assertEquals("第二次请求必须带上 cookie", "sid=abc123", profile.getHeader("Cookie"))
        } finally {
            client.shutdown()
        }
    }

    @Test(timeout = 20_000)
    fun baseUrlPrefixesRelativePaths() {
        server.enqueue(MockResponse().setResponseCode(200).setBody("ok"))

        val client = newClient { baseUrl(baseUrl()) }
        try {
            val probe = CallbackProbe()
            client.get("/ping").record(probe).execute()
            probe.requireComplete(10)

            assertTrue(probe.succeeded)
            val recorded = takeRequest()
            assertEquals("/ping", recorded.path)
        } finally {
            client.shutdown()
        }
    }

    @Test(timeout = 20_000)
    fun absoluteUrlIgnoresBaseUrl() {
        server.enqueue(MockResponse().setResponseCode(200).setBody("ok"))

        val client = newClient { baseUrl("https://example.invalid") }
        try {
            val probe = CallbackProbe()
            client.get(url("/absolute")).record(probe).execute()
            probe.requireComplete(10)

            assertTrue(probe.succeeded)
            assertEquals("/absolute", takeRequest().path)
        } finally {
            client.shutdown()
        }
    }

    @Test(timeout = 20_000)
    fun defaultHeadersAreAddedToEveryRequest() {
        server.enqueue(MockResponse().setResponseCode(200).setBody("a"))
        server.enqueue(MockResponse().setResponseCode(200).setBody("b"))

        val client = newClient {
            defaultHeader("X-App", "demo")
            defaultHeaders(mapOf("X-Env" to "test"))
        }
        try {
            val first = CallbackProbe()
            client.get(url("/one")).record(first).execute()
            first.requireComplete(10)

            val second = CallbackProbe()
            client.get(url("/two")).header("X-App", "override").record(second).execute()
            second.requireComplete(10)

            val one = takeRequest()
            assertEquals("demo", one.getHeader("X-App"))
            assertEquals("test", one.getHeader("X-Env"))

            val two = takeRequest()
            assertEquals("请求自身的头优先于默认头", "override", two.getHeader("X-App"))
        } finally {
            client.shutdown()
        }
    }

    @Test(timeout = 20_000)
    fun callTimeoutFailsSlowRequest() {
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody("slow")
                .setBodyDelay(5, TimeUnit.SECONDS)
        )

        val client = newClient { callTimeout(1) }
        try {
            val probe = CallbackProbe()
            val started = System.currentTimeMillis()
            client.get(url("/slow")).record(probe).execute()
            probe.requireComplete(8)
            val elapsed = System.currentTimeMillis() - started

            assertTrue("应判为失败", probe.failed)
            assertEquals(-1, probe.failureCode)
            assertTrue("应在超时时间内结束（实际 ${elapsed}ms）", elapsed < 4000)
        } finally {
            client.shutdown()
        }
    }

    @Test(timeout = 20_000)
    fun authenticatorRetriesWithCredentials() {
        val authorized = AtomicInteger(0)
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                if (request.getHeader("Authorization") == null) {
                    return MockResponse()
                        .setResponseCode(401)
                        .addHeader("WWW-Authenticate", "Bearer realm=\"test\"")
                        .setBody("unauthorized")
                }
                authorized.incrementAndGet()
                return MockResponse().setResponseCode(200).setBody("authorized")
            }
        }

        val authenticator = Authenticator { _, response ->
            if (response.request.header("Authorization") != null) {
                null
            } else {
                response.request.newBuilder()
                    .header("Authorization", "Bearer token")
                    .build()
            }
        }

        val client = newClient { authenticator(authenticator) }
        try {
            val probe = CallbackProbe()
            client.get(url("/private")).record(probe).execute()
            probe.requireComplete(10)

            assertTrue("认证后应成功", probe.succeeded)
            assertEquals(200, probe.successCode)
            assertEquals("authorized", probe.successBody)
            assertEquals(1, authorized.get())
        } finally {
            client.shutdown()
        }
    }

    @Test(timeout = 30_000)
    fun maxRequestsPerHostLimitsConcurrency() {
        val inFlight = AtomicInteger(0)
        val maxInFlight = AtomicInteger(0)
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val current = inFlight.incrementAndGet()
                maxInFlight.updateAndGet { previous -> maxOf(previous, current) }
                try {
                    Thread.sleep(200)
                    return MockResponse().setResponseCode(200).setBody("ok")
                } finally {
                    inFlight.decrementAndGet()
                }
            }
        }

        val client = newClient { maxRequestsPerHost(1) }
        try {
            val done = CountDownLatch(3)
            repeat(3) { index ->
                client.get(url("/load-$index"))
                    .onComplete { done.countDown() }
                    .execute()
            }

            assertTrue("请求未全部完成", done.await(20, TimeUnit.SECONDS))
            assertEquals("单主机并发必须被限制为 1", 1, maxInFlight.get())
        } finally {
            client.shutdown()
        }
    }

    @Test(timeout = 20_000)
    fun networkInterceptorCanModifyRequest() {
        server.enqueue(MockResponse().setResponseCode(200).setBody("ok"))

        val client = newClient {
            addNetworkInterceptor(Interceptor { chain ->
                val request = chain.request().newBuilder()
                    .header("X-Network", "1")
                    .build()
                chain.proceed(request)
            })
        }
        try {
            val probe = CallbackProbe()
            client.get(url("/net")).record(probe).execute()
            probe.requireComplete(10)

            assertTrue(probe.succeeded)
            assertEquals("1", takeRequest().getHeader("X-Network"))
        } finally {
            client.shutdown()
        }
    }

    @Test(timeout = 20_000)
    fun pingIntervalAndDispatcherAreConfigurable() {
        server.enqueue(MockResponse().setResponseCode(200).setBody("ok"))

        val client = newClient {
            pingInterval(15)
            dispatcher(okhttp3.Dispatcher().apply {
                maxRequests = 8
                maxRequestsPerHost = 2
            })
        }
        try {
            val probe = CallbackProbe()
            client.get(url("/ping")).record(probe).execute()
            probe.requireComplete(10)
            assertTrue(probe.succeeded)
            assertNotNull(takeRequest())
        } finally {
            client.shutdown()
        }
    }
}
