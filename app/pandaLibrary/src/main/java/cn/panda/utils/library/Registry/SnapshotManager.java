package cn.panda.utils.library.Registry;

import cn.panda.utils.library.Registry.exceptions.SnapshotException;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.StringWriter;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.CRC32;

/**
 * P3-7: Registry 文件级快照（备份/恢复）。
 *
 * <h3>为什么不是 PLAN 里的 {@code snapshots/<tag>/}</h3>
 * {@link FileAccess} 只有扁平文件名 API（{@link ContentFileAccess} 通过 SAF 访问单个
 * URI，无法创建/遍历子目录），因此快照与主文件平铺在同一目录，用标签区分：
 * <pre>
 * foo.regbin                             主文件
 * foo.regbin.redo / .wal                 redo / undo WAL
 * foo.snapshot.&lt;tag&gt;.regbin              快照主文件
 * foo.snapshot.&lt;tag&gt;.redo / .wal         快照 redo / WAL（存在才复制）
 * foo.snapshot.&lt;tag&gt;.manifest.json       清单（最后写入，作为提交标记）
 * </pre>
 *
 * <h3>一致性</h3>
 * {@link #createSnapshot(String)} 在 Registry 写锁内先 {@code save()}，再复制文件，
 * 因此快照对应一个没有并发写入的检查点。每份文件在清单中记录字节数与 CRC32；
 * 恢复前逐份校验，校验通过后再替换目标文件。
 *
 * <h3>恢复</h3>
 * 必须先把 Registry {@link Registry#close() close}，恢复完成后重新构造 Registry 打开：
 * <pre>{@code
 * SnapshotManager snapshots = new SnapshotManager(registry);
 * snapshots.createSnapshot("before-import");
 * registry.close();
 * snapshots.restoreSnapshot("before-import");
 * registry = new Registry("app", fileAccess, settings);
 * }</pre>
 * 恢复会移除快照中不存在的 redo/WAL，避免旧日志在重新打开时覆盖恢复后的主文件。
 * 替换过程使用 {@code *.restore.tmp} 与 {@code *.restore.bak}；任一步失败会回滚。
 *
 * <h3>轮转</h3>
 * 默认保留最新 {@value #DEFAULT_KEEP} 份（按清单 {@code createdAt} 降序）。
 * 清单损坏的快照不会被列出，也不会被自动删除，便于人工排查。
 */
public final class SnapshotManager {

    public static final String FORMAT = "panda-utils/registry-snapshot";
    public static final int FORMAT_VERSION = 1;
    public static final int DEFAULT_KEEP = 5;

    public static final String ROLE_MAIN = "main";
    public static final String ROLE_REDO = "redo";
    public static final String ROLE_WAL = "wal";

    private static final String MAIN_SUFFIX = ".regbin";
    private static final String REDO_SUFFIX = ".redo";
    private static final String WAL_SUFFIX = ".wal";
    private static final String MANIFEST_SUFFIX = ".manifest.json";
    private static final String SNAPSHOT_INFIX = ".snapshot.";
    private static final String TMP_SUFFIX = ".tmp";
    private static final String RESTORE_TMP_SUFFIX = ".restore.tmp";
    private static final String RESTORE_BAK_SUFFIX = ".restore.bak";

    private static final String[] ROLES = {ROLE_MAIN, ROLE_REDO, ROLE_WAL};

    private final Registry registry;

    public SnapshotManager(Registry registry) {
        if (registry == null) {
            throw new IllegalArgumentException("Registry must not be null");
        }
        this.registry = registry;
    }

    // ------------------------------------------------------------------ create

    /** 创建快照并保留最新 {@value #DEFAULT_KEEP} 份。 */
    public SnapshotInfo createSnapshot(String tag) {
        return createSnapshot(tag, DEFAULT_KEEP);
    }

    /**
     * 创建快照。
     *
     * @param tag   快照标签，只允许 {@code [A-Za-z0-9._-]}，长度 1~64
     * @param keepN 创建后保留的快照数；{@code <= 0} 表示不做自动轮转
     */
    public SnapshotInfo createSnapshot(final String tag, int keepN) {
        validateTag(tag);
        final long createdAt = System.currentTimeMillis();
        final SnapshotInfo[] holder = new SnapshotInfo[1];

        try {
            registry.runExclusiveSnapshotTask(() -> {
                saveForSnapshot();
                List<FileRecord> files = new ArrayList<>(ROLES.length);
                try {
                    deleteSnapshotFiles(tag);
                    for (String role : ROLES) {
                        String source = targetFileName(role);
                        if (!fileAccess().exists(source)) {
                            continue;
                        }
                        String name = snapshotFileName(tag, role);
                        String tmp = name + TMP_SUFFIX;
                        FileRecord record = copy(source, tmp, name, role);
                        FileBackend.renameWithFallback(fileAccess(), tmp, name);
                        files.add(record);
                    }
                    if (files.isEmpty()) {
                        throw new SnapshotException(
                                "Registry has no data file to snapshot", tag, "createSnapshot");
                    }
                    SnapshotInfo info = new SnapshotInfo(
                            registry.getRegistryName(), tag, createdAt,
                            registry.getStorageVersion(), registry.keyCountForSnapshot(),
                            files);
                    writeManifest(info);
                    holder[0] = info;
                } catch (IOException e) {
                    deleteSnapshotFiles(tag);
                    throw new SnapshotException(
                            "Failed to create snapshot '" + tag + "': " + e.getMessage(),
                            tag, "createSnapshot", e);
                } catch (RuntimeException e) {
                    deleteSnapshotFiles(tag);
                    throw e;
                }
            });
        } catch (SnapshotException e) {
            throw e;
        } catch (RuntimeException e) {
            throw new SnapshotException(
                    "Failed to create snapshot '" + tag + "': " + e.getMessage(),
                    tag, "createSnapshot", e);
        }

        if (keepN > 0) {
            try {
                pruneSnapshots(keepN);
            } catch (RuntimeException ignored) {
                // 快照已经写好，轮转失败不应让调用方误以为创建失败
            }
        }
        return holder[0];
    }

    // ----------------------------------------------------------------- restore

    /**
     * 从快照恢复主文件/redo/WAL。
     *
     * <p>要求 Registry 已关闭；恢复成功后需重新构造 Registry。
     *
     * @throws SnapshotException 清单缺失/损坏、CRC 不匹配或 Registry 未关闭
     */
    public SnapshotInfo restoreSnapshot(String tag) {
        validateTag(tag);
        if (!registry.isClosed()) {
            throw new SnapshotException(
                    "Registry '" + registry.getRegistryName()
                            + "' must be closed before restoring a snapshot",
                    tag, "restoreSnapshot", "closed", "open", null);
        }

        SnapshotInfo info = readManifest(tag);
        Map<String, FileRecord> byRole = info.byRole();
        if (!byRole.containsKey(ROLE_MAIN)) {
            throw new SnapshotException(
                    "Snapshot '" + tag + "' has no main file entry",
                    tag, "restoreSnapshot", ROLE_MAIN, null, null);
        }

        List<String> tmps = new ArrayList<>();
        List<String> installed = new ArrayList<>();
        List<String[]> backups = new ArrayList<>();
        try {
            // 1) 先复制到临时文件并校验；此阶段不碰现有文件
            for (String role : ROLES) {
                FileRecord record = byRole.get(role);
                if (record == null) {
                    continue;
                }
                String tmp = targetFileName(role) + RESTORE_TMP_SUFFIX;
                copyAndVerify(record, tmp, tag);
                tmps.add(tmp);
            }

            // 2) 移走旧文件，再把临时文件换入
            for (String role : ROLES) {
                String target = targetFileName(role);
                if (fileAccess().exists(target)) {
                    String backup = target + RESTORE_BAK_SUFFIX;
                    if (fileAccess().exists(backup) && !fileAccess().delete(backup)) {
                        throw new IOException("Failed to remove stale backup " + backup);
                    }
                    FileBackend.renameWithFallback(fileAccess(), target, backup);
                    backups.add(new String[]{target, backup});
                }
                FileRecord record = byRole.get(role);
                if (record != null) {
                    String tmp = target + RESTORE_TMP_SUFFIX;
                    FileBackend.renameWithFallback(fileAccess(), tmp, target);
                    installed.add(target);
                    tmps.remove(tmp);
                }
            }

            // 3) 成功：删除备份
            for (String[] pair : backups) {
                if (fileAccess().exists(pair[1])) {
                    fileAccess().delete(pair[1]);
                }
            }
            return info;
        } catch (IOException | RuntimeException e) {
            rollbackRestore(installed, backups, tmps);
            throw new SnapshotException(
                    "Failed to restore snapshot '" + tag + "': " + e.getMessage(),
                    tag, "restoreSnapshot", e);
        }
    }

    private void verify(FileRecord record, String tag) throws IOException {
        long size = 0L;
        CRC32 crc = new CRC32();
        try (InputStream in = fileAccess().openRead(record.name)) {
            byte[] buffer = new byte[8192];
            int read;
            while ((read = in.read(buffer)) != -1) {
                size += read;
                crc.update(buffer, 0, read);
            }
        }
        if (size != record.size) {
            throw new SnapshotException(
                    "Snapshot file '" + record.name + "' size mismatch",
                    tag, "restoreSnapshot",
                    String.valueOf(record.size), String.valueOf(size), null);
        }
        if (crc.getValue() != record.crc32) {
            throw new SnapshotException(
                    "Snapshot file '" + record.name + "' CRC mismatch",
                    tag, "restoreSnapshot",
                    Long.toString(record.crc32), Long.toString(crc.getValue()), null);
        }
    }

    private void copyAndVerify(FileRecord record, String target, String tag) throws IOException {
        long size = 0L;
        CRC32 crc = new CRC32();
        try (InputStream in = fileAccess().openRead(record.name);
             OutputStream out = fileAccess().openWrite(target)) {
            byte[] buffer = new byte[8192];
            int read;
            while ((read = in.read(buffer)) != -1) {
                out.write(buffer, 0, read);
                size += read;
                crc.update(buffer, 0, read);
            }
            out.flush();
            fileAccess().sync(out);
        }
        if (size != record.size || crc.getValue() != record.crc32) {
            fileAccess().delete(target);
            throw new SnapshotException(
                    "Snapshot file '" + record.name + "' is corrupted"
                            + " (size " + size + "/" + record.size
                            + ", crc " + crc.getValue() + "/" + record.crc32 + ")",
                    tag, "restoreSnapshot");
        }
    }

    private void rollbackRestore(List<String> installed, List<String[]> backups, List<String> tmps) {
        for (String target : installed) {
            try {
                if (fileAccess().exists(target)) {
                    fileAccess().delete(target);
                }
            } catch (RuntimeException ignored) {
                // best effort
            }
        }
        for (int i = backups.size() - 1; i >= 0; i--) {
            String[] pair = backups.get(i);
            try {
                if (fileAccess().exists(pair[1])) {
                    FileBackend.renameWithFallback(fileAccess(), pair[1], pair[0]);
                }
            } catch (IOException | RuntimeException ignored) {
                // best effort；至少保留 .restore.bak 供人工恢复
            }
        }
        for (String tmp : tmps) {
            try {
                if (fileAccess().exists(tmp)) {
                    fileAccess().delete(tmp);
                }
            } catch (RuntimeException ignored) {
                // best effort
            }
        }
    }

    // -------------------------------------------------------------------- list

    /** 列出可解析的快照，按创建时间从新到旧排序。 */
    public List<SnapshotInfo> listSnapshots() {
        String prefix = registry.getRegistryName() + SNAPSHOT_INFIX;
        List<SnapshotInfo> result = new ArrayList<>();
        for (String name : fileAccess().listFiles()) {
            if (name == null || !name.startsWith(prefix) || !name.endsWith(MANIFEST_SUFFIX)) {
                continue;
            }
            String tag = name.substring(prefix.length(),
                    name.length() - MANIFEST_SUFFIX.length());
            try {
                validateTag(tag);
                result.add(readManifest(tag));
            } catch (RuntimeException ignored) {
                // 清单损坏/标签非法：忽略，保留文件供人工排查
            }
        }
        Collections.sort(result, new Comparator<SnapshotInfo>() {
            @Override
            public int compare(SnapshotInfo a, SnapshotInfo b) {
                int byTime = Long.compare(b.createdAt, a.createdAt);
                return byTime != 0 ? byTime : a.tag.compareTo(b.tag);
            }
        });
        return result;
    }

    /**
     * 只保留最新 {@code keepN} 份快照。
     *
     * @return 删除的快照数量；{@code keepN <= 0} 时删除全部
     */
    public int pruneSnapshots(int keepN) {
        List<SnapshotInfo> snapshots = listSnapshots();
        int keep = Math.max(0, keepN);
        int removed = 0;
        for (int i = keep; i < snapshots.size(); i++) {
            if (deleteSnapshot(snapshots.get(i).tag)) {
                removed++;
            }
        }
        return removed;
    }

    /** 删除指定标签的快照；返回是否真的删除了文件。 */
    public boolean deleteSnapshot(String tag) {
        validateTag(tag);
        return deleteSnapshotFiles(tag);
    }

    // ---------------------------------------------------------------- internals

    private void saveForSnapshot() {
        if (!fileAccess().exists(targetFileName(ROLE_MAIN))) {
            // 空 Registry 从未落盘时 save() 会因 dirty=false 直接返回；compact 会标脏，
            // 随后的 save() 才能写出一个合法的空主文件。
            registry.compact();
        }
        registry.save();
    }

    private void writeManifest(SnapshotInfo info) throws IOException {
        StringWriter writer = new StringWriter(1024);
        writer.write("{\n  \"format\": ");
        RegistryJson.writeString(writer, FORMAT);
        writer.write(",\n  \"formatVersion\": ");
        writer.write(Integer.toString(FORMAT_VERSION));
        writer.write(",\n  \"registry\": ");
        RegistryJson.writeString(writer, info.registryName);
        writer.write(",\n  \"tag\": ");
        RegistryJson.writeString(writer, info.tag);
        writer.write(",\n  \"createdAt\": ");
        writer.write(Long.toString(info.createdAt));
        writer.write(",\n  \"storageVersion\": ");
        writer.write(Integer.toString(info.storageVersion));
        writer.write(",\n  \"keyCount\": ");
        writer.write(Integer.toString(info.keyCount));
        writer.write(",\n  \"files\": [");
        boolean first = true;
        for (SnapshotFile file : info.files) {
            writer.write(first ? "\n    " : ",\n    ");
            first = false;
            writer.write("{\"role\": ");
            RegistryJson.writeString(writer, file.role);
            writer.write(", \"name\": ");
            RegistryJson.writeString(writer, file.name);
            writer.write(", \"size\": ");
            writer.write(Long.toString(file.size));
            writer.write(", \"crc32\": ");
            writer.write(Long.toString(file.crc32));
            writer.write('}');
        }
        writer.write(first ? "]" : "\n  ]");
        writer.write("\n}\n");

        byte[] content = writer.toString().getBytes(StandardCharsets.UTF_8);
        String manifest = manifestFileName(info.tag);
        String tmp = manifest + TMP_SUFFIX;
        try (OutputStream out = fileAccess().openWrite(tmp)) {
            out.write(content);
            out.flush();
            fileAccess().sync(out);
        }
        FileBackend.renameWithFallback(fileAccess(), tmp, manifest);
    }

    private SnapshotInfo readManifest(String tag) {
        String manifest = manifestFileName(tag);
        if (!fileAccess().exists(manifest)) {
            throw new SnapshotException(
                    "Snapshot '" + tag + "' does not exist", tag, "restoreSnapshot");
        }
        String text;
        try (InputStream in = fileAccess().openRead(manifest)) {
            text = new String(readAll(in), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new SnapshotException(
                    "Failed to read snapshot manifest '" + manifest + "': " + e.getMessage(),
                    tag, "restoreSnapshot", e);
        }

        Object parsed;
        try {
            parsed = RegistryJson.parse(text);
        } catch (RuntimeException e) {
            throw new SnapshotException(
                    "Corrupted snapshot manifest '" + manifest + "': " + e.getMessage(),
                    tag, "restoreSnapshot", e);
        }
        Map<String, Object> root = asMap(parsed, "manifest", tag);

        String format = requireString(root, "format", tag);
        if (!FORMAT.equals(format)) {
            throw new SnapshotException(
                    "Unsupported snapshot format '" + format + "'",
                    tag, "restoreSnapshot", FORMAT, format, null);
        }
        int formatVersion = (int) requireLong(root, "formatVersion", tag);
        if (formatVersion != FORMAT_VERSION) {
            throw new SnapshotException(
                    "Unsupported snapshot format version " + formatVersion,
                    tag, "restoreSnapshot",
                    String.valueOf(FORMAT_VERSION), String.valueOf(formatVersion), null);
        }
        String registryName = requireString(root, "registry", tag);
        if (!registry.getRegistryName().equals(registryName)) {
            throw new SnapshotException(
                    "Snapshot '" + tag + "' belongs to registry '" + registryName + "'",
                    tag, "restoreSnapshot", registry.getRegistryName(), registryName, null);
        }
        String manifestTag = requireString(root, "tag", tag);
        if (!tag.equals(manifestTag)) {
            throw new SnapshotException(
                    "Snapshot manifest tag mismatch",
                    tag, "restoreSnapshot", tag, manifestTag, null);
        }

        long createdAt = requireLong(root, "createdAt", tag);
        int storageVersion = (int) requireLong(root, "storageVersion", tag);
        int keyCount = (int) requireLong(root, "keyCount", tag);
        if (createdAt < 0 || storageVersion < 0 || keyCount < 0) {
            throw new SnapshotException(
                    "Snapshot manifest contains negative counters", tag, "restoreSnapshot");
        }

        Object filesValue = root.get("files");
        if (!(filesValue instanceof List)) {
            throw new SnapshotException(
                    "Snapshot manifest 'files' must be an array", tag, "restoreSnapshot");
        }
        List<FileRecord> files = new ArrayList<>();
        for (Object item : (List<?>) filesValue) {
            Map<String, Object> file = asMap(item, "file entry", tag);
            String role = requireString(file, "role", tag);
            String name = requireString(file, "name", tag);
            long size = requireLong(file, "size", tag);
            long crc32 = requireLong(file, "crc32", tag);
            if (!isKnownRole(role)) {
                throw new SnapshotException(
                        "Unknown snapshot file role '" + role + "'", tag, "restoreSnapshot");
            }
            if (!snapshotFileName(tag, role).equals(name)) {
                throw new SnapshotException(
                        "Unexpected snapshot file name '" + name + "'",
                        tag, "restoreSnapshot", snapshotFileName(tag, role), name, null);
            }
            if (size < 0 || crc32 < 0 || crc32 > 0xFFFFFFFFL) {
                throw new SnapshotException(
                        "Invalid size/CRC for snapshot file '" + name + "'",
                        tag, "restoreSnapshot");
            }
            for (FileRecord existing : files) {
                if (existing.role.equals(role)) {
                    throw new SnapshotException(
                            "Duplicate snapshot file role '" + role + "'",
                            tag, "restoreSnapshot");
                }
            }
            files.add(new FileRecord(role, name, size, crc32));
        }
        return new SnapshotInfo(registryName, tag, createdAt,
                storageVersion, keyCount, files);
    }

    private static Map<String, Object> asMap(Object value, String what, String tag) {
        if (!(value instanceof Map)) {
            throw new SnapshotException(
                    "Snapshot manifest " + what + " must be an object", tag, "restoreSnapshot");
        }
        @SuppressWarnings("unchecked")
        Map<String, Object> map = (Map<String, Object>) value;
        return map;
    }

    private static String requireString(Map<String, Object> map, String key, String tag) {
        Object value = map.get(key);
        if (!(value instanceof String)) {
            throw new SnapshotException(
                    "Snapshot manifest field '" + key + "' must be a string",
                    tag, "restoreSnapshot");
        }
        return (String) value;
    }

    private static long requireLong(Map<String, Object> map, String key, String tag) {
        Object value = map.get(key);
        if (!(value instanceof Long)) {
            throw new SnapshotException(
                    "Snapshot manifest field '" + key + "' must be an integer",
                    tag, "restoreSnapshot");
        }
        return (Long) value;
    }

    private FileRecord copy(String source, String tmp, String finalName, String role)
            throws IOException {
        long size = 0L;
        CRC32 crc = new CRC32();
        try (InputStream in = fileAccess().openRead(source);
             OutputStream out = fileAccess().openWrite(tmp)) {
            byte[] buffer = new byte[8192];
            int read;
            while ((read = in.read(buffer)) != -1) {
                out.write(buffer, 0, read);
                size += read;
                crc.update(buffer, 0, read);
            }
            out.flush();
            fileAccess().sync(out);
        }
        return new FileRecord(role, finalName, size, crc.getValue());
    }

    private boolean deleteSnapshotFiles(String tag) {
        boolean deleted = false;
        for (String role : ROLES) {
            String name = snapshotFileName(tag, role);
            deleted |= deleteIfExists(name);
            deleted |= deleteIfExists(name + TMP_SUFFIX);
        }
        String manifest = manifestFileName(tag);
        deleted |= deleteIfExists(manifest);
        deleted |= deleteIfExists(manifest + TMP_SUFFIX);
        return deleted;
    }

    private static byte[] readAll(InputStream in) throws IOException {
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        byte[] chunk = new byte[4096];
        int read;
        while ((read = in.read(chunk)) != -1) {
            buffer.write(chunk, 0, read);
        }
        return buffer.toByteArray();
    }

    private boolean deleteIfExists(String name) {
        if (!fileAccess().exists(name)) {
            return false;
        }
        return fileAccess().delete(name);
    }

    private FileAccess fileAccess() {
        return registry.getFileAccess();
    }

    private String targetFileName(String role) {
        String main = registry.getRegistryName() + MAIN_SUFFIX;
        if (ROLE_MAIN.equals(role)) {
            return main;
        }
        if (ROLE_REDO.equals(role)) {
            return main + REDO_SUFFIX;
        }
        if (ROLE_WAL.equals(role)) {
            return main + WAL_SUFFIX;
        }
        throw new IllegalArgumentException("Unknown snapshot role: " + role);
    }

    private String snapshotFileName(String tag, String role) {
        String base = registry.getRegistryName() + SNAPSHOT_INFIX + tag;
        if (ROLE_MAIN.equals(role)) {
            return base + MAIN_SUFFIX;
        }
        if (ROLE_REDO.equals(role)) {
            return base + REDO_SUFFIX;
        }
        if (ROLE_WAL.equals(role)) {
            return base + WAL_SUFFIX;
        }
        throw new IllegalArgumentException("Unknown snapshot role: " + role);
    }

    private String manifestFileName(String tag) {
        return registry.getRegistryName() + SNAPSHOT_INFIX + tag + MANIFEST_SUFFIX;
    }

    private static boolean isKnownRole(String role) {
        for (String known : ROLES) {
            if (known.equals(role)) {
                return true;
            }
        }
        return false;
    }

    static void validateTag(String tag) {
        if (tag == null || tag.isEmpty()) {
            throw new IllegalArgumentException("Snapshot tag must not be empty");
        }
        if (tag.length() > 64) {
            throw new IllegalArgumentException("Snapshot tag must not exceed 64 characters");
        }
        if (tag.contains("/") || tag.contains("\\") || tag.contains("..")) {
            throw new IllegalArgumentException("Snapshot tag must not contain path separators or '..'");
        }
        if (".".equals(tag) || "..".equals(tag)) {
            throw new IllegalArgumentException("Snapshot tag must not be '.' or '..'");
        }
        for (int i = 0; i < tag.length(); i++) {
            char c = tag.charAt(i);
            boolean ok = (c >= 'A' && c <= 'Z')
                    || (c >= 'a' && c <= 'z')
                    || (c >= '0' && c <= '9')
                    || c == '.'
                    || c == '_'
                    || c == '-';
            if (!ok) {
                throw new IllegalArgumentException(
                        "Snapshot tag may only contain [A-Za-z0-9._-]: " + tag);
            }
        }
    }

    private static final class FileRecord {
        final String role;
        final String name;
        final long size;
        final long crc32;

        FileRecord(String role, String name, long size, long crc32) {
            this.role = role;
            this.name = name;
            this.size = size;
            this.crc32 = crc32;
        }
    }

    /** 快照清单的不可变视图。 */
    public static final class SnapshotInfo {
        private final String registryName;
        private final String tag;
        private final long createdAt;
        private final int storageVersion;
        private final int keyCount;
        private final List<SnapshotFile> files;
        private final Map<String, FileRecord> byRole;

        SnapshotInfo(String registryName, String tag, long createdAt,
                     int storageVersion, int keyCount, List<FileRecord> records) {
            this.registryName = registryName;
            this.tag = tag;
            this.createdAt = createdAt;
            this.storageVersion = storageVersion;
            this.keyCount = keyCount;
            List<SnapshotFile> copy = new ArrayList<>(records.size());
            Map<String, FileRecord> map = new LinkedHashMap<>();
            for (FileRecord record : records) {
                copy.add(new SnapshotFile(record.role, record.name, record.size, record.crc32));
                map.put(record.role, record);
            }
            this.files = Collections.unmodifiableList(copy);
            this.byRole = map;
        }

        public String getRegistryName() {
            return registryName;
        }

        public String getTag() {
            return tag;
        }

        public long getCreatedAt() {
            return createdAt;
        }

        public int getStorageVersion() {
            return storageVersion;
        }

        public int getKeyCount() {
            return keyCount;
        }

        public List<SnapshotFile> getFiles() {
            return files;
        }

        /** 所有快照文件字节数之和（不含清单）。 */
        public long getTotalBytes() {
            long total = 0L;
            for (SnapshotFile file : files) {
                total += file.size;
            }
            return total;
        }

        Map<String, FileRecord> byRole() {
            return byRole;
        }

        @Override
        public String toString() {
            return "SnapshotInfo{tag='" + tag + "', registry='" + registryName
                    + "', createdAt=" + createdAt + ", storageVersion=" + storageVersion
                    + ", keyCount=" + keyCount + ", files=" + files + '}';
        }
    }

    /** 清单中的单个快照文件。 */
    public static final class SnapshotFile {
        private final String role;
        private final String name;
        private final long size;
        private final long crc32;

        SnapshotFile(String role, String name, long size, long crc32) {
            this.role = role;
            this.name = name;
            this.size = size;
            this.crc32 = crc32;
        }

        public String getRole() {
            return role;
        }

        public String getName() {
            return name;
        }

        public long getSize() {
            return size;
        }

        /** 无符号 32 位 CRC32，范围 {@code 0..0xFFFFFFFF}。 */
        public long getCrc32() {
            return crc32;
        }

        @Override
        public String toString() {
            return "SnapshotFile{role='" + role + "', name='" + name
                    + "', size=" + size + ", crc32=" + crc32 + '}';
        }
    }
}
