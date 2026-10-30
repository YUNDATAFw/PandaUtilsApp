package cn.panda.utils.library.Registry;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * 旧版文件（V1/V2）一次性升级到最新格式的结果。
 *
 * <p>升级在 {@link Registry} 构造阶段完成，正常情况下调用方不需要关心；
 * 但升级过程中可能丢弃悬空/冲突/成环的关系，或把无法识别的旧类型降级为 BYTES，
 * 这些都记录在报告里，便于排查历史数据问题。
 */
public final class MigrationReport {

    private final int fromVersion;
    private final int toVersion;
    private final int dataEntries;
    private final int refsConverted;
    private final int onewaysConverted;
    private final int mutualsConverted;
    private final int danglingDropped;
    private final int conflictingDropped;
    private final int cycleDropped;
    private final int unknownTypeEntries;
    private final List<String> unknownTypeKeys;
    private final List<String> droppedRelations;
    private final String backupName;

    private MigrationReport(Builder b) {
        this.fromVersion = b.fromVersion;
        this.toVersion = b.toVersion;
        this.dataEntries = b.dataEntries;
        this.refsConverted = b.refsConverted;
        this.onewaysConverted = b.onewaysConverted;
        this.mutualsConverted = b.mutualsConverted;
        this.danglingDropped = b.danglingDropped;
        this.conflictingDropped = b.conflictingDropped;
        this.cycleDropped = b.cycleDropped;
        this.unknownTypeEntries = b.unknownTypeKeys.size();
        this.unknownTypeKeys = Collections.unmodifiableList(new ArrayList<>(b.unknownTypeKeys));
        this.droppedRelations = Collections.unmodifiableList(new ArrayList<>(b.droppedRelations));
        this.backupName = b.backupName;
    }

    /** 升级前的磁盘版本（1 或 2）。 */
    public int getFromVersion() {
        return fromVersion;
    }

    /** 升级后的磁盘版本。 */
    public int getToVersion() {
        return toVersion;
    }

    /** 普通数据条目数量（不含关系条目）。 */
    public int getDataEntries() {
        return dataEntries;
    }

    /** 成功转换为 ref 关系的条目数。 */
    public int getRefsConverted() {
        return refsConverted;
    }

    /** 成功转换为 oneway 关系的条目数。 */
    public int getOnewaysConverted() {
        return onewaysConverted;
    }

    /** 成功转换为 mutual 关系的条目数。 */
    public int getMutualsConverted() {
        return mutualsConverted;
    }

    /** 因 source/target 不存在而被丢弃的关系数。 */
    public int getDanglingDropped() {
        return danglingDropped;
    }

    /** 因同源关系冲突而被丢弃的关系数。 */
    public int getConflictingDropped() {
        return conflictingDropped;
    }

    /** 因成环/自引用而被丢弃的关系数。 */
    public int getCycleDropped() {
        return cycleDropped;
    }

    /** 无法识别、已降级为 BYTES 保留的旧类型条目数。 */
    public int getUnknownTypeEntries() {
        return unknownTypeEntries;
    }

    /** 被降级保留的 key（只读）。 */
    public List<String> getUnknownTypeKeys() {
        return unknownTypeKeys;
    }

    /** 被丢弃的关系描述（只读，形如 {@code a -> b (ref)}）。 */
    public List<String> getDroppedRelations() {
        return droppedRelations;
    }

    /** 旧格式原始字节的备份文件名；未启用备份或备份失败时为 null。 */
    public String getBackupName() {
        return backupName;
    }

    public boolean hasLoss() {
        return danglingDropped > 0 || conflictingDropped > 0
                || cycleDropped > 0 || unknownTypeEntries > 0;
    }

    @Override
    public String toString() {
        return "MigrationReport{" +
                "from=" + fromVersion +
                "->to=" + toVersion +
                ", dataEntries=" + dataEntries +
                ", refs=" + refsConverted +
                ", oneways=" + onewaysConverted +
                ", mutuals=" + mutualsConverted +
                ", dropped(dangling=" + danglingDropped +
                ", conflict=" + conflictingDropped +
                ", cycle=" + cycleDropped + ")" +
                ", unknownTypes=" + unknownTypeEntries +
                ", backup=" + backupName +
                '}';
    }

    static final class Builder {
        final int fromVersion;
        final int toVersion;
        int dataEntries;
        int refsConverted;
        int onewaysConverted;
        int mutualsConverted;
        int danglingDropped;
        int conflictingDropped;
        int cycleDropped;
        final List<String> unknownTypeKeys = new ArrayList<>();
        final List<String> droppedRelations = new ArrayList<>();
        String backupName;

        Builder(int fromVersion, int toVersion) {
            this.fromVersion = fromVersion;
            this.toVersion = toVersion;
        }

        void dropDangling(String description) {
            danglingDropped++;
            droppedRelations.add(description);
        }

        void dropConflict(String description) {
            conflictingDropped++;
            droppedRelations.add(description);
        }

        void dropCycle(String description) {
            cycleDropped++;
            droppedRelations.add(description);
        }

        MigrationReport build() {
            return new MigrationReport(this);
        }
    }
}
