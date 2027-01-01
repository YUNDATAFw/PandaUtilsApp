@file:OptIn(ExperimentalRootAdminApi::class)

package cn.panda.utils.app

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
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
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
import cn.panda.utils.library.rootadmin.admin.PasswordQuality
import cn.panda.utils.library.rootadmin.admin.PermissionPolicy
import cn.panda.utils.library.rootadmin.admin.UserRestrictions
import cn.panda.utils.library.rootadmin.core.RootAdminResult
import cn.panda.utils.library.rootadmin.root.ExperimentalRootAdminApi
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
                    else -> DeviceOwnerTab(busy, runTask, ownerManager, context.packageName)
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
    OutlinedTextField(
        value = command,
        onValueChange = { command = it },
        label = { Text("Shell 命令") },
        modifier = Modifier.fillMaxWidth(),
        textStyle = TextStyle(fontFamily = FontFamily.Monospace)
    )
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        ActionButton("持久化 Shell 执行", busy, Modifier.weight(1f)) {
            val cmd = command
            runTask("持久化 Shell 执行") {
                describeCommand(rootManager.shell.execute(cmd, 15_000L))
            }
        }
        ActionButton("一次性 su -c 执行", busy, Modifier.weight(1f)) {
            val cmd = command
            runTask("一次性 su -c 执行") {
                describeCommand(rootManager.shell.executeOnce(cmd, 15_000L))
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
    var demoContent by remember { mutableStateOf("hello panda rootadmin\n") }
    val demoPath = "/data/local/tmp/panda_rootadmin_demo.txt"

    OutlinedTextField(
        value = path,
        onValueChange = { path = it },
        label = { Text("绝对路径") },
        modifier = Modifier.fillMaxWidth(),
        textStyle = TextStyle(fontFamily = FontFamily.Monospace)
    )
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
                val result = rootManager.files.readText(p)
                when (result) {
                    is RootAdminResult.Success -> result.value.take(4096)
                    is RootAdminResult.Failure -> describeResult(result)
                }
            }
        }
        ActionButton("SHA-256", busy, Modifier.weight(1f)) {
            val p = path
            runTask("计算 SHA-256") { describeResult(rootManager.files.sha256(p)) }
        }
    }

    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("原子写入演示（目标：$demoPath）", style = MaterialTheme.typography.titleSmall)
            OutlinedTextField(
                value = demoContent,
                onValueChange = { demoContent = it },
                label = { Text("写入内容") },
                modifier = Modifier.fillMaxWidth()
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ActionButton("写入 644 root:root", busy, Modifier.weight(1f)) {
                    val content = demoContent
                    runTask("写入演示文件") {
                        describeResult(
                            rootManager.files.writeText(
                                demoPath,
                                content,
                                createParents = false,
                                mode = "644",
                                owner = "root:root"
                            )
                        )
                    }
                }
                ActionButton("读取演示文件", busy, Modifier.weight(1f)) {
                    runTask("读取演示文件") { describeResult(rootManager.files.readText(demoPath)) }
                }
            }
            ActionButton("删除演示文件", busy, Modifier.fillMaxWidth()) {
                requestConfirm("删除演示文件", "将删除 $demoPath，是否继续？") {
                    runTask("删除演示文件") { describeResult(rootManager.files.delete(demoPath)) }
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
    OutlinedTextField(
        value = packageName,
        onValueChange = { packageName = it },
        label = { Text("包名") },
        modifier = Modifier.fillMaxWidth(),
        textStyle = TextStyle(fontFamily = FontFamily.Monospace)
    )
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
        ActionButton("系统用户", busy, Modifier.weight(1f)) {
            runTask("列出系统用户") { describeResult(rootManager.apps.listUsers()) }
        }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        ActionButton("强制停止", busy, Modifier.weight(1f)) {
            val pkg = packageName
            runTask("强制停止") { describeResult(rootManager.apps.forceStop(pkg)) }
        }
        ActionButton("冻结应用", busy, Modifier.weight(1f)) {
            val pkg = packageName
            runTask("冻结应用") { describeResult(rootManager.apps.setEnabled(pkg, enabled = false)) }
        }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        ActionButton("解冻应用", busy, Modifier.weight(1f)) {
            val pkg = packageName
            runTask("解冻应用") { describeResult(rootManager.apps.setEnabled(pkg, enabled = true)) }
        }
        ActionButton("清数据", busy, Modifier.weight(1f)) {
            val pkg = packageName
            requestConfirm("清除应用数据", "将清除 $pkg 的全部数据，是否继续？") {
                runTask("清除应用数据") { describeResult(rootManager.apps.clearData(pkg)) }
            }
        }
    }
    ActionButton("卸载应用", busy, Modifier.fillMaxWidth()) {
        val pkg = packageName
        requestConfirm("卸载应用", "将卸载 $pkg（卸载系统应用有较高风险），是否继续？") {
            runTask("卸载应用") { describeResult(rootManager.apps.uninstall(pkg)) }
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
    var processQuery by remember { mutableStateOf(defaultPackage) }

    OutlinedTextField(
        value = propKey,
        onValueChange = { propKey = it },
        label = { Text("系统属性名") },
        modifier = Modifier.fillMaxWidth(),
        textStyle = TextStyle(fontFamily = FontFamily.Monospace)
    )
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        ActionButton("读取属性", busy, Modifier.weight(1f)) {
            val key = propKey
            runTask("读取属性") { describeResult(rootManager.system.getProperty(key)) }
        }
        ActionButton("SELinux 状态", busy, Modifier.weight(1f)) {
            runTask("读取 SELinux") { describeResult(rootManager.system.getSelinuxMode()) }
        }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        ActionButton("读取亮度设置", busy, Modifier.weight(1f)) {
            runTask("读取亮度设置") {
                describeResult(rootManager.system.getSetting(SettingsScope.SYSTEM, "screen_brightness"))
            }
        }
        ActionButton("读取 hosts", busy, Modifier.weight(1f)) {
            runTask("读取 hosts") { describeResult(rootManager.hosts.read()) }
        }
    }

    OutlinedTextField(
        value = processQuery,
        onValueChange = { processQuery = it },
        label = { Text("进程名 / 包名") },
        modifier = Modifier.fillMaxWidth(),
        textStyle = TextStyle(fontFamily = FontFamily.Monospace)
    )
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        ActionButton("进程列表前 20", busy, Modifier.weight(1f)) {
            runTask("列出进程") {
                when (val result = rootManager.processes.listProcesses()) {
                    is RootAdminResult.Success -> result.value.take(20).joinToString("\n") { "${it.pid} ${it.ppid} ${it.user} ${it.name}" }
                    is RootAdminResult.Failure -> describeResult(result)
                }
            }
        }
        ActionButton("查询 PID", busy, Modifier.weight(1f)) {
            val query = processQuery
            runTask("查询 PID") { describeResult(rootManager.processes.getPidOf(query)) }
        }
    }

    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("高风险操作（需二次确认）", style = MaterialTheme.typography.titleSmall)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ActionButton("SELinux Permissive", busy, Modifier.weight(1f)) {
                    requestConfirm("修改 SELinux", "将 SELinux 设为 Permissive，会降低系统安全性，是否继续？") {
                        runTask("设置 SELinux Permissive") {
                            describeResult(rootManager.system.setSelinuxMode(SelinuxMode.PERMISSIVE))
                        }
                    }
                }
                ActionButton("remount /system rw", busy, Modifier.weight(1f)) {
                    requestConfirm("重新挂载 /system", "将以可读写方式重新挂载 /system，是否继续？") {
                        runTask("remount /system rw") {
                            describeResult(rootManager.system.remountSystem(readOnly = false))
                        }
                    }
                }
            }
            ActionButton("恢复默认 hosts", busy, Modifier.fillMaxWidth()) {
                requestConfirm("恢复默认 hosts", "将覆盖 /system/etc/hosts 为默认内容（通常需先 remount /system 为可写），是否继续？") {
                    runTask("恢复默认 hosts") { describeResult(rootManager.hosts.restoreDefault()) }
                }
            }
            ActionButton("重启设备", busy, Modifier.fillMaxWidth()) {
                requestConfirm("重启设备", "设备将立即重启，是否继续？") {
                    runTask("重启设备") {
                        describeResult(rootManager.system.reboot(RootRebootMode.NORMAL))
                    }
                }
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
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        ActionButton("锁屏", busy, Modifier.weight(1f)) {
            runTask("立即锁屏") { describeResult(adminManager.lockNow()) }
        }
        ActionButton("相机是否禁用", busy, Modifier.weight(1f)) {
            runTask("查询相机禁用") { describeResult(adminManager.isCameraDisabled()) }
        }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        ActionButton("禁用相机", busy, Modifier.weight(1f)) {
            runTask("禁用相机") { describeResult(adminManager.setCameraDisabled(true)) }
        }
        ActionButton("恢复相机", busy, Modifier.weight(1f)) {
            runTask("恢复相机") { describeResult(adminManager.setCameraDisabled(false)) }
        }
    }
    ActionButton("查询密码策略", busy, Modifier.fillMaxWidth()) {
        runTask("查询密码策略") {
            buildString {
                append("quality=").append(adminManager.getPasswordQuality())
                append("\nkeyguardDisabledFeatures=").append(adminManager.getKeyguardDisabledFeatures())
            }
        }
    }
    ActionButton("应用演示密码策略（6 位字母数字）", busy, Modifier.fillMaxWidth()) {
        runTask("应用密码策略") {
            describeResult(
                adminManager.applyPasswordPolicy(
                    DevicePasswordPolicy(
                        quality = PasswordQuality.ALPHANUMERIC,
                        minLength = 6,
                        minLetters = 1,
                        minNumeric = 1,
                        maxFailedAttemptsForWipe = 10,
                        maxTimeToLockMs = 60_000L
                    )
                )
            )
        }
    }
}

// ==================== Device Owner / Profile Owner ====================

@Composable
private fun DeviceOwnerTab(
    busy: Boolean,
    runTask: (String, suspend () -> String) -> Unit,
    ownerManager: DeviceOwnerManager,
    defaultPackage: String
) {
    var packageName by remember { mutableStateOf(defaultPackage) }
    Text(
        "Device Owner / Profile Owner 能力需要先通过 adb shell dpm set-device-owner 或企业配置流程激活（示例：adb shell dpm set-device-owner $defaultPackage/.PandaDeviceAdminReceiver）。",
        style = MaterialTheme.typography.bodySmall
    )
    OutlinedTextField(
        value = packageName,
        onValueChange = { packageName = it },
        label = { Text("目标包名") },
        modifier = Modifier.fillMaxWidth(),
        textStyle = TextStyle(fontFamily = FontFamily.Monospace)
    )
    ActionButton("查询 Owner 身份", busy, Modifier.fillMaxWidth()) {
        runTask("查询 Owner 身份") {
            buildString {
                append("deviceOwner=").append(ownerManager.isDeviceOwner())
                append("\nprofileOwner=").append(ownerManager.isProfileOwner())
            }
        }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        ActionButton("查询用户限制", busy, Modifier.weight(1f)) {
            runTask("查询用户限制") { describeResult(ownerManager.getUserRestrictions()) }
        }
        ActionButton("隐藏当前应用", busy, Modifier.weight(1f)) {
            runTask("隐藏当前应用") {
                describeResult(ownerManager.setApplicationHidden(defaultPackage, true))
            }
        }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        ActionButton("取消隐藏当前应用", busy, Modifier.weight(1f)) {
            runTask("取消隐藏当前应用") {
                describeResult(ownerManager.setApplicationHidden(defaultPackage, false))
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
        ActionButton("限制相机", busy, Modifier.weight(1f)) {
            runTask("添加相机用户限制") {
                describeResult(ownerManager.addUserRestriction(UserRestrictions.DISALLOW_CAMERA))
            }
        }
        ActionButton("解除相机限制", busy, Modifier.weight(1f)) {
            runTask("清除相机用户限制") {
                describeResult(ownerManager.clearUserRestriction(UserRestrictions.DISALLOW_CAMERA))
            }
        }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        ActionButton("权限策略 AUTO_GRANT", busy, Modifier.weight(1f)) {
            runTask("设置权限策略") {
                describeResult(ownerManager.setPermissionPolicy(PermissionPolicy.AUTO_GRANT))
            }
        }
        ActionButton("设置组织名称", busy, Modifier.weight(1f)) {
            runTask("设置组织名称") {
                describeResult(ownerManager.setOrganizationName("PandaUtils Demo"))
            }
        }
    }
    ActionButton("设置 LockTask 白名单为当前应用", busy, Modifier.fillMaxWidth()) {
        runTask("设置 LockTask 白名单") {
            describeResult(ownerManager.setLockTaskPackages(listOf(defaultPackage)))
        }
    }
}
