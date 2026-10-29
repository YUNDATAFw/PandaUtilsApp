package io.watch;

/**
 * 日志回调接口
 */
public interface DialogLogCallback {
    /**
     * 当日志产生时调用
     */
    void onLog(LogEntry entry);
}
