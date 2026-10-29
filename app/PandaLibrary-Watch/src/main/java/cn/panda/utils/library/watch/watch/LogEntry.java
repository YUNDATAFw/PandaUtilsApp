package io.watch;

import java.util.HashMap;
import java.util.Map;

/**
 * 日志条目
 */
public class LogEntry {
    // ========== 时间相关字段 ==========
    private final long timestamp;           // 毫秒时间戳(System.currentTimeMillis)
    private final long timestampNanos;      // 纳秒时间戳(System.nanoTime,用于耗时计算)
    private final String timeFormatted;     // 格式化时间字符串(yyyy-MM-dd HH:mm:ss.SSS)
    private final String timeISO8601;       // ISO8601格式(UTC)
    private final String timeZone;          // 时区ID

    // ========== 原有字段 ==========
    private final LogLevel level;
    private final DialogAction action;
    private final String message;
    private final String dialogTag;
    private final String dialogClassName;
    private final Throwable throwable;
    private final Map<String, Object> extras;

    // ========== 耗时相关字段 ==========
    private final long durationNanos;       // 该行为耗时(纳秒)
    private final long durationMillis;      // 该行为耗时(毫秒)

    private LogEntry(Builder builder) {
        this.timestamp = builder.timestamp;
        this.timestampNanos = builder.timestampNanos;
        this.timeFormatted = DialogTimeUtils.formatDefault(builder.timestamp);
        this.timeISO8601 = DialogTimeUtils.formatISO8601(builder.timestamp);
        this.timeZone = builder.timeZone != null ? builder.timeZone : DialogTimeUtils.TIMEZONE_DEFAULT;

        this.level = builder.level;
        this.action = builder.action;
        this.message = builder.message;
        this.dialogTag = builder.dialogTag;
        this.dialogClassName = builder.dialogClassName;
        this.throwable = builder.throwable;
        this.extras = builder.extras != null ? new HashMap<>(builder.extras) : null;

        this.durationNanos = builder.durationNanos;
        this.durationMillis = DialogTimeUtils.elapsedMillis(0, builder.durationNanos);
    }

    // ========== Getters ==========
    public long getTimestamp() { return timestamp; }
    public long getTimestampNanos() { return timestampNanos; }
    public String getTimeFormatted() { return timeFormatted; }
    public String getTimeISO8601() { return timeISO8601; }
    public String getTimeZone() { return timeZone; }
    public LogLevel getLevel() { return level; }
    public DialogAction getAction() { return action; }
    public String getMessage() { return message; }
    public String getDialogTag() { return dialogTag; }
    public String getDialogClassName() { return dialogClassName; }
    public Throwable getThrowable() { return throwable; }
    public Map<String, Object> getExtras() { return extras; }
    public long getDurationNanos() { return durationNanos; }
    public long getDurationMillis() { return durationMillis; }

    /**
     * 获取相对时间描述
     */
    public String getRelativeTime() {
        return DialogTimeUtils.getRelativeTime(timestamp);
    }

    /**
     * 格式化输出(带完整时间信息)
     */
    public String format() {
        StringBuilder sb = new StringBuilder();
        sb.append("[").append(timeFormatted).append("]");
        sb.append("[").append(level.getShortName()).append("]");
        sb.append("[").append(action.getCode()).append("]");
        sb.append("[").append(dialogTag).append("]");
        sb.append(" ").append(message);

        if (durationMillis > 0) {
            sb.append(" | Duration: ").append(durationMillis).append("ms");
        }

        if (throwable != null) {
            sb.append(" | Exception: ").append(throwable.getClass().getSimpleName());
            sb.append(": ").append(throwable.getMessage());
        }

        if (extras != null && !extras.isEmpty()) {
            sb.append(" | Extras: ").append(extras);
        }

        return sb.toString();
    }

    /**
     * JSON 格式输出(便于网络上传)
     */
    public String toJSON() {
        StringBuilder sb = new StringBuilder();
        sb.append("{");
        sb.append("\"timestamp\":\"").append(timeISO8601).append("\",");
        sb.append("\"level\":\"").append(level.name()).append("\",");
        sb.append("\"action\":\"").append(action.getCode()).append("\",");
        sb.append("\"actionDesc\":\"").append(action.getDescription()).append("\",");
        sb.append("\"tag\":\"").append(dialogTag).append("\",");
        sb.append("\"class\":\"").append(dialogClassName).append("\",");
        sb.append("\"message\":\"").append(escapeJson(message)).append("\",");
        sb.append("\"durationMs\":").append(durationMillis).append(",");
        sb.append("\"timeZone\":\"").append(timeZone).append("\"");

        if (throwable != null) {
            sb.append(",\"exception\":\"").append(escapeJson(throwable.getMessage())).append("\"");
        }

        if (extras != null && !extras.isEmpty()) {
            sb.append(",\"extras\":").append(mapToJson(extras));
        }

        sb.append("}");
        return sb.toString();
    }

    private String escapeJson(String str) {
        if (str == null) return "";
        return str.replace("\\", "\\\\")
                   .replace("\"", "\\\"")
                   .replace("\n", "\\n")
                   .replace("\r", "\\r");
    }

    private String mapToJson(Map<String, Object> map) {
        StringBuilder sb = new StringBuilder("{");
        boolean first = true;
        for (Map.Entry<String, Object> entry : map.entrySet()) {
            if (!first) sb.append(",");
            sb.append("\"").append(entry.getKey()).append("\":\"");
            sb.append(escapeJson(String.valueOf(entry.getValue()))).append("\"");
            first = false;
        }
        sb.append("}");
        return sb.toString();
    }

    // ========== Builder ==========
    public static class Builder {
        private long timestamp = DialogTimeUtils.currentTimeMillis();
        private long timestampNanos = DialogTimeUtils.currentTimeNanos();
        private String timeZone;
        private LogLevel level = LogLevel.DEBUG;
        private DialogAction action;
        private String message = "";
        private String dialogTag = "unknown";
        private String dialogClassName = "WatchDialog";
        private Throwable throwable;
        private Map<String, Object> extras;
        private long durationNanos = 0;

        public Builder setTimestamp(long timestamp) {
            this.timestamp = timestamp;
            return this;
        }

        public Builder setTimestampNanos(long timestampNanos) {
            this.timestampNanos = timestampNanos;
            return this;
        }

        public Builder setTimeZone(String timeZone) {
            this.timeZone = timeZone;
            return this;
        }

        public Builder setLevel(LogLevel level) {
            this.level = level;
            return this;
        }

        public Builder setAction(DialogAction action) {
            this.action = action;
            return this;
        }

        public Builder setMessage(String message) {
            this.message = message != null ? message : "";
            return this;
        }

        public Builder setDialogTag(String dialogTag) {
            this.dialogTag = dialogTag != null ? dialogTag : "unknown";
            return this;
        }

        public Builder setDialogClassName(String dialogClassName) {
            this.dialogClassName = dialogClassName != null ? dialogClassName : "WatchDialog";
            return this;
        }

        public Builder setThrowable(Throwable throwable) {
            this.throwable = throwable;
            return this;
        }

        public Builder putExtra(String key, Object value) {
            if (this.extras == null) {
                this.extras = new HashMap<>();
            }
            this.extras.put(key, value);
            return this;
        }

        /**
         * 设置耗时(纳秒)
         * @param startNanos 开始时间 System.nanoTime()
         * @param endNanos 结束时间 System.nanoTime()
         */
        public Builder setDuration(long startNanos, long endNanos) {
            this.durationNanos = endNanos - startNanos;
            return this;
        }

        /**
         * 直接设置耗时(纳秒)
         */
        public Builder setDurationNanos(long durationNanos) {
            this.durationNanos = durationNanos;
            return this;
        }

        public LogEntry build() {
            if (action == null) {
                throw new IllegalArgumentException("DialogAction cannot be null");
            }
            return new LogEntry(this);
        }
    }
}
