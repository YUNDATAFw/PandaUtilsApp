package io.watch;

import java.util.HashMap;
import java.util.Map;

/**
 * 耗时追踪器
 */
public class DurationTracker {
    private final Map<DialogAction, Long> startTimes = new HashMap<>();

    /**
     * 记录行为开始时间
     */
    public void start(DialogAction action) {
        startTimes.put(action, DialogTimeUtils.currentTimeNanos());
    }

    /**
     * 记录行为结束并返回耗时(纳秒)
     */
    public long end(DialogAction action) {
        Long start = startTimes.remove(action);
        if (start == null) return 0;
        return DialogTimeUtils.currentTimeNanos() - start;
    }

    /**
     * 获取当前已耗时(未结束)
     */
    public long elapsed(DialogAction action) {
        Long start = startTimes.get(action);
        if (start == null) return 0;
        return DialogTimeUtils.currentTimeNanos() - start;
    }
}
