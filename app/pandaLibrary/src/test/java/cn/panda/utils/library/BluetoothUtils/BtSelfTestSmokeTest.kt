package cn.panda.utils.library.BluetoothUtils

import android.content.Context
import android.content.ContextWrapper
import cn.panda.utils.library.BluetoothUtils.selftest.BtSelfTest
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File

class BtSelfTestSmokeTest {

    private class FakeContext : ContextWrapper(null) {
        override fun getApplicationContext(): Context = this
        override fun getSystemService(name: String): Any? = null
        override fun getCacheDir(): File = File(System.getProperty("java.io.tmpdir"), "bt-selftest-smoke")
    }

    @Test
    fun loopbackCasesPass() {
        val json = JSONObject(BtSelfTest.run(FakeContext()))
        val cases = json.getJSONArray("cases")
        val failed = mutableListOf<String>()
        for (i in 0 until cases.length()) {
            val c = cases.getJSONObject(i)
            println("${c.getString("name")}: ${c.getString("status")} - ${c.getString("detail")}")
            if (c.getString("status") == "FAIL") {
                val name = c.getString("name")
                if (name !in setOf("permissions_check", "gatt_server_advertise", "ble_scan_start")) {
                    failed.add("$name: ${c.getString("detail")}")
                }
            }
        }
        assertEquals("loopback failures: $failed", emptyList<String>(), failed)
    }
}
