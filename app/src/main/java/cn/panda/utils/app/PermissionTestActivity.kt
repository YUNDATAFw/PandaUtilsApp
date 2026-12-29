package cn.panda.utils.app

import android.content.ComponentName
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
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
import androidx.compose.material3.Scaffold
import androidx.compose.material3.ScrollableTabRow
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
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
import cn.panda.utils.library.permission.AppOpResult
import cn.panda.utils.library.permission.AppOps
import cn.panda.utils.library.permission.AppOpsHelper
import cn.panda.utils.library.permission.DeviceAdminHelper
import cn.panda.utils.library.permission.ManifestPermissionScanner
import cn.panda.utils.library.permission.ManifestScanResult
import cn.panda.utils.library.permission.PermissionHelper
import cn.panda.utils.library.permission.PermissionPresets
import cn.panda.utils.library.permission.PermissionRequestResult
import cn.panda.utils.library.permission.PermissionRequester
import cn.panda.utils.library.permission.PermissionStatus
import cn.panda.utils.library.permission.SettingsJumpResult
import cn.panda.utils.library.permission.SpecialAccess
import cn.panda.utils.library.permission.SpecialAccessHelper
import cn.panda.utils.library.permission.SpecialAccessStatus
import cn.panda.utils.library.permission.root.ExperimentalRootApi
import cn.panda.utils.library.permission.root.RootCheckResult
import cn.panda.utils.library.permission.root.RootGrantResult
import cn.panda.utils.library.permission.root.RootHelper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** 权限工具演示页面：状态查询、申请、Manifest 扫描、特殊权限、AppOps 与实验性 Root。 */
class PermissionTestActivity : ComponentActivity() {

    private val lastRequest = mutableStateOf<PermissionRequestResult?>(null)
    private lateinit var requester: PermissionRequester

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        requester = PermissionRequester.register(this) { result ->
            lastRequest.value = result
        }
        setContent {
            PandaUtilsTheme {
                PermissionTestScreen(requester, lastRequest)
            }
        }
    }
}

private data class PresetItem(val name: String, val permissions: List<String>)

@OptIn(ExperimentalMaterial3Api::class, ExperimentalRootApi::class)
@Composable
private fun PermissionTestScreen(
    requester: PermissionRequester,
    lastRequest: MutableState<PermissionRequestResult?>
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var tab by remember { mutableStateOf(0) }
    var statusLine by remember { mutableStateOf("就绪 · Android API ${Build.VERSION.SDK_INT}") }
    var refreshTick by remember { mutableStateOf(0) }
    val requestResult = lastRequest.value

    var jumpResult by remember { mutableStateOf<SettingsJumpResult?>(null) }
    var scanResult by remember { mutableStateOf<ManifestScanResult?>(null) }
    var appOpResults by remember { mutableStateOf<Map<String, AppOpResult>>(emptyMap()) }
    var rootBusy by remember { mutableStateOf(false) }
    var rootCheckResult by remember { mutableStateOf<RootCheckResult?>(null) }
    var rootGrantResult by remember { mutableStateOf<RootGrantResult?>(null) }

    LaunchedEffect(requestResult) {
        if (requestResult != null) {
            statusLine = if (requestResult.isSuccess) "权限申请回调已返回" else "权限申请失败：${requestResult.message}"
            refreshTick++
        }
    }

    val presets = remember {
        listOf(
            PresetItem("相机", PermissionPresets.CAMERA),
            PresetItem("麦克风", PermissionPresets.MICROPHONE),
            PresetItem("通知", PermissionPresets.notification()),
            PresetItem("定位（粗略+精确）", PermissionPresets.location()),
            PresetItem("后台定位", PermissionPresets.backgroundLocation()),
            PresetItem("存储/媒体读取", PermissionPresets.storageRead()),
            PresetItem("旧版存储写入", PermissionPresets.storageWrite()),
            PresetItem("通讯录", PermissionPresets.CONTACTS),
            PresetItem("蓝牙", PermissionPresets.bluetooth()),
            PresetItem("活动识别", PermissionPresets.activityRecognition())
        )
    }
    val presetStatuses = remember(refreshTick, requestResult) {
        presets.associate { item -> item.name to PermissionHelper.statuses(context, item.permissions) }
    }
    val specialStatuses = remember(refreshTick) {
        SpecialAccess.entries.associateWith { SpecialAccessHelper.status(context, it) }
    }
    val deviceAdminComponent = remember {
        ComponentName(context, PandaDeviceAdminReceiver::class.java)
    }
    val deviceAdminActive = remember(refreshTick) {
        DeviceAdminHelper.isActive(context, deviceAdminComponent)
    }

    fun requestPermissions(permissions: List<String>, label: String) {
        if (permissions.isEmpty()) {
            statusLine = "$label：当前 Android 版本无需申请"
            return
        }
        val immediate = requester.request(permissions)
        if (immediate != null) {
            statusLine = "$label 未发起：${immediate.message}"
            lastRequest.value = immediate
        } else {
            statusLine = "$label：已拉起系统权限申请..."
        }
    }

    fun openSettings(label: String, block: () -> SettingsJumpResult) {
        val result = block()
        jumpResult = result
        statusLine = "$label：${result.message}"
        refreshTick++
    }

    Scaffold(
        topBar = { TopAppBar(title = { Text("权限测试") }) }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
        ) {
            ScrollableTabRow(selectedTabIndex = tab, edgePadding = 0.dp) {
                Tab(selected = tab == 0, onClick = { tab = 0 }, text = { Text("运行时") })
                Tab(selected = tab == 1, onClick = { tab = 1 }, text = { Text("特殊访问") })
                Tab(selected = tab == 2, onClick = { tab = 2 }, text = { Text("扫描/AppOps") })
                Tab(selected = tab == 3, onClick = { tab = 3 }, text = { Text("Root") })
            }

            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(statusLine, style = MaterialTheme.typography.bodyMedium)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { refreshTick++ }) { Text("刷新状态") }
                }
                HorizontalDivider()

                when (tab) {
                    0 -> RuntimePermissionsSection(
                        presets = presets,
                        presetStatuses = presetStatuses,
                        requestResult = requestResult,
                        onRequest = { name, permissions -> requestPermissions(permissions, name) },
                        onRequestAll = {
                            requestPermissions(presets.flatMap { it.permissions }, "全部预设")
                        }
                    )
                    1 -> SpecialAccessSection(
                        statuses = specialStatuses,
                        jumpResult = jumpResult,
                        deviceAdminActive = deviceAdminActive,
                        onJump = { access ->
                            openSettings(specialAccessLabel(access)) {
                                SpecialAccessHelper.openSettings(context, access)
                            }
                        },
                        onOpenSecuritySettings = {
                            openSettings("安全设置（设备管理员）") {
                                DeviceAdminHelper.openSettings(context)
                            }
                        }
                    )
                    2 -> ScanAndAppOpsSection(
                        scanResult = scanResult,
                        onScan = {
                            scope.launch {
                                val result = withContext(Dispatchers.IO) {
                                    ManifestPermissionScanner.scan(context.applicationContext)
                                }
                                scanResult = result
                                statusLine = if (result.isSuccess) {
                                    "Manifest 扫描完成：${result.permissions.size} 项"
                                } else {
                                    "Manifest 扫描失败：${result.error}"
                                }
                            }
                        },
                        appOpResults = appOpResults,
                        onQueryAppOps = {
                            scope.launch {
                                val results = withContext(Dispatchers.IO) {
                                    commonAppOps().associate { op ->
                                        op.id to AppOpsHelper.check(context.applicationContext, op)
                                    }
                                }
                                appOpResults = results
                                statusLine = "AppOps 查询完成：${results.size} 项"
                            }
                        },
                        onOpenAppDetails = {
                            openSettings("应用详情") { AppOpsHelper.openSettings(context) }
                        }
                    )
                    else -> RootSection(
                        busy = rootBusy,
                        checkResult = rootCheckResult,
                        grantResult = rootGrantResult,
                        onCheck = {
                            if (!rootBusy) {
                                rootBusy = true
                                rootCheckResult = null
                                scope.launch {
                                    rootCheckResult = withContext(Dispatchers.IO) {
                                        RootHelper.detectAvailability()
                                    }
                                    rootBusy = false
                                }
                            }
                        },
                        onGrant = {
                            if (!rootBusy) {
                                rootBusy = true
                                rootGrantResult = null
                                scope.launch {
                                    rootGrantResult = withContext(Dispatchers.IO) {
                                        RootHelper.requestGrant()
                                    }
                                    rootBusy = false
                                }
                            }
                        }
                    )
                }
                Spacer(Modifier.height(16.dp))
            }
        }
    }
}

private fun commonAppOps() = listOf(
    AppOps.CAMERA,
    AppOps.MICROPHONE,
    AppOps.FINE_LOCATION,
    AppOps.COARSE_LOCATION,
    AppOps.READ_CONTACTS,
    AppOps.SYSTEM_ALERT_WINDOW,
    AppOps.GET_USAGE_STATS,
    AppOps.WRITE_SETTINGS,
    AppOps.POST_NOTIFICATION
)

@Composable
private fun RuntimePermissionsSection(
    presets: List<PresetItem>,
    presetStatuses: Map<String, Map<String, PermissionStatus>>,
    requestResult: PermissionRequestResult?,
    onRequest: (String, List<String>) -> Unit,
    onRequestAll: () -> Unit
) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text("预设权限状态", style = MaterialTheme.typography.titleMedium)
            presets.forEach { preset ->
                val statuses = presetStatuses[preset.name].orEmpty()
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(preset.name, style = MaterialTheme.typography.bodyLarge)
                    if (preset.permissions.isEmpty()) {
                        Text(
                            "当前 Android 版本无需申请",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    } else {
                        preset.permissions.forEach { permission ->
                            val status = statuses[permission] ?: PermissionStatus.DENIED
                            Text(
                                "${permission.substringAfterLast('.')}：${statusLabel(status)}",
                                style = MaterialTheme.typography.bodySmall,
                                color = if (status == PermissionStatus.GRANTED) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                }
                            )
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(onClick = { onRequest(preset.name, preset.permissions) }) {
                                Text("申请「${preset.name}」")
                            }
                        }
                    }
                }
                HorizontalDivider()
            }
            Button(onClick = onRequestAll, modifier = Modifier.fillMaxWidth()) {
                Text("申请全部预设运行时权限")
            }
        }
    }
    requestResult?.let { result ->
        ResultCard(title = "最近一次申请结果") {
            Text("状态：${if (result.isSuccess) "已执行" else "失败(${result.error?.code})"}")
            Text("说明：${result.message}")
            Text("已授权：${result.granted.joinToString { it.substringAfterLast('.') }.ifBlank { "无" }}")
            Text("已拒绝：${result.denied.joinToString { it.substringAfterLast('.') }.ifBlank { "无" }}")
            Text("未声明：${result.notDeclared.joinToString { it.substringAfterLast('.') }.ifBlank { "无" }}")
            Text("非运行时权限：${result.notRuntime.joinToString { it.substringAfterLast('.') }.ifBlank { "无" }}")
        }
    }
}

@Composable
private fun SpecialAccessSection(
    statuses: Map<SpecialAccess, SpecialAccessStatus>,
    jumpResult: SettingsJumpResult?,
    deviceAdminActive: Boolean,
    onJump: (SpecialAccess) -> Unit,
    onOpenSecuritySettings: () -> Unit
) {
    Text(
        "特殊权限只提供状态查询与系统设置页跳转；跳转失败会自动回退到应用详情页。",
        style = MaterialTheme.typography.bodySmall
    )
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Text("设备管理员（本应用示例 Receiver）", style = MaterialTheme.typography.titleSmall)
            Text(
                "状态：${if (deviceAdminActive) "已激活" else "未激活"}",
                style = MaterialTheme.typography.bodySmall,
                color = if (deviceAdminActive) {
                    MaterialTheme.colorScheme.primary
                } else {
                    MaterialTheme.colorScheme.error
                }
            )
            Text(
                "在系统「设置 → 安全 → 设备管理应用」中可查看并启用/停用「PandaUtils 设备管理员」。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Button(onClick = onOpenSecuritySettings) {
                Text("打开系统安全设置（设备管理员相关）")
            }
        }
    }
    specialAccessOrder().forEach { access ->
        val status = statuses[access] ?: SpecialAccessStatus.UNSUPPORTED
        Card(modifier = Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier.padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text(specialAccessLabel(access), style = MaterialTheme.typography.titleSmall)
                Text(
                    "状态：${specialAccessStatusLabel(status)}",
                    style = MaterialTheme.typography.bodySmall,
                    color = when (status) {
                        SpecialAccessStatus.GRANTED -> MaterialTheme.colorScheme.primary
                        SpecialAccessStatus.UNSUPPORTED -> MaterialTheme.colorScheme.onSurfaceVariant
                        SpecialAccessStatus.DENIED -> MaterialTheme.colorScheme.error
                    }
                )
                OutlinedButton(onClick = { onJump(access) }) {
                    Text("跳转设置")
                }
            }
        }
    }
    jumpResult?.let { result ->
        ResultCard(title = "最近一次跳转结果") {
            Text("结果：${result.status} · 是否回退=${result.usedFallback}")
            Text("说明：${result.message}")
            if (result.attemptedActions.isNotEmpty()) {
                Text("尝试页面：${result.attemptedActions.joinToString()}")
            }
        }
    }
}

@Composable
private fun ScanAndAppOpsSection(
    scanResult: ManifestScanResult?,
    onScan: () -> Unit,
    appOpResults: Map<String, AppOpResult>,
    onQueryAppOps: () -> Unit,
    onOpenAppDetails: () -> Unit
) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text("Manifest 全量权限扫描", style = MaterialTheme.typography.titleMedium)
            Button(onClick = onScan, modifier = Modifier.fillMaxWidth()) { Text("扫描 Manifest 权限") }
            scanResult?.let { result ->
                if (!result.isSuccess) {
                    Text("扫描失败：${result.error}", color = MaterialTheme.colorScheme.error)
                } else {
                    Text("共 ${result.permissions.size} 项已声明权限")
                    result.permissions.forEach { entry ->
                        val special = entry.specialAccess
                        val suffix = if (special != null) " · 特殊权限=${specialAccessLabel(special)}" else ""
                        Text(
                            "${entry.permission.substringAfterLast('.')} · ${statusLabel(entry.status)} · ${entry.protection}$suffix",
                            style = MaterialTheme.typography.bodySmall,
                            fontFamily = FontFamily.Monospace
                        )
                    }
                }
            }
        }
    }

    Card(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text("AppOps 细粒度权限查询", style = MaterialTheme.typography.titleMedium)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = onQueryAppOps) { Text("查询当前应用 AppOps") }
                OutlinedButton(onClick = onOpenAppDetails) { Text("应用详情") }
            }
            commonAppOps().forEach { op ->
                val result = appOpResults[op.id]
                val text = if (result == null) {
                    "${op.id}：未查询"
                } else if (result.error != null) {
                    "${op.id}：${result.mode}（${result.error}）"
                } else {
                    "${op.id}：${result.mode}"
                }
                Text(text, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace)
            }
        }
    }

    Card(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Text("系统级 / 特权权限说明", style = MaterialTheme.typography.titleMedium)
            val context = LocalContext.current
            val privileged = "android.permission.WRITE_SECURE_SETTINGS"
            val status = PermissionHelper.status(context, privileged)
            val directly = PermissionHelper.isDirectlyRequestable(context, privileged)
            Text("WRITE_SECURE_SETTINGS：${statusLabel(status)}，可直接申请=$directly")
            Text(
                "该类权限需要系统签名、adb 或 Root 授予，普通 App 无法通过权限弹窗直接获取；本库只做状态检测与说明，不通过 Root 修改系统权限。",
                style = MaterialTheme.typography.bodySmall
            )
        }
    }
}

@OptIn(ExperimentalRootApi::class)
@Composable
private fun RootSection(
    busy: Boolean,
    checkResult: RootCheckResult?,
    grantResult: RootGrantResult?,
    onCheck: () -> Unit,
    onGrant: () -> Unit
) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text("实验性 Root API（强制 OptIn）", style = MaterialTheme.typography.titleMedium)
            Text(
                "⚠ 尚未在真机 Root 环境验证，仅提供 Root 可用性检测与 su 授权请求；不提供通用 Root Shell，不通过 Root 修改权限/AppOps/系统设置。仅支持后台线程调用。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = onCheck, enabled = !busy) { Text("检测 Root 可用性") }
                OutlinedButton(onClick = onGrant, enabled = !busy) { Text("请求 su 授权") }
            }
            if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            checkResult?.let { result ->
                Text("可用性：${result.status} · ${result.message}")
                if (result.checkedPaths.isNotEmpty()) {
                    Text(
                        "检查路径：${result.checkedPaths.joinToString()}",
                        style = MaterialTheme.typography.bodySmall,
                        fontFamily = FontFamily.Monospace
                    )
                }
            }
            grantResult?.let { result ->
                Text("授权结果：${result.status} · ${result.message} · ${result.elapsedMs}ms")
                if (result.output.isNotBlank()) {
                    SelectionContainer {
                        Text(
                            result.output,
                            style = MaterialTheme.typography.bodySmall,
                            fontFamily = FontFamily.Monospace
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ResultCard(title: String, content: @Composable () -> Unit) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            content()
        }
    }
}

private fun specialAccessOrder(): List<SpecialAccess> = listOf(
    SpecialAccess.OVERLAY,
    SpecialAccess.ACCESSIBILITY,
    SpecialAccess.INSTALL_UNKNOWN_APPS,
    SpecialAccess.MANAGE_ALL_FILES,
    SpecialAccess.WRITE_SETTINGS,
    SpecialAccess.NOTIFICATION_LISTENER,
    SpecialAccess.IGNORE_BATTERY_OPTIMIZATION,
    SpecialAccess.EXACT_ALARM,
    SpecialAccess.USAGE_ACCESS
)

private fun specialAccessLabel(access: SpecialAccess): String = when (access) {
    SpecialAccess.OVERLAY -> "悬浮窗（显示在其他应用上层）"
    SpecialAccess.ACCESSIBILITY -> "无障碍服务"
    SpecialAccess.INSTALL_UNKNOWN_APPS -> "安装未知应用"
    SpecialAccess.MANAGE_ALL_FILES -> "所有文件访问权限"
    SpecialAccess.WRITE_SETTINGS -> "修改系统设置"
    SpecialAccess.NOTIFICATION_LISTENER -> "通知监听访问"
    SpecialAccess.IGNORE_BATTERY_OPTIMIZATION -> "忽略电池优化"
    SpecialAccess.EXACT_ALARM -> "精确闹钟"
    SpecialAccess.USAGE_ACCESS -> "使用情况访问"
    SpecialAccess.DEVICE_ADMIN -> "设备管理员（需业务 App 提供 Receiver 组件）"
}

private fun specialAccessStatusLabel(status: SpecialAccessStatus): String = when (status) {
    SpecialAccessStatus.GRANTED -> "已授权"
    SpecialAccessStatus.DENIED -> "未授权"
    SpecialAccessStatus.UNSUPPORTED -> "当前版本/方式不支持查询"
}

private fun statusLabel(status: PermissionStatus): String = when (status) {
    PermissionStatus.GRANTED -> "GRANTED"
    PermissionStatus.DENIED -> "DENIED"
}
