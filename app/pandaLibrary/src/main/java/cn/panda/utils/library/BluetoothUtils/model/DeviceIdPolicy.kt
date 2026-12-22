package cn.panda.utils.library.BluetoothUtils.model

/** 本地设备身份标识策略。 */
enum class DeviceIdPolicy {
    /** 默认：create() 时生成随机 UUID，进程内稳定；App 只应 init 一次。 */
    EPHEMERAL,

    /** 首次生成后持久化到本地；跨启动稳定。 */
    PERSISTENT,

    /** 由调用方显式提供（如已登录账号 ID）。 */
    EXPLICIT
}
