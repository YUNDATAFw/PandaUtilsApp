package cn.panda.utils.library;

import android.annotation.SuppressLint;
import android.content.Context;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.os.Process;
import android.util.Log;
import android.widget.Toast;

import java.io.BufferedWriter;
import java.io.File;
import java.io.FileWriter;
import java.io.IOException;
import java.io.PrintWriter;
import java.text.SimpleDateFormat;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Date;
import java.util.Objects;

/**
 * 崩溃处理工具类（兼容 Android 16+ / API 16，使用现代 API 优化）
 * 
 * <p>功能特性：
 * <ul>
 * <li>捕获未处理异常（Uncaught Exception）</li>
 * <li>本地存储崩溃日志到 SD 卡或内部存储</li>
 * <li>支持自定义崩溃处理回调（通过 {@link CrashCallback} 接口）</li>
 * <li>支持自定义配置参数（文件名前缀、后缀、时间格式等）</li>
 * <li>支持 Android 16+ 到最新版本的兼容性适配</li>
 * </ul>
 * 
 * <p>使用示例：
 * <pre>{@code
 * // 基础用法：全部默认
 * CrashHandler.getInstance().init(this, null);
 * 
 * // 自定义配置 + 自定义回调
 * CrashHandler.getInstance()
 *     .setFileNamePrefix("MyApp_Error_")
 *     .setFileNameSuffix(".log")
 *     .setDateFormat("yyyyMMdd_HHmmss")
 *     .init(this, null, new CrashHandler.CrashCallback() {
 *         @Override
 *         public void handleCrash(File crashFile, CrashInfo info, Thread thread, Throwable ex) {
 *             // 自定义处理...
 *         }
 *     });
 * }</pre>
 */
public class CrashHandler implements Thread.UncaughtExceptionHandler {

    /** 日志标签 */
    private static final String TAG = "CrashHandler";

    /** 调试模式开关 */
    private static final boolean DEBUG = true;

    // ==================== 可自定义常量（带默认值） ====================

    /** 崩溃日志文件名前缀（默认：Crash_） */
    private String mFileNamePrefix = "Crash_";

    /** 崩溃日志文件后缀（默认：.txt） */
    private String mFileNameSuffix = ".txt";

    /** 时间格式字符串（默认：yyyy-MM-dd_HH-mm-ss） */
    private String mDateFormat = "yyyy-MM-dd_HH-mm-ss";

    /** 是否写入设备信息到日志（默认：true） */
    private boolean mDumpDeviceInfo = true;

    /** 是否写入异常 Cause 链（默认：true） */
    private boolean mDumpCauseChain = true;

    /** 是否自动清理超过 N 天的旧日志（默认：-1 表示不清理） */
    private int mAutoCleanDays = -1;

    // ==================== 内部常量（不可修改） ====================

    /** 
     * 主线程 Handler（用于低版本 Toast 显示）
     * <p>注意：仅在需要显示 Toast 时使用，避免内存泄漏</p>
     */
    private static final Handler MAIN_HANDLER = new Handler(Looper.getMainLooper());

    /** 单例实例（volatile 保证多线程可见性） */
    private static volatile CrashHandler sInstance;

    /** 系统默认异常处理器（用于兜底处理） */
    private Thread.UncaughtExceptionHandler mDefaultCrashHandler;

    /** 
     * 应用上下文弱引用（避免内存泄漏）
     * <p>使用 ApplicationContext 而非 ActivityContext</p>
     */
    private Context mAppContext;

    /** 日志存储路径（已校验合法性） */
    private String mLogPath;

    /** 当前崩溃日志文件 */
    private File mCurrentCrashFile;

    /** 用户自定义的崩溃处理器（可选） */
    private CrashCallback mCallback;

    /** 
     * Java 8+ 时间格式化器（API 26+ 使用）
     * <p>线程安全，性能优于 SimpleDateFormat</p>
     */
    private DateTimeFormatter mDateTimeFormatter;

    /**
     * 崩溃信息数据类（传递给回调的结构化信息）
     */
    public static class CrashInfo {
        /** 崩溃日志文件（可能为 null，如果本地写入失败） */
        public final File crashFile;
        /** 崩溃时间戳 */
        public final String crashTime;
        /** 异常类名 */
        public final String exceptionType;
        /** 异常消息 */
        public final String exceptionMessage;
        /** 发生崩溃的线程名 */
        public final String threadName;
        /** 应用包名 */
        public final String packageName;
        /** 应用版本名 */
        public final String versionName;
        /** 应用版本号 */
        public final int versionCode;
        /** Android 系统版本 */
        public final String osVersion;
        /** SDK 版本号 */
        public final int sdkInt;
        /** 设备制造商 */
        public final String manufacturer;
        /** 设备型号 */
        public final String model;

        CrashInfo(File crashFile, String crashTime, Throwable ex, Thread thread, 
                  Context context) {
            this.crashFile = crashFile;
            this.crashTime = crashTime;
            this.exceptionType = ex != null ? ex.getClass().getName() : "Unknown";
            this.exceptionMessage = ex != null ? ex.getMessage() : "";
            this.threadName = thread != null ? thread.getName() : "Unknown";
            this.packageName = context != null ? context.getPackageName() : "";

            String vName = "N/A";
            int vCode = 0;
            if (context != null) {
                try {
                    PackageInfo pi = context.getPackageManager().getPackageInfo(
                            context.getPackageName(), 0);
                    vName = pi.versionName;
                    vCode = pi.versionCode;
                } catch (PackageManager.NameNotFoundException e) {
                    Log.w(TAG, "get package info failed", e);
                }
            }
            this.versionName = vName;
            this.versionCode = vCode;
            this.osVersion = Build.VERSION.RELEASE;
            this.sdkInt = Build.VERSION.SDK_INT;
            this.manufacturer = Build.MANUFACTURER;
            this.model = Build.MODEL;
        }
    }

    /**
     * 崩溃处理回调接口（由开发者自定义实现）
     */
    public interface CrashCallback {
        /**
         * 处理崩溃事件（开发者自定义实现）
         * 
         * @param crashFile 崩溃日志文件（可能为 null，如果本地写入失败）
         * @param info 崩溃信息结构化数据（包含设备、应用、异常元数据）
         * @param thread 发生异常的线程
         * @param ex 未捕获的异常对象
         */
        void handleCrash(File crashFile, CrashInfo info, Thread thread, Throwable ex);
    }

    /**
     * 私有构造方法，防止外部实例化
     */
    private CrashHandler() {}

    /**
     * 获取单例实例（双重检查锁，线程安全）
     *
     * @return CrashHandler 单例实例
     */
    public static CrashHandler getInstance() {
        if (sInstance == null) {
            synchronized (CrashHandler.class) {
                if (sInstance == null) {
                    sInstance = new CrashHandler();
                }
            }
        }
        return sInstance;
    }

    // ==================== 链式配置方法（必须在 init 之前调用） ====================

    /**
     * 设置崩溃日志文件名前缀
     * 
     * @param prefix 前缀字符串（如 "MyApp_Error_"）
     * @return 当前实例，支持链式调用
     */
    public CrashHandler setFileNamePrefix(String prefix) {
        if (prefix != null && !prefix.isEmpty()) {
            this.mFileNamePrefix = prefix;
        }
        return this;
    }

    /**
     * 设置崩溃日志文件后缀
     * 
     * @param suffix 后缀字符串（如 ".log", ".crash"）
     * @return 当前实例，支持链式调用
     */
    public CrashHandler setFileNameSuffix(String suffix) {
        if (suffix != null && !suffix.isEmpty()) {
            this.mFileNameSuffix = suffix;
        }
        return this;
    }

    /**
     * 设置时间格式字符串
     * 
     * @param format 日期时间格式（如 "yyyyMMdd_HHmmss", "yyyy-MM-dd_HH-mm-ss"）
     * @return 当前实例，支持链式调用
     */
    public CrashHandler setDateFormat(String format) {
        if (format != null && !format.isEmpty()) {
            this.mDateFormat = format;
            // 重新初始化 DateTimeFormatter
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                this.mDateTimeFormatter = DateTimeFormatter.ofPattern(format);
            }
        }
        return this;
    }

    /**
     * 设置是否写入设备信息到日志
     * 
     * @param dump 是否写入（默认 true）
     * @return 当前实例，支持链式调用
     */
    public CrashHandler setDumpDeviceInfo(boolean dump) {
        this.mDumpDeviceInfo = dump;
        return this;
    }

    /**
     * 设置是否写入异常 Cause 链
     * 
     * @param dump 是否写入（默认 true）
     * @return 当前实例，支持链式调用
     */
    public CrashHandler setDumpCauseChain(boolean dump) {
        this.mDumpCauseChain = dump;
        return this;
    }

    /**
     * 设置自动清理 N 天前的旧日志
     * 
     * @param days 天数（小于等于 0 表示不清理）
     * @return 当前实例，支持链式调用
     */
    public CrashHandler setAutoCleanDays(int days) {
        this.mAutoCleanDays = days;
        return this;
    }

    // ==================== 初始化方法 ====================

    /**
     * 初始化崩溃处理器（基础版，无自定义回调）
     *
     * @param context 上下文（强烈建议传 Application Context）
     * @param logPath 日志存储路径（传 null 使用默认路径）
     * @throws NullPointerException 如果 context 为 null
     */
    public void init(Context context, String logPath) {
        init(context, logPath, null);
    }

    /**
     * 初始化崩溃处理器（完整版，支持自定义处理回调）
     *
     * @param context 上下文（强烈建议传 Application Context）
     * @param logPath 日志存储路径（传 null 使用默认路径）
     * @param callback 用户自定义的崩溃处理器（传 null 则只保存本地日志）
     * @throws NullPointerException 如果 context 为 null
     */
    public void init(Context context, String logPath, CrashCallback callback) {
        // 使用 Objects.requireNonNull 进行参数校验（Java 7+）
        if (Objects.requireNonNull(context, "Context cannot be null") == null) {
            Log.e(TAG, "init failed: Context is null");
            return;
        }

        // 持有 Application Context，避免 Activity Context 内存泄漏
        mAppContext = context.getApplicationContext();

        // 保存用户自定义回调
        mCallback = callback;

        // 校验并初始化日志路径（避免空路径/非法路径）
        mLogPath = checkLogPath(logPath);

        // 初始化 DateTimeFormatter（如果尚未初始化）
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && mDateTimeFormatter == null) {
            mDateTimeFormatter = DateTimeFormatter.ofPattern(mDateFormat);
        }

        // 自动清理旧日志（如果设置了天数）
        if (mAutoCleanDays > 0) {
            cleanOldLogs(mLogPath, mAutoCleanDays);
        }

        // 保存系统默认异常处理器，用于兜底处理
        mDefaultCrashHandler = Thread.getDefaultUncaughtExceptionHandler();

        // 设置当前实例为默认异常处理器
        Thread.setDefaultUncaughtExceptionHandler(this);

        Log.d(TAG, "CrashHandler init success, log path: " + mLogPath + 
              ", callback: " + (callback != null ? "custom" : "none") +
              ", prefix: " + mFileNamePrefix + ", suffix: " + mFileNameSuffix);
    }

    /**
     * 捕获未处理异常（核心方法）
     */
    @Override
    public void uncaughtException(Thread thread, Throwable ex) {
        if (ex == null) {
            if (mDefaultCrashHandler != null) {
                mDefaultCrashHandler.uncaughtException(thread, ex);
            }
            return;
        }

        try {
            // 1. 本地存储崩溃日志
            mCurrentCrashFile = dumpExceptionToSDCard(ex);

            // 2. 调用用户自定义回调（如果有）
            if (mCallback != null) {
                String timeStr = getFormattedTime();
                CrashInfo info = new CrashInfo(mCurrentCrashFile, timeStr, ex, thread, mAppContext);
                try {
                    mCallback.handleCrash(mCurrentCrashFile, info, thread, ex);
                } catch (Exception callbackEx) {
                    Log.e(TAG, "user crash callback failed", callbackEx);
                }
            }
        } catch (Exception e) {
            Log.e(TAG, "uncaughtException: handle crash failed", e);
        } finally {
            // 3. 交给系统处理或退出
            if (mDefaultCrashHandler != null) {
                mDefaultCrashHandler.uncaughtException(thread, ex);
            } else {
                Process.killProcess(Process.myPid());
                Runtime.getRuntime().halt(0);
            }
        }
    }

    /**
     * 校验日志路径合法性（兼容 SD 卡不可用场景）
     */
    private String checkLogPath(String inputPath) {
        if (inputPath == null || inputPath.trim().isEmpty()) {
            if (mAppContext != null) {
                File defaultDir = new File(mAppContext.getCacheDir(), "crash");
                return defaultDir.getAbsolutePath() + File.separator;
            } else {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.KITKAT) {
                    File publicDir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOCUMENTS);
                    return new File(publicDir, "BJK/crash/").getAbsolutePath() + File.separator;
                } else {
                    return Environment.getExternalStorageDirectory().getAbsolutePath() + "/BJK/crash/";
                }
            }
        }

        File dir = new File(inputPath);
        if (!dir.exists()) {
            boolean createSuccess = dir.mkdirs();
            if (!createSuccess) {
                Log.e(TAG, "create log dir failed: " + inputPath + ", use default path");
                if (mAppContext != null) {
                    File defaultDir = new File(mAppContext.getCacheDir(), "crash");
                    defaultDir.mkdirs();
                    return defaultDir.getAbsolutePath() + File.separator;
                }
            }
        }
        return inputPath.endsWith(File.separator) ? inputPath : inputPath + File.separator;
    }

    /**
     * 清理 N 天前的旧日志文件
     * 
     * @param logPath 日志目录路径
     * @param days 保留天数
     */
    private void cleanOldLogs(String logPath, int days) {
        try {
            File dir = new File(logPath);
            if (!dir.exists() || !dir.isDirectory()) return;

            File[] files = dir.listFiles();
            if (files == null) return;

            long expireTime = System.currentTimeMillis() - (days * 24 * 60 * 60 * 1000L);
            int count = 0;

            for (File file : files) {
                if (file.isFile() && file.lastModified() < expireTime) {
                    if (file.delete()) count++;
                }
            }

            if (count > 0) {
                Log.d(TAG, "cleaned " + count + " old log files");
            }
        } catch (Exception e) {
            Log.w(TAG, "clean old logs failed", e);
        }
    }

    /**
     * 本地存储崩溃日志到 SD 卡/内部存储
     */
    private File dumpExceptionToSDCard(Throwable ex) {
        boolean useInternalStorage = true;

        String externalState = Environment.getExternalStorageState();
        if (Environment.MEDIA_MOUNTED.equals(externalState) ||
                (Build.VERSION.SDK_INT >= Build.VERSION_CODES.KITKAT &&
                        Environment.MEDIA_MOUNTED_READ_ONLY.equals(externalState))) {
            useInternalStorage = false;
        } else {
            Log.w(TAG, "SD card unmounted, use internal storage");
        }

        File logDir;
        if (useInternalStorage && mAppContext != null) {
            logDir = new File(mAppContext.getCacheDir(), "crash");
        } else {
            logDir = new File(mLogPath);
        }

        if (!logDir.exists()) {
            if (!logDir.mkdirs()) {
                Log.e(TAG, "create log dir failed: " + logDir.getAbsolutePath());
                return null;
            }
        }

        String timeStr = getFormattedTime();
        String fileName = mFileNamePrefix + timeStr + mFileNameSuffix;
        File crashFile = new File(logDir, fileName);

        try (PrintWriter pw = new PrintWriter(new BufferedWriter(new FileWriter(crashFile, false)))) {
            pw.println("Crash Time: " + timeStr);

            if (mDumpDeviceInfo) {
                dumpPhoneAndAppInfo(pw);
            }

            pw.println("\nCrash Stack Trace:");
            ex.printStackTrace(pw);

            if (mDumpCauseChain) {
                Throwable cause = ex.getCause();
                while (cause != null) {
                    pw.println("\nCause Stack Trace:");
                    cause.printStackTrace(pw);
                    cause = cause.getCause();
                }
            }
            pw.flush();
            Log.d(TAG, "dump crash log success: " + crashFile.getAbsolutePath());
            return crashFile;
        } catch (IOException e) {
            Log.e(TAG, "dump crash log failed", e);
            return null;
        }
    }

    /**
     * 获取格式化时间字符串
     */
    private String getFormattedTime() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && mDateTimeFormatter != null) {
            return LocalDateTime.now().format(mDateTimeFormatter);
        } else {
            @SuppressLint("SimpleDateFormat")
            SimpleDateFormat sdf = new SimpleDateFormat(mDateFormat);
            return sdf.format(new Date());
        }
    }

    /**
     * 写入设备和应用信息到日志
     */
    private void dumpPhoneAndAppInfo(PrintWriter pw) {
        if (pw == null || mAppContext == null) {
            return;
        }
        try {
            PackageManager pm = mAppContext.getPackageManager();
            PackageInfo pi =
                    pm.getPackageInfo(mAppContext.getPackageName(), PackageManager.GET_ACTIVITIES);
            pw.println("App Package: " + mAppContext.getPackageName());
            pw.println("App Version Name: " + Objects.toString(pi.versionName, "N/A"));
            pw.println("App Version Code: " + pi.versionCode);

            pw.println("OS Version: " + Build.VERSION.RELEASE);
            pw.println("OS SDK Int: " + Build.VERSION.SDK_INT);

            pw.println("Device Vendor: " + Build.MANUFACTURER);
            pw.println("Device Model: " + Build.MODEL);

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
                pw.println("Device Supported ABIs: " + String.join(", ", Build.SUPPORTED_ABIS));
            } else {
                pw.println("Device CPU ABI: " + Build.CPU_ABI);
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.JELLY_BEAN_MR1) {
                    pw.println("Device CPU ABI2: " + Build.CPU_ABI2);
                }
            }
        } catch (PackageManager.NameNotFoundException e) {
            Log.e(TAG, "dump app info failed", e);
            pw.println("Dump App Info Failed: " + e.getMessage());
        }
    }

    /**
     * 在主线程显示崩溃提示 Toast（兼容低版本）
     */
    private void showCrashToast(final String message) {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            Toast.makeText(mAppContext, message, Toast.LENGTH_SHORT).show();
        } else {
            MAIN_HANDLER.post(() -> Toast.makeText(mAppContext, message, Toast.LENGTH_SHORT).show());
        }
    }
}
