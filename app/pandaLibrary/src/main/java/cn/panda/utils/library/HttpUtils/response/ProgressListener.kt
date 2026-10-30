package cn.panda.utils.library.HttpUtils.response

interface ProgressListener {
    fun onProgress(current: Long, total: Long, done: Boolean)
    fun onSpeed(bytesPerSecond: Long) {}
    fun onRemainingTime(remainingSeconds: Long) {}

    companion object {
        /** Java 友好工厂（J2）。 */
        @JvmStatic
        fun create(
            block: (current: Long, total: Long, done: Boolean) -> Unit
        ): ProgressListener = object : ProgressListener {
            override fun onProgress(current: Long, total: Long, done: Boolean) {
                block(current, total, done)
            }
        }
    }
}