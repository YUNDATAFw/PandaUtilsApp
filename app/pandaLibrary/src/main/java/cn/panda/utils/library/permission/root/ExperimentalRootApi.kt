package cn.panda.utils.library.permission.root

/**
 * 标记实验性的 Root 相关 API。
 *
 * 强制 OptIn（编译期 ERROR）：使用方必须显式使用 `@OptIn(ExperimentalRootApi::class)`
 * 或 `@ExperimentalRootApi` 才能调用，以明确知晓该能力尚未经过真机 Root 验证。
 */
@RequiresOptIn(
    level = RequiresOptIn.Level.ERROR,
    message = "Root API 为实验性能力，尚未经过真机 Root 环境验证，请显式 OptIn 后再使用。"
)
@Retention(AnnotationRetention.BINARY)
@Target(
    AnnotationTarget.CLASS,
    AnnotationTarget.FUNCTION,
    AnnotationTarget.PROPERTY,
    AnnotationTarget.TYPEALIAS
)
annotation class ExperimentalRootApi
