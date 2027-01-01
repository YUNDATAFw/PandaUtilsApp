package cn.panda.utils.library.rootadmin.root

import java.io.Closeable

/**
 * Root 工具箱统一入口，聚合 Shell / 文件 / 应用 / 系统 / 进程 / hosts 管理器。
 *
 * 使用完毕请调用 [close] 释放持久化 su 进程。
 */
@ExperimentalRootAdminApi
class RootManager @JvmOverloads constructor(
    val shell: RootShell = RootShell()
) : Closeable {
    val files: RootFileManager = RootFileManager(shell, shell.defaultTimeoutMs)
    val apps: RootAppManager = RootAppManager(shell, shell.defaultTimeoutMs)
    val system: RootSystemManager = RootSystemManager(shell, files, shell.defaultTimeoutMs)
    val processes: RootProcessManager = RootProcessManager(shell, shell.defaultTimeoutMs)
    val hosts: RootHostsManager = RootHostsManager(files)

    fun detect(): RootDetectionResult = RootDetector.detect()

    @JvmOverloads
    fun requestGrant(timeoutMs: Long = shell.defaultTimeoutMs): RootGrantResult =
        RootDetector.requestGrant(timeoutMs, shell.suPathOption)

    override fun close() {
        shell.close()
    }
}
