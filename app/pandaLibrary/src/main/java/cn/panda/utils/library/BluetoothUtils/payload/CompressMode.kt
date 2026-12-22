package cn.panda.utils.library.BluetoothUtils.payload

/** 载荷压缩策略。 */
enum class CompressMode {
    /** 不压缩。 */
    NONE,

    /** 仅对可压缩类型且超过阈值、压缩后明显变小时启用。 */
    AUTO,

    /** 对所有可压缩类型尝试压缩（不划算仍回退原文）。 */
    ALWAYS
}
