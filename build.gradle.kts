import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.util.Base64
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

// Top-level build file where you can add configuration options common to all sub-projects/modules.
plugins {
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.kotlin.android) apply false
    alias(libs.plugins.kotlin.compose) apply false
    alias(libs.plugins.android.library) apply false
}

val pandaVersion = providers.gradleProperty("panda.version").getOrElse("1.0.0-alpha01")
val stagingDir = layout.buildDirectory.dir("maven-central-staging")
val bundleZip = layout.buildDirectory.file("maven-central-bundle.zip")
val deploymentIdFile = layout.buildDirectory.file("maven-central-deployment-id.txt")

val publishModuleTasks = listOf(
    ":app:pandaLibrary:publishReleasePublicationToLocalStagingRepository",
    ":app:PandaLibrary-MusicPlayer:publishReleasePublicationToLocalStagingRepository",
    ":app:PandaLibrary-RootAdmin:publishReleasePublicationToLocalStagingRepository"
)

val cleanMavenCentralStaging = tasks.register<Delete>("cleanMavenCentralStaging") {
    group = "publishing"
    description = "Cleans the local Maven Central staging repository and bundle zip."
    delete(stagingDir)
    delete(bundleZip)
    delete(deploymentIdFile)
}

gradle.projectsEvaluated {
    publishModuleTasks.forEach { taskPath ->
        tasks.findByPath(taskPath)?.dependsOn(cleanMavenCentralStaging)
    }
}

val stageMavenCentralBundle = tasks.register("stageMavenCentralBundle") {
    group = "publishing"
    description = "Builds signed release publications for Maven Central and packages them into a bundle zip."
    dependsOn(publishModuleTasks)
    doLast {
        val staging = stagingDir.get().asFile
        require(staging.isDirectory) { "Staging directory does not exist: ${staging.absolutePath}" }
        val zipFile = bundleZip.get().asFile
        zipFile.parentFile.mkdirs()
        val entries = staging.walkTopDown()
            .filter { it.isFile }
            .map { it.relativeTo(staging).invariantSeparatorsPath to it }
            .sortedBy { it.first }
            .toList()
        require(entries.isNotEmpty()) { "Staging directory is empty: ${staging.absolutePath}" }
        ZipOutputStream(zipFile.outputStream().buffered()).use { zos ->
            entries.forEach { (name, file) ->
                zos.putNextEntry(ZipEntry(name))
                file.inputStream().use { it.copyTo(zos) }
                zos.closeEntry()
            }
        }
        println("Maven Central bundle: ${zipFile.absolutePath} (${zipFile.length()} bytes, ${entries.size} files)")
    }
}

fun centralToken(): String {
    val username = project.providers.gradleProperty("mavenCentralUsername").orNull
        ?: error("缺少 mavenCentralUsername，请在 ~/.gradle/gradle.properties 中配置")
    val password = project.providers.gradleProperty("mavenCentralPassword").orNull
        ?: error("缺少 mavenCentralPassword，请在 ~/.gradle/gradle.properties 中配置")
    return Base64.getEncoder().encodeToString("$username:$password".toByteArray(Charsets.UTF_8))
}

val uploadToMavenCentral = tasks.register("uploadToMavenCentral") {
    group = "publishing"
    description = "Uploads the staged bundle to Maven Central Portal (USER_MANAGED, requires manual Publish in the Portal UI)."
    dependsOn(stageMavenCentralBundle)
    doLast {
        val zipFile = bundleZip.get().asFile
        require(zipFile.isFile) { "Bundle zip not found: ${zipFile.absolutePath}" }
        val fileBytes = zipFile.readBytes()
        val boundary = "----PandaUtils${System.currentTimeMillis()}"
        val prefix = (
            "--$boundary\r\n" +
                "Content-Disposition: form-data; name=\"bundle\"; filename=\"${zipFile.name}\"\r\n" +
                "Content-Type: application/octet-stream\r\n\r\n"
            ).toByteArray(Charsets.UTF_8)
        val suffix = "\r\n--$boundary--\r\n".toByteArray(Charsets.UTF_8)
        val body = prefix + fileBytes + suffix
        val url = "https://central.sonatype.com/api/v1/publisher/upload" +
            "?name=panda-utils-${pandaVersion}&publishingType=USER_MANAGED"
        val request = HttpRequest.newBuilder(URI.create(url))
            .header("Authorization", "Bearer ${centralToken()}")
            .header("Content-Type", "multipart/form-data; boundary=$boundary")
            .POST(HttpRequest.BodyPublishers.ofByteArray(body))
            .build()
        val response = HttpClient.newHttpClient().send(request, HttpResponse.BodyHandlers.ofString())
        if (response.statusCode() !in 200..299) {
            error("Maven Central upload failed: HTTP ${response.statusCode()} ${response.body()}")
        }
        val deploymentId = response.body().trim()
        val idFile = deploymentIdFile.get().asFile
        idFile.parentFile.mkdirs()
        idFile.writeText(deploymentId)
        println("Uploaded to Maven Central Portal. Deployment ID: $deploymentId")
        println("请在 https://central.sonatype.com/publishing/deployments 检查验证结果后手动点击 Publish。")
    }
}

val checkMavenCentralDeployment = tasks.register("checkMavenCentralDeployment") {
    group = "publishing"
    description = "Checks the status of a Maven Central Portal deployment (-PdeploymentId=... or uses the last upload)."
    doLast {
        val id = providers.gradleProperty("deploymentId").orNull
            ?: deploymentIdFile.get().asFile.takeIf { it.isFile }?.readText()?.trim()
            ?: error("未找到 deploymentId，请传 -PdeploymentId=... 或先执行 uploadToMavenCentral")
        val request = HttpRequest.newBuilder(
            URI.create("https://central.sonatype.com/api/v1/publisher/status?id=$id")
        )
            .header("Authorization", "Bearer ${centralToken()}")
            .POST(HttpRequest.BodyPublishers.noBody())
            .build()
        val response = HttpClient.newHttpClient().send(request, HttpResponse.BodyHandlers.ofString())
        if (response.statusCode() !in 200..299) {
            error("Status query failed: HTTP ${response.statusCode()} ${response.body()}")
        }
        println(response.body())
    }
}

val publishMavenCentralDeployment = tasks.register("publishMavenCentralDeployment") {
    group = "publishing"
    description = "Publishes a VALIDATED deployment on Maven Central Portal (-PdeploymentId=... or uses the last upload)."
    doLast {
        val id = providers.gradleProperty("deploymentId").orNull
            ?: deploymentIdFile.get().asFile.takeIf { it.isFile }?.readText()?.trim()
            ?: error("未找到 deploymentId，请传 -PdeploymentId=... 或先执行 uploadToMavenCentral")
        val request = HttpRequest.newBuilder(
            URI.create("https://central.sonatype.com/api/v1/publisher/deployment/$id")
        )
            .header("Authorization", "Bearer ${centralToken()}")
            .POST(HttpRequest.BodyPublishers.noBody())
            .build()
        val response = HttpClient.newHttpClient().send(request, HttpResponse.BodyHandlers.ofString())
        if (response.statusCode() !in 200..299) {
            error("Publish request failed: HTTP ${response.statusCode()} ${response.body()}")
        }
        println("已提交发布：$id（状态可通过 checkMavenCentralDeployment 查询）")
    }
}
