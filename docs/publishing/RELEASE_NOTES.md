# 发布说明

本文件记录 `PandaUtilsApp` 各版本的变更内容，与 GitHub Releases 中的说明保持一致。

---

## v1.0.0-alpha02（2026-12-30）

> 第二个 Alpha 版本，新增权限工具与加密工具，并补充示例 App 演示页面与文档。

### 新增：加密工具 Crypto（`cn.panda.utils.library.crypto`）

不引入任何第三方加密依赖，支持 Android `minSdk 24`：

- **对称加密**：AES-GCM、AES-CBC-HMAC-SHA256（Encrypt-then-MAC，不暴露裸 CBC），自描述信封 `PDCR1.*`
- **口令加密**：PBKDF2-HMAC-SHA256（默认 600,000 次迭代），支持文本与文件
- **非对称加密与签名**：RSA-OAEP（短数据）、RSA-PSS / RSA-PKCS1 / ECDSA 签名与验签
- **摘要与校验**：SHA-256 / SHA-512、HMAC-SHA256，支持文本、文件与输入流，校验使用常量时间比较
- **文件与流式加解密**：AES-GCM 64 KiB 分块流式加解密，`PNDF1` / `PNDF2` 文件格式
  - `PNDF2` 支持加密前 zlib 压缩，流式压缩/解压，不将整个文件读入内存
  - 解密时自动识别 `PNDF1` 与 `PNDF2`，兼容旧文件
  - 原子替换输出文件，失败时清理临时文件
- **密钥管理**：AES / HMAC / RSA / EC 密钥生成，PEM / Base64 / 带前缀密钥串编解码
- **Android Keystore**：可选子模块 `crypto.keystore.AndroidKeyStoreHelper`，支持 AES-GCM / EC 密钥管理与加解密、签名、验签、别名管理，支持可选 StrongBox
- **统一结果模型**：所有公共 API 返回 `CryptoResult`，错误码见 `CryptoErrorCode`，不抛出未捕获的加解密/参数异常

### 新增：权限工具 PermissionHelper（`cn.panda.utils.library.permission`）

- 运行时权限状态查询与 `ActivityResult` 申请封装（`PermissionHelper` / `PermissionRequester`）
- 按 Android 版本自动映射常见权限预设（`PermissionPresets`）
- 特殊权限状态查询与设置页跳转，失败自动回退应用详情页（`SpecialAccessHelper` / `SettingsNavigator`）
- AppOps 细粒度权限查询（`AppOpsHelper`）
- Manifest 全量权限声明与授权状态扫描（`ManifestPermissionScanner`）
- 独立 `permission.root` 实验性 Root 可用性检测与 `su` 授权请求，需 `@ExperimentalRootApi` OptIn

### 新增：示例 App 与文档

- 示例 App 侧边栏新增「权限测试」与「加密测试」页面
- 「加密测试」包含 5 个分页：摘要/校验、对称加密、口令加密、非对称、Keystore
  - 密钥以 Base64 文本填入可编辑编辑框，便于复制、替换与查看
  - 输出结果集中显示在独立的只读编辑框，便于选中复制
  - 文件加解密支持 SAF 选择文件与「加密前 zlib 压缩」开关
  - 演示文件输出到 `Android/data/cn.panda.utils.app/cache/crypto_demo/`（外部缓存不可用时回退内部缓存）
- 新增 [加密工具文档](../crypto/README.md) 与 [权限工具文档](../permission/README.md)，更新文档中心索引

### 验证

- 加密模块 JVM 单元测试 53 项全部通过
- Android Keystore 仪器测试 5 项在真机（Android 13）通过
- `:app:assembleDebug` 构建成功，真机安装与手动测试通过

### 发布坐标

```kotlin
dependencies {
    implementation("io.github.yundatafw:panda-library:1.0.0-alpha02")
    implementation("io.github.yundatafw:music-player:1.0.0-alpha02")
}
```

- Maven Central groupId：`io.github.yundatafw`
- 发布模块：`panda-library`、`music-player`（`PandaLibrary-Watch` 开发未完成，暂不发布）
- Deployment ID：`15ecb166-2fa9-49b0-857a-ae7eb429eddf`
- GitHub Release：<https://github.com/YUNDATAFw/PandaUtilsApp/releases/tag/v1.0.0-alpha02>

GitHub Release 附件 AAR 从 Maven Central 正式仓库下载（SHA-1 与 Maven Central 一致）：

| Module | Asset | Size | SHA-256 |
|--------|-------|------|---------|
| panda-library | `panda-library-1.0.0-alpha02.aar` | 1,274,134 bytes | `81a1cc2cbe6a67e4a36b7478af396edef73407737aed12f1ebf089f10c31cbb5` |
| music-player | `music-player-1.0.0-alpha02.aar` | 40,109 bytes | `2d3e873012bdb40f644a425637114dda66975989ef71bced2f2660adfb759103` |

### 已知限制

- 仓库全量单元测试中仍有 5 个既有蓝牙测试失败（`BtLinkCoreTest` 4 项、`BtSelfTestSmokeTest` 1 项），与本次改动无关
- RSA-OAEP 仅适用于短数据：2048 位密钥最多 190 字节，3072 位最多 318 字节，4096 位最多 446 字节；长文本与文件请使用 AES-GCM
- 文件加密仅加密文件内容，不保留原文件名、路径、MIME 类型等元数据
- `PandaLibrary-Watch` 暂不发布到 Maven Central

---

## v1.0.0-alpha01（2026-12-29）

> 首个 Alpha 版本，已通过 GPG 签名发布到 Maven Central。

- 发布模块：`panda-library`、`music-player`
- 包含 AppLogger、HttpUtils、BluetoothUtils、Registry、Sql、Zip、基础 Utils 与 MusicPlayer 等既有能力
- Deployment ID：`4c3d5149-a592-427c-926c-508f79134204`
