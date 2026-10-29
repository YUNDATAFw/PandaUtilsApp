package io.watch;

import java.util.HashMap;
import java.util.LinkedList;
import java.util.Map;
import java.util.Queue;

/**
 * 待显示对话框存储(用于状态保存后恢复)
 */
public class PendingDialogStore {
    private static PendingDialogStore instance;
    private Map<String, Queue<PendingItem>> store = new HashMap<>();

    private PendingDialogStore() {}

    public static synchronized PendingDialogStore getInstance() {
        if (instance == null) {
            instance = new PendingDialogStore();
        }
        return instance;
    }

    /**
     * 存储待显示对话框
     */
    public void put(String activityKey, WatchDialog dialog, String tag) {
        store.computeIfAbsent(activityKey, k -> new LinkedList<>())
             .offer(new PendingItem(dialog, tag));
    }

    /**
     * 取出并移除待显示队列
     */
    public Queue<PendingItem> take(String activityKey) {
        return store.remove(activityKey);
    }
}
