@file:OptIn(ExperimentalRootAdminApi::class)

package cn.panda.utils.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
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
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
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
import androidx.compose.material3.ScrollableTabRow
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import cn.panda.utils.app.ui.theme.PandaUtilsTheme
import cn.panda.utils.library.rootadmin.admin.DeviceAdminManager
import cn.panda.utils.library.rootadmin.admin.DeviceOwnerManager
import cn.panda.utils.library.rootadmin.admin.DevicePasswordPolicy
import cn.panda.utils.library.rootadmin.admin.KeyguardDisableFlags
import cn.panda.utils.library.rootadmin.admin.LockTaskFeatures
import cn.panda.utils.library.rootadmin.admin.PasswordComplexity
import cn.panda.utils.library.rootadmin.admin.PasswordQuality
import cn.panda.utils.library.rootadmin.admin.PermissionGrantState
import cn.panda.utils.library.rootadmin.admin.PermissionPolicy
import cn.panda.utils.library.rootadmin.admin.UserRestrictions
import cn.panda.utils.library.rootadmin.admin.WipeFlags
import cn.panda.utils.library.rootadmin.core.RootAdminResult
import cn.panda.utils.library.rootadmin.root.ExperimentalRootAdminApi
import cn.panda.utils.library.rootadmin.root.RootAppOpMode
import cn.panda.utils.library.rootadmin.root.RootCommandResult
import cn.panda.utils.library.rootadmin.root.RootDetector
import cn.panda.utils.library.rootadmin.root.RootGrantResult
import cn.panda.utils.library.rootadmin.root.RootManager
import cn.panda.utils.library.rootadmin.root.RootRebootMode
import cn.panda.utils.library.rootadmin.root.SelinuxMode
import cn.panda.utils.library.rootadmin.root.SettingsScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Root / 设备管理员工具演示页：Root 检测、Shell、文件、应用、系统/进程、设备管理员与 Device Owner。 */
class RootAdminTestActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            PandaUtilsTheme {
                RootAdminTestScreen()
            }
        }
    }
}

private data class PendingConfirm(
    val title: String,
    val message: String,
    val action: () -> Unit
)

private val rootAdminTabs = listOf(
    "Root 检测",
    "Shell",
    "文件",
    "应用",
    "系统/进程",
    "设备管理员",
    "Device Owner"
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun RootAdminTestScreen() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val rootManager = remember { RootManager() }
    val adminComponent = remember {
        DeviceAdminManager.componentFor(context, PandaDeviceAdminReceiver::class.java)
    }
    val adminManager = remember { DeviceAdminManager(context, adminComponent) }
    val ownerManager = remember { DeviceOwnerManager(context, adminComponent) }

    DisposableEffect(Unit) {
        onDispose { rootManager.close() }
    }

    var tab by remember { mutableStateOf(0) }
    var busy by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("就绪 · Root 相关操作在 Dispatchers.IO 执行") }
    var resultText by remember { mutableStateOf("") }
    var pendingConfirm by remember { mutableStateOf<PendingConfirm?>(null) }

    val runTask: (String, suspend () -> String) -> Unit = { label, task ->
        if (!busy) {
            busy = true
            status = "$label：执行中..."
            resultText = ""
            scope.launch {
                try {
                    val output = withContext(Dispatchers.IO) { task() }
                    status = "$label：完成"
                    resultText = output
                } catch (e: Exception) {
                    status = "$label：异常"
                    resultText = "${e.javaClass.simpleName}: ${e.message}"
                } finally {
                    busy = false
                }
            }
        }
    }

    val requestConfirm: (String, String, () -> Unit) -> Unit = { title, message, action ->
        pendingConfirm = PendingConfirm(title, message, action)
    }

    pendingConfirm?.let { pending ->
        AlertDialog(
            onDismissRequest = { pendingConfirm = null },
            title = { Text(pending.title) },
            text = { Text(pending.message) },
            confirmButton = {
                TextButton(onClick = {
                    pendingConfirm = null
                    pending.action()
                }) { Text("确认执行") }
            },
            dismissButton = {
                TextButton(onClick = { pendingConfirm = null }) { Text("取消") }
            }
        )
    }

    Scaffold(
        topBar = { TopAppBar(title = { Text("Root / 设备管理员测试") }) }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
        ) {
            ScrollableTabRow(selectedTabIndex = tab, edgePadding = 0.dp) {
                rootAdminTabs.forEachIndexed { index, title ->
                    Tab(
                        selected = tab == index,
                        onClick = {
                            if (!busy && tab != index) {
                                tab = index
                                status = "就绪 · 请选择操作"
                                resultText = ""
                            }
                        },
                        text = { Text(title) }
                    )
                }
            }
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 8.dp)
            ) {
                Column(
                    modifier = Modifier.padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text("最近状态", style = MaterialTheme.typography.titleSmall)
                    if (busy) LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    Text(
                        status,
                        style = MaterialTheme.typography.bodySmall,
                        fontFamily = FontFamily.Monospace
                    )
                    OutlinedTextField(
                        value = resultText,
                        onValueChange = {},
                        readOnly = true,
                        label = { Text("输出结果（可选中复制）") },
                        modifier = Modifier.fillMaxWidth(),
                        minLines = 2,
                        maxLines = 8,
                        textStyle = TextStyle(fontFamily = FontFamily.Monospace)
                    )
                }
            }
            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                when (tab) {
                    0 -> RootDetectTab(busy, runTask, rootManager)
                    1 -> ShellTab(busy, runTask, rootManager)
                    2 -> FileTab(busy, runTask, requestConfirm, rootManager)
                    3 -> AppTab(busy, runTask, requestConfirm, rootManager, context.packageName)
                    4 -> SystemProcessTab(busy, runTask, requestConfirm, rootManager, context.packageName)
                    5 -> DeviceAdminTab(busy, runTask, requestConfirm, adminManager, adminComponent.packageName)
                    else -> DeviceOwnerTab(
                        busy, runTask, requestConfirm, ownerManager,
                        context.packageName, context.cacheDir.absolutePath
                    )
                }
                Spacer(Modifier.height(16.dp))
            }
        }
    }
}

@Composable
private fun ActionButton(
    text: String,
    busy: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    OutlinedButton(modifier = modifier, enabled = !busy, onClick = onClick) { Text(text) }
}

@Composable
private fun Field(
    label: String,
    value: String,
    onChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    singleLine: Boolean = true
) {
    OutlinedTextField(
        value = value,
        onValueChange = onChange,
        label = { Text(label) },
        modifier = modifier.fillMaxWidth(),
        singleLine = singleLine,
        textStyle = TextStyle(fontFamily = FontFamily.Monospace)
    )
}

@Composable
private fun <T> ChoiceRow(
    options: List<T>,
    selected: T,
    label: (T) -> String,
    enabled: Boolean,
    onSelect: (T) -> Unit
) {
    Row(
        modifier = Modifier.horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        options.forEach { option ->
            FilterChip(
                selected = option == selected,
                onClick = { onSelect(option) },
                enabled = enabled,
                label = { Text(label(option)) }
            )
        }
    }
}

@Composable
private fun ToggleChip(
    label: String,
    checked: Boolean,
    enabled: Boolean,
    onChange: (Boolean) -> Unit
) {
    FilterChip(
        selected = checked,
        onClick = { onChange(!checked) },
        enabled = enabled,
        label = { Text(label) }
    )
}

@Composable
private fun SectionTitle(text: String) {
    HorizontalDivider()
    Text(text, style = MaterialTheme.typography.titleSmall)
}

private fun describeResult(result: RootAdminResult<*>): String = when (result) {
    is RootAdminResult.Success -> "成功：${result.value}"
    is RootAdminResult.Failure -> buildString {
        append("失败 [${result.code}] ${result.message}")
        result.detail?.takeIf { it.isNotBlank() }?.let { append("\n").append(it) }
    }
}

private fun describeCommand(result: RootCommandResult): String = buildString {
    append("exit=").append(result.exitCode)
    append(" 耗时=").append(result.durationMs).append("ms")
    if (result.timedOut) append(" [超时]")
    result.error?.let { append("\n错误：").append(it) }
    if (result.stdout.isNotEmpty()) append("\n--- stdout ---\n").append(result.stdout.trimEnd())
    if (result.stderr.isNotBlank()) append("\n--- stderr ---\n").append(result.stderr.trimEnd())
    if (result.stdout.isEmpty() && result.stderr.isBlank() && result.error == null) append("\n(无输出)")
}

private fun describeGrant(result: RootGrantResult): String = buildString {
    append("状态：").append(result.status)
    append("\nuid：").append(result.uid)
    append("\nexitCode：").append(result.exitCode)
    append("\n耗时：").append(result.elapsedMs).append("ms")
    append("\n").append(result.message)
    if (result.output.isNotBlank()) append("\n--- 输出 ---\n").append(result.output)
}

private fun parseHexOrNull(text: String): ByteArray? {
    val normalized = text.trim().replace(" ", "").replace("\n", "")
    if (normalized.isEmpty() || normalized.length % 2 != 0) return null
    return runCatching {
        ByteArray(normalized.length / 2) { index ->
            normalized.substring(index * 2, index * 2 + 2).toInt(16).toByte()
        }
    }.getOrNull()
}

// ==================== Root 检测 / 授权 ====================

@Composable
private fun RootDetectTab(
    busy: Boolean,
    runTask: (String, suspend () -> String) -> Unit,
    rootManager: RootManager
) {
    Text("检测不会主动启动 su；请求授权会执行 su -c id，可能弹出 Root 管理器授权窗口。")
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        ActionButton("检测 Root", busy, Modifier.weight(1f)) {
            runTask("检测 Root") {
                val result = RootDetector.detect()
                buildString {
                    append("availability=").append(result.availability)
                    append("\nisAvailable=").append(result.isAvailable)
                    append("\nsuPath=").append(result.suPath)
                    append("\nmanager=").append(result.manager)
                    append("\nmanagerPaths=").append(result.managerPaths)
                    append("\ncheckedPaths=").append(result.checkedPaths.size).append(" 个路径")
                    append("\n").append(result.message)
                }
            }
        }
        ActionButton("请求 Root 授权", busy, Modifier.weight(1f)) {
            runTask("请求 Root 授权") {
                rootManager.requestGrant()
                    .let { describeGrant(it) }
            }
        }
    }
    Card(modifier = Modifier.fillMaxWidth()) {
        Text(
            "Root API 标记为 @ExperimentalRootAdminApi；恢复出厂、清数据、卸载系统应用、remount、重启等高风险操作需由宿主 App 自行二次确认。",
            modifier = Modifier.padding(12.dp),
            style = MaterialTheme.typography.bodySmall
        )
    }
}

// ==================== Shell ====================

@Composable
private fun ShellTab(
    busy: Boolean,
    runTask: (String, suspend () -> String) -> Unit,
    rootManager: RootManager
) {
    var command by remember { mutableStateOf("id") }
    var timeoutText by remember { mutableStateOf("15000") }
    Field("Shell 命令", command, { command = it }, singleLine = false)
    Field("超时(ms)", timeoutText, { timeoutText = it })
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        ActionButton("持久化 Shell 执行", busy, Modifier.weight(1f)) {
            val cmd = command
            val timeout = timeoutText.trim().toLongOrNull()
            runTask("持久化 Shell 执行") {
                if (timeout == null || timeout <= 0) {
                    "超时必须是正整数毫秒"
                } else {
                    describeCommand(rootManager.shell.execute(cmd, timeout))
                }
            }
        }
        ActionButton("一次性 su -c 执行", busy, Modifier.weight(1f)) {
            val cmd = command
            val timeout = timeoutText.trim().toLongOrNull()
            runTask("一次性 su -c 执行") {
                if (timeout == null || timeout <= 0) {
                    "超时必须是正整数毫秒"
                } else {
                    describeCommand(rootManager.shell.executeOnce(cmd, timeout))
                }
            }
        }
    }
    Text(
        "持久化 Shell 会在首次执行时启动常驻 su 进程并按队列复用；一次性模式每条命令单独启动 su -c，开销更高。",
        style = MaterialTheme.typography.bodySmall
    )
}

// ==================== 文件 ====================

@Composable
private fun FileTab(
    busy: Boolean,
    runTask: (String, suspend () -> String) -> Unit,
    requestConfirm: (String, String, () -> Unit) -> Unit,
    rootManager: RootManager
) {
    var path by remember { mutableStateOf("/system/build.prop") }
    var targetPath by remember { mutableStateOf("/data/local/tmp/panda_rootadmin_copy.txt") }
    var demoPath by remember { mutableStateOf("/data/local/tmp/panda_rootadmin_demo.txt") }
    var demoContent by remember { mutableStateOf("hello panda rootadmin\n") }
    var binaryHex by remember { mutableStateOf("0001027fff") }
    var mode by remember { mutableStateOf("644") }
    var owner by remember { mutableStateOf("root:root") }
    var createParents by remember { mutableStateOf(true) }
    var recursive by remember { mutableStateOf(false) }
    var overwrite by remember { mutableStateOf(true) }

    SectionTitle("路径与查询")
    Field("绝对路径", path, { path = it })
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        ActionButton("exists", busy, Modifier.weight(1f)) {
            val p = path
            runTask("exists") { describeResult(rootManager.files.exists(p)) }
        }
        ActionButton("isDirectory", busy, Modifier.weight(1f)) {
            val p = path
            runTask("isDirectory") { describeResult(rootManager.files.isDirectory(p)) }
        }
        ActionButton("isFile", busy, Modifier.weight(1f)) {
            val p = path
            runTask("isFile") { describeResult(rootManager.files.isFile(p)) }
        }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        ActionButton("stat", busy, Modifier.weight(1f)) {
            val p = path
            runTask("查看 stat") { describeResult(rootManager.files.stat(p)) }
        }
        ActionButton("列目录", busy, Modifier.weight(1f)) {
            val p = path
            runTask("列目录") { describeResult(rootManager.files.list(p)) }
        }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        ActionButton("读取文本", busy, Modifier.weight(1f)) {
            val p = path
            runTask("读取文本") {
                when (val result = rootManager.files.readText(p)) {
                    is RootAdminResult.Success -> result.value.take(4096)
                    is RootAdminResult.Failure -> describeResult(result)
                }
            }
        }
        ActionButton("读取字节", busy, Modifier.weight(1f)) {
            val p = path
            runTask("读取字节") {
                when (val result = rootManager.files.readBytes(p)) {
                    is RootAdminResult.Success -> {
                        val bytes = result.value
                        val preview = bytes.take(256).joinToString("") { "%02x".format(it) }
                        "成功：${bytes.size} 字节\nHex: $preview${if (bytes.size > 256) "…" else ""}"
                    }
                    is RootAdminResult.Failure -> describeResult(result)
                }
            }
        }
        ActionButton("SHA-256", busy, Modifier.weight(1f)) {
            val p = path
            runTask("计算 SHA-256") { describeResult(rootManager.files.sha256(p)) }
        }
    }

    SectionTitle("原子写入演示")
    Field("演示目标路径", demoPath, { demoPath = it })
    Field("写入内容", demoContent, { demoContent = it }, singleLine = false)
    Field("写入字节 Hex（writeBytes 使用）", binaryHex, { binaryHex = it })
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Field("mode（可空）", mode, { mode = it }, Modifier.weight(1f))
        Field("owner（可空）", owner, { owner = it }, Modifier.weight(1f))
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        ToggleChip("createParents", createParents, !busy) { createParents = it }
        ToggleChip("recursive", recursive, !busy) { recursive = it }
        ToggleChip("overwrite", overwrite, !busy) { overwrite = it }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        ActionButton("writeText", busy, Modifier.weight(1f)) {
            val p = demoPath
            val content = demoContent
            val m = mode.trim().ifEmpty { null }
            val o = owner.trim().ifEmpty { null }
            val parents = createParents
            runTask("writeText") {
                describeResult(
                    rootManager.files.writeText(
                        p, content, createParents = parents, mode = m, owner = o
                    )
                )
            }
        }
        ActionButton("writeBytes", busy, Modifier.weight(1f)) {
            val p = demoPath
            val bytes = parseHexOrNull(binaryHex)
            val m = mode.trim().ifEmpty { null }
            val o = owner.trim().ifEmpty { null }
            val parents = createParents
            runTask("writeBytes") {
                if (bytes == null) {
                    "Hex 非法（需偶数长度十六进制）"
                } else {
                    describeResult(
                        rootManager.files.writeBytes(
                            p, bytes, createParents = parents, mode = m, owner = o
                        )
                    )
                }
            }
        }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        ActionButton("读取演示文件", busy, Modifier.weight(1f)) {
            val p = demoPath
            runTask("读取演示文件") { describeResult(rootManager.files.readText(p)) }
        }
        ActionButton("mkdirs", busy, Modifier.weight(1f)) {
            val p = path
            val m = mode.trim().ifEmpty { null }
            runTask("mkdirs") { describeResult(rootManager.files.mkdirs(p, mode = m)) }
        }
    }

    SectionTitle("复制 / 移动 / 删除 / 权限")
    Field("复制/移动目标路径", targetPath, { targetPath = it })
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        ActionButton("copy", busy, Modifier.weight(1f)) {
            val src = path
            val dst = targetPath
            val rec = recursive
            val parents = createParents
            val ow = overwrite
            runTask("copy") {
                describeResult(
                    rootManager.files.copy(
                        src, dst, recursive = rec, createParents = parents, overwrite = ow
                    )
                )
            }
        }
        ActionButton("move", busy, Modifier.weight(1f)) {
            val src = path
            val dst = targetPath
            val parents = createParents
            runTask("move") {
                describeResult(
                    rootManager.files.move(src, dst, createParents = parents)
                )
            }
        }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        ActionButton("chmod", busy, Modifier.weight(1f)) {
            val p = path
            val m = mode.trim()
            val rec = recursive
            runTask("chmod") {
                if (m.isEmpty()) "请输入 mode（如 644）"
                else describeResult(rootManager.files.chmod(p, m, recursive = rec))
            }
        }
        ActionButton("chown", busy, Modifier.weight(1f)) {
            val p = path
            val o = owner.trim()
            val rec = recursive
            runTask("chown") {
                if (o.isEmpty()) "请输入 owner（如 root:root）"
                else describeResult(rootManager.files.chown(p, o, recursive = rec))
            }
        }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        ActionButton("删除演示文件", busy, Modifier.weight(1f)) {
            val p = demoPath
            val rec = recursive
            requestConfirm(
                "删除文件",
                "将${if (rec) "递归" else ""}删除 $p，是否继续？"
            ) {
                runTask("删除演示文件") {
                    describeResult(rootManager.files.delete(p, recursive = rec))
                }
            }
        }
        ActionButton("删除当前路径", busy, Modifier.weight(1f)) {
            val p = path
            val rec = recursive
            requestConfirm(
                "删除路径",
                "将${if (rec) "递归" else ""}删除 $p（高风险），是否继续？"
            ) {
                runTask("删除当前路径") {
                    describeResult(rootManager.files.delete(p, recursive = rec))
                }
            }
        }
    }
}

// ==================== 应用 ====================

@Composable
private fun AppTab(
    busy: Boolean,
    runTask: (String, suspend () -> String) -> Unit,
    requestConfirm: (String, String, () -> Unit) -> Unit,
    rootManager: RootManager,
    defaultPackage: String
) {
    var packageName by remember { mutableStateOf(defaultPackage) }
    var permission by remember { mutableStateOf("android.permission.CAMERA") }
    var opName by remember { mutableStateOf("CAMERA") }
    var opMode by remember { mutableStateOf(RootAppOpMode.ALLOW) }
    var userIdText by remember { mutableStateOf("") }
    var componentClass by remember { mutableStateOf("") }
    var apkPath by remember { mutableStateOf("/data/local/tmp/app.apk") }
    var reinstall by remember { mutableStateOf(true) }
    var grantPermissions by remember { mutableStateOf(false) }
    var downgrade by remember { mutableStateOf(false) }
    var keepData by remember { mutableStateOf(false) }
    var enabledFlag by remember { mutableStateOf(false) }

    Field("包名", packageName, { packageName = it })
    Field("userId（可空）", userIdText, { userIdText = it })

    SectionTitle("查询")
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        ActionButton("是否安装", busy, Modifier.weight(1f)) {
            val pkg = packageName
            runTask("查询是否安装") { describeResult(rootManager.apps.isInstalled(pkg)) }
        }
        ActionButton("APK 路径", busy, Modifier.weight(1f)) {
            val pkg = packageName
            runTask("查询 APK 路径") { describeResult(rootManager.apps.getPackagePath(pkg)) }
        }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        ActionButton("第三方应用", busy, Modifier.weight(1f)) {
            runTask("列出第三方应用") {
                describeResult(rootManager.apps.listPackages(onlyThirdParty = true))
            }
        }
        ActionButton("系统应用", busy, Modifier.weight(1f)) {
            runTask("列出系统应用") {
                describeResult(rootManager.apps.listPackages(onlySystem = true))
            }
        }
        ActionButton("全部应用", busy, Modifier.weight(1f)) {
            runTask("列出全部应用") {
                describeResult(rootManager.apps.listPackages())
            }
        }
    }
    ActionButton("系统用户", busy, Modifier.fillMaxWidth()) {
        runTask("列出系统用户") { describeResult(rootManager.apps.listUsers()) }
    }

    SectionTitle("启停 / 清数据 / 卸载")
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        ActionButton("强制停止", busy, Modifier.weight(1f)) {
            val pkg = packageName
            runTask("强制停止") { describeResult(rootManager.apps.forceStop(pkg)) }
        }
        ActionButton("冻结应用", busy, Modifier.weight(1f)) {
            val pkg = packageName
            val uid = userIdText.trim().toIntOrNull()
            runTask("冻结应用") {
                describeResult(rootManager.apps.setEnabled(pkg, enabled = false, userId = uid))
            }
        }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        ActionButton("解冻应用", busy, Modifier.weight(1f)) {
            val pkg = packageName
            val uid = userIdText.trim().toIntOrNull()
            runTask("解冻应用") {
                describeResult(rootManager.apps.setEnabled(pkg, enabled = true, userId = uid))
            }
        }
        ActionButton("清数据", busy, Modifier.weight(1f)) {
            val pkg = packageName
            val uid = userIdText.trim().toIntOrNull()
            requestConfirm("清除应用数据", "将清除 $pkg 的全部数据，是否继续？") {
                runTask("清除应用数据") {
                    describeResult(rootManager.apps.clearData(pkg, userId = uid))
                }
            }
        }
    }
    ToggleChip("卸载时保留数据 keepData", keepData, !busy) { keepData = it }
    ActionButton("卸载应用", busy, Modifier.fillMaxWidth()) {
        val pkg = packageName
        val keep = keepData
        val uid = userIdText.trim().toIntOrNull()
        requestConfirm("卸载应用", "将卸载 $pkg（卸载系统应用有较高风险），是否继续？") {
            runTask("卸载应用") {
                describeResult(
                    rootManager.apps.uninstall(pkg, keepData = keep, userId = uid)
                )
            }
        }
    }

    SectionTitle("静默安装 APK")
    Field("APK 绝对路径", apkPath, { apkPath = it })
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        ToggleChip("reinstall -r", reinstall, !busy) { reinstall = it }
        ToggleChip("grant -g", grantPermissions, !busy) { grantPermissions = it }
        ToggleChip("downgrade -d", downgrade, !busy) { downgrade = it }
    }
    ActionButton("安装 APK", busy, Modifier.fillMaxWidth()) {
        val path = apkPath
        val r = reinstall
        val g = grantPermissions
        val d = downgrade
        requestConfirm("安装 APK", "将通过 pm install 安装 $path，是否继续？") {
            runTask("安装 APK") {
                describeResult(
                    rootManager.apps.installApk(
                        path, reinstall = r, grantPermissions = g, downgrade = d
                    )
                )
            }
        }
    }

    SectionTitle("权限与 AppOps")
    Field("权限名", permission, { permission = it })
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        ActionButton("授予权限", busy, Modifier.weight(1f)) {
            val pkg = packageName
            val perm = permission
            val uid = userIdText.trim().toIntOrNull()
            runTask("授予权限") {
                describeResult(rootManager.apps.grantPermission(pkg, perm, userId = uid))
            }
        }
        ActionButton("撤销权限", busy, Modifier.weight(1f)) {
            val pkg = packageName
            val perm = permission
            val uid = userIdText.trim().toIntOrNull()
            runTask("撤销权限") {
                describeResult(rootManager.apps.revokePermission(pkg, perm, userId = uid))
            }
        }
    }
    Field("AppOp 名称（如 CAMERA / android:camera）", opName, { opName = it })
    ChoiceRow(
        options = RootAppOpMode.entries,
        selected = opMode,
        label = { "${it.name}(${it.cliValue})" },
        enabled = !busy
    ) { opMode = it }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        ActionButton("查询 AppOp", busy, Modifier.weight(1f)) {
            val pkg = packageName
            val op = opName
            val uid = userIdText.trim().toIntOrNull()
            runTask("查询 AppOp") {
                describeResult(rootManager.apps.getAppOp(pkg, op, userId = uid))
            }
        }
        ActionButton("设置 AppOp", busy, Modifier.weight(1f)) {
            val pkg = packageName
            val op = opName
            val mode = opMode
            val uid = userIdText.trim().toIntOrNull()
            runTask("设置 AppOp") {
                describeResult(rootManager.apps.setAppOp(pkg, op, mode, userId = uid))
            }
        }
    }

    SectionTitle("组件启停")
    Field("组件类（如 .MainActivity）", componentClass, { componentClass = it })
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        ToggleChip("启用", enabledFlag, !busy) { enabledFlag = it }
        ActionButton("设置组件状态", busy, Modifier.weight(1f)) {
            val pkg = packageName
            val cls = componentClass
            val enabled = enabledFlag
            runTask("设置组件状态") {
                if (cls.isBlank()) "请输入组件类名"
                else describeResult(rootManager.apps.setComponentEnabled(pkg, cls, enabled))
            }
        }
    }
}

// ==================== 系统 / 进程 ====================

@Composable
private fun SystemProcessTab(
    busy: Boolean,
    runTask: (String, suspend () -> String) -> Unit,
    requestConfirm: (String, String, () -> Unit) -> Unit,
    rootManager: RootManager,
    defaultPackage: String
) {
    var propKey by remember { mutableStateOf("ro.build.version.release") }
    var propValue by remember { mutableStateOf("") }
    var resetPropDelete by remember { mutableStateOf(false) }
    var settingScope by remember { mutableStateOf(SettingsScope.SYSTEM) }
    var settingName by remember { mutableStateOf("screen_brightness") }
    var settingValue by remember { mutableStateOf("128") }
    var settingUserId by remember { mutableStateOf("") }
    var mountPoint by remember { mutableStateOf("/system") }
    var remountReadOnly by remember { mutableStateOf(false) }
    var hostsContent by remember { mutableStateOf("127.0.0.1 localhost\n") }
    var hostsIp by remember { mutableStateOf("127.0.0.1") }
    var hostsHostname by remember { mutableStateOf("panda.local") }
    var processQuery by remember { mutableStateOf(defaultPackage) }
    var processExact by remember { mutableStateOf(false) }
    var pidText by remember { mutableStateOf("") }
    var signalText by remember { mutableStateOf("15") }
    var rebootMode by remember { mutableStateOf(RootRebootMode.NORMAL) }

    SectionTitle("系统属性")
    Field("系统属性名", propKey, { propKey = it })
    Field("属性值（setProperty / resetProperty 使用）", propValue, { propValue = it })
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        ActionButton("读取属性", busy, Modifier.weight(1f)) {
            val key = propKey
            runTask("读取属性") { describeResult(rootManager.system.getProperty(key)) }
        }
        ActionButton("setProperty", busy, Modifier.weight(1f)) {
            val key = propKey
            val value = propValue
            runTask("setProperty") {
                describeResult(rootManager.system.setProperty(key, value))
            }
        }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        ToggleChip("resetProperty 删除（value=null）", resetPropDelete, !busy) { resetPropDelete = it }
        ActionButton("resetProperty", busy, Modifier.weight(1f)) {
            val key = propKey
            val value = if (resetPropDelete) null else propValue
            requestConfirm(
                "resetProperty",
                "将调用 Magisk resetprop ${if (value == null) "--delete" else "设置"} $key，是否继续？"
            ) {
                runTask("resetProperty") {
                    describeResult(rootManager.system.resetProperty(key, value))
                }
            }
        }
    }

    SectionTitle("Settings")
    ChoiceRow(
        options = SettingsScope.entries,
        selected = settingScope,
        label = { it.cliValue },
        enabled = !busy
    ) { settingScope = it }
    Field("setting 名", settingName, { settingName = it })
    Field("setting 值（putSetting 使用）", settingValue, { settingValue = it })
    Field("settings userId（可空）", settingUserId, { settingUserId = it })
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        ActionButton("getSetting", busy, Modifier.weight(1f)) {
            val scope = settingScope
            val name = settingName
            val uid = settingUserId.trim().toIntOrNull()
            runTask("getSetting") {
                describeResult(rootManager.system.getSetting(scope, name, userId = uid))
            }
        }
        ActionButton("putSetting", busy, Modifier.weight(1f)) {
            val scope = settingScope
            val name = settingName
            val value = settingValue
            val uid = settingUserId.trim().toIntOrNull()
            runTask("putSetting") {
                describeResult(rootManager.system.putSetting(scope, name, value, userId = uid))
            }
        }
        ActionButton("deleteSetting", busy, Modifier.weight(1f)) {
            val scope = settingScope
            val name = settingName
            val uid = settingUserId.trim().toIntOrNull()
            requestConfirm("deleteSetting", "将删除 ${scope.cliValue} 设置 $name，是否继续？") {
                runTask("deleteSetting") {
                    describeResult(rootManager.system.deleteSetting(scope, name, userId = uid))
                }
            }
        }
    }

    SectionTitle("SELinux / 挂载")
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        ActionButton("SELinux 状态", busy, Modifier.weight(1f)) {
            runTask("读取 SELinux") { describeResult(rootManager.system.getSelinuxMode()) }
        }
        ActionButton("SELinux Enforcing", busy, Modifier.weight(1f)) {
            requestConfirm("修改 SELinux", "将 SELinux 设为 Enforcing，是否继续？") {
                runTask("设置 SELinux Enforcing") {
                    describeResult(rootManager.system.setSelinuxMode(SelinuxMode.ENFORCING))
                }
            }
        }
        ActionButton("SELinux Permissive", busy, Modifier.weight(1f)) {
            requestConfirm("修改 SELinux", "将 SELinux 设为 Permissive，会降低系统安全性，是否继续？") {
                runTask("设置 SELinux Permissive") {
                    describeResult(rootManager.system.setSelinuxMode(SelinuxMode.PERMISSIVE))
                }
            }
        }
    }
    Field("挂载点（remount）", mountPoint, { mountPoint = it })
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        ToggleChip("readOnly", remountReadOnly, !busy) { remountReadOnly = it }
        ActionButton("remount 自定义挂载点", busy, Modifier.weight(1f)) {
            val point = mountPoint
            val ro = remountReadOnly
            requestConfirm("重新挂载", "将把 $point 重新挂载为 ${if (ro) "只读" else "可读写"}，是否继续？") {
                runTask("remount") {
                    describeResult(rootManager.system.remount(point, readOnly = ro))
                }
            }
        }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        ActionButton("remount /system rw", busy, Modifier.weight(1f)) {
            requestConfirm("重新挂载 /system", "将以可读写方式重新挂载 /system，是否继续？") {
                runTask("remount /system rw") {
                    describeResult(rootManager.system.remountSystem(readOnly = false))
                }
            }
        }
        ActionButton("remount /system ro", busy, Modifier.weight(1f)) {
            requestConfirm("重新挂载 /system", "将以只读方式重新挂载 /system，是否继续？") {
                runTask("remount /system ro") {
                    describeResult(rootManager.system.remountSystem(readOnly = true))
                }
            }
        }
    }

    SectionTitle("hosts")
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        ActionButton("读取 hosts", busy, Modifier.weight(1f)) {
            runTask("读取 hosts") { describeResult(rootManager.hosts.read()) }
        }
        ActionButton("恢复默认 hosts", busy, Modifier.weight(1f)) {
            requestConfirm(
                "恢复默认 hosts",
                "将覆盖 /system/etc/hosts 为默认内容（通常需先 remount /system 为可写），是否继续？"
            ) {
                runTask("恢复默认 hosts") { describeResult(rootManager.hosts.restoreDefault()) }
            }
        }
    }
    Field("hosts 完整内容（write）", hostsContent, { hostsContent = it }, singleLine = false)
    ActionButton("write hosts", busy, Modifier.fillMaxWidth()) {
        val content = hostsContent
        requestConfirm("写入 hosts", "将覆盖 hosts 文件内容，是否继续？") {
            runTask("write hosts") { describeResult(rootManager.hosts.write(content)) }
        }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Field("IP", hostsIp, { hostsIp = it }, Modifier.weight(1f))
        Field("主机名", hostsHostname, { hostsHostname = it }, Modifier.weight(1f))
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        ActionButton("addEntry", busy, Modifier.weight(1f)) {
            val ip = hostsIp
            val host = hostsHostname
            requestConfirm("hosts addEntry", "将追加 $ip $host，是否继续？") {
                runTask("hosts addEntry") {
                    describeResult(rootManager.hosts.addEntry(ip, host))
                }
            }
        }
        ActionButton("removeHost", busy, Modifier.weight(1f)) {
            val host = hostsHostname
            requestConfirm("hosts removeHost", "将移除主机名 $host 的映射，是否继续？") {
                runTask("hosts removeHost") {
                    describeResult(rootManager.hosts.removeHost(host))
                }
            }
        }
    }

    SectionTitle("进程")
    Field("进程名 / 关键字", processQuery, { processQuery = it })
    ToggleChip("findProcesses exact", processExact, !busy) { processExact = it }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        ActionButton("进程列表前 20", busy, Modifier.weight(1f)) {
            runTask("列出进程") {
                when (val result = rootManager.processes.listProcesses()) {
                    is RootAdminResult.Success -> result.value.take(20).joinToString("\n") {
                        "${it.pid} ${it.ppid} ${it.user} ${it.name}"
                    }
                    is RootAdminResult.Failure -> describeResult(result)
                }
            }
        }
        ActionButton("findProcesses", busy, Modifier.weight(1f)) {
            val query = processQuery
            val exact = processExact
            runTask("findProcesses") {
                describeResult(rootManager.processes.findProcesses(query, exact = exact))
            }
        }
        ActionButton("查询 PID", busy, Modifier.weight(1f)) {
            val query = processQuery
            runTask("查询 PID") { describeResult(rootManager.processes.getPidOf(query)) }
        }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Field("PID（kill 使用）", pidText, { pidText = it }, Modifier.weight(1f))
        Field("signal（1..64）", signalText, { signalText = it }, Modifier.weight(1f))
    }
    ActionButton("kill 进程", busy, Modifier.fillMaxWidth()) {
        val pid = pidText.trim().toIntOrNull()
        val signal = signalText.trim().toIntOrNull()
        if (pid == null || signal == null) {
            runTask("kill 进程") { "PID 与 signal 必须是整数" }
        } else {
            requestConfirm("结束进程", "将向 PID=$pid 发送 signal=$signal，是否继续？") {
                runTask("kill 进程") {
                    describeResult(rootManager.processes.kill(pid, signal))
                }
            }
        }
    }

    SectionTitle("重启 / 关机（高风险）")
    ChoiceRow(
        options = RootRebootMode.entries,
        selected = rebootMode,
        label = { it.name },
        enabled = !busy
    ) { rebootMode = it }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        ActionButton("重启设备", busy, Modifier.weight(1f)) {
            val mode = rebootMode
            requestConfirm("重启设备", "设备将立即以 ${mode.name} 模式重启，是否继续？") {
                runTask("重启设备") {
                    describeResult(rootManager.system.reboot(mode))
                }
            }
        }
        ActionButton("关机", busy, Modifier.weight(1f)) {
            requestConfirm("关机", "设备将立即关机，是否继续？") {
                runTask("关机") { describeResult(rootManager.system.shutdown()) }
            }
        }
    }
}

// ==================== 设备管理员 ====================

@Composable
private fun DeviceAdminTab(
    busy: Boolean,
    runTask: (String, suspend () -> String) -> Unit,
    requestConfirm: (String, String, () -> Unit) -> Unit,
    adminManager: DeviceAdminManager,
    receiverPackage: String
) {
    var lockFlagsText by remember { mutableStateOf("0") }
    var wipeFlagsText by remember { mutableStateOf("0") }
    var keyguardFlagsText by remember { mutableStateOf("0") }
    var passwordQuality by remember { mutableStateOf(PasswordQuality.ALPHANUMERIC) }
    var passwordComplexity by remember { mutableStateOf(PasswordComplexity.MEDIUM) }
    var policyQuality by remember { mutableStateOf(PasswordQuality.ALPHANUMERIC) }
    var minLength by remember { mutableStateOf("6") }
    var minLetters by remember { mutableStateOf("1") }
    var minUpperCase by remember { mutableStateOf("0") }
    var minLowerCase by remember { mutableStateOf("0") }
    var minNumeric by remember { mutableStateOf("1") }
    var minSymbols by remember { mutableStateOf("0") }
    var minNonLetter by remember { mutableStateOf("0") }
    var maxFailed by remember { mutableStateOf("10") }
    var maxTimeToLock by remember { mutableStateOf("60000") }
    var failedCountText by remember { mutableStateOf("10") }
    var maxTimeText by remember { mutableStateOf("60000") }

    Text(
        "示例 App 已声明 PandaDeviceAdminReceiver；本模块自身不内置 Receiver 与 device_admin.xml，宿主 App 需自行声明组件并在 uses-policies 中声明所需策略。",
        style = MaterialTheme.typography.bodySmall
    )
    ActionButton("查询管理员状态", busy, Modifier.fillMaxWidth()) {
        runTask("查询管理员状态") {
            buildString {
                append("adminActive=").append(adminManager.isAdminActive())
                append("\ndeviceOwner=").append(adminManager.isDeviceOwnerApp())
                append("\nprofileOwner=").append(adminManager.isProfileOwnerApp())
                append("\nactiveAdmins=").append(adminManager.getActiveAdmins().getOrNull())
                append("\n示例组件=").append(receiverPackage)
            }
        }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        ActionButton("激活设备管理员", busy, Modifier.weight(1f)) {
            runTask("打开激活页面") {
                describeResult(adminManager.activate("PandaUtils RootAdmin 演示"))
            }
        }
        ActionButton("取消激活", busy, Modifier.weight(1f)) {
            requestConfirm("取消设备管理员", "将移除当前设备管理员激活状态，是否继续？") {
                runTask("取消设备管理员") { describeResult(adminManager.deactivate()) }
            }
        }
    }

    SectionTitle("锁屏 / 恢复出厂")
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Field("lockNow flags（int）", lockFlagsText, { lockFlagsText = it }, Modifier.weight(1f))
        ActionButton("立即锁屏", busy, Modifier.weight(1f)) {
            val flags = lockFlagsText.trim().toIntOrNull()
            runTask("立即锁屏") {
                if (flags == null) "flags 必须是整数"
                else describeResult(adminManager.lockNow(flags))
            }
        }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Field(
            "wipeData flags（NONE=${WipeFlags.NONE}, EXT=${WipeFlags.EXTERNAL_STORAGE}, " +
                "RESET=${WipeFlags.RESET_PROTECTION_DATA}, EUICC=${WipeFlags.EUICC}）",
            wipeFlagsText,
            { wipeFlagsText = it },
            Modifier.weight(1f)
        )
    }
    ActionButton("恢复出厂设置 wipeData", busy, Modifier.fillMaxWidth()) {
        val flags = wipeFlagsText.trim().toIntOrNull()
        requestConfirm(
            "恢复出厂设置",
            "将清除设备全部数据（flags=${flags ?: "非法"}），操作不可逆，是否继续？"
        ) {
            runTask("恢复出厂设置") {
                if (flags == null) "flags 必须是整数"
                else describeResult(adminManager.wipeData(flags))
            }
        }
    }

    SectionTitle("相机 / Keyguard 禁用特性")
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        ActionButton("禁用相机", busy, Modifier.weight(1f)) {
            runTask("禁用相机") { describeResult(adminManager.setCameraDisabled(true)) }
        }
        ActionButton("恢复相机", busy, Modifier.weight(1f)) {
            runTask("恢复相机") { describeResult(adminManager.setCameraDisabled(false)) }
        }
        ActionButton("相机是否禁用", busy, Modifier.weight(1f)) {
            runTask("查询相机禁用") { describeResult(adminManager.isCameraDisabled()) }
        }
    }
    Field("keyguardDisabledFeatures flags（int）", keyguardFlagsText, { keyguardFlagsText = it })
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        ActionButton("查询 keyguard flags", busy, Modifier.weight(1f)) {
            runTask("查询 keyguard flags") {
                describeResult(adminManager.getKeyguardDisabledFeatures())
            }
        }
        ActionButton("设置 keyguard flags", busy, Modifier.weight(1f)) {
            val flags = keyguardFlagsText.trim().toIntOrNull()
            runTask("设置 keyguard flags") {
                if (flags == null) "flags 必须是整数"
                else describeResult(adminManager.setKeyguardDisabledFeatures(flags))
            }
        }
        ActionButton("清除 keyguard flags", busy, Modifier.weight(1f)) {
            runTask("清除 keyguard flags") {
                describeResult(adminManager.setKeyguardDisabledFeatures(KeyguardDisableFlags.NONE))
            }
        }
    }

    SectionTitle("密码策略")
    ChoiceRow(
        options = PasswordQuality.entries,
        selected = passwordQuality,
        label = { it.name },
        enabled = !busy
    ) { passwordQuality = it }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        ActionButton("setPasswordQuality", busy, Modifier.weight(1f)) {
            val quality = passwordQuality
            runTask("setPasswordQuality") {
                describeResult(adminManager.setPasswordQuality(quality))
            }
        }
        ActionButton("getPasswordQuality", busy, Modifier.weight(1f)) {
            runTask("查询密码质量") { describeResult(adminManager.getPasswordQuality()) }
        }
    }
    ChoiceRow(
        options = PasswordComplexity.entries,
        selected = passwordComplexity,
        label = { it.name },
        enabled = !busy
    ) { passwordComplexity = it }
    ActionButton("setRequiredPasswordComplexity", busy, Modifier.fillMaxWidth()) {
        val complexity = passwordComplexity
        runTask("设置密码复杂度") {
            describeResult(adminManager.setRequiredPasswordComplexity(complexity))
        }
    }

    SectionTitle("一次性 applyPasswordPolicy（可编辑字段）")
    ChoiceRow(
        options = PasswordQuality.entries,
        selected = policyQuality,
        label = { it.name },
        enabled = !busy
    ) { policyQuality = it }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Field("minLength", minLength, { minLength = it }, Modifier.weight(1f))
        Field("minLetters", minLetters, { minLetters = it }, Modifier.weight(1f))
        Field("minUpperCase", minUpperCase, { minUpperCase = it }, Modifier.weight(1f))
        Field("minLowerCase", minLowerCase, { minLowerCase = it }, Modifier.weight(1f))
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Field("minNumeric", minNumeric, { minNumeric = it }, Modifier.weight(1f))
        Field("minSymbols", minSymbols, { minSymbols = it }, Modifier.weight(1f))
        Field("minNonLetter", minNonLetter, { minNonLetter = it }, Modifier.weight(1f))
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Field("maxFailedAttemptsForWipe（可空）", maxFailed, { maxFailed = it }, Modifier.weight(1f))
        Field("maxTimeToLockMs（可空）", maxTimeToLock, { maxTimeToLock = it }, Modifier.weight(1f))
    }
    ActionButton("applyPasswordPolicy", busy, Modifier.fillMaxWidth()) {
        val quality = policyQuality
        val length = minLength.trim().toIntOrNull()
        val letters = minLetters.trim().toIntOrNull()
        val upper = minUpperCase.trim().toIntOrNull()
        val lower = minLowerCase.trim().toIntOrNull()
        val numeric = minNumeric.trim().toIntOrNull()
        val symbols = minSymbols.trim().toIntOrNull()
        val nonLetter = minNonLetter.trim().toIntOrNull()
        val failed = maxFailed.trim().toIntOrNull()
        val timeToLock = maxTimeToLock.trim().toLongOrNull()
        runTask("应用密码策略") {
            if (length == null || letters == null || upper == null || lower == null ||
                numeric == null || symbols == null || nonLetter == null
            ) {
                "策略数值字段必须是整数"
            } else {
                describeResult(
                    adminManager.applyPasswordPolicy(
                        DevicePasswordPolicy(
                            quality = quality,
                            minLength = length,
                            minLetters = letters,
                            minUpperCase = upper,
                            minLowerCase = lower,
                            minNumeric = numeric,
                            minSymbols = symbols,
                            minNonLetter = nonLetter,
                            maxFailedAttemptsForWipe = failed,
                            maxTimeToLockMs = timeToLock
                        )
                    )
                )
            }
        }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Field("最大错误次数", failedCountText, { failedCountText = it }, Modifier.weight(1f))
        ActionButton("setMaximumFailedPasswordsForWipe", busy, Modifier.weight(1f)) {
            val count = failedCountText.trim().toIntOrNull()
            runTask("设置最大错误密码次数") {
                if (count == null) "count 必须是整数"
                else describeResult(adminManager.setMaximumFailedPasswordsForWipe(count))
            }
        }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Field("最大锁屏超时(ms)", maxTimeText, { maxTimeText = it }, Modifier.weight(1f))
        ActionButton("setMaximumTimeToLock", busy, Modifier.weight(1f)) {
            val timeout = maxTimeText.trim().toLongOrNull()
            runTask("设置最大锁屏超时") {
                if (timeout == null) "timeoutMs 必须是整数"
                else describeResult(adminManager.setMaximumTimeToLock(timeout))
            }
        }
    }
}

// ==================== Device Owner / Profile Owner ====================

@Composable
private fun DeviceOwnerTab(
    busy: Boolean,
    runTask: (String, suspend () -> String) -> Unit,
    requestConfirm: (String, String, () -> Unit) -> Unit,
    ownerManager: DeviceOwnerManager,
    defaultPackage: String,
    defaultDir: String
) {
    var packageName by remember { mutableStateOf(defaultPackage) }
    var permission by remember { mutableStateOf("android.permission.CAMERA") }
    var grantState by remember { mutableStateOf(PermissionGrantState.DEFAULT) }
    var permissionPolicy by remember { mutableStateOf(PermissionPolicy.AUTO_GRANT) }
    var restriction by remember { mutableStateOf(UserRestrictions.DISALLOW_CAMERA) }
    var lockTaskPackages by remember { mutableStateOf(defaultPackage) }
    var lockTaskFeaturesText by remember { mutableStateOf("0") }
    var organizationName by remember { mutableStateOf("PandaUtils Demo") }
    var accountType by remember { mutableStateOf("com.google") }
    var accountDisabled by remember { mutableStateOf(false) }
    var globalSettingName by remember { mutableStateOf("") }
    var globalSettingValue by remember { mutableStateOf("") }
    var systemSettingName by remember { mutableStateOf("screen_brightness") }
    var systemSettingValue by remember { mutableStateOf("128") }
    var secureSettingName by remember { mutableStateOf("") }
    var secureSettingValue by remember { mutableStateOf("") }
    var apkPath by remember { mutableStateOf("$defaultDir/app.apk") }

    Text(
        "Device Owner / Profile Owner 能力需要先通过 adb shell dpm set-device-owner 或企业配置流程激活（示例：adb shell dpm set-device-owner $defaultPackage/.PandaDeviceAdminReceiver）。",
        style = MaterialTheme.typography.bodySmall
    )
    Field("目标包名", packageName, { packageName = it })

    SectionTitle("Owner 身份")
    ActionButton("查询 Owner 身份", busy, Modifier.fillMaxWidth()) {
        runTask("查询 Owner 身份") {
            buildString {
                append("deviceOwner=").append(ownerManager.isDeviceOwner())
                append("\nprofileOwner=").append(ownerManager.isProfileOwner())
                append("\nisDeviceOwnerOrProfileOwner=").append(ownerManager.isDeviceOwnerOrProfileOwner())
            }
        }
    }

    SectionTitle("应用隐藏 / 卸载控制")
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        ActionButton("隐藏目标应用", busy, Modifier.weight(1f)) {
            val pkg = packageName
            runTask("隐藏目标应用") {
                describeResult(ownerManager.setApplicationHidden(pkg, true))
            }
        }
        ActionButton("取消隐藏目标", busy, Modifier.weight(1f)) {
            val pkg = packageName
            runTask("取消隐藏目标") {
                describeResult(ownerManager.setApplicationHidden(pkg, false))
            }
        }
        ActionButton("查询隐藏状态", busy, Modifier.weight(1f)) {
            val pkg = packageName
            runTask("查询隐藏状态") { describeResult(ownerManager.isApplicationHidden(pkg)) }
        }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        ActionButton("禁止卸载目标", busy, Modifier.weight(1f)) {
            val pkg = packageName
            runTask("禁止卸载目标") { describeResult(ownerManager.setUninstallBlocked(pkg, true)) }
        }
        ActionButton("允许卸载目标", busy, Modifier.weight(1f)) {
            val pkg = packageName
            runTask("允许卸载目标") { describeResult(ownerManager.setUninstallBlocked(pkg, false)) }
        }
        ActionButton("查询禁止卸载", busy, Modifier.weight(1f)) {
            val pkg = packageName
            runTask("查询禁止卸载") { describeResult(ownerManager.isUninstallBlocked(pkg)) }
        }
    }

    SectionTitle("权限授予状态 / 权限策略")
    Field("权限名", permission, { permission = it })
    ChoiceRow(
        options = PermissionGrantState.entries,
        selected = grantState,
        label = { it.name },
        enabled = !busy
    ) { grantState = it }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        ActionButton("setPermissionGrantState", busy, Modifier.weight(1f)) {
            val pkg = packageName
            val perm = permission
            val state = grantState
            runTask("设置权限授予状态") {
                describeResult(ownerManager.setPermissionGrantState(pkg, perm, state))
            }
        }
        ActionButton("getPermissionGrantState", busy, Modifier.weight(1f)) {
            val pkg = packageName
            val perm = permission
            runTask("查询权限授予状态") {
                describeResult(ownerManager.getPermissionGrantState(pkg, perm))
            }
        }
    }
    ChoiceRow(
        options = PermissionPolicy.entries,
        selected = permissionPolicy,
        label = { it.name },
        enabled = !busy
    ) { permissionPolicy = it }
    ActionButton("setPermissionPolicy", busy, Modifier.fillMaxWidth()) {
        val policy = permissionPolicy
        runTask("设置权限策略") {
            describeResult(ownerManager.setPermissionPolicy(policy))
        }
    }

    SectionTitle("用户限制")
    ActionButton("查询用户限制", busy, Modifier.fillMaxWidth()) {
        runTask("查询用户限制") { describeResult(ownerManager.getUserRestrictions()) }
    }
    ChoiceRow(
        options = UserRestrictions.COMMON,
        selected = restriction,
        label = { it },
        enabled = !busy
    ) { restriction = it }
    Field("自定义用户限制标识（如 no_camera）", restriction, { restriction = it })
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        ActionButton("添加用户限制", busy, Modifier.weight(1f)) {
            val value = restriction
            runTask("添加用户限制") {
                describeResult(ownerManager.addUserRestriction(value))
            }
        }
        ActionButton("清除用户限制", busy, Modifier.weight(1f)) {
            val value = restriction
            runTask("清除用户限制") {
                describeResult(ownerManager.clearUserRestriction(value))
            }
        }
    }

    SectionTitle("LockTask")
    Field("白名单包名（逗号分隔）", lockTaskPackages, { lockTaskPackages = it })
    ActionButton("setLockTaskPackages", busy, Modifier.fillMaxWidth()) {
        val packages = lockTaskPackages.split(',').map { it.trim() }.filter { it.isNotEmpty() }
        runTask("设置 LockTask 白名单") {
            describeResult(ownerManager.setLockTaskPackages(packages))
        }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Field("setLockTaskFeatures（int，NONE=${LockTaskFeatures.NONE}）", lockTaskFeaturesText, { lockTaskFeaturesText = it }, Modifier.weight(1f))
        ActionButton("设置 LockTask 特性", busy, Modifier.weight(1f)) {
            val features = lockTaskFeaturesText.trim().toIntOrNull()
            runTask("设置 LockTask 特性") {
                if (features == null) "features 必须是整数"
                else describeResult(ownerManager.setLockTaskFeatures(features))
            }
        }
    }
    ActionButton("isLockTaskPermitted（目标包名）", busy, Modifier.fillMaxWidth()) {
        val pkg = packageName
        runTask("查询 LockTask 白名单") {
            describeResult(ownerManager.isLockTaskPermitted(pkg))
        }
    }

    SectionTitle("组织 / 截屏 / 状态栏 / 锁屏 / 时间 / 账户")
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Field("组织名称", organizationName, { organizationName = it }, Modifier.weight(1f))
        ActionButton("设置组织名称", busy, Modifier.weight(1f)) {
            val name = organizationName
            runTask("设置组织名称") {
                describeResult(ownerManager.setOrganizationName(name))
            }
        }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        ActionButton("禁止截屏", busy, Modifier.weight(1f)) {
            runTask("禁止截屏") { describeResult(ownerManager.setScreenCaptureDisabled(true)) }
        }
        ActionButton("恢复截屏", busy, Modifier.weight(1f)) {
            runTask("恢复截屏") { describeResult(ownerManager.setScreenCaptureDisabled(false)) }
        }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        ActionButton("禁用状态栏", busy, Modifier.weight(1f)) {
            runTask("禁用状态栏") { describeResult(ownerManager.setStatusBarDisabled(true)) }
        }
        ActionButton("恢复状态栏", busy, Modifier.weight(1f)) {
            runTask("恢复状态栏") { describeResult(ownerManager.setStatusBarDisabled(false)) }
        }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        ActionButton("禁用锁屏", busy, Modifier.weight(1f)) {
            runTask("禁用锁屏") { describeResult(ownerManager.setKeyguardDisabled(true)) }
        }
        ActionButton("恢复锁屏", busy, Modifier.weight(1f)) {
            runTask("恢复锁屏") { describeResult(ownerManager.setKeyguardDisabled(false)) }
        }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        ActionButton("setAutoTimeRequired true", busy, Modifier.weight(1f)) {
            runTask("setAutoTimeRequired") {
                describeResult(ownerManager.setAutoTimeRequired(true))
            }
        }
        ActionButton("setAutoTimeRequired false", busy, Modifier.weight(1f)) {
            runTask("setAutoTimeRequired") {
                describeResult(ownerManager.setAutoTimeRequired(false))
            }
        }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        ActionButton("自动时间 开", busy, Modifier.weight(1f)) {
            runTask("自动时间 开") { describeResult(ownerManager.setAutoTimeEnabled(true)) }
        }
        ActionButton("自动时间 关", busy, Modifier.weight(1f)) {
            runTask("自动时间 关") { describeResult(ownerManager.setAutoTimeEnabled(false)) }
        }
        ActionButton("自动时区 开", busy, Modifier.weight(1f)) {
            runTask("自动时区 开") { describeResult(ownerManager.setAutoTimeZoneEnabled(true)) }
        }
        ActionButton("自动时区 关", busy, Modifier.weight(1f)) {
            runTask("自动时区 关") { describeResult(ownerManager.setAutoTimeZoneEnabled(false)) }
        }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Field("accountType", accountType, { accountType = it }, Modifier.weight(1f))
        ToggleChip("disabled", accountDisabled, !busy) { accountDisabled = it }
        ActionButton("setAccountManagementDisabled", busy, Modifier.weight(1f)) {
            val type = accountType
            val disabled = accountDisabled
            runTask("设置账户管理限制") {
                describeResult(ownerManager.setAccountManagementDisabled(type, disabled))
            }
        }
    }

    SectionTitle("Settings 写入")
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Field("global 设置名", globalSettingName, { globalSettingName = it }, Modifier.weight(1f))
        Field("值", globalSettingValue, { globalSettingValue = it }, Modifier.weight(1f))
        ActionButton("setGlobalSetting", busy, Modifier.weight(1f)) {
            val name = globalSettingName
            val value = globalSettingValue
            runTask("setGlobalSetting") {
                describeResult(ownerManager.setGlobalSetting(name, value))
            }
        }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Field("system 设置名", systemSettingName, { systemSettingName = it }, Modifier.weight(1f))
        Field("值", systemSettingValue, { systemSettingValue = it }, Modifier.weight(1f))
        ActionButton("setSystemSetting", busy, Modifier.weight(1f)) {
            val name = systemSettingName
            val value = systemSettingValue
            runTask("setSystemSetting") {
                describeResult(ownerManager.setSystemSetting(name, value))
            }
        }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Field("secure 设置名", secureSettingName, { secureSettingName = it }, Modifier.weight(1f))
        Field("值", secureSettingValue, { secureSettingValue = it }, Modifier.weight(1f))
        ActionButton("setSecureSetting", busy, Modifier.weight(1f)) {
            val name = secureSettingName
            val value = secureSettingValue
            runTask("setSecureSetting") {
                describeResult(ownerManager.setSecureSetting(name, value))
            }
        }
    }

    SectionTitle("高风险：重启 / 静默安装 / 静默卸载")
    ActionButton("重启设备（Device Owner）", busy, Modifier.fillMaxWidth()) {
        requestConfirm("重启设备", "Device Owner reboot 将立即重启设备，是否继续？") {
            runTask("Device Owner 重启") { describeResult(ownerManager.reboot()) }
        }
    }
    Field("APK 路径（设备上可读文件）", apkPath, { apkPath = it })
    ActionButton("静默安装 APK", busy, Modifier.fillMaxWidth()) {
        val path = apkPath
        requestConfirm("静默安装", "将通过 PackageInstaller 安装 $path，是否继续？") {
            runTask("静默安装") {
                describeResult(ownerManager.installPackage(path))
            }
        }
    }
    ActionButton("静默卸载目标包名", busy, Modifier.fillMaxWidth()) {
        val pkg = packageName
        requestConfirm("静默卸载", "将通过 PackageInstaller 卸载 $pkg，是否继续？") {
            runTask("静默卸载") {
                describeResult(ownerManager.uninstallPackage(pkg))
            }
        }
    }
}
