package io.watch;

import androidx.fragment.app.FragmentActivity;

import java.util.HashMap;
import java.util.LinkedList;
import java.util.Map;
import java.util.Queue;

/**
 * 对话框队列管理
 */
public class DialogQueue {
    private static DialogQueue instance;
    private Map<String, Queue<QueueItem>> queueMap = new HashMap<>();

    private DialogQueue() {}

    public static synchronized DialogQueue getInstance() {
        if (instance == null) {
            instance = new DialogQueue();
        }
        return instance;
    }

    /**
     * 入队
     */
    public void enqueue(FragmentActivity activity, WatchDialog dialog, String tag) {
        String key = activity.toString();
        queueMap.computeIfAbsent(key, k -> new LinkedList<>())
                .offer(new QueueItem(dialog, tag, dialog.getLayer()));
        
        // 记录日志
        DialogLogger.log(new LogEntry.Builder()
            .setLevel(LogLevel.DEBUG)
            .setAction(DialogAction.QUEUE_ENQUEUE)
            .setMessage("Dialog enqueued: " + tag)
            .setDialogTag(tag)
            .build());
    }

    /**
     * 出队并显示下一个
     */
    public void dequeue(FragmentActivity activity) {
        String key = activity.toString();
        Queue<QueueItem> queue = queueMap.get(key);
        if (queue == null || queue.isEmpty()) return;

        QueueItem item = queue.poll();
        // 检查层级是否允许显示
        if (DialogLayerManager.getInstance().canShow(key, item.layer)) {
            item.dialog.show(activity, item.tag);
            
            // 记录日志
            DialogLogger.log(new LogEntry.Builder()
                .setLevel(LogLevel.DEBUG)
                .setAction(DialogAction.QUEUE_DEQUEUE)
                .setMessage("Dialog dequeued: " + item.tag)
                .setDialogTag(item.tag)
                .build());
        } else {
            // 层级仍被阻挡,放回队首
            ((LinkedList<QueueItem>) queue).offerFirst(item);
        }
    }

    /**
     * 清理指定 Activity 的队列
     */
    public void clear(String activityKey) {
        queueMap.remove(activityKey);
    }
}
