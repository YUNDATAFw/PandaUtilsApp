package cn.panda.utils.library.rootadmin.root

/**
 * 标记 Root 相关 API（Supersu / Magisk / KernelSU / APatch 等环境）。
 *
 * Root 能力会以 root 身份执行系统级操作，风险较高；使用方必须显式 OptIn，
 * 并自行对恢复出厂、清数据、卸载系统应用、remount、重启等高风险操作做二次确认。
 */
@RequiresOptIn(
    level = RequiresOptIn.Level.ERROR,
    message = "Root API 会以 root 身份执行系统级操作，请显式 OptIn 并自行确认高风险操作。"
)
@Retention(AnnotationRetention.BINARY)
@Target(
    AnnotationTarget.CLASS,
    AnnotationTarget.FUNCTION,
    AnnotationTarget.PROPERTY,
    AnnotationTarget.TYPEALIAS
)
annotation class ExperimentalRootAdminApi
