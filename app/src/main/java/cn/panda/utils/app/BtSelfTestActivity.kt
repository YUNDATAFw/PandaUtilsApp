package cn.panda.utils.app

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import cn.panda.utils.library.BluetoothUtils.permission.BtPermissions
import cn.panda.utils.library.BluetoothUtils.selftest.BtSelfTest
import java.util.concurrent.Executors

/** 单设备 BluetoothUtils 自检页：输出简洁 JSON 结果并支持一键复制。 */
class BtSelfTestActivity : Activity() {

    private lateinit var summaryView: TextView
    private lateinit var resultView: TextView
    private lateinit var runButton: Button
    private lateinit var copyButton: Button

    private val executor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "bt-selftest-ui").apply { isDaemon = true }
    }
    private var lastJson: String = ""
    private var pendingRun = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        title = getString(R.string.app_name)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.rgb(0xF7, 0xF8, 0xFA))
            setPadding(24, 24, 24, 24)
        }

        summaryView = TextView(this).apply {
            text = "未运行"
            textSize = 15f
            setTextColor(Color.rgb(0x22, 0x28, 0x31))
            typeface = Typeface.DEFAULT_BOLD
        }
        root.addView(summaryView, lp(wrap = true))

        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.END
            setPadding(0, 16, 0, 16)
        }
        runButton = Button(this).apply {
            text = "运行自检"
            setOnClickListener { onRunClicked() }
        }
        copyButton = Button(this).apply {
            text = "复制 JSON"
            isEnabled = false
            setOnClickListener { onCopyClicked() }
        }
        bar.addView(runButton, lp(wrap = true))
        bar.addView(copyButton, lp(wrap = true).apply { leftMargin = 12 })
        root.addView(bar, lp(wrap = true))

        resultView = TextView(this).apply {
            text = "点击「运行自检」在当前设备执行蓝牙权限 / GATT / 扫描冒烟和内存双端业务闭环。"
            textSize = 12f
            typeface = Typeface.MONOSPACE
            setTextColor(Color.rgb(0x30, 0x3A, 0x46))
            setTextIsSelectable(true)
            setPadding(16, 16, 16, 16)
            setBackgroundColor(Color.WHITE)
        }
        val scroll = ScrollView(this).apply {
            addView(resultView, ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ))
        }
        root.addView(scroll, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            0,
            1f
        ))
        setContentView(root)
    }

    private fun onRunClicked() {
        val missing = BtPermissions.missing(this)
        if (missing.isNotEmpty()) {
            pendingRun = true
            summaryView.text = "正在请求蓝牙权限…"
            @Suppress("DEPRECATION")
            requestPermissions(missing.toTypedArray(), REQUEST_CODE_PERMISSIONS)
            return
        }
        startSelfTest()
    }

    private fun startSelfTest() {
        pendingRun = false
        runButton.isEnabled = false
        copyButton.isEnabled = false
        summaryView.text = "自检运行中…"
        resultView.text = "执行中，请稍候…"
        executor.execute {
            val json = try {
                BtSelfTest.run(applicationContext)
            } catch (t: Throwable) {
                """{"summary":{"pass":0,"fail":1,"skip":0,"total":1,"durationMs":0},"cases":[{"name":"runner","status":"FAIL","ms":0,"detail":"${t.message}"}]}"""
            }
            runOnUiThread {
                lastJson = json
                resultView.text = json
                copyButton.isEnabled = json.isNotEmpty()
                runButton.isEnabled = true
                val marker = "\"pass\":"
                val idx = json.indexOf(marker)
                summaryView.text = when (idx >= 0) {
                    true -> json.substring(idx).substringBefore('}').replace(",", " · ").trim()
                    false -> "自检完成"
                }
            }
        }
    }

    private fun onCopyClicked() {
        if (lastJson.isEmpty()) return
        val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
        clipboard.setPrimaryClip(ClipData.newPlainText("bt-selftest", lastJson))
        if (Build.VERSION.SDK_INT < 33) {
            Toast.makeText(this, "JSON 已复制", Toast.LENGTH_SHORT).show()
        }
    }

    @Suppress("DEPRECATION")
    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode != REQUEST_CODE_PERMISSIONS) return
        val denied = grantResults.any { it != PackageManager.PERMISSION_GRANTED }
        if (denied || BtPermissions.missing(this).isNotEmpty()) {
            pendingRun = false
            summaryView.text = "权限未授予，平台用例将跳过；仍可运行内存自检"
            startSelfTest()
            return
        }
        if (pendingRun) startSelfTest()
    }

    override fun onDestroy() {
        super.onDestroy()
        executor.shutdownNow()
    }

    private fun lp(wrap: Boolean): LinearLayout.LayoutParams = LinearLayout.LayoutParams(
        if (wrap) ViewGroup.LayoutParams.WRAP_CONTENT else ViewGroup.LayoutParams.MATCH_PARENT,
        ViewGroup.LayoutParams.WRAP_CONTENT
    )

    private companion object {
        const val REQUEST_CODE_PERMISSIONS = 1001
    }
}
