package io.watch;

import androidx.fragment.app.FragmentActivity;

/**
 * 队列项
 */
public class QueueItem {
    public WatchDialog dialog;
    public String tag;
    public DialogLayer layer;

    public QueueItem(WatchDialog dialog, String tag, DialogLayer layer) {
        this.dialog = dialog;
        this.tag = tag;
        this.layer = layer;
    }
}
