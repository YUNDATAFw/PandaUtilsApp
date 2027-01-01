package cn.panda.utils.app

import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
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
import cn.panda.utils.library.FileUtils
import cn.panda.utils.library.Zip.ZipExtractor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.nio.file.Path
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** ZIP 解压交互测试：同步/异步、进度、取消、Zip Slip 防护与线程池关闭。 */
class ZipTestActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            PandaUtilsTheme { ZipTestScreen() }
        }
    }
}

@Composable
private fun ZipTestScreen() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val workDir = remember { File(context.filesDir, "zip-test") }
    val extractor = remember { ZipExtractor() }
    var zipPath by remember { mutableStateOf(File(workDir, "demo.zip").absolutePath) }
    var outputPath by remember { mutableStateOf(File(workDir, "out").absolutePath) }
    var status by remember { mutableStateOf("就绪") }
    var resultText by remember { mutableStateOf("") }
    var progressText by remember { mutableStateOf("") }
    var progress by remember { mutableStateOf(0f) }
    var busy by remember { mutableStateOf(false) }
    var confirmShutdown by remember { mutableStateOf(false) }
    var pendingPickTarget by remember { mutableStateOf(0) }

    DisposableEffect(Unit) {
        onDispose { extractor.cancel() }
    }

    ConfirmDialog(
        visible = confirmShutdown,
        title = "关闭共享线程池",
        message = "ZipExtractor.shutdown() 会关闭全局静态线程池且不可恢复，本进程后续异步解压将无法工作。",
        onConfirm = {
            confirmShutdown = false
            ZipExtractor.shutdown()
            status = "共享线程池已关闭（不可恢复）"
            resultText = "ZipExtractor.shutdown() 已调用"
        },
        onDismiss = { confirmShutdown = false }
    )

    fun copyUriToFile(uri: Uri, target: File) {
        scope.launch {
            busy = true
            status = "导入所选文件..."
            try {
                resultText = withContext(Dispatchers.IO) {
                    target.parentFile?.mkdirs()
                    context.contentResolver.openInputStream(uri)?.use { input ->
                        target.outputStream().use { output -> input.copyTo(output) }
                    } ?: error("无法打开所选文件")
                    "已导入：${target.absolutePath}\n大小=${target.length()} B"
                }
                status = "导入完成"
            } catch (e: Throwable) {
                resultText = formatThrowable(e)
                status = "导入失败"
            } finally {
                busy = false
            }
        }
    }

    val zipPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            val target = File(workDir, "picked-${System.currentTimeMillis()}.zip")
            zipPath = target.absolutePath
            copyUriToFile(uri, target)
        }
    }

    fun makeDemoZip(file: File, zipSlip: Boolean) {
        file.parentFile?.mkdirs()
        ZipOutputStream(file.outputStream()).use { zos ->
            fun put(name: String, data: ByteArray) {
                zos.putNextEntry(ZipEntry(name))
                zos.write(data)
                zos.closeEntry()
            }
            put("readme.txt", "PandaUtils ZipExtractor 交互测试\n".toByteArray())
            put("nested/data.json", "{\"name\":\"panda\",\"ok\":true}".toByteArray())
            put("nested/bytes.bin", ByteArray(4096) { (it % 251).toByte() })
            if (zipSlip) put("../escape-should-be-blocked.txt", "zip slip".toByteArray())
        }
    }

    fun extractAsyncCompat(zip: File, out: File) {
        if (Build.VERSION.SDK_INT < 26) {
            status = "当前系统 API ${Build.VERSION.SDK_INT} < 26，ZipExtractor 不可用"
            resultText = "请使用 FileUtils.unzip 替代（可在基础工具页测试）"
            return
        }
        if (!zip.isFile) {
            status = "ZIP 不存在"
            resultText = "请先生成演示 ZIP 或选择文件：${zip.absolutePath}"
            return
        }
        out.mkdirs()
        busy = true
        progress = 0f
        progressText = "准备解压"
        status = "异步解压中..."
        resultText = ""
        extractor.extractAsync(zip, out, object : ZipExtractor.Callback {
            override fun onProgress(entryName: String, current: Int, total: Int) {
                progressText = "$current / $total · $entryName"
                progress = if (total > 0) current.toFloat() / total else 0f
            }

            override fun onSuccess(resultDir: Path) {
                busy = false
                status = "异步解压完成"
                progress = 1f
                val files = FileUtils.listAll(resultDir.toFile()).sortedBy { it.path }
                resultText = buildString {
                    appendLine("结果目录：$resultDir")
                    appendLine("文件数：${files.size}")
                    files.forEach { appendLine("- ${it.relativeTo(resultDir.toFile()).path} (${it.length()} B)") }
                }
            }

            override fun onError(e: Exception) {
                busy = false
                status = "异步解压失败"
                resultText = formatThrowable(e)
            }

            override fun onCancelled() {
                busy = false
                status = "异步解压已取消（已解压文件保留）"
                resultText = "取消时进度：$progressText"
            }
        })
    }

    TestScaffold(title = "ZIP 解压测试") {
        StatusPanel(
            status = status,
            resultText = resultText,
            busy = busy,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
        )
        ScrollableContent {
            if (Build.VERSION.SDK_INT < 26) {
                SectionCard("兼容性提示") {
                    Text(
                        "当前 API ${Build.VERSION.SDK_INT}，ZipExtractor 依赖 java.nio.file（API 26+），操作按钮将拒绝执行。",
                        color = MaterialTheme.colorScheme.error
                    )
                }
            }
            SectionCard("输入/输出路径") {
                LabeledField(zipPath, { zipPath = it }, "ZIP 文件绝对路径")
                LabeledField(outputPath, { outputPath = it }, "解压目标目录绝对路径")
                ActionRow {
                    SecondaryButton("选择 ZIP 文件", { zipPicker.launch(arrayOf("application/zip", "application/x-zip-compressed", "*/*")) })
                    SecondaryButton("导入到应用目录", {
                        runTaskSync(scope, { busy = true }, { busy = false }) {
                            workDir.mkdirs()
                        }
                        status = "可点击“选择 ZIP 文件”导入系统文件"
                    })
                }
            }
            SectionCard("演示包生成") {
                Text("生成包含文本、JSON、二进制和多级目录的 ZIP；也可生成带 ../ 条目的 ZIP 验证 Zip Slip 防护。", style = MaterialTheme.typography.bodySmall)
                ActionRow {
                    ActionButton("生成演示 ZIP", {
                        scope.launch {
                            busy = true
                            status = "生成演示 ZIP..."
                            try {
                                val file = File(zipPath)
                                resultText = withContext(Dispatchers.IO) {
                                    makeDemoZip(file, false)
                                    "已生成：${file.absolutePath}\n大小=${file.length()} B"
                                }
                                status = "演示 ZIP 已生成"
                            } catch (e: Throwable) {
                                resultText = formatThrowable(e)
                                status = "生成失败"
                            } finally {
                                busy = false
                            }
                        }
                    })
                    SecondaryButton("生成 Zip Slip 测试包", {
                        scope.launch {
                            busy = true
                            status = "生成 Zip Slip 测试包..."
                            try {
                                val file = File(zipPath)
                                resultText = withContext(Dispatchers.IO) {
                                    makeDemoZip(file, true)
                                    "已生成：${file.absolutePath}\n包含 ../escape-should-be-blocked.txt 条目"
                                }
                                status = "Zip Slip 测试包已生成"
                            } catch (e: Throwable) {
                                resultText = formatThrowable(e)
                                status = "生成失败"
                            } finally {
                                busy = false
                            }
                        }
                    })
                }
            }
            SectionCard("解压操作") {
                if (busy && progressText.isNotBlank()) {
                    Text(progressText, style = MaterialTheme.typography.bodySmall)
                    androidx.compose.material3.LinearProgressIndicator(
                        progress = { progress },
                        modifier = Modifier.fillMaxWidth()
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ActionButton("异步解压", {
                        extractAsyncCompat(File(zipPath), File(outputPath))
                    }, enabled = !busy)
                    SecondaryButton("取消当前异步任务", {
                        extractor.cancel()
                        progressText = "已请求取消"
                    }, enabled = busy)
                }
                ActionRow {
                    SecondaryButton("同步解压 extractSync", {
                        if (Build.VERSION.SDK_INT < 26) {
                            status = "API < 26 不支持 ZipExtractor"
                        } else {
                            scope.launch {
                                busy = true
                                status = "同步解压中..."
                                try {
                                    val zip = File(zipPath)
                                    val out = File(outputPath)
                                    resultText = withContext(Dispatchers.IO) {
                                        if (!zip.isFile) error("ZIP 不存在：${zip.absolutePath}")
                                        out.mkdirs()
                                        val start = System.currentTimeMillis()
                                        ZipExtractor.extractSync(zip, out)
                                        val elapsed = System.currentTimeMillis() - start
                                        val files = FileUtils.listAll(out).sortedBy { it.path }
                                        buildString {
                                            appendLine("extractSync 完成，耗时 ${elapsed}ms")
                                            appendLine("文件数：${files.size}")
                                            files.forEach { appendLine("- ${it.relativeTo(out).path} (${it.length()} B)") }
                                        }
                                    }
                                    status = "同步解压完成"
                                } catch (e: Throwable) {
                                    resultText = formatThrowable(e)
                                    status = "同步解压失败"
                                } finally {
                                    busy = false
                                }
                            }
                        }
                    })
                    SecondaryButton("查看输出目录", {
                        scope.launch {
                            busy = true
                            try {
                                val out = File(outputPath)
                                resultText = withContext(Dispatchers.IO) {
                                    val files = FileUtils.listAll(out).sortedBy { it.path }
                                    if (files.isEmpty()) "输出目录为空：${out.absolutePath}"
                                    else files.joinToString("\n") { "- ${it.relativeTo(out).path} (${it.length()} B)" }
                                }
                                status = "输出目录扫描完成"
                            } catch (e: Throwable) {
                                resultText = formatThrowable(e)
                                status = "扫描失败"
                            } finally {
                                busy = false
                            }
                        }
                    })
                }
            }
            SectionCard("高级/清理") {
                ActionRow {
                    SecondaryButton("清空输出目录", {
                        scope.launch {
                            val out = File(outputPath)
                            fileCleanup(out) { text ->
                                status = "输出目录清理完成"
                                resultText = text
                            }
                        }
                    })
                    SecondaryButton("shutdown()（不可恢复）", { confirmShutdown = true })
                }
            }
        }
    }
}

private suspend fun fileCleanup(dir: File, onDone: (String) -> Unit) {
    val text = withContext(Dispatchers.IO) {
        runCatching {
            val ok = FileUtils.deleteRecursively(dir)
            "deleteRecursively=$ok\n存在=${dir.exists()}"
        }.getOrElse { formatThrowable(it) }
    }
    onDone(text)
}

private fun runTaskSync(
    scope: kotlinx.coroutines.CoroutineScope,
    onStart: () -> Unit,
    onEnd: () -> Unit,
    block: suspend () -> Unit
) {
    onStart()
    scope.launch {
        try {
            block()
        } finally {
            onEnd()
        }
    }
}
