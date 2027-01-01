package cn.panda.utils.library.rootadmin.root

import cn.panda.utils.library.rootadmin.root.internal.ThreadChecks
import java.io.File

/**
 * Root 可用性与授权检测。
 *
 * [detect] 仅检查常见 su 路径、PATH 与 Root 管理器目录，不主动启动 su，不会触发授权弹窗；
 * [requestGrant] 会在后台执行一次 `su -c id` 请求授权，可能弹出 Root 管理器授权窗口。
 */
@ExperimentalRootAdminApi
object RootDetector {

    @JvmField
    val DEFAULT_SU_PATHS: List<String> = listOf(
        "/sbin/su",
        "/system/bin/su",
        "/system/xbin/su",
        "/system/sbin/su",
        "/vendor/bin/su",
        "/su/bin/su",
        "/data/local/bin/su",
        "/data/local/xbin/su",
        "/data/adb/magisk/su",
        "/magisk/.core/bin/su"
    )

    private val MANAGER_MARKERS: List<Pair<RootManagerType, List<String>>> = listOf(
        RootManagerType.MAGISK to listOf(
            "/data/adb/magisk",
            "/sbin/.magisk",
            "/debug_ramdisk/.magisk",
            "/data/adb/modules"
        ),
        RootManagerType.KERNELSU to listOf(
            "/data/adb/ksu",
            "/data/adb/ksud"
        ),
        RootManagerType.APATCH to listOf(
            "/data/adb/ap",
            "/data/adb/apd"
        ),
        RootManagerType.SUPERSU to listOf(
            "/su/bin",
            "/system/bin/.ext",
            "/system/xbin/daemonsu"
        ),
        RootManagerType.KINGROOT to listOf(
            "/system/app/Kinguser.apk",
            "/system/xbin/ku.sud"
        )
    )

    @JvmStatic
    fun findSuPath(): String? = findSuPathInternal()

    internal fun findSuPathInternal(
        paths: List<String> = DEFAULT_SU_PATHS,
        pathEnv: String? = System.getenv("PATH"),
        exists: (String) -> Boolean = { path -> runCatching { File(path).exists() }.getOrDefault(false) },
        executable: (String) -> Boolean = { path -> runCatching { File(path).canExecute() }.getOrDefault(false) }
    ): String? {
        val candidates = buildSuCandidates(paths, pathEnv)
        for (candidate in candidates) {
            try {
                if (exists(candidate) && executable(candidate)) return candidate
            } catch (_: Throwable) {
                // 忽略单条路径异常
            }
        }
        return null
    }

    internal fun buildSuCandidates(defaultPaths: List<String>, pathEnv: String?): List<String> {
        val candidates = LinkedHashSet<String>()
        candidates.addAll(defaultPaths)
        if (!pathEnv.isNullOrBlank()) {
            for (dir in pathEnv.split(':')) {
                val trimmed = dir.trim()
                if (trimmed.isNotEmpty()) {
                    candidates.add(if (trimmed.endsWith('/')) "${trimmed}su" else "$trimmed/su")
                }
            }
        }
        candidates.add("/su")
        return candidates.toList()
    }

    @JvmStatic
    fun detect(): RootDetectionResult {
        if (ThreadChecks.isMainThread()) {
            return RootDetectionResult(
                availability = RootAvailability.ERROR,
                message = "Root 可用性检测不能在主线程执行，请切换到后台线程"
            )
        }
        return try {
            detectInternal()
        } catch (t: Throwable) {
            RootDetectionResult(
                availability = RootAvailability.ERROR,
                message = "Root 检测异常：${t.javaClass.simpleName}: ${t.message}"
            )
        }
    }

    internal fun detectInternal(
        suPaths: List<String> = DEFAULT_SU_PATHS,
        pathEnv: String? = System.getenv("PATH"),
        exists: (String) -> Boolean = { path -> runCatching { File(path).exists() }.getOrDefault(false) },
        executable: (String) -> Boolean = { path -> runCatching { File(path).canExecute() }.getOrDefault(false) },
        managerMarkers: List<Pair<RootManagerType, List<String>>> = MANAGER_MARKERS
    ): RootDetectionResult {
        val candidates = buildSuCandidates(suPaths, pathEnv)
        val suPath = findSuPathInternal(suPaths, pathEnv, exists, executable)
        var detectedManager = RootManagerType.NONE
        val matchedPaths = mutableListOf<String>()
        for ((type, markers) in managerMarkers) {
            val hit = markers.filter { marker ->
                try {
                    exists(marker)
                } catch (_: Throwable) {
                    false
                }
            }
            if (hit.isNotEmpty()) {
                if (detectedManager == RootManagerType.NONE) detectedManager = type
                matchedPaths.addAll(hit)
            }
        }
        if (detectedManager == RootManagerType.NONE && suPath != null) {
            detectedManager = RootManagerType.OTHER
        }
        return if (suPath != null) {
            RootDetectionResult(
                availability = RootAvailability.AVAILABLE,
                suPath = suPath,
                manager = detectedManager,
                managerPaths = matchedPaths,
                checkedPaths = candidates,
                message = "检测到 su：$suPath（管理器：${detectedManager.name}，未请求授权）"
            )
        } else {
            RootDetectionResult(
                availability = RootAvailability.UNAVAILABLE,
                suPath = null,
                manager = detectedManager,
                managerPaths = matchedPaths,
                checkedPaths = candidates,
                message = "未发现可用的 su 可执行文件"
            )
        }
    }

    /**
     * 请求 Root 授权：在后台执行 `su -c id` 并解析 `uid=0`。
     *
     * @param timeoutMs 超时时间；超时可能表示用户未在 Root 管理器中确认授权。
     * @param suPath 可选指定 su 路径，默认使用 [findSuPath] 的结果或 `su`。
     */
    @JvmStatic
    @JvmOverloads
    fun requestGrant(timeoutMs: Long = 15_000L, suPath: String? = null): RootGrantResult {
        val startedAt = System.currentTimeMillis()
        if (ThreadChecks.isMainThread()) {
            return RootGrantResult(
                status = RootGrantStatus.ERROR,
                message = "Root 授权请求不能在主线程执行，请切换到后台线程",
                elapsedMs = System.currentTimeMillis() - startedAt
            )
        }
        val safeTimeout = timeoutMs.coerceAtLeast(1L)
        val resolvedSu = suPath?.takeIf { it.isNotBlank() }
            ?: findSuPathInternal()
        if (resolvedSu == null) {
            return RootGrantResult(
                status = RootGrantStatus.UNAVAILABLE,
                message = "未发现可用的 su 可执行文件",
                elapsedMs = System.currentTimeMillis() - startedAt
            )
        }
        val result = RootShell.oneShot(
            command = "id",
            timeoutMs = safeTimeout,
            suPath = resolvedSu,
            rejectMainThread = false
        )
        return evaluateGrantInternal(result, safeTimeout).copy(
            elapsedMs = System.currentTimeMillis() - startedAt
        )
    }

    internal fun evaluateGrantInternal(result: RootCommandResult, timeoutMs: Long): RootGrantResult {
        if (result.timedOut) {
            return RootGrantResult(
                status = RootGrantStatus.TIMEOUT,
                message = "Root 授权请求超时（可能尚未在 Root 管理器中确认）",
                output = result.output,
                exitCode = result.exitCode.takeIf { it >= 0 },
                commandResult = result
            )
        }
        val err = result.error
        if (err != null) {
            val lower = "$err\n${result.stderr}".lowercase()
            val unavailable = listOf(
                "cannot run program",
                "no such file",
                "not found",
                "enoent"
            ).any { lower.contains(it) }
            return RootGrantResult(
                status = if (unavailable) RootGrantStatus.UNAVAILABLE else RootGrantStatus.ERROR,
                message = if (unavailable) {
                    "设备没有可用的 su（或执行器找不到 su）"
                } else {
                    "Root 授权请求失败：$err"
                },
                output = result.output,
                exitCode = result.exitCode.takeIf { it >= 0 },
                commandResult = result
            )
        }
        val combined = buildString {
            if (result.stdout.isNotBlank()) append(result.stdout)
            if (result.stderr.isNotBlank()) {
                if (isNotEmpty()) append('\n')
                append(result.stderr)
            }
        }
        val uid = Regex("\\buid=(\\d+)").find(combined)?.groupValues?.get(1)?.toIntOrNull()
        if (result.exitCode == 0 && uid == 0) {
            return RootGrantResult(
                status = RootGrantStatus.GRANTED,
                uid = 0,
                message = "已获得 Root 授权（uid=0）",
                output = result.output,
                exitCode = result.exitCode,
                commandResult = result
            )
        }
        if (result.exitCode == 0 && uid != null) {
            return RootGrantResult(
                status = RootGrantStatus.DENIED,
                uid = uid,
                message = "su 已执行但当前进程不是 root（uid=$uid）",
                output = result.output,
                exitCode = result.exitCode,
                commandResult = result
            )
        }
        val lower = combined.lowercase()
        if (result.exitCode != 0 &&
            listOf("not found", "inaccessible", "no such file").any { lower.contains(it) }
        ) {
            return RootGrantResult(
                status = RootGrantStatus.UNAVAILABLE,
                message = "设备没有可用的 su（或执行器找不到 su）",
                output = result.output,
                exitCode = result.exitCode,
                commandResult = result
            )
        }
        if (result.exitCode != 0) {
            return RootGrantResult(
                status = RootGrantStatus.DENIED,
                message = "Root 授权被拒绝（su 存在但未授予当前应用）",
                output = result.output,
                exitCode = result.exitCode,
                commandResult = result
            )
        }
        return RootGrantResult(
            status = RootGrantStatus.ERROR,
            message = "无法解析 Root 授权结果",
            output = result.output,
            exitCode = result.exitCode,
            commandResult = result
        )
    }
}
