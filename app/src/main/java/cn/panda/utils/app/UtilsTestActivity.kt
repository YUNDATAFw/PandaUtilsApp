package cn.panda.utils.app

import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.foundation.rememberScrollState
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
import cn.panda.utils.library.Base64Utils
import cn.panda.utils.library.ByteArrayUtils
import cn.panda.utils.library.CrashHandler
import cn.panda.utils.library.DeviceInfoUtils
import cn.panda.utils.library.FileUtils
import cn.panda.utils.library.HashUtils
import cn.panda.utils.library.StringUtils
import cn.panda.utils.library.UrlBuilder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/** 基础工具交互测试：Base64/ByteArray、HashUtils、String/Url、FileUtils、DeviceInfo、CrashHandler。 */
class UtilsTestActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            PandaUtilsTheme { UtilsTestScreen() }
        }
    }
}

private val utilsTabs = listOf("编码/字节", "哈希计算", "字符串/URL", "文件工具", "设备信息", "崩溃处理")

private data class UtilsCrashRequest(
    val prefix: String,
    val suffix: String,
    val dateFormat: String,
    val dumpDeviceInfo: Boolean,
    val dumpCauseChain: Boolean,
    val autoCleanDays: Int
)

@Composable
private fun UtilsTestScreen() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var tab by remember { mutableStateOf(0) }
    var busy by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("就绪") }
    var result by remember { mutableStateOf("") }

    val runTask: (String, () -> String) -> Unit = { label, block ->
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
        title = "基础工具测试",
        tabs = utilsTabs,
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
                0 -> EncodingTab(runTask)
                1 -> HashTab(runTask)
                2 -> TextUrlTab(runTask)
                3 -> FileUtilsTab(runTask)
                4 -> DeviceInfoTab(runTask)
                5 -> CrashHandlerTab(
                    runTask = runTask,
                    logDir = File(context.filesDir, "crash-logs")
                )
            }
        }
    }
}

@Composable
private fun EncodingTab(runTask: (String, () -> String) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var text by remember { mutableStateOf("PandaUtils 你好") }
    var mode by remember { mutableStateOf(Base64Utils.Base64Mode.NO_WRAP) }
    var base64 by remember { mutableStateOf("") }
    var numberText by remember { mutableStateOf("123456") }
    var imageUri by remember { mutableStateOf<Uri?>(null) }

    val imagePicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        imageUri = uri
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val message = withContext(Dispatchers.IO) {
                runCatching {
                    val file = File(context.cacheDir, "base64-demo-image.bin")
                    context.contentResolver.openInputStream(uri)?.use { input ->
                        file.outputStream().use { output -> input.copyTo(output) }
                    } ?: error("无法打开所选图片")
                    val encoded = Base64Utils.fileToBase64(file, mode)
                    val bitmap = BitmapFactory.decodeFile(file.absolutePath)
                    val roundTrip = Base64Utils.base64ToBitmap(encoded, mode)
                    "图片大小=${file.length()} B\nBase64长度=${encoded.length}\n原图=${bitmap?.width ?: 0}x${bitmap?.height ?: 0}\n解码后=${roundTrip?.width ?: 0}x${roundTrip?.height ?: 0}"
                }.getOrElse { formatThrowable(it) }
            }
            runTask("图片 Base64 往返") { message }
        }
    }

    SectionCard("Base64 文本/字节") {
        LabeledField(text, { text = it }, "输入文本")
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Base64Utils.Base64Mode.entries.forEach { item ->
                SecondaryButton(
                    text = item.name,
                    onClick = { mode = item },
                    enabled = mode != item
                )
            }
        }
        ActionRow {
            ActionButton("文本编码", {
                runTask("Base64 文本编码") {
                    val encoded = Base64Utils.stringToBase64(text, mode) ?: ""
                    base64 = encoded
                    "输入：$text\n模式：$mode\n编码：$encoded\n解码：${Base64Utils.base64ToString(encoded, mode)}"
                }
            })
            ActionButton("文本解码", {
                runTask("Base64 文本解码") {
                    val raw = base64.ifBlank { Base64Utils.stringToBase64(text, mode) ?: "" }
                    "Base64：$raw\n解码：${Base64Utils.base64ToString(raw, mode)}"
                }
            }, enabled = base64.isNotBlank())
        }
        ActionRow {
            SecondaryButton("字节编码", {
                runTask("Base64 字节编码") {
                    val bytes = text.toByteArray()
                    val encoded = Base64Utils.byteToBase64(bytes, mode)
                    "字节数=${bytes.size}\nBase64=$encoded\n往返字节=${Base64Utils.base64ToByte(encoded, mode).size}"
                }
            })
            SecondaryButton("选择图片测试 Bitmap", { imagePicker.launch("image/*") })
        }
    }

    SectionCard("Base64 文件") {
        Text("文件使用 App 私有缓存目录中的临时文件进行往返验证。", style = MaterialTheme.typography.bodySmall)
        ActionRow {
            ActionButton("写入并编码文件", {
                runTask("Base64 文件往返") {
                    val file = File(context.cacheDir, "base64-demo.txt")
                    file.writeText(text)
                    val encoded = Base64Utils.fileToBase64(file, mode)
                    val decoded = File(context.cacheDir, "base64-demo-decoded.txt")
                    Base64Utils.base64ToFile(encoded, decoded, mode)
                    "原文件=${file.absolutePath} (${file.length()} B)\nBase64长度=${encoded.length}\n解码文件=${decoded.readText()}"
                }
            })
        }
    }

    SectionCard("ByteArray 转换/哈希") {
        LabeledField(numberText, { numberText = it }, "整数（Int/Long/Short 演示）")
        ActionRow {
            ActionButton("转换与哈希", {
                runTask("ByteArray 演示") {
                    val value = numberText.toLongOrNull() ?: error("请输入有效整数")
                    val intBytes = ByteArrayUtils.intToBytes(value.toInt())
                    val longBytes = ByteArrayUtils.longToBytes(value)
                    val shortBytes = ByteArrayUtils.shortToBytes(value.toShort())
                    val data = text.toByteArray()
                    buildString {
                        appendLine("Int=$value -> ${ByteArrayUtils.bytesToHex(intBytes)} -> ${ByteArrayUtils.bytesToInt(intBytes)}")
                        appendLine("Long=$value -> ${ByteArrayUtils.bytesToHex(longBytes)} -> ${ByteArrayUtils.bytesToLong(longBytes)}")
                        appendLine("Short=$value -> ${ByteArrayUtils.bytesToHex(shortBytes)} -> ${ByteArrayUtils.bytesToShort(shortBytes)}")
                        appendLine("Hex(UTF-8)=${ByteArrayUtils.bytesToHex(data)}")
                        appendLine("Base64=${ByteArrayUtils.bytesToBase64(data)}")
                        appendLine("二进制=${ByteArrayUtils.bytesToBinaryString(data)}")
                        appendLine("MD5=${ByteArrayUtils.md5(data)?.let { ByteArrayUtils.bytesToHex(it) }}")
                        appendLine("SHA-256=${ByteArrayUtils.sha256(data)?.let { ByteArrayUtils.bytesToHex(it) }}")
                        appendLine("切片=${ByteArrayUtils.bytesToString(ByteArrayUtils.slice(data, 0, minOf(5, data.size)))}")
                        appendLine("拼接=${ByteArrayUtils.concat(data, "!".toByteArray()).size} 字节")
                        appendLine("填充=${ByteArrayUtils.bytesToHex(ByteArrayUtils.pad(data, 4))}")
                        appendLine("常量时间比较=${ByteArrayUtils.constantTimeEquals(data, text.toByteArray())}")
                    }
                }
            })
            SecondaryButton("无效 Hex 测试", {
                runTask("Hex 解析异常") {
                    runCatching { ByteArrayUtils.hexToBytes("not-hex") }
                        .fold({ "结果：${ByteArrayUtils.bytesToHex(it)}" }, { "已捕获异常：${formatThrowable(it)}" })
                }
            })
        }
    }
}

@Composable
private fun HashTab(runTask: (String, () -> String) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var text by remember { mutableStateOf("PandaUtils 哈希测试") }
    var algorithm by remember { mutableStateOf(HashUtils.Algorithm.SHA256) }
    var expected by remember { mutableStateOf("") }
    var selectedFileName by remember { mutableStateOf("") }
    var selectedFilePath by remember { mutableStateOf("") }

    val filePicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        val alg = algorithm
        val file = File(context.cacheDir, "hash-demo-input.bin")
        val displayName = uri.lastPathSegment ?: "所选文件"
        selectedFileName = displayName
        selectedFilePath = file.absolutePath
        runTask("文件哈希计算") {
            runCatching {
                context.contentResolver.openInputStream(uri)?.use { input ->
                    file.outputStream().use { output -> input.copyTo(output) }
                } ?: error("无法打开所选文件")
                val hex = HashUtils.hashHex(file, alg) ?: error("哈希计算失败")
                buildString {
                    appendLine("文件=$displayName (${file.length()} B)")
                    appendLine("算法=${alg.name} (${alg.jcaName})")
                    appendLine("hex=$hex")
                    appendLine("verify=${HashUtils.verify(file, hex, alg)}")
                }
            }.getOrElse { formatThrowable(it) }
        }
    }

    SectionCard("文本哈希") {
        LabeledField(text, { text = it }, "输入文本", singleLine = false)
        Row(
            modifier = Modifier.horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            HashUtils.Algorithm.entries.forEach { item ->
                SecondaryButton(
                    text = item.name,
                    onClick = { algorithm = item },
                    enabled = algorithm != item
                )
            }
        }
        ActionRow {
            ActionButton("计算文本哈希", {
                val input = text
                val alg = algorithm
                runTask("HashUtils 文本哈希") {
                    val bytes = input.toByteArray(Charsets.UTF_8)
                    val raw = HashUtils.digest(bytes, alg)
                    val hex = HashUtils.hashHex(input, alg)
                    buildString {
                        appendLine("算法=${alg.name} (${alg.jcaName})")
                        appendLine("UTF-8 字节数=${bytes.size}")
                        appendLine("原始摘要=${raw.size} 字节")
                        appendLine("hex=$hex")
                        appendLine("verify=${HashUtils.verify(input, hex, alg)}")
                    }
                }
            })
            SecondaryButton("全部算法结果", {
                val input = text
                runTask("HashUtils 全部算法") {
                    buildString {
                        HashUtils.Algorithm.entries.forEach { alg ->
                            appendLine("${alg.name}=${HashUtils.hashHex(input, alg)}")
                        }
                    }
                }
            })
        }
    }

    SectionCard("文件哈希") {
        Text(
            "选择任意文件后会复制到 App 缓存目录，再以流式方式计算当前所选算法的哈希。",
            style = MaterialTheme.typography.bodySmall
        )
        ActionButton("选择文件计算哈希", { filePicker.launch("*/*") })
        if (selectedFileName.isNotBlank()) {
            Text(
                "最近文件：$selectedFileName\n$selectedFilePath",
                style = MaterialTheme.typography.bodySmall
            )
        }
    }

    SectionCard("输入流哈希与校验") {
        Text(
            "输入流方法返回 null 表示读取失败，且不会关闭调用方传入的流。",
            style = MaterialTheme.typography.bodySmall
        )
        ActionRow {
            SecondaryButton("输入流哈希演示", {
                val input = text
                val alg = algorithm
                runTask("HashUtils 输入流") {
                    val stream = input.byteInputStream()
                    val hex = HashUtils.hashHex(stream, alg) ?: error("流哈希失败")
                    buildString {
                        appendLine("算法=${alg.name}")
                        appendLine("stream hex=$hex")
                        appendLine("verify=${HashUtils.verify(input, hex, alg)}")
                    }
                }
            })
            SecondaryButton("字节数组哈希", {
                val input = text
                val alg = algorithm
                runTask("HashUtils 字节数组") {
                    val bytes = input.toByteArray(Charsets.UTF_8)
                    val hex = HashUtils.hashHex(bytes, alg)
                    "byteArray hex=$hex\nraw=${HashUtils.digest(bytes, alg).size} 字节"
                }
            })
        }
        LabeledField(expected, { expected = it }, "期望十六进制哈希（忽略大小写与首尾空白）")
        ActionRow {
            ActionButton("校验文本哈希", {
                val input = text
                val expectedHex = expected
                val alg = algorithm
                runTask("HashUtils 校验文本") {
                    if (expectedHex.isBlank()) {
                        "请输入期望哈希值"
                    } else {
                        val actual = HashUtils.hashHex(input, alg)
                        "算法=${alg.name}\n实际=$actual\n期望=$expectedHex\n校验结果=${HashUtils.verify(input, expectedHex, alg)}"
                    }
                }
            })
            SecondaryButton("校验最近文件", {
                val path = selectedFilePath
                val expectedHex = expected
                val alg = algorithm
                runTask("HashUtils 校验文件") {
                    if (path.isBlank()) {
                        "请先选择文件计算哈希"
                    } else if (expectedHex.isBlank()) {
                        "请输入期望哈希值"
                    } else {
                        val file = File(path)
                        val actual = HashUtils.hashHex(file, alg)
                        "文件=${file.name}\n算法=${alg.name}\n实际=${actual ?: "读取失败"}\n校验结果=${HashUtils.verify(file, expectedHex, alg)}"
                    }
                }
            }, enabled = selectedFilePath.isNotBlank())
        }
    }
}

@Composable
private fun TextUrlTab(runTask: (String, () -> String) -> Unit) {
    var text by remember { mutableStateOf("  Hello   Panda 123 13800138000  ") }
    var baseDomain by remember { mutableStateOf("api.example.com") }
    var alias by remember { mutableStateOf("cdn") }
    var aliasDomain by remember { mutableStateOf("img.example.com") }
    var path by remember { mutableStateOf("v1/users") }
    var queryKey by remember { mutableStateOf("page") }
    var queryValue by remember { mutableStateOf("1") }

    SectionCard("StringUtils 常用能力") {
        LabeledField(text, { text = it }, "输入字符串")
        ActionButton("运行字符串示例", {
            runTask("StringUtils 示例") {
                buildString {
                    appendLine("isEmpty=${StringUtils.isEmpty(text)} isBlank=${StringUtils.isBlank(text)}")
                    appendLine("trim=[${StringUtils.trim(text)}] normalize=[${StringUtils.normalizeSpace(text)}]")
                    appendLine("removeWhitespace=[${StringUtils.removeWhitespace(text)}]")
                    appendLine("length=${text.length} displayWidth=${StringUtils.getDisplayWidth(text)} lines=${StringUtils.countLines(text)}")
                    appendLine("md5=${StringUtils.md5(text)}")
                    appendLine("sha1=${StringUtils.sha1(text)}")
                    appendLine("sha256=${StringUtils.sha256(text)}")
                    appendLine("maskMobile=${StringUtils.maskMobile(text.trim())}")
                    appendLine("maskIdCard=${StringUtils.maskIdCard(text.trim())}")
                    appendLine("maskEmail=${StringUtils.maskEmail(text.trim())}")
                    appendLine("isEmail=${StringUtils.isEmail(text.trim())} isNumeric=${StringUtils.isNumeric(text)}")
                    appendLine("capitalize=${StringUtils.capitalize(text)}")
                    appendLine("camelToSnake=${StringUtils.camelToSnake(text)}")
                    appendLine("toSlug=${StringUtils.toSlug(text)}")
                    appendLine("template=${StringUtils.template("Hello {name}!", mapOf("name" to text.trim()))}")
                    appendLine("abbreviate=${StringUtils.abbreviate(text, 12)}")
                    appendLine("左填充=${StringUtils.leftPad(text.trim(), 20, '0')}")
                    appendLine("reverse=${StringUtils.reverse(text.trim())}")
                    appendLine("escapeSql=${StringUtils.escapeSql(text)}")
                    appendLine("escapeJson=${StringUtils.escapeJson(text)}")
                    appendLine("containsChinese=${StringUtils.containsChinese(text)} containsEmoji=${StringUtils.containsEmoji(text)}")
                }
            }
        })
    }

    SectionCard("UrlBuilder 链式构建") {
        LabeledField(baseDomain, { baseDomain = it }, "默认域名（不加协议，避免源码 trimSlash 行为）")
        ActionRow {
            LabeledField(alias, { alias = it }, "别名", Modifier.weight(1f))
            LabeledField(aliasDomain, { aliasDomain = it }, "别名域名", Modifier.weight(1f))
        }
        LabeledField(path, { path = it }, "路径")
        ActionRow {
            LabeledField(queryKey, { queryKey = it }, "参数名", Modifier.weight(1f))
            LabeledField(queryValue, { queryValue = it }, "参数值", Modifier.weight(1f))
        }
        ActionRow {
            ActionButton("默认域名构建", {
                runTask("UrlBuilder 默认域名") {
                    UrlBuilder.getInstance().init(baseDomain)
                    UrlBuilder.getInstance().longPath(path).param(queryKey, queryValue).build()
                }
            })
            ActionButton("别名构建", {
                runTask("UrlBuilder 别名") {
                    val builder = UrlBuilder.getInstance()
                    builder.init(baseDomain)
                    builder.alias(alias).domain(aliasDomain)
                    builder.using(alias).path("images").longPath(path).param(queryKey, queryValue).build()
                }
            })
        }
        SecondaryButton("未初始化/未知别名异常", {
            runTask("UrlBuilder 异常") {
                runCatching {
                    val b = UrlBuilder.getInstance()
                    b.init("")
                    b.path("x").build()
                }.fold({ "结果：$it" }, { "已捕获异常：${formatThrowable(it)}" })
            }
        })
    }
}

@Composable
private fun FileUtilsTab(runTask: (String, () -> String) -> Unit) {
    val context = LocalContext.current
    var confirmClean by remember { mutableStateOf(false) }
    val baseDir = remember { File(context.filesDir, "fileutils-demo") }
    var fileName by remember { mutableStateOf("demo.txt") }
    var content by remember { mutableStateOf("PandaUtils FileUtils 示例内容") }
    var zipName by remember { mutableStateOf("demo.zip") }

    ConfirmDialog(
        visible = confirmClean,
        title = "清理演示目录",
        message = "将递归删除 ${baseDir.absolutePath} 下的全部演示文件。",
        onConfirm = {
            confirmClean = false
            runTask("清理演示目录") {
                val ok = FileUtils.deleteRecursively(baseDir)
                "deleteRecursively=$ok\n目录存在=${baseDir.exists()}"
            }
        },
        onDismiss = { confirmClean = false }
    )

    SectionCard("路径工具") {
        LabeledField(fileName, { fileName = it }, "相对文件名")
        ActionButton("路径拼接/扩展名", {
            runTask("FileUtils 路径工具") {
                val file = File(baseDir, fileName)
                buildString {
                    appendLine("join=${FileUtils.join(baseDir, "sub", fileName).absolutePath}")
                    appendLine("joinPath=${FileUtils.joinPath("a", "b", "c.txt")}")
                    appendLine("baseName=${FileUtils.getBaseName(file)}")
                    appendLine("fullName=${FileUtils.getFullName(file)}")
                    appendLine("extension=${FileUtils.getExtension(file)}")
                    appendLine("changeExtension=${FileUtils.changeExtension(file, "log").name}")
                    appendLine("ensureExtension=${FileUtils.ensureExtension(file, ".bak").name}")
                    appendLine("removeExtension=${FileUtils.removeExtension(file).name}")
                    appendLine("sanitize=${FileUtils.sanitizeFileName(fileName)}")
                    appendLine("relative=${FileUtils.getRelativePath(baseDir, file)}")
                    appendLine("mime=${FileUtils.getMimeType(file)}")
                }
            }
        })
    }

    SectionCard("读写/复制/哈希/压缩") {
        LabeledField(content, { content = it }, "文件内容", singleLine = false)
        LabeledField(zipName, { zipName = it }, "ZIP 文件名")
        ActionRow {
            ActionButton("写入并读取", {
                runTask("FileUtils 读写") {
                    val file = File(baseDir, fileName)
                    val written = FileUtils.writeText(file, content)
                    val appended = FileUtils.appendText(file, "\n第二行")
                    val read = FileUtils.readText(file)
                    buildString {
                        appendLine("writeText=$written appendText=$appended")
                        appendLine("exists=${FileUtils.exists(file)} isFile=${FileUtils.isFileExists(file)}")
                        appendLine("size=${FileUtils.calculateSize(file)} (${FileUtils.formatSize(FileUtils.calculateSize(file))})")
                        appendLine("lines=${FileUtils.countLines(file)} mime=${FileUtils.getMimeType(file)}")
                        appendLine("MD5=${FileUtils.getMD5(file)}")
                        appendLine("SHA256=${FileUtils.getSHA256(file)}")
                        appendLine("lastModified=${FileUtils.getLastModified(file)}")
                        appendLine("content=\n$read")
                    }
                }
            })
            SecondaryButton("复制/移动", {
                runTask("FileUtils 复制移动") {
                    val src = File(baseDir, fileName)
                    val copy = File(baseDir, "copied-$fileName")
                    val moved = File(baseDir, "moved-$fileName")
                    if (!src.exists()) error("请先写入文件")
                    buildString {
                        appendLine("copy=${FileUtils.copy(src, copy, true)}")
                        appendLine("contentEquals=${FileUtils.contentEquals(src, copy)}")
                        appendLine("rename=${FileUtils.rename(copy, "renamed-$fileName")}")
                        appendLine("move=${FileUtils.move(File(baseDir, "renamed-$fileName"), moved, true)}")
                        appendLine("movedExists=${moved.exists()}")
                    }
                }
            })
        }
        ActionRow {
            ActionButton("压缩与解压", {
                runTask("FileUtils ZIP") {
                    val src = File(baseDir, fileName)
                    if (!src.exists()) error("请先写入文件")
                    val zip = File(baseDir, zipName)
                    val out = File(baseDir, "unzipped")
                    val zipped = FileUtils.zip(baseDir, zip)
                    val unzipped = FileUtils.unzip(zip, out)
                    "zip=$zipped (${zip.length()} B)\nunzip=$unzipped\n解压文件=${FileUtils.listAll(out).joinToString { it.name }}"
                }
            })
            SecondaryButton("列出/搜索", {
                runTask("FileUtils 遍历") {
                    buildString {
                        appendLine("listAll=${FileUtils.listAll(baseDir).joinToString { it.name }}")
                        appendLine("listFiles=${FileUtils.listFiles(baseDir).joinToString { it.name }}")
                        appendLine("searchByExtension=${FileUtils.searchByExtension(baseDir, "txt").joinToString { it.name }}")
                        appendLine("searchByName=${FileUtils.searchByName(baseDir, "demo").joinToString { it.name }}")
                        appendLine("recent=${FileUtils.isNewerThan(File(baseDir, fileName), 0L)}")
                    }
                }
            })
        }
        ActionRow {
            SecondaryButton("创建临时目录/文件", {
                runTask("FileUtils 临时文件") {
                    val dir = FileUtils.createTempDir("panda-", "-demo", baseDir)
                    val file = FileUtils.createTempFile("temp-", ".txt", dir)
                    FileUtils.writeText(file, "temp")
                    "tempDir=${dir.absolutePath}\ntempFile=${file.absolutePath}\ngeneratedName=${FileUtils.generateUniqueName("demo", "txt")}"
                }
            })
            SecondaryButton("清理演示目录", { confirmClean = true })
        }
    }
}

@Composable
private fun DeviceInfoTab(runTask: (String, () -> String) -> Unit) {
    val context = LocalContext.current

    SectionCard("设备信息采集") {
        Text("点击后会调用 DeviceInfoUtils 的全部主要公开方法，单项失败会记录异常而不中断。", style = MaterialTheme.typography.bodySmall)
        ActionButton("采集全部设备信息", {
            runTask("DeviceInfoUtils 全量采集") {
                val items = linkedMapOf<String, () -> Any?>(
                    "getBuildVersion" to { DeviceInfoUtils.getBuildVersion() },
                    "getBoard" to { DeviceInfoUtils.getBoard() },
                    "getBrand" to { DeviceInfoUtils.getBrand() },
                    "getManufacturer" to { DeviceInfoUtils.getManufacturer() },
                    "getModel" to { DeviceInfoUtils.getModel() },
                    "getDeviceName" to { DeviceInfoUtils.getDeviceName() },
                    "getSystemVersionName" to { DeviceInfoUtils.getSystemVersionName() },
                    "getSystemSdkVersion" to { DeviceInfoUtils.getSystemSdkVersion() },
                    "getCpuAbi" to { DeviceInfoUtils.getCpuAbi() },
                    "getCpuCoreCount" to { DeviceInfoUtils.getCpuCoreCount() },
                    "getCpuModel" to { DeviceInfoUtils.getCpuModel() },
                    "getGpuModel" to { DeviceInfoUtils.getGpuModel() },
                    "getTotalMemory" to { DeviceInfoUtils.getTotalMemory(context) },
                    "getAvailableMemory" to { DeviceInfoUtils.getAvailableMemory(context) },
                    "getInternalStorageTotal" to { DeviceInfoUtils.getInternalStorageTotal() },
                    "getInternalStorageAvailable" to { DeviceInfoUtils.getInternalStorageAvailable() },
                    "getExternalStorageTotal" to { DeviceInfoUtils.getExternalStorageTotal() },
                    "getExternalStorageAvailable" to { DeviceInfoUtils.getExternalStorageAvailable() },
                    "getBatteryLevel" to { DeviceInfoUtils.getBatteryLevel(context) },
                    "getBatteryHealth" to { DeviceInfoUtils.getBatteryHealth(context) },
                    "getBatteryChargingState" to { DeviceInfoUtils.getBatteryChargingState(context) },
                    "getNetworkType" to { DeviceInfoUtils.getNetworkType(context) },
                    "getLocalIpAddress" to { DeviceInfoUtils.getLocalIpAddress() },
                    "getMacAddress" to { DeviceInfoUtils.getMacAddress(context) },
                    "isNfcSupported" to { DeviceInfoUtils.isNfcSupported(context) },
                    "isBluetoothSupported" to { DeviceInfoUtils.isBluetoothSupported(context) },
                    "isWifiSupported" to { DeviceInfoUtils.isWifiSupported(context) },
                    "getScreenResolution" to { DeviceInfoUtils.getScreenResolution(context) },
                    "getScreenDensity" to { DeviceInfoUtils.getScreenDensity(context) },
                    "getSensorCount" to { DeviceInfoUtils.getSensorCount(context) },
                    "getAndroidId" to { DeviceInfoUtils.getAndroidId(context) },
                    "getAppVersionName" to { DeviceInfoUtils.getAppVersionName(context) },
                    "getAppVersionCode" to { DeviceInfoUtils.getAppVersionCode(context) },
                    "getAppInstallTime" to { DeviceInfoUtils.getAppInstallTime(context) },
                    "getAppSignatureMD5" to { DeviceInfoUtils.getAppSignatureMD5(context) },
                    "getLanguageAndRegion" to { DeviceInfoUtils.getLanguageAndRegion() },
                    "getTimeZone" to { DeviceInfoUtils.getTimeZone() },
                    "getBootTime" to { DeviceInfoUtils.getBootTime() },
                    "isDeviceRooted" to { DeviceInfoUtils.isDeviceRooted() }
                )
                buildString {
                    items.forEach { (name, call) ->
                        val value = runCatching { call() }.fold(
                            { it?.toString() ?: "null" },
                            { "ERROR: ${formatThrowable(it)}" }
                        )
                        appendLine("$name = $value")
                    }
                }
            }
        })
    }
}

@Composable
private fun CrashHandlerTab(
    runTask: (String, () -> String) -> Unit,
    logDir: File
) {
    val context = LocalContext.current
    var prefix by remember { mutableStateOf("PandaCrash_") }
    var suffix by remember { mutableStateOf(".txt") }
    var dateFormat by remember { mutableStateOf("yyyy-MM-dd_HH-mm-ss") }
    var dumpDevice by remember { mutableStateOf(true) }
    var dumpCause by remember { mutableStateOf(true) }
    var cleanDays by remember { mutableStateOf("-1") }
    var initialized by remember { mutableStateOf(false) }
    var callbackText by remember { mutableStateOf("") }
    var confirmCrash by remember { mutableStateOf(false) }

    ConfirmDialog(
        visible = confirmCrash,
        title = "触发测试崩溃",
        message = "将抛出未捕获异常并交给 CrashHandler 处理，App 会退出。请确认已初始化，并允许重启后查看崩溃日志。",
        confirmText = "确认触发",
        onConfirm = {
            confirmCrash = false
            val handler = CrashHandler.getInstance()
            val thread = Thread.currentThread()
            handler.uncaughtException(thread, RuntimeException("PandaUtils CrashHandler 交互测试异常"))
        },
        onDismiss = { confirmCrash = false }
    )

    SectionCard("初始化配置") {
        ActionRow {
            LabeledField(prefix, { prefix = it }, "文件名前缀", Modifier.weight(1f))
            LabeledField(suffix, { suffix = it }, "后缀", Modifier.weight(1f))
        }
        LabeledField(dateFormat, { dateFormat = it }, "日期格式")
        LabeledField(cleanDays, { cleanDays = it }, "自动清理天数（<=0 不清理）")
        Text("日志目录：${logDir.absolutePath}", style = MaterialTheme.typography.bodySmall)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            SecondaryButton("写入设备信息=${if (dumpDevice) "开" else "关"}", { dumpDevice = !dumpDevice })
            SecondaryButton("异常 Cause 链=${if (dumpCause) "开" else "关"}", { dumpCause = !dumpCause })
        }
        ActionButton("应用配置并初始化", {
            runTask("CrashHandler 初始化") {
                CrashHandler.getInstance()
                    .setFileNamePrefix(prefix)
                    .setFileNameSuffix(suffix)
                    .setDateFormat(dateFormat)
                    .setDumpDeviceInfo(dumpDevice)
                    .setDumpCauseChain(dumpCause)
                    .setAutoCleanDays(cleanDays.toIntOrNull() ?: -1)
                    .init(context.applicationContext, logDir.absolutePath) { file, info, _, ex ->
                        callbackText = "callback: type=${info.exceptionType}, thread=${info.threadName}, message=${ex.message}, file=${file?.absolutePath}"
                    }
                initialized = true
                "初始化完成\n目录=${logDir.absolutePath}\n前缀=$prefix 后缀=$suffix\n日期格式=$dateFormat\n设备信息=$dumpDevice Cause链=$dumpCause 清理天数=${cleanDays.toIntOrNull() ?: -1}"
            }
        })
    }

    SectionCard("日志目录与回调") {
        Text("上次回调：${callbackText.ifBlank { "暂无" }}", style = MaterialTheme.typography.bodySmall)
        ActionRow {
            ActionButton("刷新日志文件", {
                runTask("CrashHandler 日志列表") {
                    val files = logDir.listFiles()?.sortedByDescending { it.lastModified() }.orEmpty()
                    if (files.isEmpty()) "目录为空或尚未创建：${logDir.absolutePath}"
                    else files.joinToString("\n") { "${it.name} (${it.length()} B) ${java.util.Date(it.lastModified())}" }
                }
            })
            SecondaryButton("清空日志目录", {
                runTask("CrashHandler 清理日志") {
                    val files = logDir.listFiles().orEmpty()
                    var deleted = 0
                    files.forEach { if (it.isFile && it.delete()) deleted++ }
                    "已删除 $deleted 个崩溃日志文件"
                }
            })
        }
        ActionButton("触发测试崩溃（会退出 App）", {
            confirmCrash = true
        }, enabled = initialized)
    }
}
