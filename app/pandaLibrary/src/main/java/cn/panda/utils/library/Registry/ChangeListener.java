package cn.panda.utils.library.Registry;

import java.util.List;

/**
 * P3-3: 变更订阅回调。
 *
 * <p>投递规则：
 * <ul>
 * <li>写入在写锁内完成，回调在<b>释放写锁之后</b>、由写入线程同步执行，避免监听器与写锁互等；</li>
 * <li>一次写入作用域（单条写入 / 一个事务提交）内的事件会合并成一次 {@link #onBatch} 调用；</li>
 * <li>默认 {@link #onBatch} 逐条转调 {@link #onChange}，只关心单条事件的监听器实现 {@link #onChange} 即可；</li>
 * <li>回调抛出的异常只记录日志，不会影响已经完成的写入，也不会中断其他监听器。</li>
 * </ul>
 *
 * <p>注意：监听器运行在写入线程上，耗时操作请自行切到后台线程；不要假设回调顺序与事务外的并发写入顺序一致。
 */
public interface ChangeListener {

    /** 单条事件回调；默认 {@link #onBatch} 会逐条调用它。 */
    void onChange(RegistryEvent event);

    /**
     * 批量回调。默认实现逐条调用 {@link #onChange}；
     * 需要「一次事务一次刷新 UI」的场景可以覆写此方法。
     */
    default void onBatch(List<RegistryEvent> events) {
        for (RegistryEvent event : events) {
            onChange(event);
        }
    }
}
