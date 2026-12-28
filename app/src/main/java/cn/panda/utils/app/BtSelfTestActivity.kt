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
import androidx.compose.foundation.text.selection.SelectionContainer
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
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.TextUnitType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import cn.panda.utils.app.ui.theme.PandaUtilsTheme
import cn.panda.utils.library.BluetoothUtils.permission.BtPermissions
import cn.panda.utils.library.BluetoothUtils.selftest.BtSelfTest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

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

    var dualLog by remember { mutableStateOf("") }
    var dualJson by remember { mutableStateOf("") }
    var dualRunning by remember { mutableStateOf(false) }
    var secret by remember { mutableStateOf("246810") }
    var pendingAction by remember { mutableStateOf<(() -> Unit)?>(null) }
    val dualLogBuffer = remember { StringBuilder() }
    val dualLogLock = remember { Any() }

    fun now() = SimpleDateFormat("HH:mm:ss.SSS", Locale.US).format(Date())

    fun appendDual(line: String) {
        val snapshot = synchronized(dualLogLock) {
            if (dualLogBuffer.isNotEmpty()) dualLogBuffer.append('\n')
            dualLogBuffer.append(line)
            // 限制页面日志大小，避免 Compose 渲染超大文本导致卡顿/ANR
            val maxChars = 60_000
            if (dualLogBuffer.length > maxChars) {
                dualLogBuffer.delete(0, dualLogBuffer.length - maxChars)
            }
            dualLogBuffer.toString()
        }
        scope.launch(Dispatchers.Main.immediate) {
            dualLog = snapshot
        }
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { results ->
        status = if (results.values.all { it }) "蓝牙权限已授权" else "部分权限被拒绝，平台用例会报失败/跳过"
        pendingAction?.invoke()
        pendingAction = null
    }

    fun ensurePermissions(action: () -> Unit) {
        val missing = BtPermissions.missing(context)
        if (missing.isEmpty()) {
            action()
        } else {
            status = "请求蓝牙权限..."
            pendingAction = action
            permissionLauncher.launch(missing.toTypedArray())
        }
    }

    fun copyText(label: String, text: String) {
        if (text.isBlank()) return
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
        clipboard.setPrimaryClip(ClipData.newPlainText(label, text))
        if (Build.VERSION.SDK_INT < 33) {
            Toast.makeText(context, "$label 已复制", Toast.LENGTH_SHORT).show()
        } else {
            status = "$label 已复制"
        }
    }

    fun runSelfTest() = ensurePermissions {
        selfRunning = true
        status = "单机自检运行中..."
        scope.launch {
            val result = withContext(Dispatchers.IO) { BtSelfTest.run(context.applicationContext) }
            selfJson = result
            selfRunning = false
            status = "单机自检完成"
        }
    }

    fun runDualTest() = ensurePermissions {
        dualRunning = true
        synchronized(dualLogLock) {
            dualLogBuffer.setLength(0)
            dualLogBuffer.append("${now()} 准备开始双机测试（日志实时显示；JSON 也会输出到 logcat tag=BtDualTest）")
        }
        dualLog = synchronized(dualLogLock) { dualLogBuffer.toString() }
        dualJson = ""
        status = "双机测试启动中，请在另一台设备同时点开始..."
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                BtDualDeviceTest.run(context.applicationContext, secret) { progress ->
                    appendDual(progress)
                }
            }
            dualJson = result
            appendDual("${now()} RESULT_JSON 已生成（完整 JSON 可点“复制 JSON”或 adb logcat -s BtDualTest 查看）")
            dualRunning = false
            status = "双机测试完成（可复制日志/JSON，也可用 adb logcat -s BtDualTest 查看）"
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
                        OutlinedButton(onClick = { copyText("JSON", selfJson) }, enabled = selfJson.isNotBlank()) {
                            Text("复制 JSON")
                        }
                    }
                    if (selfRunning) LinearProgressIndicator(Modifier.fillMaxWidth())
                    ResultBlock(summaryOf(selfJson), selfJson, "点击“运行单机自检”验证平台权限、GATT/扫描与内存双端闭环。")
                } else {
                    OutlinedTextField(
                        value = secret,
                        onValueChange = { secret = it },
                        label = { Text("PSK 共享密钥（留空为明文）") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Text(
                        "两台设备填入相同密钥，先后点开始；自动完成短 ID 仲裁、CCCD Ready、HMAC 双向认证 + AES-GCM 会话，再双向互发消息。日志实时刷新；JSON 也会输出到 logcat（tag=BtDualTest）。",
                        style = MaterialTheme.typography.bodyMedium
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = { runDualTest() }, enabled = !dualRunning) {
                            Text("开始双机测试")
                        }
                        OutlinedButton(onClick = { copyText("日志", dualLog) }, enabled = dualLog.isNotBlank()) {
                            Text("复制日志")
                        }
                        OutlinedButton(onClick = { copyText("JSON", dualJson) }, enabled = dualJson.isNotBlank()) {
                            Text("复制 JSON")
                        }
                    }
                    if (dualRunning) LinearProgressIndicator(Modifier.fillMaxWidth())
                    if (dualJson.isNotBlank()) {
                        Text(summaryOf(dualJson), style = MaterialTheme.typography.titleMedium)
                    }
                    HorizontalDivider()
                    Card(modifier = Modifier.fillMaxWidth()) {
                        SelectionContainer {
                            Text(
                                text = dualLog.ifBlank { "点击“开始双机测试”后，这里会实时显示日志；最终 JSON 也会追加在末尾。" },
                                fontFamily = FontFamily.Monospace,
                                fontSize = 12.sp,
                                lineHeight = TextUnit(16f, TextUnitType.Sp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(12.dp)
                            )
                        }
                    }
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
        SelectionContainer {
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
}

private fun summaryOf(json: String): String = try {
    val obj = JSONObject(json)
    val s = obj.optJSONObject("summary") ?: return ""
    "PASS ${s.optInt("pass")} · FAIL ${s.optInt("fail")} · SKIP ${s.optInt("skip")} · ${s.optInt("durationMs")}ms"
} catch (_: Throwable) {
    ""
}
