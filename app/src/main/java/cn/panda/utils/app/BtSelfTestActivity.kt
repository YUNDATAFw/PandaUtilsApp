package cn.panda.utils.app

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import cn.panda.utils.app.ui.theme.PandaUtilsTheme
import cn.panda.utils.library.BluetoothUtils.permission.BtPermissions
import cn.panda.utils.library.BluetoothUtils.selftest.BtSelfTest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject

/** 单机自检 + 真实 BLE 双机握手消息互发调试页（Material 3 Compose）。 */
class BtSelfTestActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            PandaUtilsTheme {
                BtDebugScreen()
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun BtDebugScreen() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var tab by remember { mutableStateOf(0) }
    var status by remember { mutableStateOf("就绪") }

    var selfJson by remember { mutableStateOf("") }
    var selfRunning by remember { mutableStateOf(false) }

    var dualJson by remember { mutableStateOf("") }
    var dualRunning by remember { mutableStateOf(false) }
    var secret by remember { mutableStateOf("246810") }
    var pendingAction by remember { mutableStateOf<(() -> Unit)?>(null) }

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { results ->
        status = if (results.values.all { it }) "蓝牙权限已授予" else "部分权限被拒绝，平台用例会报失败/跳过"
        pendingAction?.invoke()
        pendingAction = null
    }

    fun ensurePermissions(action: () -> Unit) {
        val missing = BtPermissions.missing(context)
        if (missing.isEmpty()) {
            action()
        } else {
            status = "请求蓝牙权限…"
            pendingAction = action
            permissionLauncher.launch(missing.toTypedArray())
        }
    }

    fun copyJson(json: String) {
        if (json.isBlank()) return
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
        clipboard.setPrimaryClip(ClipData.newPlainText("bt-debug-json", json))
        if (Build.VERSION.SDK_INT < 33) {
            Toast.makeText(context, "JSON 已复制", Toast.LENGTH_SHORT).show()
        } else {
            status = "JSON 已复制"
        }
    }

    fun runSelfTest() = ensurePermissions {
        selfRunning = true
        status = "单机自检运行中…"
        scope.launch {
            val result = withContext(Dispatchers.IO) { BtSelfTest.run(context.applicationContext) }
            selfJson = result
            selfRunning = false
            status = "单机自检完成"
        }
    }

    fun runDualTest() = ensurePermissions {
        dualRunning = true
        status = "双机测试启动中，请在另一台设备同时点开始…"
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                BtDualDeviceTest.run(context.applicationContext, secret) { progress ->
                    scope.launch { status = progress }
                }
            }
            dualJson = result
            dualRunning = false
            status = "双机测试完成"
        }
    }

    Scaffold(
        topBar = { TopAppBar(title = { Text("Bluetooth 调试测试") }) }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
        ) {
            TabRow(selectedTabIndex = tab) {
                Tab(selected = tab == 0, onClick = { tab = 0 }, text = { Text("单机自检") })
                Tab(selected = tab == 1, onClick = { tab = 1 }, text = { Text("双机互发") })
            }

            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(status, style = MaterialTheme.typography.bodyMedium)

                if (tab == 0) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = { runSelfTest() }, enabled = !selfRunning) {
                            Text("运行单机自检")
                        }
                        OutlinedButton(onClick = { copyJson(selfJson) }, enabled = selfJson.isNotBlank()) {
                            Text("复制 JSON")
                        }
                    }
                    if (selfRunning) LinearProgressIndicator(Modifier.fillMaxWidth())
                    ResultBlock(summaryOf(selfJson), selfJson, "点击「运行单机自检」验证平台权限/GATT/扫描与内存双端闭环。")
                } else {
                    OutlinedTextField(
                        value = secret,
                        onValueChange = { secret = it },
                        label = { Text("PSK 共享密钥（留空为明文）") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Text(
                        "两台设备填入相同密钥，先后点开始；自动完成短 ID 仲裁、CCCD Ready、HMAC 双向认证与 AES-GCM 会话，再双向互发消息。",
                        style = MaterialTheme.typography.bodyMedium
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = { runDualTest() }, enabled = !dualRunning) {
                            Text("开始双机测试")
                        }
                        OutlinedButton(onClick = { copyJson(dualJson) }, enabled = dualJson.isNotBlank()) {
                            Text("复制 JSON")
                        }
                    }
                    if (dualRunning) LinearProgressIndicator(Modifier.fillMaxWidth())
                    ResultBlock(summaryOf(dualJson), dualJson, "在两台设备同时运行本测试，结果将汇总为 JSON。")
                }
                Spacer(Modifier.height(16.dp))
            }
        }
    }
}

@Composable
private fun ResultBlock(summary: String, json: String, hint: String) {
    if (summary.isNotBlank()) {
        Text(summary, style = MaterialTheme.typography.titleMedium)
    }
    HorizontalDivider()
    Card(modifier = Modifier.fillMaxWidth()) {
        Text(
            text = json.ifBlank { hint },
            fontFamily = FontFamily.Monospace,
            fontSize = 12.sp,
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp)
        )
    }
}

private fun summaryOf(json: String): String = try {
    val obj = JSONObject(json)
    val s = obj.optJSONObject("summary") ?: return ""
    "PASS ${s.optInt("pass")} · FAIL ${s.optInt("fail")} · SKIP ${s.optInt("skip")} · ${s.optInt("durationMs")}ms"
} catch (_: Throwable) {
    ""
}
