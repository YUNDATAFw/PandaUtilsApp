package cn.panda.utils.app

import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.ScrollableTabRow
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import cn.panda.utils.app.ui.theme.PandaUtilsTheme
import cn.panda.utils.library.crypto.AsymmetricCrypto
import cn.panda.utils.library.crypto.CryptoEncoding
import cn.panda.utils.library.crypto.CryptoErrorCode
import cn.panda.utils.library.crypto.CryptoKeyCodec
import cn.panda.utils.library.crypto.CryptoKeyGenerator
import cn.panda.utils.library.crypto.CryptoResult
import cn.panda.utils.library.crypto.DigestAlgorithm
import cn.panda.utils.library.crypto.DigestHelper
import cn.panda.utils.library.crypto.EcCurve
import cn.panda.utils.library.crypto.HmacHelper
import cn.panda.utils.library.crypto.KdfHelper
import cn.panda.utils.library.crypto.SignatureAlgorithm
import cn.panda.utils.library.crypto.SignatureHelper
import cn.panda.utils.library.crypto.SymmetricAlgorithm
import cn.panda.utils.library.crypto.SymmetricCrypto
import cn.panda.utils.library.crypto.keystore.AndroidKeyStoreHelper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import javax.crypto.SecretKey

/** 加密工具演示页：摘要/HMAC、对称加密、口令加密、非对称、Android Keystore。 */
class CryptoTestActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            PandaUtilsTheme {
                CryptoTestScreen()
            }
        }
    }
}

private val cryptoTabs = listOf("摘要/校验", "对称加密", "口令加密", "非对称", "Keystore", "KDF/编码")

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun CryptoTestScreen() {
    val scope = rememberCoroutineScope()
    var tab by remember { mutableStateOf(0) }
    var busy by remember { mutableStateOf(false) }
    var status by remember {
        mutableStateOf("就绪 · Android API ${Build.VERSION.SDK_INT} · 加解密操作在 Dispatchers.IO 执行")
    }
    var resultText by remember { mutableStateOf("") }

    val runTask: (String, suspend () -> String) -> Unit = { label, task ->
        if (!busy) {
            busy = true
            status = "$label：执行中..."
            resultText = ""
            scope.launch {
                try {
                    val result = withContext(Dispatchers.IO) { task() }
                    status = "$label：完成"
                    resultText = result
                } catch (e: Exception) {
                    status = "$label：异常"
                    resultText = "${e.javaClass.simpleName}: ${e.message}"
                } finally {
                    busy = false
                }
            }
        }
    }

    val clearResult: () -> Unit = { resultText = "" }

    Scaffold(
        topBar = { TopAppBar(title = { Text("加密测试") }) }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
        ) {
            ScrollableTabRow(selectedTabIndex = tab, edgePadding = 0.dp) {
                cryptoTabs.forEachIndexed { index, title ->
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
                        maxLines = 6,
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
                    0 -> DigestTab(busy, runTask, clearResult)
                    1 -> SymmetricTab(busy, runTask, clearResult)
                    2 -> PasswordTab(busy, runTask, clearResult)
                    3 -> AsymmetricTab(busy, runTask, clearResult)
                    4 -> KeyStoreTab(busy, runTask)
                    else -> KdfEncodingTab(busy, runTask, clearResult)
                }
                Spacer(Modifier.height(16.dp))
            }
        }
    }
}

// ==================== 摘要 / HMAC ====================

private enum class DigestFileAction { DIGEST, VERIFY_DIGEST, HMAC, HMAC_VERIFY }

@Composable
private fun DigestTab(
    busy: Boolean,
    runTask: (String, suspend () -> String) -> Unit,
    onClearResult: () -> Unit
) {
    val context = LocalContext.current
    val cacheDir = remember { cryptoWorkDir(context) }
    var input by remember { mutableStateOf("PandaUtils 加密工具测试") }
    var algorithm by remember { mutableStateOf(DigestAlgorithm.SHA_256) }
    var expectedDigest by remember { mutableStateOf("") }
    var hmacKeyText by remember { mutableStateOf("") }
    val hmacKeyResult = remember(hmacKeyText) {
        hmacKeyText.trim().takeIf { it.isNotEmpty() }?.let { parseHmacKey(it) }
    }
    val hmacKey = hmacKeyResult?.getOrNull()
    var expectedHmac by remember { mutableStateOf("") }
    var hmacBitsText by remember { mutableStateOf("256") }
    var pendingFileAction by remember { mutableStateOf<DigestFileAction?>(null) }

    val filePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        val action = pendingFileAction
        if (uri != null && action != null) {
            val currentAlgorithm = algorithm
            val currentKey = hmacKey
            val currentExpectedDigest = expectedDigest.trim()
            val currentExpectedHmac = expectedHmac.trim()
            runTask(
                when (action) {
                    DigestFileAction.DIGEST -> "文件摘要"
                    DigestFileAction.VERIFY_DIGEST -> "文件摘要校验"
                    DigestFileAction.HMAC -> "文件 HMAC"
                    DigestFileAction.HMAC_VERIFY -> "文件 HMAC 校验"
                }
            ) {
                val source = copyUriToCache(context, uri, cacheDir, "digest_${System.currentTimeMillis()}.bin")
                when (action) {
                    DigestFileAction.DIGEST -> DigestHelper.digestFile(currentAlgorithm, source).describe {
                        val hex = CryptoEncoding.toHex(it)
                        withContext(Dispatchers.Main) { expectedDigest = hex }
                        "${currentAlgorithm.name}：$hex\n文件：${source.length()} 字节（已填入下方校验框）"
                    }
                    DigestFileAction.VERIFY_DIGEST -> when (
                        val expected = CryptoEncoding.fromHex(currentExpectedDigest)
                    ) {
                        is CryptoResult.Failure -> "失败 [${expected.error.code}] ${expected.error.message}"
                        is CryptoResult.Success -> DigestHelper.verifyFile(
                            currentAlgorithm, source, expected.value
                        ).describe {
                            if (it) "${currentAlgorithm.name} 文件摘要校验通过\n文件：${source.length()} 字节"
                            else "${currentAlgorithm.name} 文件摘要不匹配\n文件：${source.length()} 字节"
                        }
                    }
                    DigestFileAction.HMAC -> if (currentKey == null) {
                        "请先生成 HMAC 密钥"
                    } else {
                        HmacHelper.hmacSha256File(currentKey, source).describe {
                            "HMAC-SHA256：${CryptoEncoding.toHex(it)}\n文件：${source.length()} 字节"
                        }
                    }
                    DigestFileAction.HMAC_VERIFY -> if (currentKey == null) {
                        "请先生成 HMAC 密钥"
                    } else {
                        when (val expected = CryptoEncoding.fromHex(currentExpectedHmac)) {
                            is CryptoResult.Failure -> "失败 [${expected.error.code}] ${expected.error.message}"
                            is CryptoResult.Success -> HmacHelper.verifySha256File(
                                currentKey, source, expected.value
                            ).describe {
                                if (it) "HMAC-SHA256 文件校验通过\n文件：${source.length()} 字节"
                                else "HMAC-SHA256 文件校验不匹配\n文件：${source.length()} 字节"
                            }
                        }
                    }
                }
            }
        }
    }

    SectionCard("摘要 / HMAC 文本演示") {
        OutlinedTextField(
            value = input,
            onValueChange = { input = it },
            label = { Text("输入文本") },
            modifier = Modifier.fillMaxWidth(),
            minLines = 3
        )
        Text("摘要算法（仅作用于 SHA-256 / SHA-512 摘要）", style = MaterialTheme.typography.labelLarge)
        OptionSelector(
            options = DigestAlgorithm.entries,
            selected = algorithm,
            label = { it.name },
            onSelect = {
                if (algorithm != it) {
                    algorithm = it
                    expectedDigest = ""
                    onClearResult()
                }
            },
            enabled = !busy
        )
        Button(
            enabled = !busy,
            onClick = {
                val currentAlgorithm = algorithm
                val currentInput = input
                runTask("计算摘要") {
                    DigestHelper.digest(currentAlgorithm, currentInput.toByteArray()).describe {
                        val hex = CryptoEncoding.toHex(it)
                        withContext(Dispatchers.Main) { expectedDigest = hex }
                        "${currentAlgorithm.name}：$hex\n已填入下方摘要校验框"
                    }
                }
            }
        ) { Text("计算摘要（${algorithm.name}）") }
        OutlinedTextField(
            value = expectedDigest,
            onValueChange = { expectedDigest = it },
            label = { Text("待校验摘要 Hex（SHA-256 64 位 / SHA-512 128 位）") },
            modifier = Modifier.fillMaxWidth(),
            textStyle = TextStyle(fontFamily = FontFamily.Monospace)
        )
        Button(
            enabled = !busy && expectedDigest.isNotBlank(),
            onClick = {
                val currentAlgorithm = algorithm
                val currentInput = input
                val currentExpected = expectedDigest.trim()
                runTask("校验摘要") {
                    when (val expected = CryptoEncoding.fromHex(currentExpected)) {
                        is CryptoResult.Failure -> "失败 [${expected.error.code}] ${expected.error.message}"
                        is CryptoResult.Success -> DigestHelper.verify(
                            currentAlgorithm, currentInput.toByteArray(), expected.value
                        ).describe {
                            if (it) "${currentAlgorithm.name} 摘要校验通过"
                            else "${currentAlgorithm.name} 摘要不匹配"
                        }
                    }
                }
            }
        ) { Text("校验摘要（${algorithm.name}）") }

        Text("HMAC-SHA256（固定算法，与上方摘要算法选择无关）", style = MaterialTheme.typography.labelLarge)
        val hmacKeyError = hmacKeyResult?.errorOrNull()
        Text(
            when {
                hmacKeyText.isBlank() -> "当前 HMAC 密钥：未生成或未填入"
                hmacKeyError != null -> "当前 HMAC 密钥：无效（${hmacKeyError.message}）"
                hmacKey != null -> "当前 HMAC 密钥：有效（HMAC-SHA256:Base64，256 位）"
                else -> "当前 HMAC 密钥：无效"
            },
            style = MaterialTheme.typography.bodySmall
        )
        OutlinedTextField(
            value = hmacKeyText,
            onValueChange = { hmacKeyText = it },
            label = { Text("HMAC 密钥 Base64（HMAC-SHA256:Base64，可编辑/粘贴替换）") },
            modifier = Modifier.fillMaxWidth(),
            minLines = 2,
            maxLines = 5,
            textStyle = TextStyle(fontFamily = FontFamily.Monospace)
        )
        OutlinedTextField(
            value = hmacBitsText,
            onValueChange = { hmacBitsText = it },
            label = { Text("HMAC 密钥位数（128..512，8 的倍数）") },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true
        )
        ButtonRow {
            OutlinedButton(
                enabled = !busy,
                onClick = {
                    val bits = hmacBitsText.trim().toIntOrNull()
                    runTask("生成 HMAC 密钥") {
                        if (bits == null) {
                            "密钥位数必须是整数"
                        } else {
                            CryptoKeyGenerator.generateHmacKey(bits).describe { key ->
                                val exported = CryptoKeyCodec.exportSecretKey(key)
                                val keyText = exported.getOrNull()
                                if (keyText == null) {
                                    val error = exported.errorOrNull()
                                    "失败 [${error?.code ?: CryptoErrorCode.KEY_ENCODING_ERROR}] " +
                                        "${error?.message ?: "密钥编码失败"}"
                                } else {
                                    withContext(Dispatchers.Main) { hmacKeyText = keyText }
                                    "已生成 HMAC-SHA256 密钥（$bits 位），Base64 密钥文本已填入下方编辑框"
                                }
                            }
                        }
                    }
                }
            ) { Text("生成 HMAC 密钥") }
            OutlinedButton(
                enabled = !busy && hmacKey != null,
                onClick = {
                    val key = hmacKey
                    if (key != null) {
                        val currentInput = input
                        runTask("计算 HMAC") {
                            HmacHelper.hmacSha256(key, currentInput.toByteArray()).describe {
                                "HMAC-SHA256：${CryptoEncoding.toHex(it)}"
                            }
                        }
                    }
                }
            ) { Text("计算 HMAC（SHA-256）") }
        }
        OutlinedTextField(
            value = expectedHmac,
            onValueChange = { expectedHmac = it },
            label = { Text("待校验 HMAC-SHA256（Hex）") },
            modifier = Modifier.fillMaxWidth(),
            textStyle = TextStyle(fontFamily = FontFamily.Monospace)
        )
        Button(
            enabled = !busy && hmacKey != null,
            onClick = {
                val key = hmacKey
                if (key != null) {
                    val currentInput = input
                    val currentExpected = expectedHmac.trim()
                    runTask("校验 HMAC") {
                        when (val expected = CryptoEncoding.fromHex(currentExpected)) {
                            is CryptoResult.Failure -> "失败 [${expected.error.code}] ${expected.error.message}"
                            is CryptoResult.Success -> HmacHelper.verifySha256(
                                key, currentInput.toByteArray(), expected.value
                            ).describe { if (it) "HMAC-SHA256 校验通过" else "HMAC-SHA256 不匹配" }
                        }
                    }
                }
            }
        ) { Text("校验 HMAC-SHA256") }
        Text(
            "提示：先点击「计算 HMAC」，将结果复制到上方输入框后再校验。",
            style = MaterialTheme.typography.bodySmall
        )
    }

    SectionCard("流式文件摘要 / HMAC（SAF）") {
        ButtonRow {
            OutlinedButton(
                enabled = !busy,
                onClick = {
                    pendingFileAction = DigestFileAction.DIGEST
                    filePicker.launch(arrayOf("*/*"))
                }
            ) { Text("选择文件计算摘要") }
            OutlinedButton(
                enabled = !busy && expectedDigest.isNotBlank(),
                onClick = {
                    pendingFileAction = DigestFileAction.VERIFY_DIGEST
                    filePicker.launch(arrayOf("*/*"))
                }
            ) { Text("选择文件校验摘要（${algorithm.name}）") }
            OutlinedButton(
                enabled = !busy && hmacKey != null,
                onClick = {
                    pendingFileAction = DigestFileAction.HMAC
                    filePicker.launch(arrayOf("*/*"))
                }
            ) { Text("选择文件计算 HMAC") }
            OutlinedButton(
                enabled = !busy && hmacKey != null && expectedHmac.isNotBlank(),
                onClick = {
                    pendingFileAction = DigestFileAction.HMAC_VERIFY
                    filePicker.launch(arrayOf("*/*"))
                }
            ) { Text("选择文件校验 HMAC") }
        }
        Text(
            "所选文件会先复制到应用外部缓存目录 Android/data/包名/cache/crypto_demo/，再通过流式 API 处理，无需存储权限。",
            style = MaterialTheme.typography.bodySmall
        )
    }

    SectionCard("流式 API（InputStream / verifyStream 文本演示）") {
        Text(
            "使用上方输入文本构造 ByteArrayInputStream，演示 digestStream / verifyStream / hmacSha256Stream / verifySha256Stream。",
            style = MaterialTheme.typography.bodySmall
        )
        ButtonRow {
            OutlinedButton(
                enabled = !busy,
                onClick = {
                    val currentAlgorithm = algorithm
                    val currentInput = input
                    runTask("流式摘要") {
                        ByteArrayInputStream(currentInput.toByteArray()).use { stream ->
                            DigestHelper.digestStream(currentAlgorithm, stream).describe { digest ->
                                val hex = CryptoEncoding.toHex(digest)
                                withContext(Dispatchers.Main) { expectedDigest = hex }
                                "${currentAlgorithm.name} digestStream：$hex"
                            }
                        }
                    }
                }
            ) { Text("digestStream") }
            OutlinedButton(
                enabled = !busy && expectedDigest.isNotBlank(),
                onClick = {
                    val currentAlgorithm = algorithm
                    val currentInput = input
                    val currentExpected = expectedDigest.trim()
                    runTask("流式摘要校验") {
                        when (val expected = CryptoEncoding.fromHex(currentExpected)) {
                            is CryptoResult.Failure -> "失败 [${expected.error.code}] ${expected.error.message}"
                            is CryptoResult.Success -> ByteArrayInputStream(currentInput.toByteArray()).use { stream ->
                                DigestHelper.verifyStream(currentAlgorithm, stream, expected.value).describe {
                                    if (it) "${currentAlgorithm.name} verifyStream 通过"
                                    else "${currentAlgorithm.name} verifyStream 不匹配"
                                }
                            }
                        }
                    }
                }
            ) { Text("verifyStream") }
            OutlinedButton(
                enabled = !busy && hmacKey != null,
                onClick = {
                    val key = hmacKey
                    if (key != null) {
                        val currentInput = input
                        runTask("流式 HMAC") {
                            ByteArrayInputStream(currentInput.toByteArray()).use { stream ->
                                HmacHelper.hmacSha256Stream(key, stream).describe {
                                    "HmacSHA256 stream：${CryptoEncoding.toHex(it)}"
                                }
                            }
                        }
                    }
                }
            ) { Text("hmacSha256Stream") }
            OutlinedButton(
                enabled = !busy && hmacKey != null && expectedHmac.isNotBlank(),
                onClick = {
                    val key = hmacKey
                    if (key != null) {
                        val currentInput = input
                        val currentExpected = expectedHmac.trim()
                        runTask("流式 HMAC 校验") {
                            when (val expected = CryptoEncoding.fromHex(currentExpected)) {
                                is CryptoResult.Failure -> "失败 [${expected.error.code}] ${expected.error.message}"
                                is CryptoResult.Success -> ByteArrayInputStream(currentInput.toByteArray()).use { stream ->
                                    HmacHelper.verifySha256Stream(key, stream, expected.value).describe {
                                        if (it) "verifySha256Stream 通过" else "verifySha256Stream 不匹配"
                                    }
                                }
                            }
                        }
                    }
                }
            ) { Text("verifySha256Stream") }
        }
    }
}

// ==================== 对称加密 ====================

private enum class SymmetricFileAction { ENCRYPT, DECRYPT }

@Composable
private fun SymmetricTab(
    busy: Boolean,
    runTask: (String, suspend () -> String) -> Unit,
    onClearResult: () -> Unit
) {
    val context = LocalContext.current
    val cacheDir = remember { cryptoWorkDir(context) }
    var algorithm by remember { mutableStateOf(SymmetricAlgorithm.AES_256_GCM) }
    var keyText by remember { mutableStateOf("") }
    val keyResult = remember(keyText, algorithm) {
        keyText.trim().takeIf { it.isNotEmpty() }?.let { parseAesKey(it, algorithm) }
    }
    val key = keyResult?.getOrNull()
    var plaintext by remember { mutableStateOf("PandaUtils AES 对称加密演示") }
    var aad by remember { mutableStateOf("") }
    var envelope by remember { mutableStateOf("") }
    var aesBitsText by remember { mutableStateOf("256") }
    var streamCipherBase64 by remember { mutableStateOf("") }
    var compressFile by remember { mutableStateOf(true) }
    var pendingFileAction by remember { mutableStateOf<SymmetricFileAction?>(null) }

    val filePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        val action = pendingFileAction
        val currentKey = key
        val currentAlgorithm = algorithm
        val currentAad = aad.takeIf { it.isNotEmpty() }?.toByteArray()
        val currentCompress = compressFile
        if (uri != null && action != null && currentKey != null) {
            runTask(if (action == SymmetricFileAction.ENCRYPT) "文件加密" else "文件解密") {
                val source = copyUriToCache(context, uri, cacheDir, "symmetric_${System.currentTimeMillis()}.bin")
                val timestamp = System.currentTimeMillis()
                when (action) {
                    SymmetricFileAction.ENCRYPT -> {
                        val target = File(cacheDir, "encrypted_$timestamp.pndf")
                        SymmetricCrypto.encryptFile(
                            source, target, currentKey, currentAlgorithm, currentAad,
                            compress = currentCompress
                        ).describe {
                            val mode = if (currentCompress) "zlib 压缩后加密" else "未压缩"
                            "文件加密成功（$mode）\n输出：${target.absolutePath}\n" +
                                "大小：${target.length()} 字节（原文件 ${source.length()} 字节）"
                        }
                    }
                    SymmetricFileAction.DECRYPT -> {
                        val target = File(cacheDir, "decrypted_$timestamp.bin")
                        SymmetricCrypto.decryptFile(source, target, currentKey, currentAad).describe {
                            "文件解密成功\n输出：${target.absolutePath}\n大小：${target.length()} 字节"
                        }
                    }
                }
            }
        }
    }

    SectionCard("AES 对称加密（自描述信封 PDCR1）") {
        Text("算法", style = MaterialTheme.typography.labelLarge)
        OptionSelector(
            options = SymmetricAlgorithm.entries,
            selected = algorithm,
            label = { it.name },
            onSelect = {
                if (algorithm != it) {
                    algorithm = it
                    aesBitsText = it.keyBits.toString()
                    keyText = ""
                    onClearResult()
                }
            },
            enabled = !busy
        )
        OutlinedTextField(
            value = aesBitsText,
            onValueChange = { aesBitsText = it },
            label = { Text("生成 AES 密钥位数（128 / 256，需与所选算法一致）") },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true
        )
        val keyError = keyResult?.errorOrNull()
        Text(
            when {
                keyText.isBlank() -> "当前密钥：未生成或未填入"
                keyError != null -> "当前密钥：无效（${keyError.message}）"
                key != null -> "当前密钥：有效（${algorithm.name}）"
                else -> "当前密钥：无效"
            },
            style = MaterialTheme.typography.bodySmall
        )
        OutlinedTextField(
            value = keyText,
            onValueChange = { keyText = it },
            label = { Text("AES 密钥 Base64（AES-128/AES-256:Base64，可编辑/粘贴替换）") },
            modifier = Modifier.fillMaxWidth(),
            minLines = 2,
            maxLines = 5,
            textStyle = TextStyle(fontFamily = FontFamily.Monospace)
        )
        OutlinedTextField(
            value = plaintext,
            onValueChange = { plaintext = it },
            label = { Text("明文文本") },
            modifier = Modifier.fillMaxWidth(),
            minLines = 3
        )
        OutlinedTextField(
            value = aad,
            onValueChange = { aad = it },
            label = { Text("附加认证数据 AAD（可留空）") },
            modifier = Modifier.fillMaxWidth()
        )
        OutlinedTextField(
            value = envelope,
            onValueChange = { envelope = it },
            label = { Text("密文信封 PDCR1.*（可粘贴其他密文）") },
            modifier = Modifier.fillMaxWidth(),
            minLines = 3,
            textStyle = TextStyle(fontFamily = FontFamily.Monospace)
        )
        ButtonRow {
            OutlinedButton(
                enabled = !busy,
                onClick = {
                    val currentAlgorithm = algorithm
                    val bits = aesBitsText.trim().toIntOrNull()
                    runTask("生成 AES 密钥") {
                        if (bits == null) {
                            "AES 密钥位数必须是整数"
                        } else {
                            CryptoKeyGenerator.generateAesKey(bits).describe { generated ->
                                val exported = CryptoKeyCodec.exportSecretKey(generated)
                                val exportedText = exported.getOrNull()
                                if (exportedText == null) {
                                    val error = exported.errorOrNull()
                                    "失败 [${error?.code ?: CryptoErrorCode.KEY_ENCODING_ERROR}] " +
                                        "${error?.message ?: "密钥编码失败"}"
                                } else {
                                    withContext(Dispatchers.Main) { keyText = exportedText }
                                    "已生成 AES-$bits 位密钥（当前算法 ${currentAlgorithm.name} 需要 ${currentAlgorithm.keyBits} 位），" +
                                        "Base64 密钥文本已填入下方编辑框"
                                }
                            }
                        }
                    }
                }
            ) { Text("生成 AES 密钥") }
            Button(
                enabled = !busy && key != null,
                onClick = {
                    val currentKey = key
                    if (currentKey != null) {
                        val currentAlgorithm = algorithm
                        val currentPlaintext = plaintext
                        val currentAad = aad.takeIf { it.isNotEmpty() }?.toByteArray()
                        runTask("加密文本") {
                            SymmetricCrypto.encrypt(
                                currentPlaintext.toByteArray(), currentKey, currentAlgorithm, currentAad
                            ).describe { encrypted ->
                                withContext(Dispatchers.Main) { envelope = encrypted }
                                "加密成功，已写入下方信封文本框\n$encrypted"
                            }
                        }
                    }
                }
            ) { Text("加密文本") }
            OutlinedButton(
                enabled = !busy && key != null && envelope.isNotBlank(),
                onClick = {
                    val currentKey = key
                    val currentEnvelope = envelope.trim()
                    if (currentKey != null) {
                        val currentAad = aad.takeIf { it.isNotEmpty() }?.toByteArray()
                        runTask("解密文本") {
                            SymmetricCrypto.decrypt(currentEnvelope, currentKey, currentAad).describe {
                                "解密成功：${it.toDisplayText()}"
                            }
                        }
                    }
                }
            ) { Text("解密文本") }
        }
    }

    SectionCard("流式文件加密（PNDF，仅 AES-GCM）") {
        FilterChip(
            selected = compressFile,
            onClick = { compressFile = !compressFile },
            enabled = !busy,
            label = { Text("加密前 zlib 压缩（减小密文体积，解密自动识别）") }
        )
        ButtonRow {
            OutlinedButton(
                enabled = !busy && key != null,
                onClick = {
                    pendingFileAction = SymmetricFileAction.ENCRYPT
                    filePicker.launch(arrayOf("*/*"))
                }
            ) { Text("选择文件加密") }
            OutlinedButton(
                enabled = !busy && key != null,
                onClick = {
                    pendingFileAction = SymmetricFileAction.DECRYPT
                    filePicker.launch(arrayOf("*/*"))
                }
            ) { Text("选择文件解密") }
        }
        Text(
            "输出到应用外部缓存目录 Android/data/包名/cache/crypto_demo/ 下；AES-CBC-HMAC 不支持流式文件格式。" +
                "开启压缩时使用 PNDF2 格式，解密自动识别，无需手动开关。",
            style = MaterialTheme.typography.bodySmall
        )
    }

    SectionCard("流式 API（encryptStream / decryptStream 文本演示）") {
        Text(
            "以上方明文文本字节构造流，输出 PNDF 二进制流后以 Base64 显示；使用上方当前密钥、算法与 AAD。",
            style = MaterialTheme.typography.bodySmall
        )
        OutlinedTextField(
            value = streamCipherBase64,
            onValueChange = { streamCipherBase64 = it },
            label = { Text("流式密文 Base64（可编辑/粘贴）") },
            modifier = Modifier.fillMaxWidth(),
            minLines = 2,
            maxLines = 5,
            textStyle = TextStyle(fontFamily = FontFamily.Monospace)
        )
        ButtonRow {
            Button(
                enabled = !busy && key != null,
                onClick = {
                    val currentKey = key
                    if (currentKey != null) {
                        val currentAlgorithm = algorithm
                        val currentPlaintext = plaintext
                        val currentAad = aad.takeIf { it.isNotEmpty() }?.toByteArray()
                        val currentCompress = compressFile
                        runTask("流式加密") {
                            val output = ByteArrayOutputStream()
                            val result = ByteArrayInputStream(currentPlaintext.toByteArray()).use { input ->
                                SymmetricCrypto.encryptStream(
                                    input, output, currentKey, currentAlgorithm, currentAad,
                                    compress = currentCompress
                                )
                            }
                            result.describe {
                                val bytes = output.toByteArray()
                                val encoded = CryptoEncoding.toBase64(bytes)
                                withContext(Dispatchers.Main) { streamCipherBase64 = encoded }
                                "流式加密成功（${bytes.size} 字节，算法 ${currentAlgorithm.name}），Base64 已写入上方"
                            }
                        }
                    }
                }
            ) { Text("流式加密文本") }
            OutlinedButton(
                enabled = !busy && key != null && streamCipherBase64.isNotBlank(),
                onClick = {
                    val currentKey = key
                    if (currentKey != null) {
                        val currentAad = aad.takeIf { it.isNotEmpty() }?.toByteArray()
                        val currentCipher = streamCipherBase64.trim()
                        runTask("流式解密") {
                            when (val decoded = CryptoEncoding.fromBase64(currentCipher)) {
                                is CryptoResult.Failure -> "失败 [${decoded.error.code}] ${decoded.error.message}"
                                is CryptoResult.Success -> {
                                    val output = ByteArrayOutputStream()
                                    val result = ByteArrayInputStream(decoded.value).use { input ->
                                        SymmetricCrypto.decryptStream(input, output, currentKey, currentAad)
                                    }
                                    result.describe {
                                        "流式解密成功：${output.toByteArray().toDisplayText()}"
                                    }
                                }
                            }
                        }
                    }
                }
            ) { Text("流式解密文本") }
        }
    }
}

// ==================== 口令加密 ====================

@Composable
private fun PasswordTab(
    busy: Boolean,
    runTask: (String, suspend () -> String) -> Unit,
    onClearResult: () -> Unit
) {
    val context = LocalContext.current
    val cacheDir = remember { cryptoWorkDir(context) }
    var algorithm by remember { mutableStateOf(SymmetricAlgorithm.AES_256_GCM) }
    var password by remember { mutableStateOf("panda-demo-password") }
    var iterationsText by remember { mutableStateOf("600000") }
    var plaintext by remember { mutableStateOf("PandaUtils PBKDF2 口令加密演示") }
    var aad by remember { mutableStateOf("") }
    var envelope by remember { mutableStateOf("") }
    var streamCipherBase64 by remember { mutableStateOf("") }
    var compressFile by remember { mutableStateOf(true) }
    var pendingFileAction by remember { mutableStateOf<SymmetricFileAction?>(null) }

    val filePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        val action = pendingFileAction
        val currentPassword = password
        val currentAlgorithm = algorithm
        val currentAad = aad.takeIf { it.isNotEmpty() }?.toByteArray()
        val currentIterations = iterationsText.trim().toIntOrNull()
        val currentCompress = compressFile
        if (uri != null && action != null) {
            runTask(if (action == SymmetricFileAction.ENCRYPT) "口令文件加密" else "口令文件解密") {
                if (currentPassword.isEmpty()) {
                    "请输入口令"
                } else {
                    val source = copyUriToCache(context, uri, cacheDir, "password_${System.currentTimeMillis()}.bin")
                    val timestamp = System.currentTimeMillis()
                    when (action) {
                        SymmetricFileAction.ENCRYPT -> {
                            if (currentIterations == null) {
                                "迭代次数必须是整数"
                            } else {
                                val target = File(cacheDir, "password_encrypted_$timestamp.pndf")
                                SymmetricCrypto.encryptFileWithPassword(
                                    source, target, currentPassword, currentAlgorithm,
                                    currentIterations, currentAad, compress = currentCompress
                                ).describe {
                                    val mode = if (currentCompress) "zlib 压缩后加密" else "未压缩"
                                    "文件加密成功（PBKDF2-HMAC-SHA256，$currentIterations 次，$mode）\n" +
                                        "输出：${target.absolutePath}\n" +
                                        "大小：${target.length()} 字节（原文件 ${source.length()} 字节）"
                                }
                            }
                        }
                        SymmetricFileAction.DECRYPT -> {
                            val target = File(cacheDir, "password_decrypted_$timestamp.bin")
                            SymmetricCrypto.decryptFileWithPassword(
                                source, target, currentPassword, currentAad
                            ).describe {
                                "文件解密成功\n输出：${target.absolutePath}\n大小：${target.length()} 字节"
                            }
                        }
                    }
                }
            }
        }
    }

    SectionCard("PBKDF2-HMAC-SHA256 口令加密") {
        Text("算法", style = MaterialTheme.typography.labelLarge)
        OptionSelector(
            options = SymmetricAlgorithm.entries,
            selected = algorithm,
            label = { it.name },
            onSelect = {
                if (algorithm != it) {
                    algorithm = it
                    onClearResult()
                }
            },
            enabled = !busy
        )
        OutlinedTextField(
            value = password,
            onValueChange = { password = it },
            label = { Text("口令") },
            modifier = Modifier.fillMaxWidth()
        )
        OutlinedTextField(
            value = iterationsText,
            onValueChange = { iterationsText = it },
            label = { Text("PBKDF2 迭代次数（100000..2000000，默认 600000）") },
            modifier = Modifier.fillMaxWidth()
        )
        OutlinedTextField(
            value = plaintext,
            onValueChange = { plaintext = it },
            label = { Text("明文文本") },
            modifier = Modifier.fillMaxWidth(),
            minLines = 3
        )
        OutlinedTextField(
            value = aad,
            onValueChange = { aad = it },
            label = { Text("附加认证数据 AAD（可留空）") },
            modifier = Modifier.fillMaxWidth()
        )
        OutlinedTextField(
            value = envelope,
            onValueChange = { envelope = it },
            label = { Text("口令密文信封 PDCR1.*") },
            modifier = Modifier.fillMaxWidth(),
            minLines = 3,
            textStyle = TextStyle(fontFamily = FontFamily.Monospace)
        )
        ButtonRow {
            Button(
                enabled = !busy,
                onClick = {
                    val currentPassword = password
                    val currentAlgorithm = algorithm
                    val currentPlaintext = plaintext
                    val currentAad = aad.takeIf { it.isNotEmpty() }?.toByteArray()
                    val iterations = iterationsText.trim().toIntOrNull()
                    if (iterations == null) {
                        runTask("口令加密") { "迭代次数必须是整数" }
                    } else {
                        runTask("口令加密") {
                            if (currentPassword.isEmpty()) {
                                "请输入口令"
                            } else {
                                SymmetricCrypto.encryptWithPassword(
                                    currentPlaintext.toByteArray(), currentPassword,
                                    currentAlgorithm, iterations, currentAad
                                ).describe { encrypted ->
                                    withContext(Dispatchers.Main) { envelope = encrypted }
                                    "加密成功（PBKDF2-HMAC-SHA256，$iterations 次）\n$encrypted"
                                }
                            }
                        }
                    }
                }
            ) { Text("加密文本") }
            OutlinedButton(
                enabled = !busy && envelope.isNotBlank(),
                onClick = {
                    val currentPassword = password
                    val currentEnvelope = envelope.trim()
                    val currentAad = aad.takeIf { it.isNotEmpty() }?.toByteArray()
                    runTask("口令解密") {
                        if (currentPassword.isEmpty()) {
                            "请输入口令"
                        } else {
                            SymmetricCrypto.decryptWithPassword(
                                currentEnvelope, currentPassword, currentAad
                            ).describe { "解密成功：${it.toDisplayText()}" }
                        }
                    }
                }
            ) { Text("解密文本") }
        }
    }

    SectionCard("流式口令文件加密（SAF）") {
        FilterChip(
            selected = compressFile,
            onClick = { compressFile = !compressFile },
            enabled = !busy,
            label = { Text("加密前 zlib 压缩（减小密文体积，解密自动识别）") }
        )
        ButtonRow {
            OutlinedButton(
                enabled = !busy,
                onClick = {
                    pendingFileAction = SymmetricFileAction.ENCRYPT
                    filePicker.launch(arrayOf("*/*"))
                }
            ) { Text("选择文件口令加密") }
            OutlinedButton(
                enabled = !busy,
                onClick = {
                    pendingFileAction = SymmetricFileAction.DECRYPT
                    filePicker.launch(arrayOf("*/*"))
                }
            ) { Text("选择文件口令解密") }
        }
        Text(
            "文件仅支持 AES-GCM 分块加密；解密时从文件头读取算法、盐、迭代次数与压缩标记。",
            style = MaterialTheme.typography.bodySmall
        )
    }

    SectionCard("流式口令加密（Stream + String / CharArray 重载）") {
        Text(
            "以上方明文文本构造流，输出 PNDF 口令密文并以 Base64 显示；使用上方口令、算法、迭代次数、AAD 与压缩开关。",
            style = MaterialTheme.typography.bodySmall
        )
        OutlinedTextField(
            value = streamCipherBase64,
            onValueChange = { streamCipherBase64 = it },
            label = { Text("流式口令密文 Base64（可编辑/粘贴）") },
            modifier = Modifier.fillMaxWidth(),
            minLines = 2,
            maxLines = 5,
            textStyle = TextStyle(fontFamily = FontFamily.Monospace)
        )
        ButtonRow {
            Button(
                enabled = !busy && password.isNotEmpty(),
                onClick = {
                    val currentPassword = password
                    val currentAlgorithm = algorithm
                    val currentPlaintext = plaintext
                    val currentAad = aad.takeIf { it.isNotEmpty() }?.toByteArray()
                    val currentIterations = iterationsText.trim().toIntOrNull()
                    val currentCompress = compressFile
                    runTask("口令流式加密 String") {
                        if (currentIterations == null) {
                            "迭代次数必须是整数"
                        } else {
                            val output = ByteArrayOutputStream()
                            val result = ByteArrayInputStream(currentPlaintext.toByteArray()).use { input ->
                                SymmetricCrypto.encryptStreamWithPassword(
                                    input, output, currentPassword, currentAlgorithm,
                                    currentIterations, currentAad, compress = currentCompress
                                )
                            }
                            result.describe {
                                val encoded = CryptoEncoding.toBase64(output.toByteArray())
                                withContext(Dispatchers.Main) { streamCipherBase64 = encoded }
                                "流式口令加密成功（String 重载，${output.size()} 字节），Base64 已写入上方"
                            }
                        }
                    }
                }
            ) { Text("流式加密（String）") }
            OutlinedButton(
                enabled = !busy && password.isNotEmpty(),
                onClick = {
                    val currentPassword = password
                    val currentAlgorithm = algorithm
                    val currentPlaintext = plaintext
                    val currentAad = aad.takeIf { it.isNotEmpty() }?.toByteArray()
                    val currentIterations = iterationsText.trim().toIntOrNull()
                    val currentCompress = compressFile
                    runTask("口令流式加密 CharArray") {
                        if (currentIterations == null) {
                            "迭代次数必须是整数"
                        } else {
                            val chars = currentPassword.toCharArray()
                            try {
                                val output = ByteArrayOutputStream()
                                val result = ByteArrayInputStream(currentPlaintext.toByteArray()).use { input ->
                                    SymmetricCrypto.encryptStreamWithPassword(
                                        input, output, chars, currentAlgorithm,
                                        currentIterations, currentAad, compress = currentCompress
                                    )
                                }
                                result.describe {
                                    val encoded = CryptoEncoding.toBase64(output.toByteArray())
                                    withContext(Dispatchers.Main) { streamCipherBase64 = encoded }
                                    "流式口令加密成功（CharArray 重载，${output.size()} 字节），Base64 已写入上方"
                                }
                            } finally {
                                chars.fill('\u0000')
                            }
                        }
                    }
                }
            ) { Text("流式加密（CharArray）") }
        }
        ButtonRow {
            OutlinedButton(
                enabled = !busy && password.isNotEmpty() && streamCipherBase64.isNotBlank(),
                onClick = {
                    val currentPassword = password
                    val currentAad = aad.takeIf { it.isNotEmpty() }?.toByteArray()
                    val currentCipher = streamCipherBase64.trim()
                    runTask("口令流式解密 String") {
                        when (val decoded = CryptoEncoding.fromBase64(currentCipher)) {
                            is CryptoResult.Failure -> "失败 [${decoded.error.code}] ${decoded.error.message}"
                            is CryptoResult.Success -> {
                                val output = ByteArrayOutputStream()
                                val result = ByteArrayInputStream(decoded.value).use { input ->
                                    SymmetricCrypto.decryptStreamWithPassword(
                                        input, output, currentPassword, currentAad
                                    )
                                }
                                result.describe {
                                    "流式口令解密成功（String 重载）：${output.toByteArray().toDisplayText()}"
                                }
                            }
                        }
                    }
                }
            ) { Text("流式解密（String）") }
            OutlinedButton(
                enabled = !busy && password.isNotEmpty() && streamCipherBase64.isNotBlank(),
                onClick = {
                    val currentPassword = password
                    val currentAad = aad.takeIf { it.isNotEmpty() }?.toByteArray()
                    val currentCipher = streamCipherBase64.trim()
                    runTask("口令流式解密 CharArray") {
                        when (val decoded = CryptoEncoding.fromBase64(currentCipher)) {
                            is CryptoResult.Failure -> "失败 [${decoded.error.code}] ${decoded.error.message}"
                            is CryptoResult.Success -> {
                                val chars = currentPassword.toCharArray()
                                try {
                                    val output = ByteArrayOutputStream()
                                    val result = ByteArrayInputStream(decoded.value).use { input ->
                                        SymmetricCrypto.decryptStreamWithPassword(
                                            input, output, chars, currentAad
                                        )
                                    }
                                    result.describe {
                                        "流式口令解密成功（CharArray 重载）：${output.toByteArray().toDisplayText()}"
                                    }
                                } finally {
                                    chars.fill('\u0000')
                                }
                            }
                        }
                    }
                }
            ) { Text("流式解密（CharArray）") }
        }
    }
}

// ==================== 非对称加密 / 签名 ====================

private enum class KeyChoice(val label: String) {
    RSA_3072("RSA-3072"),
    EC_P256("EC P-256"),
    EC_P384("EC P-384")
}

private enum class AsymmetricFileAction { SIGN, VERIFY }

@Composable
private fun AsymmetricTab(
    busy: Boolean,
    runTask: (String, suspend () -> String) -> Unit,
    onClearResult: () -> Unit
) {
    val context = LocalContext.current
    val cacheDir = remember { cryptoWorkDir(context) }
    var keyChoice by remember { mutableStateOf(KeyChoice.RSA_3072) }
    var rsaBitsText by remember { mutableStateOf("3072") }
    var publicKeyText by remember { mutableStateOf("") }
    var privateKeyText by remember { mutableStateOf("") }
    var publicPemText by remember { mutableStateOf("") }
    var privatePemText by remember { mutableStateOf("") }
    val publicKeyResult = remember(publicKeyText) {
        publicKeyText.trim().takeIf { it.isNotEmpty() }?.let { CryptoKeyCodec.importPublicKey(it) }
    }
    val privateKeyResult = remember(privateKeyText) {
        privateKeyText.trim().takeIf { it.isNotEmpty() }?.let { CryptoKeyCodec.importPrivateKey(it) }
    }
    val expectedKeyAlgorithm = if (keyChoice == KeyChoice.RSA_3072) "RSA" else "EC"
    val importedPublicKey = publicKeyResult?.getOrNull()
    val importedPrivateKey = privateKeyResult?.getOrNull()
    val publicKey = importedPublicKey?.takeIf { it.algorithm == expectedKeyAlgorithm }
    val privateKey = importedPrivateKey?.takeIf { it.algorithm == expectedKeyAlgorithm }
    val publicKeyError = publicKeyResult?.errorOrNull()
    val privateKeyError = privateKeyResult?.errorOrNull()
    val publicKeyStatus = when {
        publicKeyText.isBlank() -> "未生成或未填入"
        publicKeyError != null -> "无效（${publicKeyError.message}）"
        importedPublicKey == null -> "无效"
        publicKey == null -> "算法不匹配（当前选择 ${keyChoice.label}，公钥为 ${importedPublicKey.algorithm}）"
        else -> "有效（${publicKey.algorithm}）"
    }
    val privateKeyStatus = when {
        privateKeyText.isBlank() -> "未生成或未填入"
        privateKeyError != null -> "无效（${privateKeyError.message}）"
        importedPrivateKey == null -> "无效"
        privateKey == null -> "算法不匹配（当前选择 ${keyChoice.label}，私钥为 ${importedPrivateKey.algorithm}）"
        else -> "有效（${privateKey.algorithm}）"
    }
    var plaintext by remember { mutableStateOf("PandaUtils 非对称加密与签名演示") }
    var ciphertextBase64 by remember { mutableStateOf("") }
    var signatureAlgorithm by remember { mutableStateOf(SignatureAlgorithm.RSA_PSS_SHA256) }
    var signatureBase64 by remember { mutableStateOf("") }
    var pendingFileAction by remember { mutableStateOf<AsymmetricFileAction?>(null) }

    val filePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        val action = pendingFileAction
        val currentPublic = publicKey
        val currentPrivate = privateKey
        val currentAlgorithm = signatureAlgorithm
        val currentSignature = signatureBase64.trim()
        if (uri != null && action != null) {
            when (action) {
                AsymmetricFileAction.SIGN -> if (currentPrivate != null) {
                    runTask("文件签名") {
                        val source = copyUriToCache(
                            context, uri, cacheDir, "signature_${System.currentTimeMillis()}.bin"
                        )
                        SignatureHelper.signFile(
                            source, currentPrivate, currentAlgorithm
                        ).describe { signature ->
                            val encoded = CryptoEncoding.toBase64(signature)
                            withContext(Dispatchers.Main) { signatureBase64 = encoded }
                            "文件签名成功（${currentAlgorithm.name}）\n$encoded\n文件大小：${source.length()} 字节"
                        }
                    }
                }
                AsymmetricFileAction.VERIFY -> if (currentPublic != null) {
                    runTask("文件验签") {
                        val source = copyUriToCache(
                            context, uri, cacheDir, "signature_${System.currentTimeMillis()}.bin"
                        )
                        when (val decoded = CryptoEncoding.fromBase64(currentSignature)) {
                            is CryptoResult.Failure -> "失败 [${decoded.error.code}] ${decoded.error.message}"
                            is CryptoResult.Success -> SignatureHelper.verifyFile(
                                source, decoded.value, currentPublic, currentAlgorithm
                            ).describe { if (it) "文件验签通过" else "文件验签不通过" }
                        }
                    }
                }
            }
        }
    }

    SectionCard("RSA / EC 密钥生成") {
        Text("密钥类型", style = MaterialTheme.typography.labelLarge)
        OptionSelector(
            options = KeyChoice.entries,
            selected = keyChoice,
            label = { it.label },
            onSelect = {
                if (keyChoice != it) {
                    keyChoice = it
                    publicKeyText = ""
                    privateKeyText = ""
                    ciphertextBase64 = ""
                    signatureBase64 = ""
                    onClearResult()
                }
            },
            enabled = !busy
        )
        Text(
            "公钥：$publicKeyStatus\n私钥：$privateKeyStatus",
            style = MaterialTheme.typography.bodySmall
        )
        if (keyChoice == KeyChoice.RSA_3072) {
            OutlinedTextField(
                value = rsaBitsText,
                onValueChange = { rsaBitsText = it },
                label = { Text("RSA 密钥位数（2048 / 3072 / 4096）") },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true
            )
        }
        Button(
            enabled = !busy,
            onClick = {
                val currentChoice = keyChoice
                val rsaBits = rsaBitsText.trim().toIntOrNull()
                runTask("生成密钥对") {
                    if (currentChoice == KeyChoice.RSA_3072 && rsaBits == null) {
                        "RSA 位数必须是整数"
                    } else {
                        when (currentChoice) {
                            KeyChoice.RSA_3072 -> CryptoKeyGenerator.generateRsaKeyPair(rsaBits ?: 3072)
                            KeyChoice.EC_P256 -> CryptoKeyGenerator.generateEcKeyPair(EcCurve.P256)
                            KeyChoice.EC_P384 -> CryptoKeyGenerator.generateEcKeyPair(EcCurve.P384)
                        }.describe { generated ->
                            val defaultSignature = when (currentChoice) {
                                KeyChoice.RSA_3072 -> SignatureAlgorithm.RSA_PSS_SHA256
                                KeyChoice.EC_P256 -> SignatureAlgorithm.ECDSA_SHA256
                                KeyChoice.EC_P384 -> SignatureAlgorithm.ECDSA_SHA384
                            }
                            val publicExport = CryptoKeyCodec.exportPublicKeyBase64(generated.public)
                            val privateExport = CryptoKeyCodec.exportPrivateKeyBase64(generated.private)
                            val publicBase64 = publicExport.getOrNull()
                            val privateBase64 = privateExport.getOrNull()
                            if (publicBase64 == null || privateBase64 == null) {
                                val error = publicExport.errorOrNull() ?: privateExport.errorOrNull()
                                "失败 [${error?.code ?: CryptoErrorCode.KEY_ENCODING_ERROR}] " +
                                    "${error?.message ?: "密钥编码失败"}"
                            } else {
                                val publicPem = CryptoKeyCodec.exportPublicKeyPem(generated.public).getOrNull().orEmpty()
                                val privatePem = CryptoKeyCodec.exportPrivateKeyPem(generated.private).getOrNull().orEmpty()
                                withContext(Dispatchers.Main) {
                                    publicKeyText = publicBase64
                                    privateKeyText = privateBase64
                                    publicPemText = publicPem
                                    privatePemText = privatePem
                                    signatureAlgorithm = defaultSignature
                                    ciphertextBase64 = ""
                                    signatureBase64 = ""
                                }
                                val label = if (currentChoice == KeyChoice.RSA_3072) {
                                    "RSA-${rsaBits ?: 3072}"
                                } else {
                                    currentChoice.label
                                }
                                "已生成 $label 密钥对，Base64 与 PEM 已填入下方编辑框\n" +
                                    "（私钥仅用于本地演示，请勿用于生产密钥）"
                            }
                        }
                    }
                }
            }
        ) { Text("生成密钥对") }
        OutlinedTextField(
            value = publicKeyText,
            onValueChange = { publicKeyText = it },
            label = { Text("公钥 Base64（X.509 DER，可编辑/粘贴替换）") },
            modifier = Modifier.fillMaxWidth(),
            minLines = 2,
            maxLines = 5,
            textStyle = TextStyle(fontFamily = FontFamily.Monospace)
        )
        OutlinedTextField(
            value = privateKeyText,
            onValueChange = { privateKeyText = it },
            label = { Text("私钥 Base64（PKCS#8 DER，可编辑/粘贴替换）") },
            modifier = Modifier.fillMaxWidth(),
            minLines = 3,
            maxLines = 8,
            textStyle = TextStyle(fontFamily = FontFamily.Monospace)
        )
        Text(
            "编辑框中的密钥可直接复制、粘贴替换，后续加解密、签名和验签都会使用编辑框当前内容。",
            style = MaterialTheme.typography.bodySmall
        )
        ButtonRow {
            OutlinedButton(
                enabled = !busy && (publicPemText.isNotBlank() || privatePemText.isNotBlank()),
                onClick = {
                    val pemPub = publicPemText
                    val pemPri = privatePemText
                    runTask("从 PEM 导入密钥") {
                        val pub = CryptoKeyCodec.importPublicKey(pemPub)
                        val pri = CryptoKeyCodec.importPrivateKey(pemPri)
                        val pubKey = pub.getOrNull()
                        val priKey = pri.getOrNull()
                        if (pubKey == null || priKey == null) {
                            val error = pub.errorOrNull() ?: pri.errorOrNull()
                            "失败 [${error?.code ?: CryptoErrorCode.KEY_ENCODING_ERROR}] " +
                                "${error?.message ?: "PEM 导入失败"}"
                        } else {
                            val pubB64 = CryptoKeyCodec.exportPublicKeyBase64(pubKey).getOrNull()
                            val priB64 = CryptoKeyCodec.exportPrivateKeyBase64(priKey).getOrNull()
                            if (pubB64 == null || priB64 == null) {
                                "PEM 已解析但重新导出 Base64 失败"
                            } else {
                                withContext(Dispatchers.Main) {
                                    publicKeyText = pubB64
                                    privateKeyText = priB64
                                }
                                "PEM 导入成功：公钥 ${pubKey.algorithm} / 私钥 ${priKey.algorithm}，已回填上方 Base64 编辑框"
                            }
                        }
                    }
                }
            ) { Text("从 PEM 导入并回填 Base64") }
        }
        OutlinedTextField(
            value = publicPemText,
            onValueChange = { publicPemText = it },
            label = { Text("公钥 PEM（可编辑/粘贴导入）") },
            modifier = Modifier.fillMaxWidth(),
            minLines = 2,
            maxLines = 6,
            textStyle = TextStyle(fontFamily = FontFamily.Monospace)
        )
        OutlinedTextField(
            value = privatePemText,
            onValueChange = { privatePemText = it },
            label = { Text("私钥 PEM（PKCS#8，可编辑/粘贴导入）") },
            modifier = Modifier.fillMaxWidth(),
            minLines = 3,
            maxLines = 8,
            textStyle = TextStyle(fontFamily = FontFamily.Monospace)
        )
    }

    SectionCard("RSA-OAEP（SHA-256 + MGF1-SHA256，仅短数据）") {
        OutlinedTextField(
            value = plaintext,
            onValueChange = { plaintext = it },
            label = { Text("明文 / 待签名文本") },
            modifier = Modifier.fillMaxWidth(),
            minLines = 3
        )
        OutlinedTextField(
            value = ciphertextBase64,
            onValueChange = { ciphertextBase64 = it },
            label = { Text("RSA-OAEP 密文（Base64）") },
            modifier = Modifier.fillMaxWidth(),
            textStyle = TextStyle(fontFamily = FontFamily.Monospace)
        )
        ButtonRow {
            Button(
                enabled = !busy && publicKey != null,
                onClick = {
                    val currentPublicKey = publicKey
                    if (currentPublicKey != null) {
                        val currentPlaintext = plaintext
                        runTask("RSA-OAEP 加密") {
                            AsymmetricCrypto.rsaOaepEncrypt(currentPlaintext.toByteArray(), currentPublicKey)
                                .describe { ciphertext ->
                                    val encoded = CryptoEncoding.toBase64(ciphertext)
                                    withContext(Dispatchers.Main) { ciphertextBase64 = encoded }
                                    "加密成功（Base64）：\n$encoded"
                                }
                        }
                    }
                }
            ) { Text("RSA-OAEP 加密") }
            OutlinedButton(
                enabled = !busy && privateKey != null && ciphertextBase64.isNotBlank(),
                onClick = {
                    val currentPrivateKey = privateKey
                    if (currentPrivateKey != null) {
                        val currentCiphertext = ciphertextBase64.trim()
                        runTask("RSA-OAEP 解密") {
                            when (val decoded = CryptoEncoding.fromBase64(currentCiphertext)) {
                                is CryptoResult.Failure -> "失败 [${decoded.error.code}] ${decoded.error.message}"
                                is CryptoResult.Success -> AsymmetricCrypto.rsaOaepDecrypt(
                                    decoded.value, currentPrivateKey
                                ).describe { "解密成功：${it.toDisplayText()}" }
                            }
                        }
                    }
                }
            ) { Text("RSA-OAEP 解密") }
        }
    }

    SectionCard("数字签名 / 验签（支持文件流式）") {
        Text("签名算法", style = MaterialTheme.typography.labelLarge)
        OptionSelector(
            options = SignatureAlgorithm.entries,
            selected = signatureAlgorithm,
            label = { signatureLabel(it) },
            onSelect = {
                if (signatureAlgorithm != it) {
                    signatureAlgorithm = it
                    onClearResult()
                }
            },
            enabled = !busy
        )
        OutlinedTextField(
            value = signatureBase64,
            onValueChange = { signatureBase64 = it },
            label = { Text("签名结果（Base64）") },
            modifier = Modifier.fillMaxWidth(),
            textStyle = TextStyle(fontFamily = FontFamily.Monospace)
        )
        ButtonRow {
            Button(
                enabled = !busy && privateKey != null,
                onClick = {
                    val currentPrivateKey = privateKey
                    if (currentPrivateKey != null) {
                        val currentAlgorithm = signatureAlgorithm
                        val currentPlaintext = plaintext
                        runTask("签名") {
                            SignatureHelper.sign(
                                currentPlaintext.toByteArray(), currentPrivateKey, currentAlgorithm
                            ).describe { signature ->
                                val encoded = CryptoEncoding.toBase64(signature)
                                withContext(Dispatchers.Main) { signatureBase64 = encoded }
                                "签名成功（${currentAlgorithm.name}）\n$encoded"
                            }
                        }
                    }
                }
            ) { Text("签名") }
            OutlinedButton(
                enabled = !busy && publicKey != null && signatureBase64.isNotBlank(),
                onClick = {
                    val currentPublicKey = publicKey
                    if (currentPublicKey != null) {
                        val currentAlgorithm = signatureAlgorithm
                        val currentPlaintext = plaintext
                        val currentSignature = signatureBase64.trim()
                        runTask("验签") {
                            when (val decoded = CryptoEncoding.fromBase64(currentSignature)) {
                                is CryptoResult.Failure -> "失败 [${decoded.error.code}] ${decoded.error.message}"
                                is CryptoResult.Success -> SignatureHelper.verify(
                                    currentPlaintext.toByteArray(), decoded.value,
                                    currentPublicKey, currentAlgorithm
                                ).describe { if (it) "验签通过" else "验签不通过" }
                            }
                        }
                    }
                }
            ) { Text("验签") }
            OutlinedButton(
                enabled = !busy && privateKey != null,
                onClick = {
                    pendingFileAction = AsymmetricFileAction.SIGN
                    filePicker.launch(arrayOf("*/*"))
                }
            ) { Text("选择文件签名") }
            OutlinedButton(
                enabled = !busy && publicKey != null && signatureBase64.isNotBlank(),
                onClick = {
                    pendingFileAction = AsymmetricFileAction.VERIFY
                    filePicker.launch(arrayOf("*/*"))
                }
            ) { Text("选择文件验签") }
        }
        ButtonRow {
            OutlinedButton(
                enabled = !busy && privateKey != null,
                onClick = {
                    val currentPrivateKey = privateKey
                    if (currentPrivateKey != null) {
                        val currentAlgorithm = signatureAlgorithm
                        val currentPlaintext = plaintext
                        runTask("signStream") {
                            ByteArrayInputStream(currentPlaintext.toByteArray()).use { stream ->
                                SignatureHelper.signStream(stream, currentPrivateKey, currentAlgorithm)
                                    .describe { signature ->
                                        val encoded = CryptoEncoding.toBase64(signature)
                                        withContext(Dispatchers.Main) { signatureBase64 = encoded }
                                        "signStream 成功（${currentAlgorithm.name}）\n$encoded"
                                    }
                            }
                        }
                    }
                }
            ) { Text("signStream（文本流）") }
            OutlinedButton(
                enabled = !busy && publicKey != null && signatureBase64.isNotBlank(),
                onClick = {
                    val currentPublicKey = publicKey
                    if (currentPublicKey != null) {
                        val currentAlgorithm = signatureAlgorithm
                        val currentPlaintext = plaintext
                        val currentSignature = signatureBase64.trim()
                        runTask("verifyStream") {
                            when (val decoded = CryptoEncoding.fromBase64(currentSignature)) {
                                is CryptoResult.Failure -> "失败 [${decoded.error.code}] ${decoded.error.message}"
                                is CryptoResult.Success -> ByteArrayInputStream(currentPlaintext.toByteArray()).use { stream ->
                                    SignatureHelper.verifyStream(
                                        stream, decoded.value, currentPublicKey, currentAlgorithm
                                    ).describe { if (it) "verifyStream 通过" else "verifyStream 不通过" }
                                }
                            }
                        }
                    }
                }
            ) { Text("verifyStream（文本流）") }
        }
        Text(
            "ECDSA 签名与 RSA-PSS 使用随机数，同一数据多次签名结果不同，但均可验签通过。",
            style = MaterialTheme.typography.bodySmall
        )
    }
}

// ==================== Android Keystore ====================

@Composable
private fun KeyStoreTab(busy: Boolean, runTask: (String, suspend () -> String) -> Unit) {
    var alias by remember { mutableStateOf("panda_demo_key") }
    var plaintext by remember { mutableStateOf("PandaUtils Android Keystore 演示数据") }
    var aad by remember { mutableStateOf("") }
    var envelope by remember { mutableStateOf("") }
    var signatureBase64 by remember { mutableStateOf("") }
    var tamperOnVerify by remember { mutableStateOf(false) }

    SectionCard("Android Keystore 别名与密钥") {
        Text(
            "密钥保存在 Android Keystore 中，不导出私钥；每个别名只能保存一种类型的密钥。",
            style = MaterialTheme.typography.bodySmall
        )
        OutlinedTextField(
            value = alias,
            onValueChange = { alias = it },
            label = { Text("Keystore 别名") },
            modifier = Modifier.fillMaxWidth()
        )
        ButtonRow {
            OutlinedButton(
                enabled = !busy,
                onClick = {
                    val currentAlias = alias.trim()
                    runTask("查询 Keystore") {
                        val available = AndroidKeyStoreHelper.isAvailable().describe { it.toString() }
                        val contains = AndroidKeyStoreHelper.containsAlias(currentAlias).describe { it.toString() }
                        "Android Keystore 可用：$available\n别名「$currentAlias」存在：$contains"
                    }
                }
            ) { Text("查询状态") }
            Button(
                enabled = !busy,
                onClick = {
                    val currentAlias = alias.trim()
                    runTask("生成 Keystore AES 密钥") {
                        AndroidKeyStoreHelper.generateAesKey(currentAlias).describe {
                            "已生成 AES-GCM 密钥：$currentAlias"
                        }
                    }
                }
            ) { Text("生成 AES 密钥") }
            OutlinedButton(
                enabled = !busy,
                onClick = {
                    val currentAlias = alias.trim()
                    runTask("生成 Keystore EC P-256 密钥") {
                        AndroidKeyStoreHelper.generateEcSigningKey(currentAlias, EcCurve.P256).describe {
                            "已生成 EC P-256 签名密钥：$currentAlias"
                        }
                    }
                }
            ) { Text("生成 EC P-256") }
            OutlinedButton(
                enabled = !busy,
                onClick = {
                    val currentAlias = alias.trim()
                    runTask("生成 Keystore EC P-384 密钥") {
                        AndroidKeyStoreHelper.generateEcSigningKey(currentAlias, EcCurve.P384).describe {
                            "已生成 EC P-384 签名密钥：$currentAlias"
                        }
                    }
                }
            ) { Text("生成 EC P-384") }
            OutlinedButton(
                enabled = !busy,
                onClick = {
                    val currentAlias = alias.trim()
                    runTask("删除 Keystore 别名") {
                        AndroidKeyStoreHelper.deleteKey(currentAlias).describe {
                            if (it) "已删除别名：$currentAlias" else "别名不存在：$currentAlias"
                        }
                    }
                }
            ) { Text("删除别名") }
        }
        OutlinedButton(
            enabled = !busy,
            onClick = {
                val strongAlias = alias.trim() + "_sb"
                runTask("生成 StrongBox AES 密钥") {
                    AndroidKeyStoreHelper.generateAesKey(strongAlias, requireStrongBox = true).describe {
                        "已生成 StrongBox AES-GCM 密钥：$strongAlias"
                    }
                }
            }
        ) { Text("生成 StrongBox AES 密钥（${alias.trim()}_sb）") }
    }

    SectionCard("Keystore AES-GCM 加解密") {
        OutlinedTextField(
            value = plaintext,
            onValueChange = { plaintext = it },
            label = { Text("明文 / 待签名文本") },
            modifier = Modifier.fillMaxWidth(),
            minLines = 3
        )
        OutlinedTextField(
            value = aad,
            onValueChange = { aad = it },
            label = { Text("附加认证数据 AAD（可留空）") },
            modifier = Modifier.fillMaxWidth()
        )
        OutlinedTextField(
            value = envelope,
            onValueChange = { envelope = it },
            label = { Text("Keystore 密文信封 PDCR1.*") },
            modifier = Modifier.fillMaxWidth(),
            minLines = 3,
            textStyle = TextStyle(fontFamily = FontFamily.Monospace)
        )
        ButtonRow {
            Button(
                enabled = !busy,
                onClick = {
                    val currentAlias = alias.trim()
                    val currentPlaintext = plaintext
                    val currentAad = aad.takeIf { it.isNotEmpty() }?.toByteArray()
                    runTask("Keystore AES 加密") {
                        AndroidKeyStoreHelper.encrypt(
                            currentAlias, currentPlaintext.toByteArray(), currentAad
                        ).describe { encrypted ->
                            withContext(Dispatchers.Main) { envelope = encrypted }
                            "加密成功，已写入上方信封文本框\n$encrypted"
                        }
                    }
                }
            ) { Text("AES 加密") }
            OutlinedButton(
                enabled = !busy && envelope.isNotBlank(),
                onClick = {
                    val currentAlias = alias.trim()
                    val currentEnvelope = envelope.trim()
                    val currentAad = aad.takeIf { it.isNotEmpty() }?.toByteArray()
                    runTask("Keystore AES 解密") {
                        AndroidKeyStoreHelper.decrypt(currentAlias, currentEnvelope, currentAad)
                            .describe { "解密成功：${it.toDisplayText()}" }
                    }
                }
            ) { Text("AES 解密") }
        }
    }

    SectionCard("Keystore EC 签名 / 验签（ECDSA-SHA256）") {
        OutlinedTextField(
            value = signatureBase64,
            onValueChange = { signatureBase64 = it },
            label = { Text("签名结果（Base64）") },
            modifier = Modifier.fillMaxWidth(),
            textStyle = TextStyle(fontFamily = FontFamily.Monospace)
        )
        ButtonRow {
            Button(
                enabled = !busy,
                onClick = {
                    val currentAlias = alias.trim()
                    val currentPlaintext = plaintext
                    runTask("Keystore 签名") {
                        AndroidKeyStoreHelper.sign(
                            currentAlias, currentPlaintext.toByteArray(), SignatureAlgorithm.ECDSA_SHA256
                        ).describe { signature ->
                            val encoded = CryptoEncoding.toBase64(signature)
                            withContext(Dispatchers.Main) { signatureBase64 = encoded }
                            "签名成功（ECDSA-SHA256），已写入上方签名文本框\n$encoded"
                        }
                    }
                }
            ) { Text("ECDSA 签名") }
            OutlinedButton(
                enabled = !busy && signatureBase64.isNotBlank(),
                onClick = {
                    val currentAlias = alias.trim()
                    val currentPlaintext = plaintext
                    val currentSignature = signatureBase64.trim()
                    val tamper = tamperOnVerify
                    runTask("Keystore 验签") {
                        when (val decoded = CryptoEncoding.fromBase64(currentSignature)) {
                            is CryptoResult.Failure -> "失败 [${decoded.error.code}] ${decoded.error.message}"
                            is CryptoResult.Success -> {
                                val data = if (tamper) {
                                    currentPlaintext.toByteArray() + byteArrayOf(0)
                                } else {
                                    currentPlaintext.toByteArray()
                                }
                                AndroidKeyStoreHelper.verify(
                                    currentAlias, data, decoded.value, SignatureAlgorithm.ECDSA_SHA256
                                ).describe { if (it) "验签通过" else "验签不通过" }
                            }
                        }
                    }
                }
            ) { Text("ECDSA 验签") }
        }
        FilterChip(
            selected = tamperOnVerify,
            onClick = { tamperOnVerify = !tamperOnVerify },
            enabled = !busy,
            label = { Text("验签时在数据末尾追加 1 字节（应显示验签不通过）") }
        )
    }
}

// ==================== KDF / 编码 ====================

@Composable
private fun KdfEncodingTab(
    busy: Boolean,
    runTask: (String, suspend () -> String) -> Unit,
    onClearResult: () -> Unit
) {
    var password by remember { mutableStateOf("panda-demo-password") }
    var saltHex by remember { mutableStateOf("") }
    var saltSizeText by remember { mutableStateOf("16") }
    var iterationsText by remember { mutableStateOf("100000") }
    var keyBitsText by remember { mutableStateOf("256") }

    var encodingInput by remember { mutableStateOf("PandaUtils 编码演示") }
    var hexText by remember { mutableStateOf("") }
    var base64Text by remember { mutableStateOf("") }
    var base64UrlText by remember { mutableStateOf("") }
    var compareA by remember { mutableStateOf("") }
    var compareB by remember { mutableStateOf("") }

    SectionCard("PBKDF2-HMAC-SHA256（KdfHelper）") {
        OutlinedTextField(
            value = password,
            onValueChange = { password = it },
            label = { Text("口令") },
            modifier = Modifier.fillMaxWidth()
        )
        OutlinedTextField(
            value = saltHex,
            onValueChange = { saltHex = it },
            label = { Text("盐 Hex（建议点击生成；不可为空）") },
            modifier = Modifier.fillMaxWidth(),
            textStyle = TextStyle(fontFamily = FontFamily.Monospace)
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(
                value = saltSizeText,
                onValueChange = { saltSizeText = it },
                label = { Text("盐字节数") },
                modifier = Modifier.weight(1f),
                singleLine = true
            )
            OutlinedTextField(
                value = iterationsText,
                onValueChange = { iterationsText = it },
                label = { Text("迭代次数") },
                modifier = Modifier.weight(1f),
                singleLine = true
            )
            OutlinedTextField(
                value = keyBitsText,
                onValueChange = { keyBitsText = it },
                label = { Text("派生位数") },
                modifier = Modifier.weight(1f),
                singleLine = true
            )
        }
        ButtonRow {
            OutlinedButton(
                enabled = !busy,
                onClick = {
                    val size = saltSizeText.trim().toIntOrNull()
                    runTask("生成盐") {
                        if (size == null) {
                            "盐字节数必须是整数"
                        } else {
                            KdfHelper.generateSalt(size).describe { salt ->
                                val hex = CryptoEncoding.toHex(salt)
                                withContext(Dispatchers.Main) { saltHex = hex }
                                "已生成 ${salt.size} 字节随机盐：$hex"
                            }
                        }
                    }
                }
            ) { Text("generateSalt") }
            OutlinedButton(
                enabled = !busy,
                onClick = {
                    val currentPassword = password
                    val currentSalt = saltHex.trim()
                    val iterations = iterationsText.trim().toIntOrNull()
                    val bits = keyBitsText.trim().toIntOrNull()
                    runTask("deriveKeyBytes(String)") {
                        if (iterations == null || bits == null) {
                            "迭代次数与派生位数必须是整数"
                        } else {
                            when (val salt = CryptoEncoding.fromHex(currentSalt)) {
                                is CryptoResult.Failure -> "失败 [${salt.error.code}] ${salt.error.message}"
                                is CryptoResult.Success -> KdfHelper.deriveKeyBytes(
                                    currentPassword, salt.value, iterations, bits
                                ).describe { keyBytes ->
                                    "deriveKeyBytes(String) 结果：\nHex: ${CryptoEncoding.toHex(keyBytes)}\n" +
                                        "Base64: ${CryptoEncoding.toBase64(keyBytes)}"
                                }
                            }
                        }
                    }
                }
            ) { Text("deriveKeyBytes(String)") }
            OutlinedButton(
                enabled = !busy,
                onClick = {
                    val currentPassword = password
                    val currentSalt = saltHex.trim()
                    val iterations = iterationsText.trim().toIntOrNull()
                    val bits = keyBitsText.trim().toIntOrNull()
                    runTask("deriveKeyBytes(CharArray)") {
                        if (iterations == null || bits == null) {
                            "迭代次数与派生位数必须是整数"
                        } else {
                            when (val salt = CryptoEncoding.fromHex(currentSalt)) {
                                is CryptoResult.Failure -> "失败 [${salt.error.code}] ${salt.error.message}"
                                is CryptoResult.Success -> {
                                    val chars = currentPassword.toCharArray()
                                    try {
                                        KdfHelper.deriveKeyBytes(chars, salt.value, iterations, bits)
                                            .describe { keyBytes ->
                                                "deriveKeyBytes(CharArray) 结果：\nHex: ${CryptoEncoding.toHex(keyBytes)}\n" +
                                                    "Base64: ${CryptoEncoding.toBase64(keyBytes)}"
                                            }
                                    } finally {
                                        chars.fill('\u0000')
                                    }
                                }
                            }
                        }
                    }
                }
            ) { Text("deriveKeyBytes(CharArray)") }
        }
        ButtonRow {
            OutlinedButton(
                enabled = !busy,
                onClick = {
                    val currentPassword = password
                    val currentSalt = saltHex.trim()
                    val iterations = iterationsText.trim().toIntOrNull()
                    val bits = keyBitsText.trim().toIntOrNull()
                    runTask("deriveAesKey(String)") {
                        if (iterations == null || bits == null) {
                            "迭代次数与派生位数必须是整数"
                        } else {
                            when (val salt = CryptoEncoding.fromHex(currentSalt)) {
                                is CryptoResult.Failure -> "失败 [${salt.error.code}] ${salt.error.message}"
                                is CryptoResult.Success -> KdfHelper.deriveAesKey(
                                    currentPassword, salt.value, iterations, bits
                                ).describe { key ->
                                    val encoded = key.encoded
                                    val bytes = encoded?.size
                                    encoded?.fill(0)
                                    "deriveAesKey(String) 成功：algorithm=${key.algorithm}, " +
                                        "${(bytes ?: 0) * 8} 位（$bits-bit 仅支持 128/256）"
                                }
                            }
                        }
                    }
                }
            ) { Text("deriveAesKey(String)") }
            OutlinedButton(
                enabled = !busy,
                onClick = {
                    val currentPassword = password
                    val currentSalt = saltHex.trim()
                    val iterations = iterationsText.trim().toIntOrNull()
                    val bits = keyBitsText.trim().toIntOrNull()
                    runTask("deriveAesKey(CharArray)") {
                        if (iterations == null || bits == null) {
                            "迭代次数与派生位数必须是整数"
                        } else {
                            when (val salt = CryptoEncoding.fromHex(currentSalt)) {
                                is CryptoResult.Failure -> "失败 [${salt.error.code}] ${salt.error.message}"
                                is CryptoResult.Success -> {
                                    val chars = currentPassword.toCharArray()
                                    try {
                                        KdfHelper.deriveAesKey(chars, salt.value, iterations, bits)
                                            .describe { key ->
                                                val encoded = key.encoded
                                                val bytes = encoded?.size
                                                encoded?.fill(0)
                                                "deriveAesKey(CharArray) 成功：algorithm=${key.algorithm}, " +
                                                    "${(bytes ?: 0) * 8} 位（$bits-bit 仅支持 128/256）"
                                            }
                                    } finally {
                                        chars.fill('\u0000')
                                    }
                                }
                            }
                        }
                    }
                }
            ) { Text("deriveAesKey(CharArray)") }
        }
        Text(
            "注意：迭代次数范围与盐长度受库校验限制（盐 16..64 字节、迭代 100000..2000000，具体以库错误提示为准）。",
            style = MaterialTheme.typography.bodySmall
        )
    }

    SectionCard("编码与常量时间比较（CryptoEncoding）") {
        OutlinedTextField(
            value = encodingInput,
            onValueChange = { encodingInput = it },
            label = { Text("输入文本（按 UTF-8 字节编码）") },
            modifier = Modifier.fillMaxWidth(),
            minLines = 2
        )
        Button(
            enabled = !busy,
            onClick = {
                val current = encodingInput
                val bytes = current.toByteArray()
                val hex = CryptoEncoding.toHex(bytes)
                val b64 = CryptoEncoding.toBase64(bytes)
                val b64Url = CryptoEncoding.toBase64Url(bytes)
                hexText = hex
                base64Text = b64
                base64UrlText = b64Url
                compareA = hex
                compareB = hex
                onClearResult()
            }
        ) { Text("编码为 Hex / Base64 / Base64Url") }
        OutlinedTextField(
            value = hexText,
            onValueChange = { hexText = it },
            label = { Text("Hex（可编辑）") },
            modifier = Modifier.fillMaxWidth(),
            textStyle = TextStyle(fontFamily = FontFamily.Monospace)
        )
        OutlinedTextField(
            value = base64Text,
            onValueChange = { base64Text = it },
            label = { Text("Base64（可编辑）") },
            modifier = Modifier.fillMaxWidth(),
            textStyle = TextStyle(fontFamily = FontFamily.Monospace)
        )
        OutlinedTextField(
            value = base64UrlText,
            onValueChange = { base64UrlText = it },
            label = { Text("Base64Url（可编辑）") },
            modifier = Modifier.fillMaxWidth(),
            textStyle = TextStyle(fontFamily = FontFamily.Monospace)
        )
        ButtonRow {
            OutlinedButton(
                enabled = !busy,
                onClick = {
                    val text = hexText.trim()
                    runTask("fromHex") {
                        CryptoEncoding.fromHex(text).describe { bytes ->
                            "fromHex 成功（${bytes.size} 字节）：${bytes.toString(Charsets.UTF_8)}"
                        }
                    }
                }
            ) { Text("fromHex") }
            OutlinedButton(
                enabled = !busy,
                onClick = {
                    val text = base64Text.trim()
                    runTask("fromBase64") {
                        CryptoEncoding.fromBase64(text).describe { bytes ->
                            "fromBase64 成功（${bytes.size} 字节）：${bytes.toString(Charsets.UTF_8)}"
                        }
                    }
                }
            ) { Text("fromBase64") }
            OutlinedButton(
                enabled = !busy,
                onClick = {
                    val text = base64UrlText.trim()
                    runTask("fromBase64Url") {
                        CryptoEncoding.fromBase64Url(text).describe { bytes ->
                            "fromBase64Url 成功（${bytes.size} 字节）：${bytes.toString(Charsets.UTF_8)}"
                        }
                    }
                }
            ) { Text("fromBase64Url") }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(
                value = compareA,
                onValueChange = { compareA = it },
                label = { Text("constantTimeEquals A（Hex）") },
                modifier = Modifier.weight(1f),
                textStyle = TextStyle(fontFamily = FontFamily.Monospace)
            )
            OutlinedTextField(
                value = compareB,
                onValueChange = { compareB = it },
                label = { Text("constantTimeEquals B（Hex）") },
                modifier = Modifier.weight(1f),
                textStyle = TextStyle(fontFamily = FontFamily.Monospace)
            )
        }
        OutlinedButton(
            enabled = !busy,
            onClick = {
                val a = compareA.trim()
                val b = compareB.trim()
                runTask("constantTimeEquals") {
                    when (val left = CryptoEncoding.fromHex(a)) {
                        is CryptoResult.Failure -> "失败 [${left.error.code}] ${left.error.message}"
                        is CryptoResult.Success -> when (val right = CryptoEncoding.fromHex(b)) {
                            is CryptoResult.Failure -> "失败 [${right.error.code}] ${right.error.message}"
                            is CryptoResult.Success -> {
                                val equal = CryptoEncoding.constantTimeEquals(left.value, right.value)
                                "constantTimeEquals = $equal（A ${left.value.size} 字节 / B ${right.value.size} 字节）"
                            }
                        }
                    }
                }
            }
        ) { Text("constantTimeEquals") }
    }
}

// ==================== 通用组件与工具 ====================

@Composable
private fun SectionCard(title: String, content: @Composable ColumnScope.() -> Unit) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            content()
        }
    }
}

@Composable
private fun ButtonRow(content: @Composable RowScope.() -> Unit) {
    Row(
        modifier = Modifier.horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        content()
    }
}

@Composable
private fun <T> OptionSelector(
    options: List<T>,
    selected: T,
    label: (T) -> String,
    onSelect: (T) -> Unit,
    enabled: Boolean
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .selectableGroup(),
        verticalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        options.forEach { option ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .selectable(
                        selected = option == selected,
                        enabled = enabled,
                        role = Role.RadioButton,
                        onClick = { onSelect(option) }
                    )
                    .padding(vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                RadioButton(
                    selected = option == selected,
                    onClick = null,
                    enabled = enabled
                )
                Text(label(option), style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
}

private inline fun <T> CryptoResult<T>.describe(onSuccess: (T) -> String): String = when (this) {
    is CryptoResult.Success -> onSuccess(value)
    is CryptoResult.Failure -> "失败 [${error.code}] ${error.message}"
}

private fun parseHmacKey(text: String): CryptoResult<SecretKey> {
    val imported = CryptoKeyCodec.importSecretKey(text)
    val key = imported.getOrNull() ?: return imported
    if (key.algorithm != "HmacSHA256") {
        return CryptoResult.failure(
            CryptoErrorCode.INVALID_KEY,
            "当前需要 HMAC-SHA256:<Base64> 格式的密钥"
        )
    }
    return imported
}

private fun parseAesKey(text: String, algorithm: SymmetricAlgorithm): CryptoResult<SecretKey> {
    val imported = CryptoKeyCodec.importSecretKey(text)
    val key = imported.getOrNull() ?: return imported
    if (key.algorithm != "AES") {
        return CryptoResult.failure(
            CryptoErrorCode.INVALID_KEY,
            "当前需要 AES 密钥（AES-128:<Base64> 或 AES-256:<Base64>）"
        )
    }
    val encoded = key.encoded
    val actualBytes = encoded?.size
    encoded?.fill(0)
    if (actualBytes != algorithm.keyBytes) {
        return CryptoResult.failure(
            CryptoErrorCode.INVALID_KEY,
            if (actualBytes != null) {
                "密钥为 ${actualBytes * 8} 位，当前算法 ${algorithm.name} 需要 ${algorithm.keyBits} 位"
            } else {
                "无法读取密钥长度"
            }
        )
    }
    return imported
}

private fun ByteArray.toDisplayText(): String {
    val text = toString(Charsets.UTF_8)
    val preview = if (text.length > 2000) text.take(2000) + "…" else text
    return "$preview（共 $size 字节）"
}

private fun signatureLabel(algorithm: SignatureAlgorithm): String = when (algorithm) {
    SignatureAlgorithm.RSA_PSS_SHA256 -> "RSA-PSS-SHA256"
    SignatureAlgorithm.RSA_PKCS1_SHA256 -> "RSA-PKCS1-SHA256"
    SignatureAlgorithm.ECDSA_SHA256 -> "ECDSA-SHA256"
    SignatureAlgorithm.ECDSA_SHA384 -> "ECDSA-SHA384"
}

private fun cryptoWorkDir(context: Context): File {
    // 优先使用应用外部缓存目录：/sdcard/Android/data/<包名>/cache/crypto_demo
    val base = context.getExternalCacheDir() ?: context.cacheDir
    return File(base, "crypto_demo").apply { mkdirs() }
}

private fun copyUriToCache(context: Context, uri: Uri, dir: File, name: String): File {
    val target = File(dir, name)
    val input = context.contentResolver.openInputStream(uri)
        ?: throw IOException("无法打开所选文件")
    input.use { source ->
        target.outputStream().use { destination ->
            source.copyTo(destination)
        }
    }
    return target
}
