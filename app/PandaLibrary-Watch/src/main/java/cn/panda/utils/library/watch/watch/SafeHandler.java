package io.watch;

import android.os.Handler;
import android.os.Looper;

import androidx.fragment.app.FragmentActivity;

import java.lang.ref.WeakReference;

/**
 * 安全的 Handler 封装
 */
public class SafeHandler {
    private Handler handler = new Handler(Looper.getMainLooper());
    private WeakReference<FragmentActivity> activityRef;

    public SafeHandler(FragmentActivity activity) {
        this.activityRef = new WeakReference<>(activity);
    }

    public void postDelayed(Runnable runnable, long delayMillis) {
        handler.postDelayed(() -> {
            FragmentActivity activity = activityRef != null ? activityRef.get() : null;
            if (ActivitySafetyChecker.isActivityAlive(activity)) {
                runnable.run();
            } else {
                // Activity 已销毁,跳过任务
            }
        }, delayMillis);
    }

    public void removeCallbacksAndMessages() {
        handler.removeCallbacksAndMessages(null);
    }
}
