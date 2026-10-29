package io.watch;

/**
 * 待显示项
 */
public class PendingItem {
    public WatchDialog dialog;
    public String tag;

    public PendingItem(WatchDialog dialog, String tag) {
        this.dialog = dialog;
        this.tag = tag;
    }
}
