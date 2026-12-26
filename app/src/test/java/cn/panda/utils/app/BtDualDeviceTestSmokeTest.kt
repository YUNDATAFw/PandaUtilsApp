package cn.panda.utils.app

import android.content.Context
import android.content.ContextWrapper
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** JVM 上验证双机测试入口即使在无 BLE 环境下也能输出结构完整的 JSON。 */
class BtDualDeviceTestSmokeTest {

    private class FakeContext : ContextWrapper(null) {
        override fun getApplicationContext(): Context = this
        override fun getSystemService(name: String): Any? = null
    }

    @Test
    fun returnsStructuredJsonWithoutBle() {
        val root = JSONObject(BtDualDeviceTest.run(FakeContext(), "246810"))
        assertEquals(1, root.getJSONObject("summary").getInt("total"))
        assertTrue(root.has("device"))
        assertTrue(root.has("link"))
        assertEquals("permissions_check", root.getJSONArray("cases").getJSONObject(0).getString("name"))
        assertTrue(root.getJSONArray("cases").getJSONObject(0).getString("status") == "FAIL")
    }
}
