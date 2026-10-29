package io.watch;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.TimeZone;
import java.util.concurrent.TimeUnit;

/**
 * 时间工具类
 */
public final class DialogTimeUtils {
    private DialogTimeUtils() {}

    // ========== 时间格式常量 ==========
    public static final String FORMAT_ISO8601 = "yyyy-MM-dd'T'HH:mm:ss.SSSXXX";
    public static final String FORMAT_DEFAULT = "yyyy-MM-dd HH:mm:ss.SSS";
    public static final String FORMAT_COMPACT = "yyyyMMddHHmmss";
    public static final String FORMAT_TIME_ONLY = "HH:mm:ss.SSS";
    public static final String FORMAT_DATE_ONLY = "yyyy-MM-dd";

    // ========== 时区常量 ==========
    public static final String TIMEZONE_UTC = "UTC";
    public static final String TIMEZONE_DEFAULT = TimeZone.getDefault().getID();

    /**
     * 获取当前时间戳(毫秒)
     */
    public static long currentTimeMillis() {
        return System.currentTimeMillis();
    }

    /**
     * 获取当前时间戳(纳秒,用于高精度耗时)
     */
    public static long currentTimeNanos() {
        return System.nanoTime();
    }

    /**
     * 格式化时间戳
     * @param timestamp 毫秒时间戳
     * @param pattern 格式模式
     * @param timeZoneId 时区ID,null则使用系统默认
     */
    public static String format(long timestamp, String pattern, String timeZoneId) {
        SimpleDateFormat sdf = new SimpleDateFormat(pattern, Locale.getDefault());
        if (timeZoneId != null) {
            sdf.setTimeZone(TimeZone.getTimeZone(timeZoneId));
        }
        return sdf.format(new Date(timestamp));
    }

    /**
     * 使用默认格式和时区
     */
    public static String formatDefault(long timestamp) {
        return format(timestamp, FORMAT_DEFAULT, null);
    }

    /**
     * ISO8601 格式(UTC)
     */
    public static String formatISO8601(long timestamp) {
        return format(timestamp, FORMAT_ISO8601, TIMEZONE_UTC);
    }

    /**
     * 计算耗时(毫秒)
     * @param startNanos System.nanoTime()
     * @param endNanos System.nanoTime()
     */
    public static long elapsedMillis(long startNanos, long endNanos) {
        return TimeUnit.NANOSECONDS.toMillis(endNanos - startNanos);
    }

    /**
     * 计算耗时(微秒)
     */
    public static long elapsedMicros(long startNanos, long endNanos) {
        return TimeUnit.NANOSECONDS.toMicros(endNanos - startNanos);
    }

    /**
     * 获取相对时间描述
     * @param timestamp 毫秒时间戳
     */
    public static String getRelativeTime(long timestamp) {
        long diff = currentTimeMillis() - timestamp;
        if (diff < 1000) return "刚刚";
        if (diff < 60000) return (diff / 1000) + "秒前";
        if (diff < 3600000) return (diff / 60000) + "分钟前";
        if (diff < 86400000) return (diff / 3600000) + "小时前";
        return (diff / 86400000) + "天前";
    }
}
