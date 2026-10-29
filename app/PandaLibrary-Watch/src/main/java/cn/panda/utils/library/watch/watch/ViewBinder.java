package io.watch;

import android.view.View;

/**
 * 视图绑定器
 */
public interface ViewBinder {
    void onBind(WatchDialog dialog, View rootView);
}
