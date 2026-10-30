package cn.panda.utils.library.Registry.exceptions;

import java.util.Map;

/**
 * P3-7: 快照创建/恢复/轮转失败。
 *
 * <p>{@link #getTag()} 是出错的快照标签，{@code operation} 取值为
 * {@code createSnapshot} / {@code restoreSnapshot} / {@code pruneSnapshots}。
 * 恢复失败时会尽量回滚已替换的主文件、redo、WAL，保证注册表仍可打开。
 */
public class SnapshotException extends RegistryException {

    private final String tag;

    public SnapshotException(String message, String tag, String operation) {
        this(message, tag, operation, null, null, null);
    }

    public SnapshotException(String message, String tag, String operation,
                             String expected, String actual, Map<String, Object> details) {
        super(message, tag, expected, actual, operation, details);
        this.tag = tag;
    }

    public SnapshotException(String message, String tag, String operation, Throwable cause) {
        this(message, tag, operation, null, null, null);
        initCause(cause);
    }

    public String getTag() {
        return tag;
    }
}
