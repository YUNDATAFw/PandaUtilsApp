# Maven Central 发布指南

本文档说明 `PandaUtilsApp` 中可发布模块的 Maven Central（Central Portal）发布配置、版本发布流程以及依赖坐标。

> 返回 [文档中心](../README.md) · 根目录 [README](../../README.md) · 版本变更见 [发布说明](RELEASE_NOTES.md)

---

## 1. 发布范围与坐标

当前发布配置覆盖以下模块（`root-admin` 已完成构建与发布配置，但本次版本尚未实际上传）：

| 模块 | Maven 坐标 | 构建路径 | 状态 |
|------|------------|----------|------|
| 核心库 | `io.github.yundatafw:panda-library:1.0.0-alpha02` | `:app:pandaLibrary` | 已发布 |
| 音乐播放 | `io.github.yundatafw:music-player:1.0.0-alpha02` | `:app:PandaLibrary-MusicPlayer` | 已发布 |
| Root / 设备管理 | `io.github.yundatafw:root-admin:1.0.0-alpha02` | `:app:PandaLibrary-RootAdmin` | 已配置发布，尚未实际上传 |

`PandaLibrary-Watch` 暂不发布到 Maven Central，也不参与 `stageMavenCentralBundle` / `uploadToMavenCentral` 流程。原因是该模块开发尚未完成，且当前源码存在编译错误（回调接口签名不一致、`ImageView.setGravity` 调用不存在、缺少 `AnimRes` 导入等问题），待修复并完成验证后再纳入发布。

### 1.1 使用方依赖

在业务工程的 `settings.gradle.kts` / `settings.gradle` 中确保包含 `mavenCentral()`，然后在模块依赖中添加：

```kotlin
dependencies {
    implementation("io.github.yundatafw:panda-library:1.0.0-alpha02")
    implementation("io.github.yundatafw:music-player:1.0.0-alpha02")
    // root-admin 已配置发布但尚未实际上传，上传并发布后可使用：
    // implementation("io.github.yundatafw:root-admin:<version>")
}
```

```groovy
dependencies {
    implementation 'io.github.yundatafw:panda-library:1.0.0-alpha02'
    implementation 'io.github.yundatafw:music-player:1.0.0-alpha02'
    // root-admin 已配置发布但尚未实际上传
}
```

> `root-admin` 模块（`:app:PandaLibrary-RootAdmin`）的 `build.gradle.kts` 已按与 `music-player` 相同的方式配置 `maven-publish`、`signing`、POM 元数据与本地暂存仓库，并已加入根 `build.gradle.kts` 的 `publishModuleTasks`；但当前 `1.0.0-alpha02` 发布记录中不包含该模块，实际发布前请提升版本号并确认三模块产物与签名。

每个 release 产物包含：

- `*.aar`：Android Library 产物
- `*-sources.jar`：源码包
- `*-javadoc.jar`：Dokka 生成的文档包
- `*.pom` 与 `*.module`：Maven POM 和 Gradle Module Metadata
- 以上文件的 `.asc` GPG 签名及校验和文件

---

## 2. 构建配置

根目录 `gradle.properties` 保存公共发布元数据（可提交到 Git）：

```properties
panda.group=io.github.yundatafw
panda.version=1.0.0-alpha02
panda.projectUrl=https://github.com/yundatafw/PandaUtilsApp
panda.scm.connection=scm:git:https://github.com/yundatafw/PandaUtilsApp.git
panda.scm.developerConnection=scm:git:ssh://git@github.com/yundatafw/PandaUtilsApp.git
panda.developer.id=yundatafw
panda.developer.name=yundatafw
panda.developer.email=air114514homo@outlook.com
panda.license.name=The Apache License, Version 2.0
panda.license.url=https://www.apache.org/licenses/LICENSE-2.0.txt
```

三个发布模块（`pandaLibrary`、`PandaLibrary-MusicPlayer`、`PandaLibrary-RootAdmin`）的 `build.gradle.kts` 均启用了：

- `maven-publish`：创建 `release` publication，并发布到根目录 `build/maven-central-staging` 本地暂存仓库
- `signing`：读取 Gradle 属性后对所有 publication 产物执行 GPG 签名
- `android.publishing.singleVariant("release")`：生成 AAR、sources jar 与 javadoc jar
- POM 元数据：`name`、`description`、`url`、`licenses`、`developers`、`scm`

根目录 `build.gradle.kts` 提供以下发布任务：

| 任务 | 说明 |
|------|------|
| `cleanMavenCentralStaging` | 清空 `build/maven-central-staging`、bundle zip 与 deployment id 文件 |
| `stageMavenCentralBundle` | 发布三个模块（含已配置但尚未上传的 `root-admin`）到本地暂存目录，并打包生成 `build/maven-central-bundle.zip` |
| `uploadToMavenCentral` | 将 bundle 上传到 Central Portal，使用 `USER_MANAGED` 模式，记录 deployment id |
| `checkMavenCentralDeployment` | 查询 deployment 状态，可用 `-PdeploymentId=...` 指定 |
| `publishMavenCentralDeployment` | 将已通过验证（`VALIDATED`）的 deployment 正式发布，**不可撤销** |

---

## 3. 本机凭据与签名配置

敏感信息只放在 Gradle 用户目录（`GRADLE_USER_HOME`，默认 `~/.gradle`；当前机器为 `D:/Android/ASData/.gradle`）下的 `gradle.properties`，**不要**提交到仓库或写入项目内的 `gradle.properties`：

```properties
mavenCentralUsername=<Central Portal User Token 用户名>
mavenCentralPassword=<Central Portal User Token 密码>
signing.keyId=<GPG 密钥 ID 后 8 位十六进制>
signing.password=<GPG 私钥口令>
signing.secretKeyFile=C:/Users/<用户名>/.gradle/keys/panda-utils-signing/secret.asc
```

也可以使用 `signing.secretKey` 直接提供 ASCII armored 私钥文本，但推荐使用 `signing.secretKeyFile` 指向仓库外的私钥文件。

### 3.1 当前项目使用的签名密钥

| 项目 | 值 |
|------|----|
| 算法 | RSA 4096 |
| Key ID（后 8 位） | `E8EF8297` |
| 完整 Key ID | `C7C62922E8EF8297` |
| 指纹 | `6C8D7F0F036161528F972C03C7C62922E8EF8297` |
| 公钥 | 已上传到 `keyserver.ubuntu.com` |
| 本机私钥文件 | `D:/Android/ASData/.gradle/keys/panda-utils-signing/secret.asc` |

> **重要**：请妥善备份 `secret.asc` 和 `signing.password`。后续版本必须使用同一把密钥签名；私钥丢失后将无法继续使用该密钥发布新版本。**不要**把 `secret.asc`、口令或 Central Token 提交到 Git。

### 3.2 凭据来源说明

Central Portal User Token 由 Central 账号生成，格式为 `用户名:密码`。发布接口使用该值的 Base64 编码作为 `Authorization: Bearer <base64>`。`settings.xml` 中的 `<server>` 配置只对 Maven 生效，Gradle 发布脚本读取的是 Gradle 用户目录下 `gradle.properties` 中的 `mavenCentralUsername` / `mavenCentralPassword`。命令行执行前可设置环境变量 `GRADLE_USER_HOME`（例如 `D:\Android\ASData\.gradle`）与 Android Studio 使用的 Gradle 用户目录保持一致。

---

## 4. 发布流程

```mermaid
flowchart TD
    A["修改 gradle.properties 中的 panda.version"] --> B["./gradlew stageMavenCentralBundle"]
    B --> C["检查 build/maven-central-staging 与 bundle zip"]
    C --> D["./gradlew uploadToMavenCentral"]
    D --> E["记录 deploymentId<br/>写入 build/maven-central-deployment-id.txt"]
    E --> F["./gradlew checkMavenCentralDeployment"]
    F --> G{"状态是否为 VALIDATED？"}
    G -- "否，查看 errors" --> H["修复问题并提升版本号后重新上传"]
    G -- "是" --> I["./gradlew publishMavenCentralDeployment"]
    I --> J["等待状态变为 PUBLISHED<br/>同步到 Maven Central"]
```

### 4.1 本地构建并生成 bundle

```bash
./gradlew stageMavenCentralBundle
```

Windows 使用 `gradlew.bat`。执行完成后检查：

- 暂存目录：`build/maven-central-staging/io/github/yundatafw/...`
- 上传包：`build/maven-central-bundle.zip`

bundle 中每个产物都应包含 `.asc` 签名文件；同目录下还会生成 `.md5`、`.sha1`、`.sha256`、`.sha512` 校验和。

### 4.2 上传到 Central Portal

```bash
./gradlew uploadToMavenCentral
```

该任务使用 `publishingType=USER_MANAGED` 上传，并返回 deployment id。上传成功后 id 会写入 `build/maven-central-deployment-id.txt`。

### 4.3 查询验证状态

```bash
./gradlew checkMavenCentralDeployment
# 或指定某次 deployment
./gradlew checkMavenCentralDeployment -PdeploymentId=4c3d5149-a592-427c-926c-508f79134204
```

目标状态为 `VALIDATED`，且 `errors` 为空。首次运行时 Central 可能还需要拉取公钥，状态短暂停留在 `PUBLISHING` 或返回临时错误，稍后重试查询即可。

### 4.4 正式发布

确认状态为 `VALIDATED` 后执行：

```bash
./gradlew publishMavenCentralDeployment
# 或指定某次 deployment
./gradlew publishMavenCentralDeployment -PdeploymentId=4c3d5149-a592-427c-926c-508f79134204
```

正式发布不可撤销，Maven Central 上的版本号不可覆盖。发布生效后，也可以登录 [Central Portal Deployments](https://central.sonatype.com/publishing/deployments) 查看状态或手动点击 Publish。

---

## 5. 发布记录

| 项目 | 值 |
|------|----|
| 版本 | `1.0.0-alpha02` |
| 命名空间 / groupId | `io.github.yundatafw` |
| 发布模块 | `panda-library`、`music-player`（`root-admin` 已配置但未实际上传） |
| 协议 | Apache License 2.0 |
| Deployment ID | `15ecb166-2fa9-49b0-857a-ae7eb429eddf` |
| 发布模式 | `USER_MANAGED` |
| 发布状态 | `PUBLISHED`，已提交 Central Portal 正式发布（2026-12-30），变更见 [发布说明](RELEASE_NOTES.md) |

历史版本：

| 版本 | Deployment ID | 发布状态 |
|------|---------------|----------|
| `1.0.0-alpha01` | `4c3d5149-a592-427c-926c-508f79134204` | `PUBLISHED`，Maven Central 正式仓库已验证可下载 |

---

## 6. 后续版本发布注意事项

1. **每次发布使用新版本号**：修改根目录 `gradle.properties` 中的 `panda.version`，例如 `1.0.0-alpha03`、`1.0.0-beta01`、`1.0.0`。已发布的版本号不能重复使用。当前 `gradle.properties` 中的 `1.0.0-alpha02` 已发布；下一次发布前请提升版本号并同步更新根 README 中的依赖坐标与 [发布说明](RELEASE_NOTES.md)。
2. **发布前运行测试**：至少执行 `./gradlew :app:pandaLibrary:testDebugUnitTest :app:PandaLibrary-RootAdmin:testDebugUnitTest :app:testDebugUnitTest`。
3. **确认签名公钥可获取**：如果更换签名密钥，需将新公钥上传到 `keyserver.ubuntu.com`，并同步更新 Gradle 用户目录下 `gradle.properties` 中的 `signing.keyId` / `signing.password` / `signing.secretKeyFile`。
4. **凭据泄露处理**：如果 Central User Token 或私钥口令泄露，请立即在 Central Portal 撤销并重新生成 Token；私钥泄露时应生成新密钥并改用新密钥发布后续版本。
5. **不要提交敏感文件**：Gradle 用户目录下的 `gradle.properties`、`secret.asc`、`build/maven-central-*` 均不应加入 Git 仓库。
6. **`root-admin` 尚未实际上传**：该模块已加入发布配置与 `stageMavenCentralBundle` 暂存流程，但 `1.0.0-alpha02` 已发布记录不包含它；正式发布时需提升版本号并同步更新本页、根 README 与发布说明。
