package cn.panda.utils.app

import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import cn.panda.utils.app.ui.theme.PandaUtilsTheme
import cn.panda.utils.library.Registry.ChangeListener
import cn.panda.utils.library.Registry.Registry
import cn.panda.utils.library.Registry.RegistryDateTime
import cn.panda.utils.library.Registry.RegistryEvent
import cn.panda.utils.library.Registry.RegistryExporter
import cn.panda.utils.library.Registry.RegistryImporter
import cn.panda.utils.library.Registry.RegistryManager
import cn.panda.utils.library.Registry.RegistryMulti
import cn.panda.utils.library.Registry.RegistryScanner
import cn.panda.utils.library.Registry.RegistrySettings
import cn.panda.utils.library.Registry.RegistryTimestamp
import cn.panda.utils.library.Registry.RegistryTuple
import cn.panda.utils.library.Registry.Schema
import cn.panda.utils.library.Registry.SchemaRegistry
import cn.panda.utils.library.Registry.Serializer
import cn.panda.utils.library.Registry.SnapshotManager
import cn.panda.utils.library.Registry.Transaction
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.LinkedHashSet

/** Registry 交互测试页：键值/类型、事务/Undo、TTL/关系、Schema/监听、导入导出/快照/指标。 */
class RegistryTestActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            PandaUtilsTheme { RegistryTestScreen() }
        }
    }
}

/** 供 SchemaRegistry / RegistryScanner 演示使用的 Schema 描述类。 */
@Schema("user.")
class DemoUserSchema {
    @field:Schema.Field(type = Serializer.INT, required = true, min = 0.0, max = 150.0)
    var age: Int = 18

    @field:Schema.Field(type = Serializer.STRING, allowed = ["admin", "user"])
    var role: String = "user"
}

private val registryTabs = listOf("开闭/设置", "键值/类型", "事务/Undo", "TTL/关系", "Schema/监听", "导出/快照/指标")

private class RegistryTestSession {
    var registry: Registry? = null
    var manager: RegistryManager? = null
    var transaction: Transaction? = null
    var listener: ChangeListener? = null
    var lastExport: String = ""
    var lastId: Long = -1L
    var currentPath: String = ""
    var currentSettings: RegistrySettings? = null
    val eventLock = Any()
    val eventBuffer = StringBuilder()

    fun appendEvent(line: String) {
        synchronized(eventLock) {
            if (eventBuffer.isNotEmpty()) eventBuffer.append('\n')
            eventBuffer.append(line)
            if (eventBuffer.length > 12_000) eventBuffer.delete(0, eventBuffer.length - 12_000)
        }
    }

    fun clearEvents() {
        synchronized(eventLock) { eventBuffer.setLength(0) }
    }

    fun eventText(): String = synchronized(eventLock) { eventBuffer.toString() }
}

private fun RegistryTestSession.requireRegistry(): Registry =
    registry ?: error("请先到“开闭/设置”打开 Registry")

private fun RegistryTestSession.requireManager(): RegistryManager =
    manager ?: error("请先到“开闭/设置”打开 RegistryManager")

private fun describeValue(value: Any?): String = when (value) {
    null -> "null"
    is ByteArray -> "ByteArray(${value.size} B) hex=${value.joinToString("") { "%02x".format(it) }}"
    is RegistryDateTime -> "RegistryDateTime(epoch=${value.epochMillis}, iso=${value.iso8601})"
    is RegistryTimestamp -> "RegistryTimestamp(epoch=${value.epochMillis}, iso=${value.toDateTime().iso8601})"
    is RegistryTuple -> "RegistryTuple(${value.asList()})"
    is RegistryMulti -> "RegistryMulti(${value.asList()})"
    else -> value.toString()
}

private fun describeType(value: Any?): String {
    if (value == null) return "null"
    return runCatching { Serializer.getTypeName(Serializer.getTypeId(value)) }
        .getOrElse { value.javaClass.simpleName }
}

private fun parseBytes(raw: String): ByteArray {
    if (raw.startsWith("hex:", ignoreCase = true)) {
        val hex = raw.substring(4).replace(" ", "")
        require(hex.length % 2 == 0) { "hex 长度必须为偶数" }
        return ByteArray(hex.length / 2) { index ->
            hex.substring(index * 2, index * 2 + 2).toInt(16).toByte()
        }
    }
    return raw.toByteArray(Charsets.UTF_8)
}

private fun splitParts(raw: String): List<String> =
    if (raw.isBlank()) emptyList() else raw.split(',').map { it.trim() }

private fun parseTypedValue(type: String, raw: String): Any = when (type) {
    "String" -> raw
    "Int" -> raw.trim().toInt()
    "Long" -> raw.trim().toLong()
    "Float" -> raw.trim().toFloat()
    "Double" -> raw.trim().toDouble()
    "Bool" -> when (raw.trim().lowercase()) {
        "true", "1", "yes" -> true
        "false", "0", "no" -> false
        else -> error("Bool 只接受 true/false/1/0")
    }
    "Bytes" -> parseBytes(raw)
    "List" -> splitParts(raw)
    "Set" -> LinkedHashSet(splitParts(raw))
    "Map" -> raw.split(',').map { it.trim() }.filter { it.isNotEmpty() }.associate { part ->
        val index = part.indexOf('=')
        require(index > 0) { "Map 格式：k1=v1,k2=v2" }
        part.substring(0, index).trim() to part.substring(index + 1).trim()
    }
    "Tuple" -> RegistryTuple.of(*splitParts(raw).toTypedArray())
    "Multi" -> RegistryMulti.of(*splitParts(raw).toTypedArray())
    "DateTime" -> raw.trim().toLongOrNull()?.let { RegistryDateTime.ofEpochMillis(it) }
        ?: RegistryDateTime.ofIso8601(raw.trim())
    "Timestamp" -> raw.trim().toLongOrNull()?.let { RegistryTimestamp.of(it) } ?: RegistryTimestamp.now()
    else -> error("未知类型：$type")
}

private fun typeIdFor(type: String): Int = when (type) {
    "String" -> Serializer.STRING
    "Int" -> Serializer.INT
    "Long" -> Serializer.INT
    "Float", "Double" -> Serializer.FLOAT
    "Bool" -> Serializer.BOOL
    "Bytes" -> Serializer.BYTES
    "List" -> Serializer.LIST
    "Set" -> Serializer.SET
    "Map" -> Serializer.DICT
    "Tuple" -> Serializer.TUPLE
    "Multi" -> Serializer.MULTI
    "DateTime" -> Serializer.DATETIME
    "Timestamp" -> Serializer.TIMESTAMP
    else -> error("未知类型：$type")
}

private fun writeTyped(registry: Registry, type: String, key: String, raw: String): String {
    val value = parseTypedValue(type, raw)
    when (type) {
        "String" -> registry.setString(key, value as String)
        "Int" -> registry.setInt(key, value as Int)
        "Long" -> registry.setLong(key, value as Long)
        "Float" -> registry.setFloat(key, value as Float)
        "Double" -> registry.setDouble(key, value as Double)
        "Bool" -> registry.setBoolean(key, value as Boolean)
        "Bytes" -> registry.setBytes(key, value as ByteArray)
        "List" -> registry.setList(key, value as List<*>)
        "Set" -> registry.setSet(key, value as Set<*>)
        "Map" -> registry.setMap(key, value as Map<*, *>)
        "Tuple" -> registry.setTuple(key, *((value as RegistryTuple).asList().toTypedArray()))
        "Multi" -> registry.setMulti(key, (value as RegistryMulti).asList())
        "DateTime", "Timestamp" -> registry.set(key, value)
        else -> error("未知类型：$type")
    }
    val stored = registry.get(key)
    return "已写入 ${typeIdFor(type)}(type=${describeType(stored)}) key=$key\nvalue=${describeValue(stored)}"
}

@Composable
private fun RegistryTestScreen() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val session = remember { RegistryTestSession() }
    var tab by remember { mutableStateOf(0) }
    var busy by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("就绪") }
    var result by remember { mutableStateOf("") }
    var eventText by remember { mutableStateOf("") }
    val defaultFile = remember {
        File(context.filesDir, "registry-test/test.regbin").absolutePath
    }
    var path by remember { mutableStateOf(defaultFile) }

    DisposableEffect(Unit) {
        onDispose {
            runCatching { session.transaction?.close() }
            runCatching { session.manager?.close() }
            runCatching { session.registry?.close() }
        }
    }

    val runTask: (String, suspend () -> String) -> Unit = { label, block ->
        if (!busy) {
            busy = true
            status = "$label：执行中..."
            scope.launch {
                try {
                    result = withContext(Dispatchers.IO) { block() }
                    status = "$label：完成"
                } catch (e: Throwable) {
                    result = formatThrowable(e)
                    status = "$label：失败"
                } finally {
                    busy = false
                }
            }
        }
    }

    TestScaffold(
        title = "Registry 存储测试",
        tabs = registryTabs,
        selectedTab = tab,
        onTabSelected = { if (!busy && tab != it) { tab = it; status = "就绪"; result = "" } }
    ) {
        StatusPanel(
            status = status,
            resultText = result,
            busy = busy,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
        )
        ScrollableContent {
            when (tab) {
                0 -> RegistryOpenSettingsTab(context, session, path, { path = it }, runTask)
                1 -> RegistryKeyValueTab(session, runTask)
                2 -> RegistryTransactionTab(session, runTask)
                3 -> RegistryTtlRelationTab(session, runTask)
                4 -> RegistrySchemaListenerTab(
                    session = session,
                    runTask = runTask,
                    eventText = eventText,
                    onEventChanged = { eventText = it },
                    scope = scope
                )
                5 -> RegistryExportSnapshotTab(context, session, runTask)
            }
        }
    }
}

@Composable
private fun RegistryOpenSettingsTab(
    context: android.content.Context,
    session: RegistryTestSession,
    path: String,
    setPath: (String) -> Unit,
    runTask: (String, suspend () -> String) -> Unit
) {
    var undoEnabled by remember { mutableStateOf(true) }
    var maxUndoDepth by remember { mutableStateOf("100") }
    var autoCompact by remember { mutableStateOf(true) }
    var compactThreshold by remember { mutableStateOf("0.5") }
    var walMaxEntries by remember { mutableStateOf("128") }
    var compressThreshold by remember { mutableStateOf("64") }
    var maxRefDepth by remember { mutableStateOf("32") }
    var flushIntervalMs by remember { mutableStateOf("5000") }
    var flushDirtyThreshold by remember { mutableStateOf("64") }
    var redoLogEnabled by remember { mutableStateOf(true) }
    var redoCompactThreshold by remember { mutableStateOf("256") }
    var ttlCleanupEnabled by remember { mutableStateOf(true) }
    var upgradeLegacy by remember { mutableStateOf(true) }
    var keepLegacyBackup by remember { mutableStateOf(true) }
    var encryptionKeyHex by remember { mutableStateOf("") }
    var schemaMode by remember { mutableStateOf(SchemaRegistry.Mode.OFF) }
    var confirmClose by remember { mutableStateOf(false) }

    var managerDir by remember {
        mutableStateOf(File(context.filesDir, "registry-manager-test").absolutePath)
    }
    var managerClass by remember { mutableStateOf("UserConfig") }
    var managerKey by remember { mutableStateOf("UserConfig.name") }
    var managerValue by remember { mutableStateOf("panda") }

    fun buildSettings(): RegistrySettings {
        var settings = RegistrySettings.defaults()
            .setUndoEnabled(undoEnabled)
            .setMaxUndoDepth(maxUndoDepth.trim().toInt())
            .setAutoCompact(autoCompact)
            .setCompactThreshold(compactThreshold.trim().toFloat())
            .setWalMaxEntries(walMaxEntries.trim().toInt())
            .setCompressThreshold(compressThreshold.trim().toInt())
            .setMaxRefDepth(maxRefDepth.trim().toInt())
            .setFlushIntervalMs(flushIntervalMs.trim().toLong())
            .setFlushDirtyThreshold(flushDirtyThreshold.trim().toInt())
            .setRedoLogEnabled(redoLogEnabled)
            .setRedoCompactThreshold(redoCompactThreshold.trim().toInt())
            .setTtlCleanupEnabled(ttlCleanupEnabled)
            .setUpgradeLegacyOnOpen(upgradeLegacy)
            .setKeepLegacyBackup(keepLegacyBackup)
            .setSchemaMode(schemaMode)
        if (encryptionKeyHex.isNotBlank()) {
            val bytes = parseBytes(if (encryptionKeyHex.startsWith("hex:", true)) encryptionKeyHex else "hex:$encryptionKeyHex")
            require(bytes.isNotEmpty()) { "加密密钥不能为空" }
            settings = settings.setEncryptionKey(bytes)
        }
        return settings
    }

    ConfirmDialog(
        visible = confirmClose,
        title = "关闭 Registry",
        message = "close() 会先同步保存再停止后台线程，关闭后的读写都会抛出异常。",
        onConfirm = {
            confirmClose = false
            runTask("关闭 Registry") {
                val reg = session.requireRegistry()
                reg.close()
                "isClosed=${reg.isClosed}\nisRecoveredFromBackup=${reg.isRecoveredFromBackup}"
            }
        },
        onDismiss = { confirmClose = false }
    )

    SectionCard("Registry.open 参数") {
        LabeledField(path, setPath, "regbin 文件绝对路径")
        LabeledField(maxUndoDepth, { maxUndoDepth = it }, "maxUndoDepth")
        LabeledField(compactThreshold, { compactThreshold = it }, "compactThreshold (0~1)")
        LabeledField(walMaxEntries, { walMaxEntries = it }, "walMaxEntries")
        LabeledField(compressThreshold, { compressThreshold = it }, "compressThreshold (字节)")
        LabeledField(maxRefDepth, { maxRefDepth = it }, "maxRefDepth")
        LabeledField(flushIntervalMs, { flushIntervalMs = it }, "flushIntervalMs (<=0 关闭)")
        LabeledField(flushDirtyThreshold, { flushDirtyThreshold = it }, "flushDirtyThreshold")
        LabeledField(redoCompactThreshold, { redoCompactThreshold = it }, "redoCompactThreshold")
        LabeledField(encryptionKeyHex, { encryptionKeyHex = it }, "encryptionKey Hex（留空不启用）")
        LabeledField(undoEnabled.toString(), { undoEnabled = it.equals("true", true) }, "undoEnabled (true/false)")
        LabeledField(autoCompact.toString(), { autoCompact = it.equals("true", true) }, "autoCompact (true/false)")
        LabeledField(redoLogEnabled.toString(), { redoLogEnabled = it.equals("true", true) }, "redoLogEnabled (true/false)")
        LabeledField(ttlCleanupEnabled.toString(), { ttlCleanupEnabled = it.equals("true", true) }, "ttlCleanupEnabled (true/false)")
        LabeledField(upgradeLegacy.toString(), { upgradeLegacy = it.equals("true", true) }, "upgradeLegacyOnOpen (true/false)")
        LabeledField(keepLegacyBackup.toString(), { keepLegacyBackup = it.equals("true", true) }, "keepLegacyBackup (true/false)")
        Text("schemaMode：${schemaMode.name}", style = MaterialTheme.typography.bodySmall)
        ActionRow {
            SchemaRegistry.Mode.values().forEach { mode ->
                SecondaryButton(mode.name, { schemaMode = mode }, enabled = mode != schemaMode)
            }
        }
        ActionRow {
            ActionButton("打开/重新打开", {
                runTask("打开 Registry") {
                    val file = File(path)
                    file.parentFile?.mkdirs()
                    val old = session.registry
                    if (old != null && !old.isClosed) old.close()
                    session.transaction = null
                    val settings = buildSettings()
                    val reg = Registry.open(context, Uri.fromFile(file), settings)
                    session.registry = reg
                    session.currentPath = file.absolutePath
                    session.currentSettings = settings
                    "已打开：${file.absolutePath}\nname=${reg.registryName} storageVersion=${reg.storageVersion}\nsettings=$settings"
                }
            })
            SecondaryButton("查询状态", {
                runTask("查询 Registry 状态") {
                    val reg = session.requireRegistry()
                    buildString {
                        appendLine("registryName=${reg.registryName}")
                        appendLine("closed=${reg.isClosed} dirty=${reg.isDirty} storageVersion=${reg.storageVersion}")
                        appendLine("recoveredFromBackup=${reg.isRecoveredFromBackup} migratedFromVersion=${reg.migratedFromVersion}")
                        appendLine("migrationReport=${reg.migrationReport}")
                        appendLine("undoCount=${reg.undoCount} redoCount=${reg.redoCount}")
                        appendLine("ttlCount=${reg.ttlCount} changeListenerCount=${reg.changeListenerCount}")
                        appendLine("schemaMode=${reg.schemaMode} schema=${reg.schemaRegistry}")
                        appendLine("metrics=${reg.metrics}")
                        append("settings=${reg.settings}")
                    }
                }
            })
        }
        ActionRow {
            SecondaryButton("save 同步保存", {
                runTask("save") {
                    val reg = session.requireRegistry()
                    reg.save()
                    "save() 完成，dirty=${reg.isDirty}"
                }
            })
            SecondaryButton("saveAsync 异步保存", {
                runTask("saveAsync") {
                    val reg = session.requireRegistry()
                    reg.saveAsync()
                    "saveAsync() 已提交"
                }
            })
            SecondaryButton("compact", {
                runTask("compact") {
                    val reg = session.requireRegistry()
                    val before = reg.metrics
                    reg.compact()
                    "compact() 完成\nbefore=$before\nafter=${reg.metrics}"
                }
            })
            SecondaryButton("关闭 registry", { confirmClose = true })
        }
    }

    SectionCard("RegistryManager（多 Registry 目录）") {
        LabeledField(managerDir, { managerDir = it }, "目录绝对路径")
        LabeledField(managerClass, { managerClass = it }, "className")
        LabeledField(managerKey, { managerKey = it }, "key（ClassName.name / ClassName#id）")
        LabeledField(managerValue, { managerValue = it }, "name 写入值")
        ActionRow {
            ActionButton("open 管理器", {
                runTask("打开 RegistryManager") {
                    val dir = File(managerDir)
                    dir.mkdirs()
                    session.manager?.close()
                    val manager = RegistryManager.open(context, Uri.fromFile(dir), RegistrySettings.defaults())
                    session.manager = manager
                    "RegistryManager 已打开：${dir.absolutePath}"
                }
            })
            SecondaryButton("listRegistries", {
                runTask("listRegistries") {
                    val mgr = session.requireManager()
                    "registries=${mgr.listRegistries()}"
                }
            })
        }
        ActionRow {
            SecondaryButton("create", {
                runTask("manager.create") {
                    val mgr = session.requireManager()
                    mgr.create(managerClass)
                    "create(${managerClass}) 完成，registries=${mgr.listRegistries()}"
                }
            })
            SecondaryButton("add", {
                runTask("manager.add") {
                    val mgr = session.requireManager()
                    val id = mgr.add(managerClass, managerValueKey(managerKey), managerValue)
                    "add(${managerClass}, ${managerValueKey(managerKey)}, $managerValue) -> id=$id"
                }
            })
            SecondaryButton("set", {
                runTask("manager.set") {
                    val mgr = session.requireManager()
                    mgr.set(managerKey, parseLooseValue(managerValue))
                    "set 完成，exists=${mgr.exists(managerKey)} value=${mgr.get(managerKey)}"
                }
            })
        }
        ActionRow {
            SecondaryButton("get", {
                runTask("manager.get") {
                    val mgr = session.requireManager()
                    "get(${managerKey}) = ${mgr.get(managerKey)}"
                }
            })
            SecondaryButton("exists", {
                runTask("manager.exists") {
                    val mgr = session.requireManager()
                    "exists(${managerKey}) = ${mgr.exists(managerKey)}"
                }
            })
            SecondaryButton("getChildren", {
                runTask("manager.getChildren") {
                    val mgr = session.requireManager()
                    "children(${managerKey}) = ${mgr.getChildren(managerKey)}\nhasChildren=${mgr.hasChildren(managerKey)}"
                }
            })
            SecondaryButton("delete", {
                runTask("manager.delete") {
                    val mgr = session.requireManager()
                    mgr.delete(managerKey)
                    "delete(${managerKey}) 完成，exists=${mgr.exists(managerKey)}"
                }
            })
        }
        ActionRow {
            SecondaryButton("undo", { runTask("manager.undo") { session.requireManager().undo(); "undo 完成" } })
            SecondaryButton("redo", { runTask("manager.redo") { session.requireManager().redo(); "redo 完成" } })
            SecondaryButton("save", { runTask("manager.save") { session.requireManager().save(); "save 完成" } })
            SecondaryButton("关闭管理器", {
                runTask("关闭 RegistryManager") {
                    session.requireManager().close()
                    session.manager = null
                    "RegistryManager 已关闭"
                }
            })
        }
    }
}

private fun managerValueKey(key: String): String =
    if (key.contains('.')) key.substringAfter('.') else key

private fun parseLooseValue(raw: String): Any {
    raw.trim().toIntOrNull()?.let { return it }
    raw.trim().toLongOrNull()?.let { return it }
    raw.trim().toDoubleOrNull()?.let { return it }
    if (raw.equals("true", true)) return true
    if (raw.equals("false", true)) return false
    return raw
}

@Composable
private fun RegistryKeyValueTab(
    session: RegistryTestSession,
    runTask: (String, suspend () -> String) -> Unit
) {
    val typeOptions = listOf(
        "String", "Int", "Long", "Float", "Double", "Bool", "Bytes",
        "List", "Set", "Map", "Tuple", "Multi", "DateTime", "Timestamp"
    )
    var key by remember { mutableStateOf("demo.user.name") }
    var type by remember { mutableStateOf("String") }
    var rawValue by remember { mutableStateOf("panda") }
    var prefix by remember { mutableStateOf("demo.") }
    var className by remember { mutableStateOf("User") }
    var name by remember { mutableStateOf("alice") }
    var idText by remember { mutableStateOf("1") }
    var retypeTarget by remember { mutableStateOf("Int") }
    var retypeDefault by remember { mutableStateOf("0") }

    SectionCard("类型写入 / 读取") {
        LabeledField(key, { key = it }, "key")
        Text("类型：$type", style = MaterialTheme.typography.bodySmall)
        typeOptions.chunked(4).forEach { rowOptions ->
            ActionRow {
                rowOptions.forEach { option ->
                    SecondaryButton(option, { type = option; rawValue = defaultRawValue(option) }, enabled = option != type)
                }
            }
        }
        LabeledField(rawValue, { rawValue = it }, "value（Bytes 支持 hex:...；Map 用 k=v,k2=v2；List/Tuple/Multi 用逗号分隔）", singleLine = false)
        ActionRow {
            ActionButton("按类型写入", {
                runTask("按类型写入") {
                    val reg = session.requireRegistry()
                    val msg = writeTyped(reg, type, key, rawValue)
                    reg.save()
                    msg
                }
            })
            SecondaryButton("通用 set", {
                runTask("通用 set") {
                    val reg = session.requireRegistry()
                    val value = parseTypedValue(type, rawValue)
                    reg.set(key, value)
                    "set 完成：type=${describeType(reg.get(key))} value=${describeValue(reg.get(key))}"
                }
            })
            SecondaryButton("读取 get", {
                runTask("读取 get") {
                    val reg = session.requireRegistry()
                    val value = reg.get(key)
                    "exists=${reg.exists(key)}\ntype=${describeType(value)}\nvalue=${describeValue(value)}"
                }
            })
        }
        ActionRow {
            SecondaryButton("类型安全读取", {
                runTask("类型安全读取") {
                    val reg = session.requireRegistry()
                    when (type) {
                        "String" -> "getString=${reg.getString(key)}"
                        "Int" -> "getInt=${reg.getInt(key)}"
                        "Long" -> "get(getLong? 无专用方法，值=${reg.get(key)})"
                        "Float" -> "getFloat=${reg.getFloat(key)}"
                        "Double" -> "getDouble(无专用方法，值=${reg.get(key)})"
                        "Bool" -> "getBoolean=${reg.getBoolean(key)}"
                        "Bytes" -> "getBytes=${reg.getBytes(key)?.let { describeValue(it) }}"
                        "List" -> "getList=${reg.getList(key)}"
                        "Set" -> "getSet=${reg.getSet(key)}"
                        "Map" -> "getMap=${reg.getMap(key)}"
                        else -> "type=${describeType(reg.get(key))} value=${describeValue(reg.get(key))}"
                    }
                }
            })
            SecondaryButton("exists", {
                runTask("exists") {
                    "exists($key)=${session.requireRegistry().exists(key)}"
                }
            })
            SecondaryButton("delete", {
                runTask("delete") {
                    val reg = session.requireRegistry()
                    reg.delete(key)
                    "delete($key) 完成，exists=${reg.exists(key)}"
                }
            })
        }
    }

    SectionCard("list / getChildren / 层级 key") {
        LabeledField(prefix, { prefix = it }, "prefix / parentKey")
        ActionRow {
            SecondaryButton("list()", {
                runTask("list") {
                    "keys=${session.requireRegistry().list()}"
                }
            })
            SecondaryButton("getChildren", {
                runTask("getChildren") {
                    val reg = session.requireRegistry()
                    "getChildren($prefix)=${reg.getChildren(prefix)}\nhasChildren=${reg.hasChildren(prefix)}"
                }
            })
        }
    }

    SectionCard("自增 ID 表（add / create / by id）") {
        LabeledField(className, { className = it }, "className")
        LabeledField(name, { name = it }, "name")
        LabeledField(idText, { idText = it }, "id")
        ActionRow {
            SecondaryButton("create(className)", {
                runTask("create") {
                    val reg = session.requireRegistry()
                    reg.create(className)
                    "create($className) 完成，list=${reg.list()}"
                }
            })
            ActionButton("add(className,name,value)", {
                runTask("add") {
                    val reg = session.requireRegistry()
                    val value = parseTypedValue(type, rawValue)
                    val id = reg.add(className, name, value)
                    session.lastId = id
                    "add 返回 id=$id（key=$className.$name，type=${describeType(value)}）"
                }
            })
        }
        ActionRow {
            SecondaryButton("get_by_id", {
                runTask("get_by_id") {
                    val reg = session.requireRegistry()
                    val id = idText.trim().toLong()
                    "get_by_id($id)=${describeValue(reg.get_by_id(id))}"
                }
            })
            SecondaryButton("exists_by_id", {
                runTask("exists_by_id") {
                    val reg = session.requireRegistry()
                    val id = idText.trim().toLong()
                    "exists_by_id($id, $className)=${reg.exists_by_id(id, className)}"
                }
            })
            SecondaryButton("delete_by_id", {
                runTask("delete_by_id") {
                    val reg = session.requireRegistry()
                    val id = idText.trim().toLong()
                    reg.delete_by_id(id, className)
                    "delete_by_id($id, $className) 完成，exists_by_id=${reg.exists_by_id(id, className)}"
                }
            })
        }
    }

    SectionCard("retype 类型转换") {
        LabeledField(retypeTarget, { retypeTarget = it }, "retype 目标类型（如 Int/String/Bool）")
        LabeledField(retypeDefault, { retypeDefault = it }, "默认值（留空调用 retype(key,newTypeId)）")
        ActionRow {
            ActionButton("retype", {
                runTask("retype") {
                    val reg = session.requireRegistry()
                    val targetId = typeIdFor(retypeTarget)
                    if (retypeDefault.isBlank()) {
                        reg.retype(key, targetId)
                        "retype($key, ${retypeTarget}) 完成，value=${describeValue(reg.get(key))}"
                    } else {
                        val defaultValue = parseTypedValue(retypeTarget, retypeDefault)
                        reg.retype(key, targetId, defaultValue)
                        "retype($key, ${retypeTarget}, $defaultValue) 完成，value=${describeValue(reg.get(key))}"
                    }
                }
            })
        }
    }
}

private fun defaultRawValue(type: String): String = when (type) {
    "String" -> "hello panda"
    "Int" -> "42"
    "Long" -> "1234567890123"
    "Float" -> "3.14"
    "Double" -> "2.718281828"
    "Bool" -> "true"
    "Bytes" -> "hex:00ff10ab"
    "List" -> "a,b,c"
    "Set" -> "x,y,x"
    "Map" -> "name=panda,age=3"
    "Tuple" -> "1,hello,true"
    "Multi" -> "a,a,b"
    "DateTime" -> "2027-01-01T00:00:00.000Z"
    "Timestamp" -> "1767225600000"
    else -> ""
}

@Composable
private fun RegistryTransactionTab(
    session: RegistryTestSession,
    runTask: (String, suspend () -> String) -> Unit
) {
    var key by remember { mutableStateOf("tx.balance") }
    var value by remember { mutableStateOf("100") }
    var className by remember { mutableStateOf("Order") }
    var name by remember { mutableStateOf("o1") }

    SectionCard("事务（Transaction）") {
        LabeledField(key, { key = it }, "事务操作 key")
        LabeledField(value, { value = it }, "事务操作值（自动 int/long/double/true/false，其余字符串）")
        LabeledField(className, { className = it }, "add className")
        LabeledField(name, { name = it }, "add name")
        ActionRow {
            ActionButton("beginTransaction", {
                runTask("beginTransaction") {
                    val reg = session.requireRegistry()
                    runCatching { session.transaction?.close() }
                    val tx = reg.beginTransaction()
                    session.transaction = tx
                    "txId=${tx.txId} active=${tx.isActive} beginVersion=${tx.beginVersion}"
                }
            })
            SecondaryButton("tx.set", {
                runTask("tx.set") {
                    val tx = session.transaction ?: error("当前没有事务")
                    tx.set(key, parseLooseValue(value))
                    "ops=${describeTx(tx)}"
                }
            })
            SecondaryButton("tx.delete", {
                runTask("tx.delete") {
                    val tx = session.transaction ?: error("当前没有事务")
                    tx.delete(key)
                    "ops=${describeTx(tx)}"
                }
            })
            SecondaryButton("tx.add", {
                runTask("tx.add") {
                    val tx = session.transaction ?: error("当前没有事务")
                    tx.add(className, name, parseLooseValue(value))
                    "ops=${describeTx(tx)}"
                }
            })
        }
        ActionRow {
            ActionButton("commit", {
                runTask("tx.commit") {
                    val reg = session.requireRegistry()
                    val tx = session.transaction ?: error("当前没有事务")
                    val info = describeTx(tx)
                    tx.commit()
                    session.transaction = null
                    "$info\ncommit 完成，committed value=${describeValue(reg.get(key))}"
                }
            })
            SecondaryButton("rollback", {
                runTask("tx.rollback") {
                    val tx = session.transaction ?: error("当前没有事务")
                    val info = describeTx(tx)
                    tx.rollback()
                    session.transaction = null
                    "$info\nrollback 完成，active=${tx.isActive}"
                }
            })
            SecondaryButton("tx.close", {
                runTask("tx.close") {
                    val tx = session.transaction ?: error("当前没有事务")
                    tx.close()
                    session.transaction = null
                    "close 完成（未提交则回滚），active=${tx.isActive}"
                }
            })
            SecondaryButton("事务状态", {
                runTask("事务状态") {
                    val reg = session.requireRegistry()
                    val tx = session.transaction
                    val txInfo = if (tx == null) "未开启事务" else describeTx(tx)
                    "$txInfo\nundoCount=${reg.undoCount} redoCount=${reg.redoCount}\n当前值=${describeValue(reg.get(key))}"
                }
            })
        }
    }

    SectionCard("Undo / Redo") {
        ActionRow {
            ActionButton("写入一个递增 key", {
                runTask("写入 undo 测试 key") {
                    val reg = session.requireRegistry()
                    val next = (System.currentTimeMillis() % 100000).toInt()
                    reg.set(key, next)
                    "set($key, $next) 完成，undoCount=${reg.undoCount} redoCount=${reg.redoCount}"
                }
            })
            SecondaryButton("undo", {
                runTask("undo") {
                    val reg = session.requireRegistry()
                    reg.undo()
                    "undo 完成，当前值=${describeValue(reg.get(key))}，undoCount=${reg.undoCount} redoCount=${reg.redoCount}"
                }
            })
            SecondaryButton("redo", {
                runTask("redo") {
                    val reg = session.requireRegistry()
                    reg.redo()
                    "redo 完成，当前值=${describeValue(reg.get(key))}，undoCount=${reg.undoCount} redoCount=${reg.redoCount}"
                }
            })
        }
        Text(
            "undo/redo 无历史时是 no-op；undoEnabled 与 maxUndoDepth 在打开 Registry 时配置。",
            style = MaterialTheme.typography.bodySmall
        )
    }
}

private fun describeTx(tx: Transaction): String {
    val ops = tx.operations.joinToString(", ") { op ->
        when (op.type) {
            Transaction.OP_SET -> "SET(${op.key}=${describeValue(op.value)})"
            Transaction.OP_DELETE -> "DELETE(${op.key})"
            Transaction.OP_ADD -> "ADD(${op.key}=${describeValue(op.value)})"
            else -> "OP(${op.type}, ${op.key})"
        }
    }
    return "txId=${tx.txId} active=${tx.isActive} touched=${tx.touchedKeys}\nops=[$ops]"
}

@Composable
private fun RegistryTtlRelationTab(
    session: RegistryTestSession,
    runTask: (String, suspend () -> String) -> Unit
) {
    var key by remember { mutableStateOf("demo.ttl") }
    var value by remember { mutableStateOf("v") }
    var ttlMs by remember { mutableStateOf("3000") }
    var source by remember { mutableStateOf("rel.a") }
    var target by remember { mutableStateOf("rel.b") }

    SectionCard("TTL") {
        LabeledField(key, { key = it }, "key")
        LabeledField(value, { value = it }, "写入值（设置 TTL 前先写入）")
        LabeledField(ttlMs, { ttlMs = it }, "TTL 毫秒")
        ActionRow {
            SecondaryButton("写入 key", {
                runTask("写入 TTL 测试 key") {
                    session.requireRegistry().set(key, value)
                    "set($key, $value) 完成"
                }
            })
            ActionButton("setTtl", {
                runTask("setTtl") {
                    val reg = session.requireRegistry()
                    reg.setTtl(key, ttlMs.trim().toLong())
                    "setTtl($key, $ttlMs) 完成；remaining=${reg.getTtl(key)} expireAt=${reg.getTtlExpireAt(key)}"
                }
            })
            SecondaryButton("查询 TTL", {
                runTask("查询 TTL") {
                    val reg = session.requireRegistry()
                    "hasTtl=${reg.hasTtl(key)} remaining=${reg.getTtl(key)} expireAt=${reg.getTtlExpireAt(key)} ttlCount=${reg.getTtlCount()}"
                }
            })
        }
        ActionRow {
            SecondaryButton("clearTtl", {
                runTask("clearTtl") {
                    val reg = session.requireRegistry()
                    "clearTtl=${reg.clearTtl(key)} hasTtl=${reg.hasTtl(key)}"
                }
            })
            SecondaryButton("purgeExpiredTtl", {
                runTask("purgeExpiredTtl") {
                    val reg = session.requireRegistry()
                    val removed = reg.purgeExpiredTtl()
                    "purgeExpiredTtl 删除 $removed 条；ttlCount=${reg.getTtlCount()} exists($key)=${reg.exists(key)}"
                }
            })
            SecondaryButton("查看 key 是否还在", {
                runTask("exists") {
                    val reg = session.requireRegistry()
                    "exists($key)=${reg.exists(key)} value=${describeValue(reg.get(key))}"
                }
            })
        }
    }

    SectionCard("关系（Registry + RelationManager）") {
        LabeledField(source, { source = it }, "source key")
        LabeledField(target, { target = it }, "target key")
        ActionRow {
            ActionButton("link", {
                runTask("link") {
                    val reg = session.requireRegistry()
                    reg.set(source, source)
                    reg.set(target, target)
                    reg.link(source, target)
                    "link($source -> $target) 完成，getRefTarget=${reg.relations.getRefTarget(source)}"
                }
            })
            SecondaryButton("associate", {
                runTask("associate") {
                    val reg = session.requireRegistry()
                    reg.set(source, source)
                    reg.set(target, target)
                    reg.associate(source, target)
                    "associate($source -> $target) 完成，isOneway=${reg.relations.isOneway(source)}"
                }
            })
            SecondaryButton("mutual", {
                runTask("mutual") {
                    val reg = session.requireRegistry()
                    reg.set(source, source)
                    reg.set(target, target)
                    reg.mutual(source, target)
                    "mutual($source <-> $target) 完成，partners=${reg.relations.getMutualPartners(source)}"
                }
            })
        }
        ActionRow {
            SecondaryButton("dissociate(source)", {
                runTask("dissociate") {
                    val reg = session.requireRegistry()
                    reg.dissociate(source)
                    "dissociate($source) 完成"
                }
            })
            SecondaryButton("dissociateRef(source)", {
                runTask("dissociateRef") {
                    val reg = session.requireRegistry()
                    reg.dissociateRef(source)
                    "dissociateRef($source) 完成"
                }
            })
            SecondaryButton("dissociateRef(s,t)", {
                runTask("dissociateRef(s,t)") {
                    val reg = session.requireRegistry()
                    reg.dissociateRef(source, target)
                    "dissociateRef($source, $target) 完成"
                }
            })
        }
        ActionRow {
            SecondaryButton("dissociateOneway(s)", {
                runTask("dissociateOneway") {
                    val reg = session.requireRegistry()
                    reg.dissociateOneway(source)
                    "dissociateOneway($source) 完成"
                }
            })
            SecondaryButton("dissociateOneway(s,t)", {
                runTask("dissociateOneway(s,t)") {
                    val reg = session.requireRegistry()
                    reg.dissociateOneway(source, target)
                    "dissociateOneway($source, $target) 完成"
                }
            })
            SecondaryButton("dissociateMutual(s,t)", {
                runTask("dissociateMutual") {
                    val reg = session.requireRegistry()
                    reg.dissociateMutual(source, target)
                    "dissociateMutual($source, $target) 完成"
                }
            })
        }
        ActionRow {
            SecondaryButton("查询 source 关系", {
                runTask("查询关系") {
                    val reg = session.requireRegistry()
                    val rel = reg.relations
                    buildString {
                        appendLine("isRef=${rel.isRef(source)} refTarget=${rel.getRefTarget(source)}")
                        appendLine("isOneway=${rel.isOneway(source)} onewaySource=${rel.getOnewaySource(target)}")
                        appendLine("isMutual=${rel.isMutual(source)} partners=${rel.getMutualPartners(source)}")
                        appendLine("incomingOneway($target)=${rel.getIncomingOneway(target)}")
                        appendLine("refIndex=${rel.getRefIndex()}")
                        appendLine("onewayIndex=${rel.getOnewayIndex()}")
                        appendLine("mutualIndex=${rel.getMutualIndex()}")
                        append("allRelations=${rel.getAllRelations()}")
                    }
                }
            })
            SecondaryButton("removeAllFor(source)", {
                runTask("removeAllFor") {
                    val rel = session.requireRegistry().relations
                    rel.removeAllFor(source)
                    "removeAllFor($source) 完成，allRelations=${rel.getAllRelations()}"
                }
            })
        }
    }
}

@Composable
private fun RegistrySchemaListenerTab(
    session: RegistryTestSession,
    runTask: (String, suspend () -> String) -> Unit,
    eventText: String,
    onEventChanged: (String) -> Unit,
    scope: kotlinx.coroutines.CoroutineScope
) {
    var mode by remember { mutableStateOf(SchemaRegistry.Mode.LENIENT) }
    var key by remember { mutableStateOf("user.age") }
    var value by remember { mutableStateOf("30") }
    var prefix by remember { mutableStateOf("user.") }

    SectionCard("Schema 校验") {
        Text("内置 Schema：user.age 必填 INT 且范围 [0,150]；user.role 允许 admin/user。", style = MaterialTheme.typography.bodySmall)
        Text("当前选择：${mode.name}", style = MaterialTheme.typography.bodySmall)
        ActionRow {
            SchemaRegistry.Mode.values().forEach { item ->
                SecondaryButton(item.name, { mode = item }, enabled = item != mode)
            }
        }
        ActionRow {
            ActionButton("注册内置 Schema 并应用", {
                runTask("注册 Schema") {
                    val reg = session.requireRegistry()
                    val schema = SchemaRegistry().register(DemoUserSchema::class.java)
                    reg.schemaRegistry = schema
                    reg.schemaMode = mode
                    "registered: size=${schema.size()} hasRulesFor(user.age)=${schema.hasRulesFor("user.age")} mode=${reg.schemaMode}"
                }
            })
            SecondaryButton("仅切模式", {
                runTask("切换 schemaMode") {
                    val reg = session.requireRegistry()
                    reg.schemaMode = mode
                    "schemaMode=${reg.schemaMode}"
                }
            })
            SecondaryButton("取消 Schema", {
                runTask("取消 Schema") {
                    val reg = session.requireRegistry()
                    reg.schemaRegistry = null
                    reg.schemaMode = SchemaRegistry.Mode.OFF
                    "schemaRegistry=${reg.schemaRegistry} mode=${reg.schemaMode}"
                }
            })
        }
        LabeledField(key, { key = it }, "写入 key（如 user.age / user.role）")
        LabeledField(value, { value = it }, "写入值（自动解析 int/bool/字符串）")
        ActionRow {
            ActionButton("写入测试值", {
                runTask("Schema 写入测试") {
                    val reg = session.requireRegistry()
                    val parsed = parseLooseValue(value)
                    reg.set(key, parsed)
                    "写入成功：$key=$parsed"
                }
            })
            SecondaryButton("查看上次违规", {
                runTask("查看违规") {
                    val reg = session.requireRegistry()
                    val last = reg.lastSchemaViolations
                    "lastSchemaViolations(${last.size})=${last.joinToString(" | ") { it.toString() }}"
                }
            })
            SecondaryButton("checkSchema 全量自检", {
                runTask("checkSchema") {
                    val reg = session.requireRegistry()
                    val violations = reg.checkSchema()
                    "checkSchema violations(${violations.size})=${violations.joinToString(" | ") { it.toString() }}"
                }
            })
        }
        ActionRow {
            SecondaryButton("RegistryScanner.scan", {
                runTask("RegistryScanner.scan") {
                    "className=${RegistryScanner.getClassName(DemoUserSchema::class.java)}\nscan=${RegistryScanner.scan(DemoUserSchema::class.java)}\nscanTypes=${RegistryScanner.scanTypes(DemoUserSchema::class.java)}"
                }
            })
        }
    }

    SectionCard("变更监听（ChangeListener）") {
        LabeledField(prefix, { prefix = it }, "监听 key 前缀（空字符串=全局）")
        ActionRow {
            ActionButton("添加监听", {
                runTask("添加监听") {
                    val reg = session.requireRegistry()
                    session.listener?.let { reg.removeChangeListener(it) }
                    val listener = object : ChangeListener {
                        override fun onChange(event: RegistryEvent) {
                            session.appendEvent(
                                "type=${event.type} key=${event.key} old=${describeValue(event.oldValue)} " +
                                    "new=${describeValue(event.newValue)} seq=${event.seq} txId=${event.txId}"
                            )
                            val snapshot = session.eventText()
                            scope.launch(Dispatchers.Main.immediate) { onEventChanged(snapshot) }
                        }
                    }
                    session.listener = listener
                    if (prefix.isBlank()) reg.addChangeListener(listener) else reg.addChangeListener(prefix, listener)
                    "监听已添加，listenerCount=${reg.changeListenerCount}"
                }
            })
            SecondaryButton("移除监听", {
                runTask("移除监听") {
                    val reg = session.requireRegistry()
                    val removed = session.listener?.let { reg.removeChangeListener(it) } ?: false
                    session.listener = null
                    "removeChangeListener=$removed listenerCount=${reg.changeListenerCount}"
                }
            })
            SecondaryButton("清空事件显示", {
                session.clearEvents()
                onEventChanged("")
            })
        }
        ResultCard("实时事件", eventText, emptyHint = "添加监听后写入 key 查看事件")
    }
}

@Composable
private fun RegistryExportSnapshotTab(
    context: android.content.Context,
    session: RegistryTestSession,
    runTask: (String, suspend () -> String) -> Unit
) {
    var exportPrefix by remember { mutableStateOf("") }
    var importJson by remember { mutableStateOf("") }
    var importMode by remember { mutableStateOf(RegistryImporter.Mode.MERGE) }
    var snapshotTag by remember { mutableStateOf("snap1") }
    var keepN by remember { mutableStateOf("5") }
    var confirmRestore by remember { mutableStateOf(false) }
    var pendingTag by remember { mutableStateOf("") }
    var confirmDiscardBackup by remember { mutableStateOf(false) }

    ConfirmDialog(
        visible = confirmRestore,
        title = "从快照恢复",
        message = "将关闭当前 Registry 并用快照 ${pendingTag.ifBlank { "(空)" }} 覆盖主文件/redo/WAL，随后重新打开。",
        onConfirm = {
            confirmRestore = false
            val tag = pendingTag
            runTask("restoreSnapshot") {
                val reg = session.requireRegistry()
                val snapshots = SnapshotManager(reg)
                if (!reg.isClosed) reg.close()
                val info = snapshots.restoreSnapshot(tag)
                val file = File(session.currentPath.ifBlank { File(context.filesDir, "registry-test/test.regbin").absolutePath })
                val reopened = Registry.open(
                    context,
                    Uri.fromFile(file),
                    session.currentSettings ?: RegistrySettings.defaults()
                )
                session.registry = reopened
                "restored=$info\nreopened closed=${reopened.isClosed} keyCount=${reopened.list().size}"
            }
        },
        onDismiss = { confirmRestore = false }
    )

    ConfirmDialog(
        visible = confirmDiscardBackup,
        title = "删除旧格式备份",
        message = "discardLegacyBackup() 会删除 <name>.regbin.legacy.bak，不可恢复。",
        onConfirm = {
            confirmDiscardBackup = false
            runTask("discardLegacyBackup") {
                val reg = session.requireRegistry()
                reg.discardLegacyBackup()
                "discardLegacyBackup() 完成"
            }
        },
        onDismiss = { confirmDiscardBackup = false }
    )

    SectionCard("RegistryExporter / RegistryImporter") {
        LabeledField(exportPrefix, { exportPrefix = it }, "导出 prefix（空=全部）")
        ActionRow {
            ActionButton("exportJson", {
                runTask("exportJson") {
                    val reg = session.requireRegistry()
                    val json = if (exportPrefix.isBlank()) RegistryExporter(reg).exportJson()
                    else RegistryExporter(reg).exportJson(exportPrefix)
                    session.lastExport = json
                    json
                }
            })
            SecondaryButton("使用最近导出填充导入框", {
                importJson = session.lastExport
            })
        }
        LabeledField(
            importJson,
            { importJson = it },
            "导入 JSON（也可点击上方按钮填充最近导出）",
            singleLine = false,
            maxLines = 6
        )
        Text("导入模式：${importMode.name}", style = MaterialTheme.typography.bodySmall)
        ActionRow {
            RegistryImporter.Mode.values().forEach { item ->
                SecondaryButton(item.name, { importMode = item }, enabled = item != importMode)
            }
        }
        ActionRow {
            ActionButton("importJson", {
                runTask("importJson") {
                    val reg = session.requireRegistry()
                    val result = RegistryImporter(reg).importJson(importJson, importMode)
                    "mode=$importMode result=$result\nkeyCount=${reg.list().size}"
                }
            })
        }
    }

    SectionCard("SnapshotManager") {
        LabeledField(snapshotTag, { snapshotTag = it }, "tag（[A-Za-z0-9._-]，1~64）")
        LabeledField(keepN, { keepN = it }, "keepN（<=0 不轮转）")
        ActionRow {
            ActionButton("createSnapshot", {
                runTask("createSnapshot") {
                    val reg = session.requireRegistry()
                    val n = keepN.trim().toIntOrNull() ?: 5
                    val info = SnapshotManager(reg).createSnapshot(snapshotTag, n)
                    "created=$info"
                }
            })
            SecondaryButton("listSnapshots", {
                runTask("listSnapshots") {
                    val list = SnapshotManager(session.requireRegistry()).listSnapshots()
                    if (list.isEmpty()) "暂无快照" else list.joinToString("\n") { it.toString() }
                }
            })
        }
        ActionRow {
            SecondaryButton("restoreSnapshot", {
                pendingTag = snapshotTag
                confirmRestore = true
            })
            SecondaryButton("deleteSnapshot", {
                runTask("deleteSnapshot") {
                    val deleted = SnapshotManager(session.requireRegistry()).deleteSnapshot(snapshotTag)
                    "deleteSnapshot($snapshotTag)=$deleted"
                }
            })
            SecondaryButton("pruneSnapshots", {
                runTask("pruneSnapshots") {
                    val n = keepN.trim().toIntOrNull() ?: 5
                    val removed = SnapshotManager(session.requireRegistry()).pruneSnapshots(n)
                    "pruneSnapshots($n) 删除 $removed 个"
                }
            })
        }
    }

    SectionCard("阶段四指标与迁移") {
        ActionRow {
            ActionButton("查看 getMetrics", {
                runTask("getMetrics") {
                    "metrics=${session.requireRegistry().metrics}"
                }
            })
            SecondaryButton("resetMetrics", {
                runTask("resetMetrics") {
                    val reg = session.requireRegistry()
                    reg.resetMetrics()
                    "resetMetrics 完成\nmetrics=${reg.metrics}"
                }
            })
        }
        ActionRow {
            SecondaryButton("迁移/恢复状态", {
                runTask("迁移状态") {
                    val reg = session.requireRegistry()
                    "isRecoveredFromBackup=${reg.isRecoveredFromBackup}\nmigratedFromVersion=${reg.migratedFromVersion}\nmigrationReport=${reg.migrationReport}\nstorageVersion=${reg.storageVersion}"
                }
            })
            SecondaryButton("discardLegacyBackup", { confirmDiscardBackup = true })
        }
    }
}
