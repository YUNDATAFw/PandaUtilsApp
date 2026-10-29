package io.watch;

import java.util.HashMap;
import java.util.Map;
import java.util.TreeMap;

/**
 * 对话框层级管理器
 */
public class DialogLayerManager {
    private static DialogLayerManager instance;
    private Map<String, TreeMap<Integer, WatchDialog>> layerMap = new HashMap<>();

    private DialogLayerManager() {}

    public static synchronized DialogLayerManager getInstance() {
        if (instance == null) {
            instance = new DialogLayerManager();
        }
        return instance;
    }

    /**
     * 注册对话框显示
     */
    public void onDialogShow(String activityKey, WatchDialog dialog) {
        if (dialog == null || dialog.getLayer() == null) return;
        layerMap.computeIfAbsent(activityKey, k -> new TreeMap<>())
                .put(dialog.getLayer().getValue(), dialog);
    }

    /**
     * 注销对话框关闭
     */
    public void onDialogDismiss(String activityKey, WatchDialog dialog) {
        TreeMap<Integer, WatchDialog> map = layerMap.get(activityKey);
        if (map != null) {
            map.values().remove(dialog);
            if (map.isEmpty()) {
                layerMap.remove(activityKey);
            }
        }
    }

    /**
     * 判断某层级是否可显示(是否有更高层级阻挡)
     */
    public boolean canShow(String activityKey, DialogLayer layer) {
        TreeMap<Integer, WatchDialog> map = layerMap.get(activityKey);
        if (map == null || map.isEmpty()) return true;
        // 获取当前最高层级
        int topLayer = map.lastKey();
        return layer.getValue() >= topLayer;
    }

    /**
     * 获取当前 Activity 最顶层对话框
     */
    public WatchDialog getTopDialog(String activityKey) {
        TreeMap<Integer, WatchDialog> map = layerMap.get(activityKey);
        return map != null && !map.isEmpty() ? map.lastEntry().getValue() : null;
    }

    /**
     * Activity 销毁时清理
     */
    public void onActivityDestroyed(String activityKey) {
        layerMap.remove(activityKey);
    }
}
