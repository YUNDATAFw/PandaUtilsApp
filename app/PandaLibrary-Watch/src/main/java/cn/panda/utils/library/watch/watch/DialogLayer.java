package io.watch;

/**
 * 对话框层级枚举
 */
public enum DialogLayer {
    BACKGROUND(0),      // 后台提示,如数据同步进度
    NORMAL(1),          // 普通对话框,默认层级
    ALERT(2),           // 警告对话框,如电量低
    CRITICAL(3),        // 紧急对话框,如系统升级、重启确认
    OVERLAY(4);         // 最高层,如全局错误、安全验证

    private final int value;

    DialogLayer(int value) {
        this.value = value;
    }

    public int getValue() {
        return value;
    }
}
