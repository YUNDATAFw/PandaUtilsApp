package cn.panda.utils.library.Registry;

import cn.panda.utils.library.Registry.exceptions.CircularReferenceException;
import cn.panda.utils.library.Registry.exceptions.RelationConflictException;
import cn.panda.utils.library.Registry.exceptions.RegistryException;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * V1/V2 旧格式一次性升级器。
 *
 * <p>设计约束（Phase 3A）：
 * <ul>
 *   <li>旧格式只作为「迁移输入」，不再作为受支持的可写格式；升级完成后磁盘上只有最新格式。</li>
 *   <li>必须在打开 redo/WAL 之前调用：旧格式时代的 redo/wal 记录引用旧索引布局，
 *       先重写主文件再回放会让旧关系条目复活，因此这里先物理删除它们。</li>
 *   <li>旧关系以 {@code REF}/{@code ASSOC_*} 类型的数据条目存在，而最新格式要求关系两端都是真实 key。
 *       因此把关系条目本身改写为 {@code NULL} 值条目（保留 key），关系写入关系段。</li>
 *   <li>无法识别的旧类型（{@code MULTI}/{@code TOMBSTONE}/{@code DELETED}）降级为 BYTES 原样保留，
 *       宁可留下一个可人工处理的键，也不静默丢数据。</li>
 * </ul>
 */
final class LegacyFormatMigrator {

    /** 旧格式原始字节的长期备份后缀（不会被常规 save 覆盖）。 */
    static final String LEGACY_BACKUP_SUFFIX = ".legacy.bak";

    private final FileBackend backend;
    private final FileAccess access;
    private final String fileName;
    private final boolean keepBackup;

    private LegacyFormatMigrator(FileBackend backend, FileAccess access,
                                 String fileName, boolean keepBackup) {
        this.backend = backend;
        this.access = access;
        this.fileName = fileName;
        this.keepBackup = keepBackup;
    }

    /**
     * 把已加载的旧格式文件升级为当前格式并落盘。
     *
     * @return 迁移报告（包含丢弃/降级明细）
     */
    static MigrationReport upgrade(FileBackend backend, FileAccess access, String fileName,
                                   int fromVersion, boolean keepBackup) {
        if (fromVersion < 1 || fromVersion >= FileBackend.VERSION) {
            throw new IllegalArgumentException(
                    "Not a legacy version: " + fromVersion + " (expected 1.." + (FileBackend.VERSION - 1) + ")");
        }
        return new LegacyFormatMigrator(backend, access, fileName, keepBackup).run(fromVersion);
    }

    private MigrationReport run(int fromVersion) {
        MigrationReport.Builder report = new MigrationReport.Builder(fromVersion, FileBackend.VERSION);
        if (keepBackup) {
            report.backupName = writeLegacyBackup();
        }

        // 顺序不能变：旧 redo/wal 必须先消失，再重写主文件。
        purgeRecoveryLogs();
        deleteQuietly(fileName + ".tmp");

        List<IndexTable.IndexEntry> entries =
                new ArrayList<>(backend.getIndexTable().getEntries());
        Set<String> names = new HashSet<>();
        for (IndexTable.IndexEntry entry : entries) {
            names.add(entry.getName());
        }

        RelationManager relations = new RelationManager();
        CycleDetector cycleDetector = new CycleDetector(relations);
        List<String> relationSources = new ArrayList<>();
        List<IndexTable.IndexEntry> unknownTypes = new ArrayList<>();

        for (IndexTable.IndexEntry entry : entries) {
            int typeId = entry.getTypeId();
            switch (typeId) {
                case Serializer.REF:
                case Serializer.ASSOC_ONEWAY:
                case Serializer.ASSOC_MUTUAL: {
                    String source = entry.getName();
                    String target = decodeLegacyTarget(backend.getValueData(entry));
                    relationSources.add(source);
                    if (target == null || !names.contains(target)) {
                        report.dropDangling(describe(source, target, typeId));
                        break;
                    }
                    try {
                        if (typeId == Serializer.REF) {
                            cycleDetector.checkAddRef(source, target);
                            relations.addRef(source, target);
                            report.refsConverted++;
                        } else if (typeId == Serializer.ASSOC_ONEWAY) {
                            cycleDetector.checkAddOneway(source, target);
                            relations.addOneway(source, target);
                            report.onewaysConverted++;
                        } else {
                            cycleDetector.checkAddMutual(source, target);
                            relations.addMutual(source, target);
                            report.mutualsConverted++;
                        }
                    } catch (CircularReferenceException e) {
                        report.dropCycle(describe(source, target, typeId));
                    } catch (RelationConflictException e) {
                        report.dropConflict(describe(source, target, typeId));
                    }
                    break;
                }
                case Serializer.MULTI:
                case Serializer.TOMBSTONE:
                case Serializer.DELETED:
                    report.unknownTypeKeys.add(entry.getName());
                    unknownTypes.add(entry);
                    break;
                default:
                    report.dataEntries++;
                    break;
            }
        }

        // 关系条目本身改写为 NULL 值条目：保留 key（最新格式要求 source 必须存在），
        // 同时消除「目标 key 字节被当 MsgPack 解码」的历史问题。
        byte[] nullValue = Serializer.serialize(null);
        for (String source : relationSources) {
            backend.updateEntryData(source, Serializer.NULL, nullValue);
        }
        for (IndexTable.IndexEntry entry : unknownTypes) {
            // 未知类型的原始字节按 BYTES 原样保留（包一层 MsgPack bin），不尝试猜测语义。
            backend.updateEntryData(entry.getName(), Serializer.BYTES,
                    Serializer.serialize(backend.getValueData(entry)));
        }

        backend.setRelationsData(RelationCodec.encode(relations.getAllRelations()));
        backend.markDirty();
        try {
            backend.save();
        } catch (IOException | RuntimeException e) {
            RegistryException wrapped = new RegistryException(
                    "Legacy upgrade failed for '" + fileName + "': " + e.getMessage()
                            + (report.backupName != null
                               ? " (original kept at " + report.backupName + ")" : ""));
            wrapped.initCause(e);
            throw wrapped;
        }
        backend.markUpgradedToLatest();
        return report.build();
    }

    private String decodeLegacyTarget(byte[] raw) {
        if (raw == null || raw.length == 0) {
            return null;
        }
        String target = new String(raw, StandardCharsets.UTF_8);
        return target.isEmpty() ? null : target;
    }

    private static String describe(String source, String target, int typeId) {
        String arrow = typeId == Serializer.ASSOC_MUTUAL ? " <-> " : " -> ";
        return source + arrow + (target == null ? "<missing>" : target)
                + " (" + Serializer.getTypeName(typeId) + ")";
    }

    /** 尽力保留旧格式原始字节；失败不阻断升级（writeFile 仍会把旧文件转成 .bak）。 */
    private String writeLegacyBackup() {
        String backupName = fileName + LEGACY_BACKUP_SUFFIX;
        try (InputStream in = access.openRead(fileName);
             OutputStream out = access.openWrite(backupName)) {
            byte[] buffer = new byte[8192];
            int read;
            while ((read = in.read(buffer)) != -1) {
                out.write(buffer, 0, read);
            }
            out.flush();
            access.sync(out);
            return backupName;
        } catch (IOException | RuntimeException e) {
            // 不要留下半截备份冒充可用副本
            deleteQuietly(backupName);
            return null;
        }
    }

    private void purgeRecoveryLogs() {
        deleteRequired(fileName + ".redo");
        deleteRequired(fileName + ".redo.corrupt");
        deleteRequired(fileName + ".wal");
        deleteRequired(fileName + ".wal.corrupt");
    }

    private void deleteRequired(String name) {
        if (!access.exists(name)) {
            return;
        }
        if (!access.delete(name) && access.exists(name)) {
            throw new RegistryException(
                    "Cannot remove stale recovery log '" + name
                            + "' while upgrading legacy registry; refusing to replay old-format records");
        }
    }

    private void deleteQuietly(String name) {
        try {
            if (access.exists(name)) {
                access.delete(name);
            }
        } catch (RuntimeException ignored) {
            // best effort
        }
    }
}
