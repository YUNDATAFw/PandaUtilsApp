package cn.panda.utils.library.Registry;

public class RegistrySettings {

    private boolean undoEnabled = true;
    private int maxUndoDepth = 1000;
    private boolean autoCompact = true;
    private float compactThreshold = 0.3f;
    private int walMaxEntries = 1000;
    private int compressThreshold = 64;
    private byte[] encryptionKey = null;
    private int maxRefDepth = 10;
    private boolean crossFileCompat = true;

    // P1-1: 定时刷盘配置
    private long flushIntervalMs = 5000; // 默认 5 秒
    private int flushDirtyThreshold = 1; // 脏键数达到此阈值触发保存（<=0 禁用）

    // P2-1: redo log 配置
    private boolean redoLogEnabled = true;
    private int redoCompactThreshold = 4096; // 记录数超过此值时去重压缩

    public static RegistrySettings defaults() {
        return new RegistrySettings();
    }

    public boolean isUndoEnabled() {
        return undoEnabled;
    }

    public RegistrySettings setUndoEnabled(boolean undoEnabled) {
        this.undoEnabled = undoEnabled;
        return this;
    }

    public int getMaxUndoDepth() {
        return maxUndoDepth;
    }

    public RegistrySettings setMaxUndoDepth(int maxUndoDepth) {
        this.maxUndoDepth = maxUndoDepth;
        return this;
    }

    public boolean isAutoCompact() {
        return autoCompact;
    }

    public RegistrySettings setAutoCompact(boolean autoCompact) {
        this.autoCompact = autoCompact;
        return this;
    }

    public float getCompactThreshold() {
        return compactThreshold;
    }

    public RegistrySettings setCompactThreshold(float compactThreshold) {
        this.compactThreshold = compactThreshold;
        return this;
    }

    public int getWalMaxEntries() {
        return walMaxEntries;
    }

    public RegistrySettings setWalMaxEntries(int walMaxEntries) {
        this.walMaxEntries = walMaxEntries;
        return this;
    }

    public int getCompressThreshold() {
        return compressThreshold;
    }

    public RegistrySettings setCompressThreshold(int compressThreshold) {
        this.compressThreshold = compressThreshold;
        return this;
    }

    public byte[] getEncryptionKey() {
        return encryptionKey;
    }

    public RegistrySettings setEncryptionKey(byte[] encryptionKey) {
        // P2-7: 加密尚未实现。fail-fast 比「静默明文写入」安全。
        if (encryptionKey != null) {
            throw new UnsupportedOperationException(
                "Registry encryption is not implemented; encryptionKey must be null");
        }
        this.encryptionKey = null;
        return this;
    }

    public int getMaxRefDepth() {
        return maxRefDepth;
    }

    public RegistrySettings setMaxRefDepth(int maxRefDepth) {
        this.maxRefDepth = maxRefDepth;
        return this;
    }

    public boolean isCrossFileCompat() {
        return crossFileCompat;
    }

    public RegistrySettings setCrossFileCompat(boolean crossFileCompat) {
        this.crossFileCompat = crossFileCompat;
        return this;
    }

    // P1-1: 定时刷盘配置 getter/setter
    public long getFlushIntervalMs() {
        return flushIntervalMs;
    }

    public RegistrySettings setFlushIntervalMs(long flushIntervalMs) {
        this.flushIntervalMs = flushIntervalMs;
        return this;
    }

    public int getFlushDirtyThreshold() {
        return flushDirtyThreshold;
    }

    public RegistrySettings setFlushDirtyThreshold(int flushDirtyThreshold) {
        this.flushDirtyThreshold = flushDirtyThreshold;
        return this;
    }

    // P2-1: redo log 配置 getter/setter
    public boolean isRedoLogEnabled() {
        return redoLogEnabled;
    }

    public RegistrySettings setRedoLogEnabled(boolean redoLogEnabled) {
        this.redoLogEnabled = redoLogEnabled;
        return this;
    }

    public int getRedoCompactThreshold() {
        return redoCompactThreshold;
    }

    public RegistrySettings setRedoCompactThreshold(int redoCompactThreshold) {
        this.redoCompactThreshold = redoCompactThreshold;
        return this;
    }

    @Override
    public String toString() {
        return "RegistrySettings{" +
                "undoEnabled=" + undoEnabled +
                ", maxUndoDepth=" + maxUndoDepth +
                ", autoCompact=" + autoCompact +
                ", compactThreshold=" + compactThreshold +
                ", walMaxEntries=" + walMaxEntries +
                ", compressThreshold=" + compressThreshold +
                ", encryptionKey=" + (encryptionKey != null ? "<set>" : "null") +
                ", maxRefDepth=" + maxRefDepth +
                ", crossFileCompat=" + crossFileCompat +
                ", flushIntervalMs=" + flushIntervalMs +
                ", flushDirtyThreshold=" + flushDirtyThreshold +
                ", redoLogEnabled=" + redoLogEnabled +
                ", redoCompactThreshold=" + redoCompactThreshold +
                '}';
    }
}
