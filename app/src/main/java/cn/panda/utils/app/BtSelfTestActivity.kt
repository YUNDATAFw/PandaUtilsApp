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
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.material3.FilterChip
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
import androidx.compose.runtime.DisposableEffect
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
import cn.panda.utils.library.BluetoothUtils.client.BluetoothClient
import cn.panda.utils.library.BluetoothUtils.model.AuthMode
import cn.panda.utils.library.BluetoothUtils.permission.BtPermissions
import cn.panda.utils.library.BluetoothUtils.scan.BtDevice
import cn.panda.utils.library.BluetoothUtils.scan.BtScanner
import cn.panda.utils.library.BluetoothUtils.scan.ScanFilter
import cn.panda.utils.library.BluetoothUtils.selftest.BtSelfTest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

/** 单机自检 + 真实 BLE 双机握手消息互发 + BLE 扫描过滤调试页（Material 3 Compose）。 */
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
    var authModeChoice by remember { mutableStateOf<AuthMode?>(null) }
    var mtuText by remember { mutableStateOf("185") }
    var ackTimeoutText by remember { mutableStateOf("3000") }
    var retriesText by remember { mutableStateOf("2") }
    var nicknameText by remember { mutableStateOf("") }
    var awaitLinkTimeoutText by remember { mutableStateOf("25000") }
    var headerName by remember { mutableStateOf("x-app") }
    var headerValue by remember { mutableStateOf("bt-dual-test") }
    var textTemplate by remember { mutableStateOf("HELLO:{tag}") }
    var jsonTemplate by remember { mutableStateOf("{\"from\":\"{tag}\",\"ts\":{ts}}") }
    var rawBytesHex by remember { mutableStateOf("0001027fff") }
    var requestPrefix by remember { mutableStateOf("REQ:") }
    var replyPrefix by remember { mutableStateOf("REP:") }
    var fileSizeText by remember { mutableStateOf("1024") }
    var sendTimeoutText by remember { mutableStateOf("3000") }
    var waitTimeoutText by remember { mutableStateOf("5000") }
    var requestTimeoutText by remember { mutableStateOf("6000") }
    var fileTimeoutText by remember { mutableStateOf("15000") }

    // 扫描过滤条件（扫描页签与双机测试共用）
    var scanServiceUuid by remember { mutableStateOf("") }
    var scanAppIdText by remember { mutableStateOf("") }
    var minRssiText by remember { mutableStateOf("-100") }

    var scanRunning by remember { mutableStateOf(false) }
    var scanLog by remember { mutableStateOf("") }
    var scanDevices by remember { mutableStateOf<List<BtDevice>>(emptyList()) }
    var scanClient by remember { mutableStateOf<BluetoothClient?>(null) }
    var scanScanner by remember { mutableStateOf<BtScanner?>(null) }

    var pendingAction by remember { mutableStateOf<(() -> Unit)?>(null) }
    val dualLogBuffer = remember { StringBuilder() }
    val dualLogLock = remember { Any() }
    val scanLogBuffer = remember { StringBuilder() }
    val scanLogLock = remember { Any() }

    DisposableEffect(Unit) {
        onDispose {
            runCatching { scanScanner?.close() }
            runCatching { scanClient?.close() }
        }
    }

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

    fun appendScan(line: String) {
        val snapshot = synchronized(scanLogLock) {
            if (scanLogBuffer.isNotEmpty()) scanLogBuffer.append('\n')
            scanLogBuffer.append(line)
            val maxChars = 20_000
            if (scanLogBuffer.length > maxChars) {
                scanLogBuffer.delete(0, scanLogBuffer.length - maxChars)
            }
            scanLogBuffer.toString()
        }
        scope.launch(Dispatchers.Main.immediate) {
            scanLog = snapshot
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

    fun parseScanFilter(): Pair<ScanFilter?, String?> {
        val uuidText = scanServiceUuid.trim()
        val uuid = if (uuidText.isEmpty()) {
            null
        } else {
            runCatching { UUID.fromString(uuidText) }.getOrNull()
                ?: return null to "Service UUID 格式非法：$uuidText"
        }
        val appIdText = scanAppIdText.trim()
        val appId = if (appIdText.isEmpty()) {
            null
        } else {
            appIdText.toIntOrNull() ?: return null to "AppId 必须是整数"
        }
        val minRssi = minRssiText.trim().ifEmpty { "-100" }.toIntOrNull()
            ?: return null to "minRssi 必须是整数"
        return ScanFilter(serviceUuid = uuid, appId = appId, minRssi = minRssi) to null
    }

    fun startScan() = ensurePermissions {
        if (scanRunning) return@ensurePermissions
        val (filter, error) = parseScanFilter()
        if (filter == null) {
            status = error ?: "扫描过滤参数非法"
            return@ensurePermissions
        }
        val client = scanClient ?: runCatching {
            BluetoothClient.create(context.applicationContext) {
                deviceNickname("bt-scan-${Build.MODEL}")
            }
        }.getOrElse {
            status = "创建扫描客户端失败：${it.message}"
            return@ensurePermissions
        }.also { scanClient = it }
        val scanner = client.scanner(filter)
        scanScanner = scanner
        scanDevices = emptyList()
        synchronized(scanLogLock) { scanLogBuffer.setLength(0) }
        scanLog = ""
        appendScan("${now()} 开始扫描：serviceUuid=${filter.serviceUuid ?: "默认"} appId=${filter.appId ?: "默认"} minRssi=${filter.minRssi}")
        val result = scanner.start(
            onFound = { device ->
                scope.launch(Dispatchers.Main.immediate) {
                    scanDevices = (listOf(device) + scanDevices.filter { it.address != device.address }).take(200)
                }
                appendScan(
                    "${now()} 发现：name=${device.name} addr=${device.address} rssi=${device.rssi} " +
                        "shortId=${device.shortDeviceId}"
                )
            },
            onError = { err ->
                appendScan("${now()} 扫描错误：$err")
                scope.launch(Dispatchers.Main.immediate) { status = "扫描错误：$err" }
            }
        )
        if (result.isFailure) {
            status = "启动扫描失败：${result.error}"
            scanRunning = false
        } else {
            scanRunning = true
            status = "BLE 扫描中（raw=${scanner.rawScanCount}）"
        }
    }

    fun stopScan() {
        runCatching { scanScanner?.stop() }
        scanRunning = false
        appendScan("${now()} 已停止扫描，rawScans=${scanScanner?.rawScanCount ?: 0} sample=${scanScanner?.rawScanSummary.orEmpty()}")
        status = "扫描已停止"
    }

    fun clearScan() {
        runCatching { scanScanner?.close() }
        runCatching { scanClient?.close() }
        scanScanner = null
        scanClient = null
        scanRunning = false
        scanDevices = emptyList()
        synchronized(scanLogLock) { scanLogBuffer.setLength(0) }
        scanLog = ""
        status = "扫描资源已释放"
    }

    fun buildDualOptions(): BtDualDeviceTest.Options {
        val mtu = mtuText.trim().toIntOrNull() ?: 185
        val ack = ackTimeoutText.trim().toLongOrNull() ?: 3_000L
        val retries = retriesText.trim().toIntOrNull() ?: 2
        val await = awaitLinkTimeoutText.trim().toLongOrNull() ?: 25_000L
        val send = sendTimeoutText.trim().toLongOrNull() ?: 3_000L
        val wait = waitTimeoutText.trim().toLongOrNull() ?: 5_000L
        val request = requestTimeoutText.trim().toLongOrNull() ?: 6_000L
        val file = fileTimeoutText.trim().toLongOrNull() ?: 15_000L
        val fileSize = fileSizeText.trim().toIntOrNull() ?: 1_024
        val minRssi = minRssiText.trim().toIntOrNull() ?: -100
        val appId = scanAppIdText.trim().takeIf { it.isNotEmpty() }?.toIntOrNull()
        val uuid = scanServiceUuid.trim().takeIf { it.isNotEmpty() }
        return BtDualDeviceTest.Options(
            secret = secret,
            authMode = authModeChoice ?: if (secret.isNotBlank()) {
                AuthMode.PRE_SHARED_KEY
            } else {
                AuthMode.NONE
            },
            requestMtu = mtu,
            ackTimeoutMs = ack,
            maxRetries = retries,
            headerName = headerName,
            headerValue = headerValue,
            nickname = nicknameText,
            awaitLinkTimeoutMs = await,
            sendTimeoutMs = send,
            messageWaitTimeoutMs = wait,
            requestTimeoutMs = request,
            fileTimeoutMs = file,
            textTemplate = textTemplate,
            jsonTemplate = jsonTemplate,
            rawBytesHex = rawBytesHex,
            requestPrefix = requestPrefix,
            replyPrefix = replyPrefix,
            fileSizeBytes = fileSize,
            scanServiceUuid = uuid,
            scanAppId = appId,
            minRssi = minRssi
        )
    }

    fun runDualTest() = ensurePermissions {
        dualRunning = true
        synchronized(dualLogLock) {
            dualLogBuffer.setLength(0)
            dualLogBuffer.append("${now()} 准备开始双机测试（日志实时显示；JSON 也会输出到 logcat tag=BtDualTest）")
        }
        dualLog = synchronized(dualLogLock) { dualLogBuffer.toString() }
        dualJson = ""
        val options = buildDualOptions()
        status = "双机测试启动中，请在另一台设备同时点开始..."
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                BtDualDeviceTest.run(context.applicationContext, options) { progress ->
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
                Tab(selected = tab == 2, onClick = { tab = 2 }, text = { Text("BLE 扫描") })
            }

            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(status, style = MaterialTheme.typography.bodyMedium)

                when (tab) {
                    0 -> {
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
                    }
                    1 -> {
                        OutlinedTextField(
                            value = secret,
                            onValueChange = { secret = it },
                            label = { Text("共享密钥 PSK / PIN（NONE 时可留空）") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        Text("认证模式", style = MaterialTheme.typography.labelLarge)
                        Row(
                            modifier = Modifier.horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            val choices = listOf<Pair<String, AuthMode?>>(
                                "自动（按密钥）" to null,
                                "NONE" to AuthMode.NONE,
                                "PRE_SHARED_KEY" to AuthMode.PRE_SHARED_KEY,
                                "PIN" to AuthMode.PIN,
                                "BONDING" to AuthMode.BONDING
                            )
                            choices.forEach { (label, mode) ->
                                FilterChip(
                                    selected = authModeChoice == mode,
                                    onClick = { authModeChoice = mode },
                                    label = { Text(label) }
                                )
                            }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            BtField("MTU（23..517）", mtuText, { mtuText = it }, Modifier.weight(1f))
                            BtField("ackTimeout(ms)", ackTimeoutText, { ackTimeoutText = it }, Modifier.weight(1f))
                            BtField("maxRetries", retriesText, { retriesText = it }, Modifier.weight(1f))
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            BtField("设备昵称（可选）", nicknameText, { nicknameText = it }, Modifier.weight(1f))
                            BtField("awaitLink 超时(ms)", awaitLinkTimeoutText, { awaitLinkTimeoutText = it }, Modifier.weight(1f))
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            BtField("默认 Header 名", headerName, { headerName = it }, Modifier.weight(1f))
                            BtField("默认 Header 值", headerValue, { headerValue = it }, Modifier.weight(1f))
                        }
                        BtField("文本模板（支持 {tag} / {ts}）", textTemplate, { textTemplate = it })
                        BtField("JSON 模板（支持 {tag} / {ts}）", jsonTemplate, { jsonTemplate = it })
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            BtField("原始字节 Hex", rawBytesHex, { rawBytesHex = it }, Modifier.weight(1f))
                            BtField("文件大小(B)", fileSizeText, { fileSizeText = it }, Modifier.weight(1f))
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            BtField("请求前缀", requestPrefix, { requestPrefix = it }, Modifier.weight(1f))
                            BtField("应答前缀", replyPrefix, { replyPrefix = it }, Modifier.weight(1f))
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            BtField("send 超时(ms)", sendTimeoutText, { sendTimeoutText = it }, Modifier.weight(1f))
                            BtField("收消息超时(ms)", waitTimeoutText, { waitTimeoutText = it }, Modifier.weight(1f))
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            BtField("request 超时(ms)", requestTimeoutText, { requestTimeoutText = it }, Modifier.weight(1f))
                            BtField("文件超时(ms)", fileTimeoutText, { fileTimeoutText = it }, Modifier.weight(1f))
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            BtField("扫描 Service UUID（可选）", scanServiceUuid, { scanServiceUuid = it }, Modifier.weight(1.4f))
                            BtField("AppId（可空）", scanAppIdText, { scanAppIdText = it }, Modifier.weight(1f))
                            BtField("minRssi", minRssiText, { minRssiText = it }, Modifier.weight(1f))
                        }
                        Text(
                            "两台设备填入相同参数，先后点开始；自动完成短 ID 仲裁、CCCD Ready、认证 + 会话密钥安装，再双向互发消息/文件。日志实时刷新；JSON 也会输出到 logcat（tag=BtDualTest）。",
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
                    else -> {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            BtField("Service UUID（空=默认）", scanServiceUuid, { scanServiceUuid = it }, Modifier.weight(1.4f))
                            BtField("AppId（可空）", scanAppIdText, { scanAppIdText = it }, Modifier.weight(1f))
                            BtField("minRssi", minRssiText, { minRssiText = it }, Modifier.weight(1f))
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(onClick = { startScan() }, enabled = !scanRunning) {
                                Text("开始扫描")
                            }
                            OutlinedButton(onClick = { stopScan() }, enabled = scanRunning) {
                                Text("停止扫描")
                            }
                            OutlinedButton(onClick = { clearScan() }, enabled = scanRunning || scanScanner != null) {
                                Text("释放/清空")
                            }
                        }
                        if (scanRunning) LinearProgressIndicator(Modifier.fillMaxWidth())
                        Text(
                            "已发现设备：${scanDevices.size} 台（rawScan=${scanScanner?.rawScanCount ?: 0}）",
                            style = MaterialTheme.typography.titleSmall
                        )
                        scanDevices.forEach { device ->
                            Text(
                                "${device.name ?: "(无名称)"} · ${device.address} · rssi=${device.rssi} · shortId=${device.shortDeviceId ?: "-"}",
                                style = MaterialTheme.typography.bodySmall,
                                fontFamily = FontFamily.Monospace
                            )
                        }
                        Card(modifier = Modifier.fillMaxWidth()) {
                            SelectionContainer {
                                Text(
                                    text = scanLog.ifBlank { "点击“开始扫描”查看过滤后的 BLE 广播；可编辑 Service UUID / AppId / minRssi。" },
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = 12.sp,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(12.dp)
                                )
                            }
                        }
                    }
                }
                Spacer(Modifier.height(16.dp))
            }
        }
    }
}

@Composable
private fun BtField(
    label: String,
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        label = { Text(label) },
        singleLine = true,
        modifier = modifier.fillMaxWidth()
    )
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
