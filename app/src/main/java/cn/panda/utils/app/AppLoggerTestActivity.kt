package cn.panda.utils.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import cn.panda.utils.app.ui.theme.PandaUtilsTheme
import cn.panda.utils.library.AppLogger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** AppLogger 交互测试：配置、写入、过滤/分页/索引查询、回调与清理。 */
class AppLoggerTestActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            PandaUtilsTheme { AppLoggerTestScreen() }
        }
    }
}

private val loggerTabs = listOf("配置与写入", "查询与分页", "文件与回调")

@Composable
private fun AppLoggerTestScreen() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var tab by remember { mutableStateOf(0) }
    var busy by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("就绪") }
    var result by remember { mutableStateOf("") }
    var confirmClear by remember { mutableStateOf(false) }
    var callbackCount by remember { mutableStateOf(AppLogger.getInstance().callbackCount) }
    var callbackText by remember { mutableStateOf("") }
    val callbackBuffer = remember { StringBuilder() }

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

    ConfirmDialog(
        visible = confirmClear,
        title = "清空全部日志",
        message = "将删除 AppLogger 日志目录中的全部日志文件，操作不可撤销。",
        onConfirm = {
            confirmClear = false
            runTask("清空日志") {
                val ok = AppLogger.getInstance().clearLogs()
                "clearLogs=$ok\n总大小=${AppLogger.getInstance().totalLogSize} B"
            }
        },
        onDismiss = { confirmClear = false }
    )

    TestScaffold(
        title = "AppLogger 测试",
        tabs = loggerTabs,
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
                0 -> LoggerConfigWriteTab(context, scope, runTask)
                1 -> LoggerQueryTab(runTask)
                2 -> LoggerFileCallbackTab(
                    scope = scope,
                    runTask = runTask,
                    callbackCount = callbackCount,
                    setCallbackCount = { callbackCount = it },
                    callbackText = callbackText,
                    setCallbackText = { callbackText = it },
                    callbackBuffer = callbackBuffer,
                    onClearRequest = { confirmClear = true }
                )
            }
        }
    }
}

@Composable
private fun LoggerConfigWriteTab(
    context: android.content.Context,
    scope: kotlinx.coroutines.CoroutineScope,
    runTask: (String, suspend () -> String) -> Unit
) {
    var location by remember { mutableStateOf(AppLogger.LogLocation.INTERNAL_FILES) }
    var storageMode by remember { mutableStateOf(AppLogger.StorageMode.TXT_ONLY) }
    var customPath by remember { mutableStateOf("") }
    var prefix by remember { mutableStateOf("Log_") }
    var suffix by remember { mutableStateOf(".txt") }
    var binarySuffix by remember { mutableStateOf(".bin") }
    var dateFormat by remember { mutableStateOf("yyyy-MM-dd") }
    var maxFileSize by remember { mutableStateOf("2097152") }
    var keepDays by remember { mutableStateOf("7") }
    var maxTotalSize by remember { mutableStateOf("52428800") }
    var minLevel by remember { mutableStateOf("2") }
    var bufferSize by remember { mutableStateOf("4096") }
    var writeFile by remember { mutableStateOf(true) }
    var writeLogcat by remember { mutableStateOf(true) }
    var asyncMode by remember { mutableStateOf(true) }
    var indexEnabled by remember { mutableStateOf(false) }

    var level by remember { mutableStateOf(AppLogger.INFO) }
    var tag by remember { mutableStateOf("PandaDemo") }
    var message by remember { mutableStateOf("Hello AppLogger") }
    var withThrowable by remember { mutableStateOf(false) }

    SectionCard("初始化配置") {
        Text("位置", style = MaterialTheme.typography.labelLarge)
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            AppLogger.LogLocation.entries.take(3).forEach { item ->
                SecondaryButton(item.name, { location = item }, enabled = location != item)
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            AppLogger.LogLocation.entries.drop(3).forEach { item ->
                SecondaryButton(item.name, { location = item }, enabled = location != item)
            }
        }
        Text("存储模式", style = MaterialTheme.typography.labelLarge)
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            AppLogger.StorageMode.entries.forEach { item ->
                SecondaryButton(item.name, { storageMode = item }, enabled = storageMode != item)
            }
        }
        LabeledField(customPath, { customPath = it }, "自定义目录（仅 CUSTOM 使用，可填 App 内目录）")
        ActionRow {
            LabeledField(prefix, { prefix = it }, "文件名前缀", Modifier.weight(1f))
            LabeledField(suffix, { suffix = it }, "文本后缀", Modifier.weight(1f))
        }
        ActionRow {
            LabeledField(binarySuffix, { binarySuffix = it }, "二进制后缀", Modifier.weight(1f))
            LabeledField(dateFormat, { dateFormat = it }, "日期分片格式", Modifier.weight(1f))
        }
        ActionRow {
            LabeledField(maxFileSize, { maxFileSize = it }, "单文件大小(B)", Modifier.weight(1f))
            LabeledField(keepDays, { keepDays = it }, "保留天数", Modifier.weight(1f))
        }
        ActionRow {
            LabeledField(maxTotalSize, { maxTotalSize = it }, "总大小(B)", Modifier.weight(1f))
            LabeledField(minLevel, { minLevel = it }, "最低级别(2-7)", Modifier.weight(1f))
            LabeledField(bufferSize, { bufferSize = it }, "缓冲区", Modifier.weight(1f))
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            SecondaryButton("写文件=${if (writeFile) "开" else "关"}", { writeFile = !writeFile })
            SecondaryButton("写 Logcat=${if (writeLogcat) "开" else "关"}", { writeLogcat = !writeLogcat })
            SecondaryButton("异步=${if (asyncMode) "开" else "关"}", { asyncMode = !asyncMode })
            SecondaryButton("索引=${if (indexEnabled) "开" else "关"}", { indexEnabled = !indexEnabled })
        }
        ActionRow {
            ActionButton("应用配置并 init", {
                runTask("AppLogger 初始化") {
                    val custom = if (location == AppLogger.LogLocation.CUSTOM) {
                        customPath.ifBlank { error("CUSTOM 模式需要填写自定义目录") }
                    } else ""
                    val logger = AppLogger.getInstance()
                    if (custom.isNotBlank()) logger.setCustomPath(custom)
                    logger.setLocation(location)
                        .setStorageMode(storageMode)
                        .setFileNamePrefix(prefix)
                        .setFileNameSuffix(suffix)
                        .setBinaryFileNameSuffix(binarySuffix)
                        .setDateFormat(dateFormat)
                        .setMaxFileSize(maxFileSize.toLongOrNull() ?: error("单文件大小无效"))
                        .setMaxKeepDays(keepDays.toIntOrNull() ?: error("保留天数无效"))
                        .setMaxTotalSize(maxTotalSize.toLongOrNull() ?: error("总大小无效"))
                        .setMinLogLevel(minLevel.toIntOrNull() ?: error("最低级别无效"))
                        .setBufferSize(bufferSize.toIntOrNull() ?: error("缓冲区无效"))
                        .setWriteToFile(writeFile)
                        .setWriteToLogcat(writeLogcat)
                        .setAsyncMode(asyncMode)
                        .setIndexEnabled(indexEnabled)
                        .init(context.applicationContext)
                    "AppLogger 已初始化\nlocation=$location storageMode=$storageMode\ncustomPath=$custom\n" +
                        "minLevel=$minLevel writeFile=$writeFile writeLogcat=$writeLogcat async=$asyncMode index=$indexEnabled"
                }
            })
            SecondaryButton("flush", {
                runTask("AppLogger flush") {
                    AppLogger.getInstance().flush()
                    "flush 完成，总大小=${AppLogger.getInstance().totalLogSize} B"
                }
            })
        }
    }

    SectionCard("写入日志") {
        Text("日志级别", style = MaterialTheme.typography.labelLarge)
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf(
                "V" to AppLogger.VERBOSE,
                "D" to AppLogger.DEBUG,
                "I" to AppLogger.INFO,
                "W" to AppLogger.WARN,
                "E" to AppLogger.ERROR
            ).forEach { (label, value) ->
                SecondaryButton(label, { level = value }, enabled = level != value)
            }
        }
        ActionRow {
            LabeledField(tag, { tag = it }, "Tag", Modifier.weight(1f))
            LabeledField(message, { message = it }, "Message", Modifier.weight(1f))
        }
        SecondaryButton("附带 Throwable=${if (withThrowable) "开" else "关"}", { withThrowable = !withThrowable })
        ActionRow {
            ActionButton("写入一条", {
                runTask("写入日志") {
                    val tr = if (withThrowable) IllegalStateException("测试异常") else null
                    when (level) {
                        AppLogger.VERBOSE -> AppLogger.v(tag, message, tr)
                        AppLogger.DEBUG -> AppLogger.d(tag, message, tr)
                        AppLogger.INFO -> if (tr != null) AppLogger.i(tag, message, tr) else AppLogger.i(tag, message)
                        AppLogger.WARN -> if (tr != null) AppLogger.w(tag, message, tr) else AppLogger.w(tag, message)
                        AppLogger.ERROR -> if (tr != null) AppLogger.e(tag, message, tr) else AppLogger.e(tag, message)
                        else -> AppLogger.wtf(tag, message, tr)
                    }
                    AppLogger.getInstance().flush()
                    "已写入 level=$level tag=$tag message=$message throwable=$withThrowable\n总大小=${AppLogger.getInstance().totalLogSize} B"
                }
            })
            SecondaryButton("写入 20 条", {
                runTask("批量写日志") {
                    repeat(20) { index ->
                        AppLogger.i("Bulk", "批量日志 #${index + 1} at ${System.currentTimeMillis()}")
                    }
                    AppLogger.getInstance().flush()
                    "已写入 20 条 Bulk 日志\n总大小=${AppLogger.getInstance().totalLogSize} B"
                }
            })
        }
    }
}

private fun formatEntries(entries: List<AppLogger.LogEntry>): String {
    if (entries.isEmpty()) return "（无日志）"
    return entries.joinToString("\n") { entry ->
        "[${entry.level}] ${java.util.Date(entry.timestamp)} ${entry.tag}: ${entry.message}" +
            if (entry.throwable.isNullOrBlank()) "" else "\n  throwable=${entry.throwable.lineSequence().take(2).joinToString(" | ")}"
    }
}

@Composable
private fun LoggerQueryTab(runTask: (String, suspend () -> String) -> Unit) {
    var page by remember { mutableStateOf("0") }
    var pageSize by remember { mutableStateOf("20") }
    var minLevelText by remember { mutableStateOf("") }
    var maxLevelText by remember { mutableStateOf("") }
    var keyword by remember { mutableStateOf("") }
    var tagsText by remember { mutableStateOf("") }
    var limit by remember { mutableStateOf("20") }

    fun filter(): AppLogger.LogFilter {
        val builder = AppLogger.LogFilter.builder()
        minLevelText.toIntOrNull()?.let { builder.minLevel(it) }
        maxLevelText.toIntOrNull()?.let { builder.maxLevel(it) }
        if (keyword.isNotBlank()) builder.keyword(keyword)
        val tags = tagsText.split(",").map { it.trim() }.filter { it.isNotEmpty() }
        if (tags.isNotEmpty()) builder.tags(tags)
        return builder.build()
    }

    SectionCard("筛选条件") {
        ActionRow {
            LabeledField(page, { page = it }, "page（从 0 开始）", Modifier.weight(1f))
            LabeledField(pageSize, { pageSize = it }, "pageSize", Modifier.weight(1f))
        }
        ActionRow {
            LabeledField(minLevelText, { minLevelText = it }, "minLevel(空=不限)", Modifier.weight(1f))
            LabeledField(maxLevelText, { maxLevelText = it }, "maxLevel(空=不限)", Modifier.weight(1f))
        }
        ActionRow {
            LabeledField(keyword, { keyword = it }, "keyword", Modifier.weight(1f))
            LabeledField(tagsText, { tagsText = it }, "tags(逗号分隔)", Modifier.weight(1f))
        }
    }

    SectionCard("分页/反向/异步/索引") {
        ActionRow {
            ActionButton("正序分页", {
                runTask("正序分页") {
                    val p = page.toIntOrNull() ?: 0
                    val size = pageSize.toIntOrNull() ?: 20
                    val r = AppLogger.getInstance().getLogsPaged(p, size, filter())
                    "page=${r.page} pageSize=${r.pageSize} totalEstimated=${r.totalEstimated} hasMore=${r.hasMore}\n${formatEntries(r.entries)}"
                }
            })
            SecondaryButton("倒序分页", {
                runTask("倒序分页") {
                    val p = page.toIntOrNull() ?: 0
                    val size = pageSize.toIntOrNull() ?: 20
                    val r = AppLogger.getInstance().getLogsPagedReverse(p, size, filter())
                    "page=${r.page} pageSize=${r.pageSize} totalEstimated=${r.totalEstimated} hasMore=${r.hasMore}\n${formatEntries(r.entries)}"
                }
            })
        }
        ActionRow {
            SecondaryButton("异步正序分页", {
                runTask("异步正序分页") {
                    val p = page.toIntOrNull() ?: 0
                    val size = pageSize.toIntOrNull() ?: 20
                    val latch = CountDownLatch(1)
                    var text = ""
                    AppLogger.getInstance().getLogsPagedAsync(p, size, filter(), object : AppLogger.LogQueryCallback {
                        override fun onSuccess(
                            entries: List<AppLogger.LogEntry>,
                            totalEstimated: Long,
                            hasMore: Boolean,
                            resultPage: Int,
                            resultPageSize: Int
                        ) {
                            text = "page=$resultPage pageSize=$resultPageSize totalEstimated=$totalEstimated hasMore=$hasMore\n${formatEntries(entries)}"
                            latch.countDown()
                        }

                        override fun onError(e: Exception) {
                            text = "onError: ${formatThrowable(e)}"
                            latch.countDown()
                        }
                    })
                    latch.await(10, TimeUnit.SECONDS)
                    text.ifBlank { "异步回调超时" }
                }
            })
            SecondaryButton("异步倒序分页", {
                runTask("异步倒序分页") {
                    val p = page.toIntOrNull() ?: 0
                    val size = pageSize.toIntOrNull() ?: 20
                    val latch = CountDownLatch(1)
                    var text = ""
                    AppLogger.getInstance().getLogsPagedReverseAsync(p, size, filter(), object : AppLogger.LogQueryCallback {
                        override fun onSuccess(
                            entries: List<AppLogger.LogEntry>,
                            totalEstimated: Long,
                            hasMore: Boolean,
                            resultPage: Int,
                            resultPageSize: Int
                        ) {
                            text = "page=$resultPage pageSize=$resultPageSize totalEstimated=$totalEstimated hasMore=$hasMore\n${formatEntries(entries)}"
                            latch.countDown()
                        }

                        override fun onError(e: Exception) {
                            text = "onError: ${formatThrowable(e)}"
                            latch.countDown()
                        }
                    })
                    latch.await(10, TimeUnit.SECONDS)
                    text.ifBlank { "异步回调超时" }
                }
            })
        }
        LabeledField(limit, { limit = it }, "索引查询 limit")
        ActionRow {
            SecondaryButton("索引正序", {
                runTask("索引正序查询") {
                    val n = limit.toIntOrNull() ?: 20
                    val entries = AppLogger.getInstance().getLogsWithIndex(filter(), n)
                    "indexEnabled=${AppLogger.getInstance().isIndexEnabled} count=${entries.size}\n${formatEntries(entries)}"
                }
            })
            SecondaryButton("索引倒序", {
                runTask("索引倒序查询") {
                    val n = limit.toIntOrNull() ?: 20
                    val entries = AppLogger.getInstance().getLogsWithIndexReverse(filter(), n)
                    "indexEnabled=${AppLogger.getInstance().isIndexEnabled} count=${entries.size}\n${formatEntries(entries)}"
                }
            })
        }
    }
}

@Composable
private fun LoggerFileCallbackTab(
    scope: kotlinx.coroutines.CoroutineScope,
    runTask: (String, suspend () -> String) -> Unit,
    callbackCount: Int,
    setCallbackCount: (Int) -> Unit,
    callbackText: String,
    setCallbackText: (String) -> Unit,
    callbackBuffer: StringBuilder,
    onClearRequest: () -> Unit
) {
    val callbackLock = remember { Any() }
    var currentCallback by remember { mutableStateOf<AppLogger.LogCallback?>(null) }

    SectionCard("日志文件与生命周期") {
        Text("当前回调数：$callbackCount", style = MaterialTheme.typography.bodySmall)
        ActionRow {
            ActionButton("查询总大小", {
                runTask("查询日志大小") {
                    "总大小=${AppLogger.getInstance().totalLogSize} B\nindexEnabled=${AppLogger.getInstance().isIndexEnabled}"
                }
            })
            SecondaryButton("flush 落盘", {
                runTask("flush") {
                    AppLogger.getInstance().flush()
                    "flush 完成"
                }
            })
        }
        ActionRow {
            SecondaryButton("rebuildIndexAsync", {
                runTask("重建索引") {
                    AppLogger.getInstance().rebuildIndexAsync()
                    "已调用 rebuildIndexAsync，请稍后重新查询"
                }
            })
            SecondaryButton("release", {
                runTask("release") {
                    AppLogger.getInstance().release()
                    "release 完成；再次写入前需要重新 init"
                }
            })
            SecondaryButton("清空日志", { onClearRequest() })
        }
    }

    SectionCard("日志回调") {
        ActionRow {
            ActionButton("添加回调", {
                val holder = arrayOfNulls<AppLogger.LogCallback>(1)
                val callback = AppLogger.LogCallback { level, tag, message, tr, timestamp ->
                    val line = "[$level] $tag: $message" + if (tr != null) " (${tr.javaClass.simpleName})" else ""
                    val snapshot = synchronized(callbackLock) {
                        if (callbackBuffer.isNotEmpty()) callbackBuffer.append('\n')
                        callbackBuffer.append(line)
                        if (callbackBuffer.length > 12_000) callbackBuffer.delete(0, callbackBuffer.length - 12_000)
                        callbackBuffer.toString()
                    }
                    scope.launch(Dispatchers.Main.immediate) {
                        if (currentCallback === holder[0]) {
                            setCallbackText(snapshot)
                            setCallbackCount(AppLogger.getInstance().callbackCount)
                        }
                    }
                }
                holder[0] = callback
                currentCallback = callback
                AppLogger.getInstance().addCallback(callback)
                setCallbackCount(AppLogger.getInstance().callbackCount)
                setCallbackText("已添加回调，写入日志后可在此查看实时内容")
            })
            SecondaryButton("移除回调", {
                val cb = currentCallback
                if (cb != null) {
                    AppLogger.getInstance().removeCallback(cb)
                    currentCallback = null
                }
                setCallbackCount(AppLogger.getInstance().callbackCount)
                setCallbackText("已移除回调")
            })
            SecondaryButton("清空全部回调", {
                AppLogger.getInstance().clearCallbacks()
                currentCallback = null
                setCallbackCount(AppLogger.getInstance().callbackCount)
                setCallbackText("已清空全部回调")
            })
        }
        ResultCard("最近回调内容", callbackText, emptyHint = "添加回调后写入日志查看")
        SecondaryButton("清空回调显示", { setCallbackText("") })
    }
}
