package io.watch;

/**
 * 日志级别枚举
 */
public enum LogLevel {
    DEBUG("D", "调试"),
    INFO("I", "信息"),
    WARN("W", "警告"),
    ERROR("E", "错误");

    private final String shortName;
    private final String description;

    LogLevel(String shortName, String description) {
        this.shortName = shortName;
        this.description = description;
    }

    public String getShortName() {
        return shortName;
    }

    public String getDescription() {
        return description;
    }
}
