package io.watch;

import android.util.Log;

import java.util.ArrayList;
import java.util.List;

/**
 * 对话框日志记录器
 */
public class DialogLogger {
    private static final String TAG = "WatchDialog";
    
    private static final List<DialogLogCallback> callbacks = new ArrayList<>();
    
    // 默认控制台输出回调
    private static final DialogLogCallback consoleCallback = new DialogLogCallback() {
        @Override
        public void onLog(LogEntry entry) {
            String message = entry.format();
            switch (entry.getLevel()) {
                case DEBUG:
                    Log.d(TAG, message);
                    break;
                case INFO:
                    Log.i(TAG, message);
                    break;
                case WARN:
                    Log.w(TAG, message);
                    break;
                case ERROR:
                    Log.e(TAG, message);
                    break;
            }
        }
    };
    
    static {
        // 默认添加控制台回调
        callbacks.add(consoleCallback);
    }

    /**
     * 记录日志
     */
    public static void log(LogEntry entry) {
        if (entry == null) return;
        
        // 通知所有回调
        for (DialogLogCallback callback : callbacks) {
            try {
                callback.onLog(entry);
            } catch (Exception e) {
                Log.e(TAG, "Error in log callback", e);
            }
        }
    }

    /**
     * 添加日志回调
     */
    public static void addCallback(DialogLogCallback callback) {
        if (callback != null && !callbacks.contains(callback)) {
            callbacks.add(callback);
        }
    }

    /**
     * 移除日志回调
     */
    public static void removeCallback(DialogLogCallback callback) {
        callbacks.remove(callback);
    }

    /**
     * 清除所有回调(保留控制台回调)
     */
    public static void clearCallbacks() {
        callbacks.clear();
        callbacks.add(consoleCallback);
    }
}
