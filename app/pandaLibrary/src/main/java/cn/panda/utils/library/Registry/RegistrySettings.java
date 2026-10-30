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

    // Phase 3A: 旧格式（V1/V2）只在打开时一次性迁移为最新格式
    private boolean upgradeLegacyOnOpen = true;
    private boolean keepLegacyBackup = true;

    // P1-1: 定时刷盘配置
    private long flushIntervalMs = 5000; // 默认 5 秒
    private int flushDirtyThreshold = 1; // 脏键数达到此阈值触发保存（<=0 禁用）

    // P2-1: redo log 配置
    private boolean redoLogEnabled = true;
    private int redoCompactThreshold = 4096; // 记录数超过此值时去重压缩

    // P3-2: 可选 Schema 校验（D9：默认 OFF，升级后行为完全不变）
    private SchemaRegistry.Mode schemaMode = SchemaRegistry.Mode.OFF;
    private SchemaRegistry schemaRegistry = null;

    // P3-4: TTL 后台清理默认开启；关闭后仍可手动 purgeExpiredTtl()
    private boolean ttlCleanupEnabled = true;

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

    /**
     * 打开 V1/V2 旧文件时是否自动升级为当前格式并覆盖原文件。
     *
     * <p>默认 {@code true}。设为 {@code false} 时，打开旧文件会直接抛
     * {@code VersionMismatchException}，用于「只允许新格式」的严格部署。
     */
    public boolean isUpgradeLegacyOnOpen() {
        return upgradeLegacyOnOpen;
    }

    public RegistrySettings setUpgradeLegacyOnOpen(boolean upgradeLegacyOnOpen) {
        this.upgradeLegacyOnOpen = upgradeLegacyOnOpen;
        return this;
    }

    /** 升级时是否把旧格式原始字节另存为 {@code *.legacy.bak}（默认 true）。 */
    public boolean isKeepLegacyBackup() {
        return keepLegacyBackup;
    }

    public RegistrySettings setKeepLegacyBackup(boolean keepLegacyBackup) {
        this.keepLegacyBackup = keepLegacyBackup;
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

    // P3-2: Schema 校验配置 getter/setter

    /** 校验模式；默认 {@link SchemaRegistry.Mode#OFF}。 */
    public SchemaRegistry.Mode getSchemaMode() {
        return schemaMode;
    }

    public RegistrySettings setSchemaMode(SchemaRegistry.Mode schemaMode) {
        this.schemaMode = schemaMode != null ? schemaMode : SchemaRegistry.Mode.OFF;
        return this;
    }

    /** 规则表；为 {@code null} 时即使模式不是 OFF 也不会校验。 */
    public SchemaRegistry getSchemaRegistry() {
        return schemaRegistry;
    }

    public RegistrySettings setSchemaRegistry(SchemaRegistry schemaRegistry) {
        this.schemaRegistry = schemaRegistry;
        return this;
    }

    // P3-4: TTL 清理配置

    /** 是否启动后台 TTL 清理（默认 {@code true}）。关闭后过期键不会自动删除，但仍可手动清理。 */
    public boolean isTtlCleanupEnabled() {
        return ttlCleanupEnabled;
    }

    public RegistrySettings setTtlCleanupEnabled(boolean ttlCleanupEnabled) {
        this.ttlCleanupEnabled = ttlCleanupEnabled;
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
                ", upgradeLegacyOnOpen=" + upgradeLegacyOnOpen +
                ", keepLegacyBackup=" + keepLegacyBackup +
                ", flushIntervalMs=" + flushIntervalMs +
                ", flushDirtyThreshold=" + flushDirtyThreshold +
                ", redoLogEnabled=" + redoLogEnabled +
                ", redoCompactThreshold=" + redoCompactThreshold +
                ", schemaMode=" + schemaMode +
                ", schemaRegistry=" + (schemaRegistry == null ? "null" : schemaRegistry.size() + " schema(s)") +
                ", ttlCleanupEnabled=" + ttlCleanupEnabled +
                '}';
    }
}
