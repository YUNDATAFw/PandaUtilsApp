# 加密工具（Crypto）

`pandaLibrary` 的加密模块位于 `cn.panda.utils.library.crypto`，提供一套基于 Android/JCA 标准能力的加解密工具：

- 对称加密：AES-GCM、AES-CBC + HMAC-SHA256（Encrypt-then-MAC，不提供裸 AES-CBC）
- 口令加密：PBKDF2-HMAC-SHA256 + 自描述信封
- 非对称加密：RSA-OAEP（SHA-256 + MGF1-SHA256，仅用于短数据）
- 摘要与校验：SHA-256 / SHA-512、HMAC-SHA256
- 数字签名：RSA-PSS、RSA PKCS#1 v1.5、ECDSA（P-256 / P-384）
- 密钥生成与编解码：AES / HMAC / RSA / EC 密钥，PEM / Base64 / 带前缀密钥串
- 文件与流：AES-GCM 分块流式加解密（PNDF1 / PNDF2 格式），加密前可选 zlib 压缩明文，支持原子替换输出文件
- Android Keystore（可选，`cn.panda.utils.library.crypto.keystore.AndroidKeyStoreHelper`）：AES-GCM 密钥、EC 签名密钥、加解密、签名/验签、别名管理、可选 StrongBox

> 返回 [文档中心](../README.md) · 根目录 [README](../../README.md)

- 最低版本：`minSdk 24`、`compileSdk 35`、JVM 11
- 不引入任何第三方加密依赖
- 公共 API 统一返回 `CryptoResult<T>`，不会向调用方抛出未捕获的加解密/参数异常
- 所有阻塞型密码操作（PBKDF2、RSA、文件流等）应由调用方在后台线程执行；示例 App 使用 `Dispatchers.IO`

---

## 1. 快速开始

### 1.1 依赖

```kotlin
dependencies {
    implementation(project(":app:pandaLibrary"))
    // 或发布后的 AAR：
    // implementation("io.github.yundatafw:panda-library:<version>")
}
```

### 1.2 Kotlin 示例

```kotlin
import cn.panda.utils.library.crypto.*

// 1) 生成随机 AES-256 密钥
val key = when (val result = CryptoKeyGenerator.generateAesKey()) {
    is CryptoResult.Success -> result.value
    is CryptoResult.Failure -> error("${result.error.code}: ${result.error.message}")
}

// 2) AES-GCM 加密（可带 AAD）
val envelope = SymmetricCrypto.encrypt(
    plaintext = "hello".toByteArray(),
    key = key,
    algorithm = SymmetricAlgorithm.AES_256_GCM,
    aad = "context".toByteArray()
).getOrNull()

// 3) 解密
val plaintext = SymmetricCrypto.decrypt(
    envelope = requireNotNull(envelope),
    key = key,
    aad = "context".toByteArray()
).getOrNull()

// 4) 口令加密（默认 PBKDF2-HMAC-SHA256 600_000 次）
val pwdEnvelope = SymmetricCrypto.encryptWithPassword(
    plaintext = "secret".toByteArray(),
    password = "correct horse battery staple".toCharArray()
).getOrNull()
val decrypted = SymmetricCrypto.decryptWithPassword(
    requireNotNull(pwdEnvelope),
    "correct horse battery staple".toCharArray()
).getOrNull()
```

### 1.3 Java 示例

`SymmetricCrypto`、`AsymmetricCrypto`、`DigestHelper` 等对象的方法均带 `@JvmStatic`，`@JvmOverloads` 方法可使用默认参数重载，无需 `.INSTANCE`：

```java
import cn.panda.utils.library.crypto.*;
import javax.crypto.SecretKey;

CryptoResult<SecretKey> keyResult = CryptoKeyGenerator.generateAesKey();
if (keyResult instanceof CryptoResult.Failure) {
    CryptoError error = ((CryptoResult.Failure) keyResult).getError();
    // 处理错误码与错误信息
    return;
}
SecretKey key = ((CryptoResult.Success<SecretKey>) keyResult).getValue();

CryptoResult<String> encrypted = SymmetricCrypto.encrypt(
    "hello".getBytes(StandardCharsets.UTF_8),
    key,
    SymmetricAlgorithm.AES_256_GCM,
    null
);

if (encrypted instanceof CryptoResult.Success) {
    String envelope = ((CryptoResult.Success<String>) encrypted).getValue();
    CryptoResult<byte[]> decrypted = SymmetricCrypto.decrypt(envelope, key, null);
    // ...
}
```

也可使用便捷方法：`result.isSuccess()`、`result.getOrNull()`、`result.errorOrNull()`。

### 1.4 示例 App

启动示例 App 后，打开侧边栏 →「加密测试」，页面包含 5 个分页：

| 分页 | 内容 |
|------|------|
| 摘要/校验 | SHA-256 / SHA-512 文本摘要、HMAC-SHA256 生成与校验、SAF 文件流式摘要/HMAC |
| 对称加密 | AES-GCM / AES-CBC-HMAC 密钥生成、文本加解密、AAD、SAF 文件流式加解密（可选 zlib 压缩后加密） |
| 口令加密 | PBKDF2-HMAC-SHA256 文本/文件口令加密与解密 |
| 非对称 | RSA-3072 / EC P-256 / EC P-384 密钥生成、RSA-OAEP、数字签名/验签、文件签名/验签 |
| Keystore | Android Keystore AES/EC 密钥生成、加解密、签名/验签、删除与 StrongBox 尝试 |

所有耗时操作通过 `Dispatchers.IO` 执行；文件选择使用 SAF（`ActivityResultContracts.OpenDocument`），不依赖存储权限，文件与输出结果保存在应用外部缓存目录 `Android/data/<包名>/cache/crypto_demo/`（`getExternalCacheDir()`，不可用时回退内部缓存目录）。

HMAC、AES 以及 RSA/EC 密钥生成后会以 Base64 填入可编辑密钥框（对称密钥带 `HMAC-SHA256:` / `AES-128:` / `AES-256:` 前缀），可以直接选中复制或粘贴替换；后续加解密、签名和验签均使用密钥框当前内容，并显示解析校验结果。非对称私钥仅用于本地演示，请勿用于生产密钥。

---

## 2. 算法与安全默认值

### 2.1 对称加密

| 算法枚举 | 密钥长度 | 模式 | 说明 |
|----------|----------|------|------|
| `AES_128_GCM` | 128 位 | AES-GCM，128 位标签 | 带 AAD，随机 96 位 IV |
| `AES_256_GCM`（默认） | 256 位 | AES-GCM，128 位标签 | 带 AAD，随机 96 位 IV |
| `AES_128_CBC_HMAC_SHA256` | 128 位 | AES-CBC(PKCS5) + HMAC-SHA256 | Encrypt-then-MAC，不暴露裸 CBC |
| `AES_256_CBC_HMAC_SHA256` | 256 位 | AES-CBC(PKCS5) + HMAC-SHA256 | Encrypt-then-MAC，不暴露裸 CBC |

- CBC 模式的加密密钥与 MAC 密钥通过 HKDF-SHA256 从主密钥分离（info 为 `PandaUtils/AES-CBC-HMAC/v1/enc` 与 `.../mac`）
- CBC MAC 覆盖完整信源头、密文长度、密文以及长度前缀的外部 AAD；解密时先常量时间校验 MAC，再解密
- 单条消息明文上限 `64 MiB`，AAD 上限 `64 KiB`；更大数据请使用文件/流式 API
- 密钥必须匹配算法长度；密钥/信封不匹配时返回 `INVALID_KEY` / `INVALID_ENVELOPE`
- 加密随机化：每次加密都会生成新的 IV；同一明文、同一密钥的密文不同

### 2.2 口令加密

- KDF：PBKDF2-HMAC-SHA256（内部使用 `HmacSHA256` 实现，兼容没有原生 `PBKDF2withHmacSHA256` 的 API 24/25）
- 迭代次数：`100_000..2_000_000`，默认 `600_000`
- 盐：16 字节随机盐
- 支持算法：全部 4 种对称算法
- 口令使用 UTF-8 编码；内部会清零口令字节数组与主密钥副本，但通过 `String` 传入的口令本身不可擦除，安全敏感场景优先使用 `CharArray` 重载
- 错误口令、错误 AAD 或密文被篡改统一返回 `AUTHENTICATION_FAILED`

### 2.3 摘要 / HMAC

| API | 算法 | 说明 |
|-----|------|------|
| `DigestHelper.digest/digestFile/digestStream` | `SHA_256`、`SHA_512` | 支持字节数组、文件、输入流；不关闭调用方传入的流 |
| `DigestHelper.verify/verifyFile/verifyStream` | `SHA_256`、`SHA_512` | 使用常量时间比较返回 `Boolean`，长度或内容不一致返回 `Success(false)` |
| `HmacHelper.hmacSha256/hmacSha256File/hmacSha256Stream` | HMAC-SHA256 | 密钥算法需为 `HmacSHA256` 或 `HMAC`，长度 128..8192 位 |
| `HmacHelper.verifySha256*` | HMAC-SHA256 | 使用常量时间比较，返回 `Boolean` |

不提供 MD5 / SHA-1。

### 2.4 非对称加密与签名

- RSA-OAEP：`RSA/ECB/OAEPWithSHA-256AndMGF1Padding`，显式参数 `SHA-256 + MGF1-SHA256`；仅适合短数据

| RSA 密钥长度 | OAEP 最大明文长度 |
|--------------|-------------------|
| 2048 位 | 190 字节 |
| 3072 位（默认） | 318 字节 |
| 4096 位 | 446 字节 |

超过最大长度返回 `PAYLOAD_TOO_LARGE`；RSA 密钥位数限制在 2048..4096 位。

- 数字签名算法：

| 算法枚举 | JCA 算法 | 适用密钥 |
|----------|----------|----------|
| `RSA_PSS_SHA256` | RSA-PSS（SHA-256 / MGF1-SHA256 / salt 32） | RSA 2048/3072/4096 |
| `RSA_PKCS1_SHA256` | `SHA256withRSA` | RSA 2048/3072/4096 |
| `ECDSA_SHA256` | `SHA256withECDSA` | EC P-256 |
| `ECDSA_SHA384` | `SHA384withECDSA` | EC P-384 |

- 签名支持字节数组、文件和输入流；验签失败（包括损坏或格式错误的签名）返回 `Success(false)`，而不是异常
- ECDSA 与 RSA-PSS 签名包含随机性，同一数据多次签名结果通常不同

### 2.5 密钥生成

| API | 默认值 | 允许范围 |
|-----|--------|----------|
| `CryptoKeyGenerator.generateAesKey` | 256 位 | 128 / 256 位 |
| `CryptoKeyGenerator.generateHmacKey` | 256 位 | 128..512 位，8 的倍数 |
| `CryptoKeyGenerator.generateRsaKeyPair` | 3072 位 | 2048 / 3072 / 4096 位 |
| `CryptoKeyGenerator.generateEcKeyPair` | P-256 | P-256 / P-384 |
| `KdfHelper.generateSalt` | 16 字节 | 16..64 字节 |

所有密钥由 `SecureRandom` 生成。

### 2.6 密钥编解码（`CryptoKeyCodec`）

| 密钥类型 | 导出格式 | 导入说明 |
|----------|----------|----------|
| AES-128 | `AES-128:<Base64>` | 仅接受 16 字节 |
| AES-256 | `AES-256:<Base64>` | 仅接受 32 字节 |
| HMAC | `HMAC-SHA256:<Base64>` | 16..1024 字节 |
| RSA / EC 公钥 | PEM `PUBLIC KEY` 或单行 Base64 DER（X.509 SubjectPublicKeyInfo） | 支持 PEM/Base64/`ByteArray` DER |
| RSA / EC 私钥 | PEM `PRIVATE KEY` 或单行 Base64 DER（PKCS#8 PrivateKeyInfo） | 支持 PEM/Base64/`ByteArray` DER |

- 不支持 `ENCRYPTED PRIVATE KEY`、PKCS#1 RSA PEM、多个 PEM 块
- 导入时会校验算法与强度（RSA 2048..4096 位；EC 仅 P-256 / P-384）
- 导入失败统一返回 `KEY_ENCODING_ERROR`

### 2.7 编码工具（`CryptoEncoding`）

- `toHex` / `fromHex`（忽略空白，十六进制不区分大小写）
- `toBase64` / `fromBase64`（标准 Base64，要求填充）
- `toBase64Url` / `fromBase64Url`（Base64URL，无填充）
- `constantTimeEquals`（基于 `MessageDigest.isEqual`）

---

## 3. 数据格式

### 3.1 消息信封（PDCR1）

单条消息密文文本形式：

```text
PDCR1.<Base64URL无填充(二进制信封)>
```

二进制信封版本 1 布局：

```text
magic "PDCR" | version(1) = 1 | algId(1) | kdfId(1)
[iterations(4) | saltLen(2) | salt]        // 仅 kdfId = 1 (PBKDF2-HMAC-SHA256)
ivLen(2) | iv | ciphertextLen(4) | ciphertext | tagLen(2) | tag
```

| 字段 | 值 |
|------|----|
| `algId` | 1=AES-128-GCM，2=AES-256-GCM，3=AES-128-CBC-HMAC-SHA256，4=AES-256-CBC-HMAC-SHA256，5=Android Keystore AES-GCM |
| `kdfId` | 0=NONE，1=PBKDF2-HMAC-SHA256 |
| `iv` 长度 | GCM 12 字节，CBC 16 字节 |
| `tag` 长度 | GCM 16 字节，CBC-HMAC 32 字节 |

- GCM 的 AAD 为：`信封头 + 长度前缀的外部 AAD`（`外部 AAD 长度(4，大端) + 外部 AAD`）
- CBC 的 MAC 输入为：`信封头 + 密文长度(4) + 密文 + 长度前缀的外部 AAD`
- 信封解析限制：CBC 密文必须非空且为 16 的倍数；PBKDF2 盐必须为 16 字节；迭代次数必须在允许范围内；长度字段与尾部数据均严格校验
- 未知版本返回 `UNSUPPORTED_VERSION`，未知算法/KDF 返回 `UNSUPPORTED_ALGORITHM`，结构错误返回 `INVALID_ENVELOPE`

### 3.2 文件信封（PNDF1 / PNDF2）

文件流式格式仅支持 AES-128-GCM / AES-256-GCM，分块大小固定为 64 KiB。未开启压缩时使用 PNDF1；开启 `compress = true` 时先在加密前对明文流做 zlib 压缩，并使用 PNDF2 文件头记录压缩标记。解密时根据文件头自动识别，无需额外参数。

文件头（未压缩，version = 1）：

```text
magic "PNDF" | version(1) = 1 | algId(1) | kdfId(1)
[iterations(4) | saltLen(2) | salt]        // 仅口令模式
nonce(12) | chunkSize(4) = 65536
```

文件头（zlib 压缩，version = 2，在 kdfId 后增加 1 字节 flags）：

```text
magic "PNDF" | version(1) = 2 | algId(1) | kdfId(1) | flags(1，bit0=zlib)
[iterations(4) | saltLen(2) | salt]        // 仅口令模式
nonce(12) | chunkSize(4) = 65536
```

每条记录：

```text
flags(1，bit0=最后一块) | plaintextLength(4) | ciphertext(plaintextLength) | tag(16)
```

- 空文件也会写入一条 `flags = 1`、长度为 0 的最终记录
- 每个分块的 nonce 为：`baseNonce` 的末 4 字节与块序号（大端 32 位）异或
- 每个分块的 GCM AAD 绑定：完整文件头 + 块序号(4) + 是否为最后一块(1) + 明文长度(4) + 长度前缀的外部 AAD
- 非最终块长度必须等于 64 KiB；最终块长度可为 0..64 KiB；最终记录之后不允许存在额外字节
- zlib 压缩发生在加密之前：每个分块的压缩数据流先认证解密，再送入解压器，只有 GCM 标签校验通过的数据才会进入 zlib 解压；文件头中的版本与 flags 也受 AAD 保护
- 压缩对文本、日志、JSON、XML 等冗余内容效果明显；已压缩格式（图片/视频/ZIP）和主要密文意义有限。直接压缩 AES-GCM 密文不会减小体积，因此不采用“加密后压缩”
- 解密过程边读边写出分块；若认证失败、文件截断或格式错误，文件 API 会删除临时文件，不覆盖原有目标文件（原子替换）
- `SymmetricCrypto.encryptFile/decryptFile/encryptFileWithPassword/decryptFileWithPassword` 使用同目录临时文件 + 替换；`source` 与 `target` 不能为同一文件，`target` 不能是目录
- 流式 API（`encryptStream/decryptStream/...`）不关闭调用方传入的流；开启压缩时同样流式处理，不将整个文件读入内存

### 3.3 Android Keystore 信封

- 算法 ID 为 5（`ANDROID_KEYSTORE_AES_GCM`），`kdfId = 0`，`iterations = 0`，盐为空
- AES 密钥由 `AndroidKeyStoreHelper.generateAesKey(alias, keySizeBits = 256, requireStrongBox = false)` 生成（支持 128 / 256 位）
- 加密时由 Android Keystore `Cipher` 生成随机 12 字节 IV，并写入信封
- 验签/解密使用同一别名；信封与别名不匹配、AAD 不匹配或密文被篡改返回 `AUTHENTICATION_FAILED`
- 普通 `SymmetricCrypto.decrypt` 不能解密 Keystore 信封（返回 `UNSUPPORTED_ALGORITHM`）；Keystore 解密也不能用于普通信封

---

## 4. API 一览

### 4.1 核心类

| 类/对象 | 作用 |
|---------|------|
| `CryptoResult<T>` | 密封结果类型：`Success(value)` / `Failure(error)`；提供 `getOrNull()`、`errorOrNull()`、`isSuccess` |
| `CryptoError` / `CryptoErrorCode` | 结构化错误码与错误信息；错误信息不包含明文、密钥、口令或密文 |
| `SymmetricCrypto` | 单条消息/文件/流的密钥模式与口令模式加解密 |
| `AsymmetricCrypto` | RSA-OAEP 短数据加解密 |
| `DigestHelper` | SHA-256 / SHA-512 摘要计算与常量时间校验 |
| `HmacHelper` | HMAC-SHA256 计算与常量时间校验 |
| `KdfHelper` | PBKDF2-HMAC-SHA256 派生字节/AES 密钥、盐生成 |
| `CryptoKeyGenerator` | AES / HMAC / RSA / EC 密钥生成 |
| `CryptoKeyCodec` | 对称密钥串、RSA/EC PEM/Base64 导入导出 |
| `SignatureHelper` | RSA-PSS / RSA-PKCS1 / ECDSA 签名与验签（字节/文件/流） |
| `CryptoEncoding` | Hex / Base64 / Base64URL / 常量时间比较 |
| `AndroidKeyStoreHelper` | Android Keystore 可选子模块 |

### 4.2 常用签名

```kotlin
// 对称
SymmetricCrypto.encrypt(plaintext: ByteArray, key: SecretKey, algorithm = AES_256_GCM, aad: ByteArray? = null): CryptoResult<String>
SymmetricCrypto.decrypt(envelope: String, key: SecretKey, aad: ByteArray? = null): CryptoResult<ByteArray>
SymmetricCrypto.encryptWithPassword(plaintext, password: CharArray|String, algorithm = AES_256_GCM, iterations = 600_000, aad = null): CryptoResult<String>
SymmetricCrypto.decryptWithPassword(envelope, password: CharArray|String, aad = null): CryptoResult<ByteArray>
SymmetricCrypto.encryptFile(source: File, target: File, key: SecretKey, algorithm = AES_256_GCM, aad = null, compress = false): CryptoResult<Unit>
SymmetricCrypto.decryptFile(source: File, target: File, key: SecretKey, aad = null): CryptoResult<Unit>
SymmetricCrypto.encryptFileWithPassword/decryptFileWithPassword(..., aad = null, compress = false): CryptoResult<Unit>
SymmetricCrypto.encryptStream(input: InputStream, output: OutputStream, key: SecretKey, algorithm = AES_256_GCM, aad = null, compress = false): CryptoResult<Unit>
SymmetricCrypto.decryptStream(input, output, key, aad = null): CryptoResult<Unit>
SymmetricCrypto.encryptStreamWithPassword/decryptStreamWithPassword(..., aad = null, compress = false): CryptoResult<Unit>

// 非对称
AsymmetricCrypto.rsaOaepEncrypt(plaintext: ByteArray, publicKey: PublicKey): CryptoResult<ByteArray>
AsymmetricCrypto.rsaOaepDecrypt(ciphertext: ByteArray, privateKey: PrivateKey): CryptoResult<ByteArray>

// 摘要 / HMAC / KDF
DigestHelper.digest(algorithm: DigestAlgorithm, data: ByteArray): CryptoResult<ByteArray>
DigestHelper.digestFile(algorithm, file: File): CryptoResult<ByteArray>
DigestHelper.digestStream(algorithm, input: InputStream): CryptoResult<ByteArray>
DigestHelper.verify(algorithm, data: ByteArray, expected: ByteArray): CryptoResult<Boolean>
DigestHelper.verifyFile(algorithm, file: File, expected: ByteArray): CryptoResult<Boolean>
DigestHelper.verifyStream(algorithm, input: InputStream, expected: ByteArray): CryptoResult<Boolean>
HmacHelper.hmacSha256(key: SecretKey, data: ByteArray): CryptoResult<ByteArray>
HmacHelper.hmacSha256File/hmacSha256Stream(...)
HmacHelper.verifySha256/verifySha256File/verifySha256Stream(...): CryptoResult<Boolean>
KdfHelper.deriveKeyBytes(password: CharArray|String, salt: ByteArray, iterations = 600_000, keySizeBits = 256): CryptoResult<ByteArray>
KdfHelper.deriveAesKey(password: CharArray|String, salt: ByteArray, iterations = 600_000, keySizeBits = 256): CryptoResult<SecretKey>
KdfHelper.generateSalt(size = 16): CryptoResult<ByteArray>

// 签名
SignatureHelper.sign/signFile/signStream(data|file|input, privateKey, algorithm): CryptoResult<ByteArray>
SignatureHelper.verify/verifyFile/verifyStream(data|file|input, signatureBytes, publicKey, algorithm): CryptoResult<Boolean>

// Keystore
AndroidKeyStoreHelper.isAvailable(): CryptoResult<Boolean>
AndroidKeyStoreHelper.containsAlias(alias): CryptoResult<Boolean>
AndroidKeyStoreHelper.generateAesKey(alias, keySizeBits = 256, requireStrongBox = false): CryptoResult<Unit>
AndroidKeyStoreHelper.generateEcSigningKey(alias, curve = P256, requireStrongBox = false): CryptoResult<Unit>
AndroidKeyStoreHelper.encrypt(alias, plaintext, aad = null): CryptoResult<String>
AndroidKeyStoreHelper.decrypt(alias, envelope, aad = null): CryptoResult<ByteArray>
AndroidKeyStoreHelper.sign(alias, data, algorithm = ECDSA_SHA256): CryptoResult<ByteArray>
AndroidKeyStoreHelper.verify(alias, data, signatureBytes, algorithm = ECDSA_SHA256): CryptoResult<Boolean>
AndroidKeyStoreHelper.deleteKey(alias): CryptoResult<Boolean>
```

---

## 5. 错误码

| 错误码 | 含义 |
|--------|------|
| `INVALID_ARGUMENT` | 参数非法（密钥长度、迭代次数、盐长度、AAD 超限、Keystore 别名非法、源/目标路径非法等） |
| `INVALID_ENVELOPE` | 信封/文件格式错误、截断、多余尾部数据、长度字段非法、模式不匹配等 |
| `UNSUPPORTED_VERSION` | 信封或文件版本号不支持 |
| `UNSUPPORTED_ALGORITHM` | 算法/KDF 不支持、Keystore 仅支持 ECDSA、文件流式仅支持 AES-GCM、密钥用途不匹配等 |
| `INVALID_KEY` | 密钥类型/长度/曲线不匹配或不可导出 |
| `KEY_GENERATION_FAILED` | 密钥生成失败 |
| `KEY_ENCODING_ERROR` | 密钥导入导出格式错误 |
| `ENCRYPTION_FAILED` | 加密失败（含未知 JCA 异常） |
| `DECRYPTION_FAILED` | 解密失败（含填充错误、截断等） |
| `AUTHENTICATION_FAILED` | 认证失败：错误密钥/口令、AAD 不匹配、密文/标签/文件头被篡改 |
| `DIGEST_FAILED` | 摘要计算失败 |
| `MAC_FAILED` | HMAC 计算/校验失败 |
| `SIGNATURE_FAILED` | 签名/验签过程失败 |
| `PAYLOAD_TOO_LARGE` | 单条消息超过 64 MiB、RSA-OAEP 明文超长、文件块序号超限等 |
| `IO_ERROR` | 文件/流读写失败 |
| `KEYSTORE_UNAVAILABLE` | Android Keystore 不可用或读取失败 |
| `KEY_NOT_FOUND` | Keystore 别名不存在 |
| `KEY_ALREADY_EXISTS` | Keystore 别名已存在（不会自动覆盖） |
| `STRONGBOX_UNAVAILABLE` | 要求 StrongBox 但设备不支持（API < 28 或硬件不可用） |
| `KEY_INVALIDATED` | Keystore 密钥已永久失效 |
| `KEY_USER_NOT_AUTHENTICATED` | Keystore 密钥需要用户认证 |
| `UNSUPPORTED_OPERATION` | 当前平台/配置不支持该操作 |

---

## 6. 安全边界与使用建议

- 本库不防御已 Root/被调试/被注入的设备，也不负责保护应用进程内存中的明文与密钥
- 不提供口令强度检测；请引导用户使用高强度口令，并妥善处理 `CharArray` 口令的擦除
- 优先使用 AES-256-GCM；需要口令派生时保持足够的 PBKDF2 迭代次数（默认 600_000，移动端可按体验在 100_000..2_000_000 内调整，并在信封中记录）
- AAD 应用于绑定业务上下文（用户 ID、文件类型、版本号等），但不要放入密钥等敏感信息
- RSA-OAEP 仅用于加密短数据（如数据密钥、短口令）；大文件请采用“随机 AES 密钥加密文件 + RSA/EC 封装密钥”的混合方案
- 文件流式格式仅支持 AES-GCM，且固定 64 KiB 分块；解密过程中认证失败的已写分块可能存在于目标临时文件，文件 API 会删除临时文件而不覆盖目标，调用流式 API 时由调用方决定失败后是否丢弃输出
- 签名只证明数据完整性与来源，不提供加密；如需保密请先加密再签名或使用带认证的加密
- 密钥导出（PEM/Base64/密钥串）会以明文 string 存在于内存和剪贴板等位置，生产环境应谨慎使用
- Android Keystore 密钥不可导出、受应用 UID 隔离；生成别名时若已存在返回 `KEY_ALREADY_EXISTS`，升级或重新生成前应显式删除。Keystore 不保证所有设备都支持指定曲线/StrongBox，请检查返回值
- Android Keystore 加密默认由系统生成 IV；如需自定义认证策略（如用户认证、StrongBox），请在本工具基础上扩展 KeyGenParameterSpec

---

## 7. 测试

单元测试位于 `app/pandaLibrary/src/test/java/cn/panda/utils/library/crypto/`：

- 编码与结果模型、PBKDF2/HKDF 标准向量
- 摘要/HMAC 标准向量、密钥生成与校验
- 信封格式与非法输入解析
- 对称算法（GCM/CBC-HMAC）往返、AAD、篡改、错误密钥/口令、大小限制
- RSA-OAEP、RSA/ECDSA 签名与验签、文件/流签名
- 密钥编解码、PEM/Base64 错误输入
- 文件/流加解密分块边界、篡改/截断检测、原子失败清理

设备仪器测试位于 `app/pandaLibrary/src/androidTest/java/cn/panda/utils/library/crypto/`，覆盖真实 Android Keystore 的 AES/EC 密钥生成、加解密、签名/验签、别名校验与 StrongBox 可用性分支：

```bash
./gradlew :app:pandaLibrary:testDebugUnitTest
./gradlew :app:pandaLibrary:connectedDebugAndroidTest
```

无连接设备时 `connectedDebugAndroidTest` 会跳过/失败，请先连接真机或启动模拟器。
