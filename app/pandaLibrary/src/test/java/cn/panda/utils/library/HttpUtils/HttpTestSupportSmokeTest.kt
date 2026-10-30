package cn.panda.utils.library.HttpUtils

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * H0-1 冒烟测试：验证测试基座本身可用。
 *
 * 这里不验证业务行为（那是 H0-2 characterization 的职责），只验证：
 * - MockWebServer 能起停、能被 HttpUtils 真实访问；
 * - 回调能正常回到测试线程可见的位置；
 * - 临时目录可写；
 * - JVM 上有**真实**的 org.json 实现（不是 Android 的抛异常 stub）。
 */
class HttpTestSupportSmokeTest : HttpTestSupport() {

    @Test
    fun getRequestReachesMockWebServerAndSucceeds() {
        enqueue(code = 200, body = "pong")

        val probe = CallbackProbe()
        http.get(url("/ping")).record(probe).execute()
        probe.requireComplete()

        assertTrue("onStart 未触发", probe.wasStarted)
        assertTrue("onSuccess 未触发：$probe", probe.succeeded)
        assertFalse("不应触发 onFailure：$probe", probe.failed)
        assertEquals(200, probe.successCode)
        assertEquals("pong", probe.successBody)
        assertEquals(1, probe.completedTimes)

        val recorded = takeRequest()
        assertEquals("/ping", recorded.path)
        assertEquals("GET", recorded.method)
    }

    @Test
    fun serverSideFailureStillCompletesCallback() {
        enqueue(code = 404, body = "not-found")

        val probe = CallbackProbe()
        http.get(url("/missing")).record(probe).execute()
        probe.requireComplete()

        // 现状（H0 锁定）：非 2xx 走 onFailure，且只拿到 message 拿不到 body。
        // D9 / H2-1 会改成带 errorBody 的重载，届时修改本条断言。
        assertEquals(404, probe.failureCode)
        assertFalse("当前实现下 404 不应触发 onSuccess：$probe", probe.succeeded)
    }

    @Test
    fun tempDirIsWritable() {
        val file = File(tempDir, "payload.bin")
        file.writeBytes(byteArrayOf(1, 2, 3, 4))
        assertTrue(tempDir.isDirectory)
        assertEquals(4L, file.length())
    }

    @Test
    fun realOrgJsonIsAvailableOnJvm() {
        val obj = JSONObject().put("a", 1).put("b", "x")
        assertEquals(1, obj.getInt("a"))
        assertEquals("x", obj.getString("b"))
        assertEquals("[1,2]", JSONArray().put(1).put(2).toString())

        // 解析能力也是真实的（Android stub 会直接抛 "not mocked"）。
        val parsed = JSONObject("""{"nested":{"k":true}}""")
        assertTrue(parsed.getJSONObject("nested").getBoolean("k"))
    }
}
