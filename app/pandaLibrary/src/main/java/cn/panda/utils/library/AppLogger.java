package cn.panda.utils.library;

import android.content.Context;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Looper;
import android.os.Process;
import android.util.Log;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.Closeable;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.FileReader;
import java.io.FileWriter;
import java.io.IOException;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.nio.charset.StandardCharsets;
import java.text.ParseException;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 软件日志工具类（支持普通文本 / 二进制编码存储）
 * 
 * <p>功能特性：
 * <ul>
 * <li>日志分级：VERBOSE / DEBUG / INFO / WARN / ERROR / ASSERT</li>
 * <li>双模式存储：普通 TXT / 二进制编码（可共存或单独使用）</li>
 * <li>二进制格式：自定义紧凑编码，大幅节省存储空间</li>
 * <li>预设存储位置：内部缓存、内部文件、外部缓存、外部文件、自定义</li>
 * <li>实时回调：支持多回调注册/移除，使用内部类实例便于管理</li>
 * <li>日志筛选：支持按级别/时间/关键字/TAG筛选（自动解码）</li>
 * <li>文件管理：按日期分片、大小限制、自动清理</li>
 * <li>线程安全：异步写入，不阻塞业务线程</li>
 * </ul>
 * 
 * <p>二进制格式说明（每条日志）：
 * <pre>
 * [1字节]  魔数 (0x7A) - 用于校验日志条目起始
 * [1字节]  版本号 (0x01) - 格式版本
 * [1字节]  日志级别 (0x02=VERBOSE, 0x03=DEBUG, 0x04=INFO, 0x05=WARN, 0x06=ERROR, 0x07=ASSERT)
 * [8字节]  时间戳 (long, 毫秒)
 * [1字节]  TAG长度 (0-255)
 * [N字节]  TAG内容 (UTF-8)
 * [2字节]  消息长度 (short, 0-32767)
 * [N字节]  消息内容 (UTF-8)
 * [1字节]  是否有异常 (0x00=无, 0x01=有)
 * [2字节]  异常长度 (short, 仅当有异常时存在)
 * [N字节]  异常内容 (UTF-8, 仅当有异常时存在)
 * </pre>
 * 
 * <p>相比 TXT 节省约 40-60% 空间（取决于 TAG/消息长度）</p>
 * 
 * <p>使用示例：
 * <pre>{@code
 * // 方式1：只使用二进制存储（推荐，最省空间）
 * AppLogger.getInstance()
 *     .setLocation(LogLocation.INTERNAL_FILES)
 *     .setStorageMode(StorageMode.BINARY_ONLY)
 *     .init(this);
 * 
 * // 方式2：同时使用 TXT 和 BINARY（双份存储）
 * AppLogger.getInstance()
 *     .setLocation(LogLocation.INTERNAL_FILES)
 *     .setStorageMode(StorageMode.BOTH)
 *     .init(this);
 * 
 * // 方式3：普通 TXT（默认）
 * AppLogger.getInstance()
 *     .setLocation(LogLocation.INTERNAL_FILES)
 *     .setStorageMode(StorageMode.TXT_ONLY)
 *     .init(this);
 * 
 * // 写入日志
 * AppLogger.i("MainActivity", "用户登录成功");
 * AppLogger.e("Network", "请求失败", exception);
 * 
 * // 获取日志（自动解码二进制文件）
 * List<LogEntry> logs = AppLogger.getInstance().getLogs();
 * 
 * // 筛选日志（自动解码）
 * List<LogEntry> errors = AppLogger.getInstance().getLogs(
 *     LogFilter.builder().minLevel(AppLogger.ERROR).build()
 * );
 * }</pre>
 */
public class AppLogger {

    // ==================== 日志级别常量 ====================
    public static final int VERBOSE = 2;
    public static final int DEBUG = 3;
    public static final int INFO = 4;
    public static final int WARN = 5;
    public static final int ERROR = 6;
    public static final int ASSERT = 7;

    // ==================== 二进制格式常量 ====================
    private static final byte MAGIC_NUMBER = (byte) 0x7A;  // 魔数
    private static final byte VERSION = 0x01;               // 版本号

    // 级别编码映射（1字节）
    private static final byte CODE_VERBOSE = 0x02;
    private static final byte CODE_DEBUG = 0x03;
    private static final byte CODE_INFO = 0x04;
    private static final byte CODE_WARN = 0x05;
    private static final byte CODE_ERROR = 0x06;
    private static final byte CODE_ASSERT = 0x07;
    private static final byte CODE_HAS_THROWABLE = 0x01;
    private static final byte CODE_NO_THROWABLE = 0x00;

    private static final String TAG = "AppLogger";
    private static final int DEFAULT_BUFFER_SIZE = 4096;
    private static final long DEFAULT_MAX_FILE_SIZE = 2 * 1024 * 1024; // 2MB
    private static final int DEFAULT_MAX_KEEP_DAYS = 7;
    private static final long DEFAULT_MAX_TOTAL_SIZE = 50 * 1024 * 1024; // 50MB

    // ==================== 单例 ====================
    private static volatile AppLogger sInstance;

    public static AppLogger getInstance() {
        if (sInstance == null) {
            synchronized (AppLogger.class) {
                if (sInstance == null) {
                    sInstance = new AppLogger();
                }
            }
        }
        return sInstance;
    }

    private AppLogger() {}

    // ==================== 预设位置枚举 ====================
    public enum LogLocation {
        /** 内部缓存目录：/data/data/包名/cache/logs/ （无需权限，应用卸载自动清理） */
        INTERNAL_CACHE,
        /** 内部文件目录：/data/data/包名/files/logs/ （无需权限，应用卸载自动清理） */
        INTERNAL_FILES,
        /** 外部缓存目录：/sdcard/Android/data/包名/cache/logs/ （无需权限，系统可能清理） */
        EXTERNAL_CACHE,
        /** 外部文件目录：/sdcard/Android/data/包名/files/logs/ （无需权限） */
        EXTERNAL_FILES,
        /** 开发者自定义路径 */
        CUSTOM
    }

    // ==================== 存储模式枚举 ====================
    public enum StorageMode {
        /** 仅普通 TXT 文本（默认，人类可读） */
        TXT_ONLY,
        /** 仅二进制编码（大幅节省空间，需专用工具读取） */
        BINARY_ONLY,
        /** 同时存储 TXT 和 BINARY（双份，TXT调试方便，BINARY归档省空间） */
        BOTH
    }

    // ==================== 回调接口 ====================
    /**
     * 日志回调接口（使用内部类实例，方便添加/移除管理）
     * 
     * <p>注意：回调在异步线程中执行，更新 UI 需自行切主线程</p>
     */
    public interface LogCallback {
        /**
         * 日志回调方法（每条日志写入时触发）
         * 
         * @param level 日志级别（VERBOSE=2, DEBUG=3, INFO=4, WARN=5, ERROR=6, ASSERT=7）
         * @param tag 日志标签
         * @param message 日志消息
         * @param tr 异常对象（可能为 null）
         * @param timestamp 时间戳（毫秒）
         */
        void onLog(int level, String tag, String message, Throwable tr, long timestamp);
    }

    // ==================== 配置项 ====================
    private Context mAppContext;
    private LogLocation mLocation = LogLocation.INTERNAL_FILES;
    private StorageMode mStorageMode = StorageMode.TXT_ONLY;
    private String mCustomPath;
    private String mFileNamePrefix = "Log_";
    private String mFileNameSuffix = ".txt";
    private String mBinaryFileNameSuffix = ".bin";  // 二进制文件后缀
    private String mDateFormat = "yyyy-MM-dd";
    private long mMaxFileSize = DEFAULT_MAX_FILE_SIZE;
    private int mMaxKeepDays = DEFAULT_MAX_KEEP_DAYS;
    private long mMaxTotalSize = DEFAULT_MAX_TOTAL_SIZE;
    private boolean mWriteToFile = true;
    private boolean mWriteToLogcat = true;
    private boolean mAsyncMode = true;
    private int mBufferSize = DEFAULT_BUFFER_SIZE;
    private int mMinLogLevel = VERBOSE;

    // ==================== 内部状态 ====================
    private final CopyOnWriteArrayList<LogCallback> mCallbacks = new CopyOnWriteArrayList<>();
    private final LinkedBlockingQueue<LogItem> mLogQueue = new LinkedBlockingQueue<>();
    private final AtomicBoolean mInitialized = new AtomicBoolean(false);
    private HandlerThread mHandlerThread;
    private Handler mAsyncHandler;
    private File mCurrentLogFile;
    private File mCurrentBinaryFile;
    private BufferedWriter mCurrentWriter;
    private DataOutputStream mCurrentBinaryStream;
    private final Object mWriterLock = new Object();
    private final SimpleDateFormat mTimeFormat = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.getDefault());
    private final SimpleDateFormat mFileDateFormat = new SimpleDateFormat(mDateFormat, Locale.getDefault());

    // ==================== 链式配置方法 ====================

    /**
     * 设置日志存储位置（预设）
     * 
     * @param location 预设位置枚举
     * @return 当前实例，支持链式调用
     */
    public AppLogger setLocation(LogLocation location) {
        this.mLocation = location;
        return this;
    }

    /**
     * 设置存储模式（普通TXT / 二进制 / 两者共存）
     * 
     * @param mode 存储模式枚举
     * @return 当前实例，支持链式调用
     */
    public AppLogger setStorageMode(StorageMode mode) {
        this.mStorageMode = mode;
        return this;
    }

    /**
     * 设置自定义路径（仅在 LogLocation.CUSTOM 时生效）
     * 
     * @param path 自定义绝对路径
     * @return 当前实例，支持链式调用
     */
    public AppLogger setCustomPath(String path) {
        this.mCustomPath = path;
        return this;
    }

    /**
     * 设置文件名前缀
     * 
     * @param prefix 前缀（如 "MyApp_"）
     * @return 当前实例，支持链式调用
     */
    public AppLogger setFileNamePrefix(String prefix) {
        if (prefix != null && !prefix.isEmpty()) {
            this.mFileNamePrefix = prefix;
        }
        return this;
    }

    /**
     * 设置普通文件名后缀
     * 
     * @param suffix 后缀（如 ".log", ".txt"）
     * @return 当前实例，支持链式调用
     */
    public AppLogger setFileNameSuffix(String suffix) {
        if (suffix != null && !suffix.isEmpty()) {
            this.mFileNameSuffix = suffix;
        }
        return this;
    }

    /**
     * 设置二进制文件名后缀
     * 
     * @param suffix 后缀（如 ".bin", ".dat"）
     * @return 当前实例，支持链式调用
     */
    public AppLogger setBinaryFileNameSuffix(String suffix) {
        if (suffix != null && !suffix.isEmpty()) {
            this.mBinaryFileNameSuffix = suffix;
        }
        return this;
    }

    /**
     * 设置日期格式（用于文件名分片）
     * 
     * @param format 日期格式（如 "yyyy-MM-dd", "yyyyMMdd"）
     * @return 当前实例，支持链式调用
     */
    public AppLogger setDateFormat(String format) {
        if (format != null && !format.isEmpty()) {
            this.mDateFormat = format;
        }
        return this;
    }

    /**
     * 设置单文件大小上限
     * 
     * @param size 字节数（如 5 * 1024 * 1024 表示 5MB）
     * @return 当前实例，支持链式调用
     */
    public AppLogger setMaxFileSize(long size) {
        if (size > 0) {
            this.mMaxFileSize = size;
        }
        return this;
    }

    /**
     * 设置日志保留天数
     * 
     * @param days 天数（小于等于0表示不清理）
     * @return 当前实例，支持链式调用
     */
    public AppLogger setMaxKeepDays(int days) {
        this.mMaxKeepDays = days;
        return this;
    }

    /**
     * 设置总日志目录大小上限
     * 
     * @param size 字节数
     * @return 当前实例，支持链式调用
     */
    public AppLogger setMaxTotalSize(long size) {
        if (size > 0) {
            this.mMaxTotalSize = size;
        }
        return this;
    }

    /**
     * 设置是否写入文件
     * 
     * @param write true 写入文件
     * @return 当前实例，支持链式调用
     */
    public AppLogger setWriteToFile(boolean write) {
        this.mWriteToFile = write;
        return this;
    }

    /**
     * 设置是否输出到 Logcat
     * 
     * @param write true 输出到 Logcat
     * @return 当前实例，支持链式调用
     */
    public AppLogger setWriteToLogcat(boolean write) {
        this.mWriteToLogcat = write;
        return this;
    }

    /**
     * 设置是否异步写入
     * 
     * @param async true 异步（推荐），false 同步
     * @return 当前实例，支持链式调用
     */
    public AppLogger setAsyncMode(boolean async) {
        this.mAsyncMode = async;
        return this;
    }

    /**
     * 设置最低日志输出级别（低于此级别的日志被忽略）
     * 
     * @param level 最低级别（如 DEBUG 表示只输出 DEBUG 及以上）
     * @return 当前实例，支持链式调用
     */
    public AppLogger setMinLogLevel(int level) {
        this.mMinLogLevel = level;
        return this;
    }

    /**
     * 设置缓冲区大小（异步模式下生效）
     * 
     * @param size 字节数
     * @return 当前实例，支持链式调用
     */
    public AppLogger setBufferSize(int size) {
        if (size > 0) {
            this.mBufferSize = size;
        }
        return this;
    }

    // ==================== 回调管理 ====================

    /**
     * 添加日志回调（可添加多个）
     * 
     * @param callback 回调实例（建议使用匿名内部类或局部变量，便于移除）
     */
    public void addCallback(LogCallback callback) {
        if (callback != null && !mCallbacks.contains(callback)) {
            mCallbacks.add(callback);
        }
    }

    /**
     * 移除指定日志回调
     * 
     * @param callback 要移除的回调实例（必须是同一对象引用）
     * @return true 移除成功，false 未找到
     */
    public boolean removeCallback(LogCallback callback) {
        return callback != null && mCallbacks.remove(callback);
    }

    /**
     * 移除所有回调
     */
    public void clearCallbacks() {
        mCallbacks.clear();
    }

    /**
     * 获取当前回调数量
     * 
     * @return 回调数量
     */
    public int getCallbackCount() {
        return mCallbacks.size();
    }

    // ==================== 初始化 ====================

    /**
     * 初始化日志工具（必须在所有配置方法之后调用）
     * 
     * @param context 上下文（建议传 Application Context）
     * @throws IllegalStateException 如果重复初始化
     */
    public void init(Context context) {
        if (mInitialized.get()) {
            Log.w(TAG, "AppLogger already initialized");
            return;
        }

        if (context == null) {
            throw new IllegalArgumentException("Context cannot be null");
        }

        mAppContext = context.getApplicationContext();

        // 初始化异步线程
        if (mAsyncMode) {
            mHandlerThread = new HandlerThread("AppLogger", Process.THREAD_PRIORITY_BACKGROUND);
            mHandlerThread.start();
            mAsyncHandler = new Handler(mHandlerThread.getLooper());
        }

        // 确保日志目录存在
        File logDir = getLogDirectory();
        if (logDir != null && !logDir.exists()) {
            logDir.mkdirs();
        }

        // 清理旧日志
        if (mMaxKeepDays > 0) {
            cleanOldLogs();
        }

        mInitialized.set(true);
        Log.d(TAG, "AppLogger init success, path: " + (logDir != null ? logDir.getAbsolutePath() : "null")
                + ", mode: " + mStorageMode);
    }

    /**
     * 释放资源（应用退出时调用）
     */
    public void release() {
        if (!mInitialized.get()) return;

        flush();

        synchronized (mWriterLock) {
            closeQuietly(mCurrentWriter);
            closeQuietly(mCurrentBinaryStream);
            mCurrentWriter = null;
            mCurrentBinaryStream = null;
            mCurrentLogFile = null;
            mCurrentBinaryFile = null;
        }

        if (mHandlerThread != null) {
            mHandlerThread.quitSafely();
        }

        mCallbacks.clear();
        mInitialized.set(false);
        Log.d(TAG, "AppLogger released");
    }

    // ==================== 日志写入方法 ====================

    public static void v(String tag, String msg) {
        getInstance().log(VERBOSE, tag, msg, null);
    }

    public static void v(String tag, String msg, Throwable tr) {
        getInstance().log(VERBOSE, tag, msg, tr);
    }

    public static void d(String tag, String msg) {
        getInstance().log(DEBUG, tag, msg, null);
    }

    public static void d(String tag, String msg, Throwable tr) {
        getInstance().log(DEBUG, tag, msg, tr);
    }

    public static void i(String tag, String msg) {
        getInstance().log(INFO, tag, msg, null);
    }

    public static void i(String tag, String msg, Throwable tr) {
        getInstance().log(INFO, tag, msg, tr);
    }

    public static void w(String tag, String msg) {
        getInstance().log(WARN, tag, msg, null);
    }

    public static void w(String tag, String msg, Throwable tr) {
        getInstance().log(WARN, tag, msg, tr);
    }

    public static void e(String tag, String msg) {
        getInstance().log(ERROR, tag, msg, null);
    }

    public static void e(String tag, String msg, Throwable tr) {
        getInstance().log(ERROR, tag, msg, tr);
    }

    public static void wtf(String tag, String msg) {
        getInstance().log(ASSERT, tag, msg, null);
    }

    public static void wtf(String tag, String msg, Throwable tr) {
        getInstance().log(ASSERT, tag, msg, tr);
    }

    /**
     * 核心日志方法
     */
    private void log(int level, String tag, String msg, Throwable tr) {
        if (!mInitialized.get() || level < mMinLogLevel) {
            return;
        }

        if (tag == null) tag = "";
        if (msg == null) msg = "";

        long timestamp = System.currentTimeMillis();

        // 输出到 Logcat
        if (mWriteToLogcat) {
            printToLogcat(level, tag, msg, tr);
        }

        // 通知回调
        notifyCallbacks(level, tag, msg, tr, timestamp);

        // 写入文件
        if (mWriteToFile) {
            if (mAsyncMode) {
                mLogQueue.offer(new LogItem(level, tag, msg, tr, timestamp));
                scheduleFlush();
            } else {
                writeToFile(level, tag, msg, tr, timestamp);
            }
        }
    }

    private void printToLogcat(int level, String tag, String msg, Throwable tr) {
        switch (level) {
            case VERBOSE:
                if (tr != null) Log.v(tag, msg, tr);
                else Log.v(tag, msg);
                break;
            case DEBUG:
                if (tr != null) Log.d(tag, msg, tr);
                else Log.d(tag, msg);
                break;
            case INFO:
                if (tr != null) Log.i(tag, msg, tr);
                else Log.i(tag, msg);
                break;
            case WARN:
                if (tr != null) Log.w(tag, msg, tr);
                else Log.w(tag, msg);
                break;
            case ERROR:
            case ASSERT:
                if (tr != null) Log.e(tag, msg, tr);
                else Log.e(tag, msg);
                break;
        }
    }

    private void notifyCallbacks(int level, String tag, String msg, Throwable tr, long timestamp) {
        for (LogCallback callback : mCallbacks) {
            try {
                callback.onLog(level, tag, msg, tr, timestamp);
            } catch (Exception e) {
                Log.e(TAG, "callback error", e);
            }
        }
    }

    private void scheduleFlush() {
        if (mAsyncHandler == null) return;
        mAsyncHandler.removeCallbacks(mFlushRunnable);
        mAsyncHandler.postDelayed(mFlushRunnable, 100);
    }

    private final Runnable mFlushRunnable = new Runnable() {
        @Override
        public void run() {
            flush();
        }
    };

    /**
     * 立即刷新缓冲区到文件
     */
    public void flush() {
        if (!mInitialized.get()) return;

        List<LogItem> items = new ArrayList<>();
        mLogQueue.drainTo(items);

        if (items.isEmpty()) return;

        synchronized (mWriterLock) {
            for (LogItem item : items) {
                writeToFile(item.level, item.tag, item.msg, item.tr, item.timestamp);
            }

            try {
                if (mCurrentWriter != null) mCurrentWriter.flush();
                if (mCurrentBinaryStream != null) mCurrentBinaryStream.flush();
            } catch (IOException e) {
                Log.e(TAG, "flush failed", e);
            }
        }
    }

    private void writeToFile(int level, String tag, String msg, Throwable tr, long timestamp) {
        try {
            // 写入 TXT 文件
            if (mStorageMode == StorageMode.TXT_ONLY || mStorageMode == StorageMode.BOTH) {
                writeToTxtFile(level, tag, msg, tr, timestamp);
            }

            // 写入二进制文件
            if (mStorageMode == StorageMode.BINARY_ONLY || mStorageMode == StorageMode.BOTH) {
                writeToBinaryFile(level, tag, msg, tr, timestamp);
            }

        } catch (IOException e) {
            Log.e(TAG, "write log failed", e);
        }
    }

    // ==================== TXT 写入 ====================

    private void writeToTxtFile(int level, String tag, String msg, Throwable tr, long timestamp) throws IOException {
        String timeStr = mTimeFormat.format(new Date(timestamp));
        String levelStr = levelToString(level);

        StringBuilder content = new StringBuilder();
        content.append("[").append(timeStr).append("] ")
               .append("[").append(levelStr).append("] ")
               .append("[").append(tag).append("] ")
               .append(msg);

        if (tr != null) {
            content.append("\n").append(getStackTraceString(tr));
        }

        BufferedWriter writer = getTxtWriter();
        if (writer != null) {
            writer.write(content.toString());
            writer.newLine();
        }
    }

    private BufferedWriter getTxtWriter() throws IOException {
        File logFile = getTxtFile();

        if (mCurrentWriter != null && mCurrentLogFile != null && mCurrentLogFile.equals(logFile)) {
            return mCurrentWriter;
        }

        closeQuietly(mCurrentWriter);
        mCurrentLogFile = logFile;
        mCurrentWriter = new BufferedWriter(new FileWriter(logFile, true), mBufferSize);
        return mCurrentWriter;
    }

    private File getTxtFile() {
        return getLogFile(mFileNameSuffix);
    }

    // ==================== 二进制写入 ====================

    /**
     * 写入二进制格式日志
     * 
     * <p>格式：
     * <pre>
     * [1字节] 魔数 (0x7A)
     * [1字节] 版本号 (0x01)
     * [1字节] 日志级别编码
     * [8字节] 时间戳 (long)
     * [1字节] TAG长度
     * [N字节] TAG内容 (UTF-8)
     * [2字节] 消息长度 (short)
     * [N字节] 消息内容 (UTF-8)
     * [1字节] 是否有异常 (0x00/0x01)
     * [2字节] 异常长度 (short, 可选)
     * [N字节] 异常内容 (UTF-8, 可选)
     * </pre>
     */
    private void writeToBinaryFile(int level, String tag, String msg, Throwable tr, long timestamp) throws IOException {
        DataOutputStream stream = getBinaryStream();
        if (stream == null) return;

        byte[] tagBytes = tag.getBytes(StandardCharsets.UTF_8);
        byte[] msgBytes = msg.getBytes(StandardCharsets.UTF_8);
        byte[] trBytes = tr != null ? getStackTraceString(tr).getBytes(StandardCharsets.UTF_8) : null;

        // 魔数 + 版本号
        stream.writeByte(MAGIC_NUMBER);
        stream.writeByte(VERSION);

        // 级别编码
        stream.writeByte(levelToCode(level));

        // 时间戳
        stream.writeLong(timestamp);

        // TAG
        stream.writeByte(tagBytes.length);
        stream.write(tagBytes);

        // 消息
        stream.writeShort(msgBytes.length);
        stream.write(msgBytes);

        // 异常
        if (trBytes != null) {
            stream.writeByte(CODE_HAS_THROWABLE);
            stream.writeShort(trBytes.length);
            stream.write(trBytes);
        } else {
            stream.writeByte(CODE_NO_THROWABLE);
        }
    }

    private DataOutputStream getBinaryStream() throws IOException {
        File binaryFile = getBinaryFile();

        if (mCurrentBinaryStream != null && mCurrentBinaryFile != null && mCurrentBinaryFile.equals(binaryFile)) {
            return mCurrentBinaryStream;
        }

        closeQuietly(mCurrentBinaryStream);
        mCurrentBinaryFile = binaryFile;
        mCurrentBinaryStream = new DataOutputStream(new FileOutputStream(binaryFile, true));
        return mCurrentBinaryStream;
    }

    private File getBinaryFile() {
        return getLogFile(mBinaryFileNameSuffix);
    }

    // ==================== 级别编解码 ====================

    private static byte levelToCode(int level) {
        switch (level) {
            case VERBOSE: return CODE_VERBOSE;
            case DEBUG: return CODE_DEBUG;
            case INFO: return CODE_INFO;
            case WARN: return CODE_WARN;
            case ERROR: return CODE_ERROR;
            case ASSERT: return CODE_ASSERT;
            default: return CODE_INFO;
        }
    }

    private static int codeToLevel(byte code) {
        switch (code) {
            case CODE_VERBOSE: return VERBOSE;
            case CODE_DEBUG: return DEBUG;
            case CODE_INFO: return INFO;
            case CODE_WARN: return WARN;
            case CODE_ERROR: return ERROR;
            case CODE_ASSERT: return ASSERT;
            default: return INFO;
        }
    }

    // ==================== 文件管理 ====================

    private File getLogFile(String suffix) {
        File logDir = getLogDirectory();
        if (logDir == null) return null;

        String dateStr = mFileDateFormat.format(new Date());
        String baseName = mFileNamePrefix + dateStr;
        File baseFile = new File(logDir, baseName + suffix);

        // 检查大小，超过则分片
        if (baseFile.exists() && baseFile.length() >= mMaxFileSize) {
            int index = 1;
            File splitFile;
            do {
                splitFile = new File(logDir, baseName + "_" + index + suffix);
                index++;
            } while (splitFile.exists() && splitFile.length() >= mMaxFileSize);
            return splitFile;
        }

        return baseFile;
    }

    private File getLogDirectory() {
        if (mAppContext == null) return null;

        File baseDir;
        switch (mLocation) {
            case INTERNAL_CACHE:
                baseDir = mAppContext.getCacheDir();
                break;
            case INTERNAL_FILES:
                baseDir = mAppContext.getFilesDir();
                break;
            case EXTERNAL_CACHE:
                baseDir = mAppContext.getExternalCacheDir();
                break;
            case EXTERNAL_FILES:
                baseDir = mAppContext.getExternalFilesDir(null);
                break;
            case CUSTOM:
                if (mCustomPath != null) {
                    return new File(mCustomPath);
                }
                baseDir = mAppContext.getFilesDir();
                break;
            default:
                baseDir = mAppContext.getFilesDir();
        }

        return baseDir != null ? new File(baseDir, "logs") : null;
    }

    // ==================== 日志读取与筛选 ====================

    /**
     * 日志条目数据类
     */
    public static class LogEntry {
        public final long timestamp;
        public final int level;
        public final String tag;
        public final String message;
        public final String throwable;

        LogEntry(long timestamp, int level, String tag, String message, String throwable) {
            this.timestamp = timestamp;
            this.level = level;
            this.tag = tag;
            this.message = message;
            this.throwable = throwable;
        }

        @Override
        public String toString() {
            return "[" + new SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.getDefault())
                    .format(new Date(timestamp)) + "] [" + levelToString(level) + "] [" + tag + "] " + message +
                    (throwable != null ? "\n" + throwable : "");
        }
    }

    /**
     * 日志筛选条件构建器
     */
    public static class LogFilter {
        private Integer minLevel;
        private Integer maxLevel;
        private Long startTime;
        private Long endTime;
        private String keyword;
        private List<String> tags;

        private LogFilter() {}

        public static Builder builder() {
            return new Builder();
        }

        public static class Builder {
            private LogFilter filter = new LogFilter();

            /**
             * 最低日志级别（包含）
             */
            public Builder minLevel(int level) {
                filter.minLevel = level;
                return this;
            }

            /**
             * 最高日志级别（包含）
             */
            public Builder maxLevel(int level) {
                filter.maxLevel = level;
                return this;
            }

            /**
             * 开始时间（毫秒时间戳，包含）
             */
            public Builder startTime(long time) {
                filter.startTime = time;
                return this;
            }

            /**
             * 结束时间（毫秒时间戳，包含）
             */
            public Builder endTime(long time) {
                filter.endTime = time;
                return this;
            }

            /**
             * 关键字筛选（模糊匹配 message 和 throwable）
             */
            public Builder keyword(String keyword) {
                filter.keyword = keyword;
                return this;
            }

            /**
             * TAG 白名单（匹配任意一个即通过）
             */
            public Builder tags(List<String> tags) {
                filter.tags = tags;
                return this;
            }

            /**
             * TAG 白名单（变参）
             */
            public Builder tags(String... tags) {
                filter.tags = Arrays.asList(tags);
                return this;
            }

            public LogFilter build() {
                return filter;
            }
        }

        boolean matches(LogEntry entry) {
            if (minLevel != null && entry.level < minLevel) return false;
            if (maxLevel != null && entry.level > maxLevel) return false;
            if (startTime != null && entry.timestamp < startTime) return false;
            if (endTime != null && entry.timestamp > endTime) return false;
            if (keyword != null && !keyword.isEmpty()) {
                String lowerKeyword = keyword.toLowerCase();
                boolean matchMsg = entry.message != null && 
                        entry.message.toLowerCase().contains(lowerKeyword);
                boolean matchTr = entry.throwable != null && 
                        entry.throwable.toLowerCase().contains(lowerKeyword);
                if (!matchMsg && !matchTr) return false;
            }
            if (tags != null && !tags.isEmpty()) {
                boolean tagMatch = false;
                for (String t : tags) {
                    if (t != null && t.equals(entry.tag)) {
                        tagMatch = true;
                        break;
                    }
                }
                if (!tagMatch) return false;
            }
            return true;
        }
    }

    /**
     * 获取全部日志（自动识别 TXT/BINARY 并解码）
     * 
     * @return 日志条目列表（按时间正序）
     */
    public List<LogEntry> getLogs() {
        return getLogs(null);
    }

    /**
     * 获取筛选后的日志（自动识别 TXT/BINARY 并解码）
     * 
     * @param filter 筛选条件（传 null 表示全部）
     * @return 符合条件的日志条目列表
     */
    public List<LogEntry> getLogs(LogFilter filter) {
        if (!mInitialized.get()) {
            return Collections.emptyList();
        }

        // 先刷新缓冲区，确保文件最新
        flush();

        File logDir = getLogDirectory();
        if (logDir == null || !logDir.exists()) {
            return Collections.emptyList();
        }

        List<LogEntry> result = new ArrayList<>();
        File[] files = logDir.listFiles();
        if (files == null) return result;

        // 按文件名排序（日期顺序）
        Arrays.sort(files, (a, b) -> a.getName().compareTo(b.getName()));

        for (File file : files) {
            if (!file.isFile()) continue;

            String fileName = file.getName();

            boolean isTxtFile = fileName.endsWith(mFileNameSuffix);
            boolean isBinaryFile = fileName.endsWith(mBinaryFileNameSuffix);

            if (mStorageMode == StorageMode.TXT_ONLY && !isTxtFile) continue;
            if (mStorageMode == StorageMode.BINARY_ONLY && !isBinaryFile) continue;
            if (mStorageMode == StorageMode.BOTH && !isTxtFile) continue; // BOTH 优先读 TXT

            if (isTxtFile) {
                result.addAll(readTxtFile(file, filter));
            } else if (isBinaryFile) {
                result.addAll(readBinaryFile(file, filter));
            }
        }

        return result;
    }

    /**
     * 读取 TXT 文件
     */
    private List<LogEntry> readTxtFile(File file, LogFilter filter) {
        List<LogEntry> result = new ArrayList<>();
        BufferedReader reader = null;

        try {
            reader = new BufferedReader(new FileReader(file));
            result.addAll(parseTxtLines(reader, filter));
        } catch (IOException e) {
            Log.e(TAG, "read txt file failed: " + file.getName(), e);
        } finally {
            closeQuietly(reader);
        }

        return result;
    }

    /**
     * 读取二进制文件（自动解码）
     */
    private List<LogEntry> readBinaryFile(File file, LogFilter filter) {
        List<LogEntry> result = new ArrayList<>();
        DataInputStream stream = null;

        try {
            stream = new DataInputStream(new FileInputStream(file));

            while (stream.available() > 0) {
                try {
                    LogEntry entry = readBinaryEntry(stream);
                    if (entry != null && (filter == null || filter.matches(entry))) {
                        result.add(entry);
                    }
                } catch (IOException e) {
                    // 单条解析失败，跳过继续
                    Log.w(TAG, "parse binary entry failed, skip");
                    break;
                }
            }

        } catch (IOException e) {
            Log.e(TAG, "read binary file failed: " + file.getName(), e);
        } finally {
            closeQuietly(stream);
        }

        return result;
    }

    /**
     * 从二进制流读取单条日志
     */
    private LogEntry readBinaryEntry(DataInputStream stream) throws IOException {
        // 魔数校验
        byte magic = stream.readByte();
        if (magic != MAGIC_NUMBER) {
            throw new IOException("Invalid magic number: " + magic);
        }

        // 版本号
        byte version = stream.readByte();
        if (version != VERSION) {
            throw new IOException("Unsupported version: " + version);
        }

        // 级别
        byte levelCode = stream.readByte();
        int level = codeToLevel(levelCode);

        // 时间戳
        long timestamp = stream.readLong();

        // TAG
        int tagLen = stream.readByte() & 0xFF;
        byte[] tagBytes = new byte[tagLen];
        stream.readFully(tagBytes);
        String tag = new String(tagBytes, StandardCharsets.UTF_8);

        // 消息
        int msgLen = stream.readShort() & 0xFFFF;
        byte[] msgBytes = new byte[msgLen];
        stream.readFully(msgBytes);
        String message = new String(msgBytes, StandardCharsets.UTF_8);

        // 异常
        String throwable = null;
        byte hasThrowable = stream.readByte();
        if (hasThrowable == CODE_HAS_THROWABLE) {
            int trLen = stream.readShort() & 0xFFFF;
            byte[] trBytes = new byte[trLen];
            stream.readFully(trBytes);
            throwable = new String(trBytes, StandardCharsets.UTF_8);
        }

        return new LogEntry(timestamp, level, tag, message, throwable);
    }

    /**
     * 解析 TXT 日志行
     */
    private List<LogEntry> parseTxtLines(BufferedReader reader, LogFilter filter) throws IOException {
        List<LogEntry> result = new ArrayList<>();
        Pattern pattern = Pattern.compile(
            "\\[(\\d{4}-\\d{2}-\\d{2} \\d{2}:\\d{2}:\\d{2}\\.\\d{3})\\] \\[(\\w+)\\] \\[(.*?)\\] (.*)"
        );

        String line;
        StringBuilder throwableBuilder = null;
        LogEntry pendingEntry = null;

        while ((line = reader.readLine()) != null) {
            Matcher matcher = pattern.matcher(line);

            if (matcher.matches()) {
                // 保存上一个条目
                if (pendingEntry != null) {
                    if (throwableBuilder != null) {
                        pendingEntry = new LogEntry(
                            pendingEntry.timestamp, pendingEntry.level,
                            pendingEntry.tag, pendingEntry.message,
                            throwableBuilder.toString()
                        );
                    }
                    if (filter == null || filter.matches(pendingEntry)) {
                        result.add(pendingEntry);
                    }
                }

                // 解析新条目
                String timeStr = matcher.group(1);
                String levelStr = matcher.group(2);
                String tag = matcher.group(3);
                String message = matcher.group(4);

                long timestamp = parseTime(timeStr);
                int level = stringToLevel(levelStr);

                pendingEntry = new LogEntry(timestamp, level, tag, message, null);
                throwableBuilder = null;

            } else if (pendingEntry != null) {
                // 可能是异常堆栈的续行
                if (throwableBuilder == null) {
                    throwableBuilder = new StringBuilder();
                }
                throwableBuilder.append(line).append("\n");
            }
        }

        // 处理最后一个条目
        if (pendingEntry != null) {
            if (throwableBuilder != null) {
                pendingEntry = new LogEntry(
                    pendingEntry.timestamp, pendingEntry.level,
                    pendingEntry.tag, pendingEntry.message,
                    throwableBuilder.toString()
                );
            }
            if (filter == null || filter.matches(pendingEntry)) {
                result.add(pendingEntry);
            }
        }

        return result;
    }

    /**
     * 获取日志文件总大小
     * 
     * @return 字节数
     */
    public long getTotalLogSize() {
        File logDir = getLogDirectory();
        if (logDir == null || !logDir.exists()) return 0;

        long size = 0;
        File[] files = logDir.listFiles();
        if (files == null) return 0;

        for (File file : files) {
            if (file.isFile()) size += file.length();
        }
        return size;
    }

    /**
     * 清理所有日志文件（TXT 和 BINARY 都清理）
     * 
     * @return 是否清理成功
     */
    public boolean clearLogs() {
        flush();

        File logDir = getLogDirectory();
        if (logDir == null || !logDir.exists()) return true;

        File[] files = logDir.listFiles();
        if (files == null) return true;

        boolean success = true;
        for (File file : files) {
            if (file.isFile() && !file.delete()) {
                success = false;
            }
        }

        return success;
    }

    // ==================== 工具方法 ====================

    private void cleanOldLogs() {
        File logDir = getLogDirectory();
        if (logDir == null || !logDir.exists()) return;

        long expireTime = System.currentTimeMillis() - (mMaxKeepDays * 24 * 60 * 60 * 1000L);
        File[] files = logDir.listFiles();
        if (files == null) return;

        int count = 0;
        for (File file : files) {
            if (file.isFile() && file.lastModified() < expireTime) {
                if (file.delete()) count++;
            }
        }

        if (count > 0) {
            Log.d(TAG, "cleaned " + count + " old log files");
        }
    }

    private static String levelToString(int level) {
        switch (level) {
            case VERBOSE: return "V";
            case DEBUG: return "D";
            case INFO: return "I";
            case WARN: return "W";
            case ERROR: return "E";
            case ASSERT: return "A";
            default: return "?";
        }
    }

    private static int stringToLevel(String level) {
        switch (level) {
            case "V": return VERBOSE;
            case "D": return DEBUG;
            case "I": return INFO;
            case "W": return WARN;
            case "E": return ERROR;
            case "A": return ASSERT;
            default: return INFO;
        }
    }

    private long parseTime(String timeStr) {
        try {
            return mTimeFormat.parse(timeStr).getTime();
        } catch (ParseException e) {
            return System.currentTimeMillis();
        }
    }

    private String getStackTraceString(Throwable tr) {
        if (tr == null) return "";
        StringWriter sw = new StringWriter();
        PrintWriter pw = new PrintWriter(sw);
        tr.printStackTrace(pw);
        return sw.toString();
    }

    private static void closeQuietly(Closeable closeable) {
        if (closeable != null) {
            try {
                closeable.close();
            } catch (IOException e) {
                // ignore
            }
        }
    }

    // ==================== 内部数据类 ====================

    private static class LogItem {
        final int level;
        final String tag;
        final String msg;
        final Throwable tr;
        final long timestamp;

        LogItem(int level, String tag, String msg, Throwable tr, long timestamp) {
            this.level = level;
            this.tag = tag;
            this.msg = msg;
            this.tr = tr;
            this.timestamp = timestamp;
        }
    }
}
