package io.watch;

import android.app.Activity;
import android.os.Build;

import androidx.fragment.app.FragmentActivity;

/**
 * Activity 安全检查器
 */
public class ActivitySafetyChecker {

    /**
     * 判断 Activity 是否可用(最严格的检查)
     */
    public static boolean isActivityAlive(FragmentActivity activity) {
        if (activity == null) return false;
        if (activity.isFinishing()) return false;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.JELLY_BEAN_MR1) {
            if (activity.isDestroyed()) return false;
        }
        return true;
    }

    /**
     * 判断 Activity 是否可用(兼容低版本)
     */
    public static boolean isActivityAlive(Activity activity) {
        if (activity == null) return false;
        if (activity.isFinishing()) return false;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.JELLY_BEAN_MR1) {
            if (activity.isDestroyed()) return false;
        }
        return true;
    }

    /**
     * 安全执行 Runnable,Activity 不可用时静默丢弃
     */
    public static void safeRun(FragmentActivity activity, Runnable action) {
        if (isActivityAlive(activity) && action != null) {
            activity.runOnUiThread(action);
        }
    }

    /**
     * 安全执行 Runnable,带降级回调
     */
    public static void safeRun(FragmentActivity activity, Runnable action, Runnable fallback) {
        if (isActivityAlive(activity) && action != null) {
            activity.runOnUiThread(action);
        } else if (fallback != null) {
            fallback.run();
        }
    }
}
