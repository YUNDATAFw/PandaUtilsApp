package cn.panda.utils.library.Registry;

import cn.panda.utils.library.Registry.exceptions.KeyNotFoundException;
import cn.panda.utils.library.Registry.exceptions.IdNotFoundException;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

public class IndexTable {

    public static class IndexEntry {
        private final long id;
        private final String name;
        private final int typeId;
        private final int offset;
        private final int length;

        public IndexEntry(long id, String name, int typeId, int offset, int length) {
            this.id = id;
            this.name = name;
            this.typeId = typeId;
            this.offset = offset;
            this.length = length;
        }

        public long getId() {
            return id;
        }

        public String getName() {
            return name;
        }

        public int getTypeId() {
            return typeId;
        }

        public int getOffset() {
            return offset;
        }

        public int getLength() {
            return length;
        }

        public byte[] serialize() {
            byte[] nameBytes = name.getBytes(StandardCharsets.UTF_8);
            int entrySize = getEntrySize();
            ByteBuffer buffer = ByteBuffer.allocate(entrySize);
            buffer.putLong(id);
            buffer.putShort((short) nameBytes.length);
            buffer.put(nameBytes);
            buffer.put((byte) typeId);
            buffer.putInt(offset);
            buffer.putInt(length);
            return buffer.array();
        }

        public static IndexEntry deserialize(byte[] data, int[] offsetHolder) {
            int offset = offsetHolder[0];
            long id = ByteBuffer.wrap(data, offset, 8).getLong();
            offset += 8;
            int nameLen = ByteBuffer.wrap(data, offset, 2).getShort() & 0xFFFF;
            offset += 2;
            String name = new String(data, offset, nameLen, StandardCharsets.UTF_8);
            offset += nameLen;
            int typeId = ByteBuffer.wrap(data, offset, 1).get() & 0xFF;
            offset += 1;
            int entryOffset = ByteBuffer.wrap(data, offset, 4).getInt();
            offset += 4;
            int length = ByteBuffer.wrap(data, offset, 4).getInt();
            offset += 4;
            offsetHolder[0] = offset;
            return new IndexEntry(id, name, typeId, entryOffset, length);
        }

        public int getEntrySize() {
            byte[] nameBytes = name.getBytes(StandardCharsets.UTF_8);
            return 8 + 2 + nameBytes.length + 1 + 4 + 4;
        }
    }

    private static final Comparator<IndexEntry> NAME_COMPARATOR = (a, b) -> a.getName().compareTo(b.getName());

    private final List<IndexEntry> entries;
    private final Map<Long, IndexEntry> idMap;
    private final Map<String, IndexEntry> nameMap;

    public IndexTable() {
        this.entries = new ArrayList<>();
        this.idMap = new HashMap<>();
        this.nameMap = new HashMap<>();
    }

    /**
     * 插入或替换条目。
     * <p>P0-1：同名（或同 ID）条目必须先移除旧记录，否则 {@code entries} 会残留重复项，
     * 而 {@code keyCount} 仍按去重后的数量统计，落盘后 keyCount 与索引区条目数不符，
     * 导致下次加载抛 {@code keyCount mismatch}，整个注册表无法打开。
     */
    public void add(IndexEntry entry) {
        IndexEntry existing = nameMap.get(entry.getName());
        if (existing != null) {
            remove(existing.getName());
        } else {
            IndexEntry sameId = idMap.get(entry.getId());
            if (sameId != null) {
                removeById(sameId.getId());
            }
        }
        int pos = Collections.binarySearch(entries, entry, NAME_COMPARATOR);
        if (pos < 0) {
            pos = -(pos + 1);
        }
        entries.add(pos, entry);
        idMap.put(entry.getId(), entry);
        nameMap.put(entry.getName(), entry);
    }

    public IndexEntry remove(String name) {
        IndexEntry entry = nameMap.remove(name);
        if (entry == null) {
            throw new KeyNotFoundException("Key not found: " + name, name, "remove");
        }
        idMap.remove(entry.getId());
        entries.remove(entry);
        return entry;
    }

    public IndexEntry removeById(long id) {
        IndexEntry entry = idMap.remove(id);
        if (entry == null) {
            throw new IdNotFoundException("ID not found: " + id, String.valueOf(id), "removeById");
        }
        nameMap.remove(entry.getName());
        entries.remove(entry);
        return entry;
    }

    public IndexEntry findByName(String name) {
        IndexEntry key = new IndexEntry(0, name, 0, 0, 0);
        int pos = Collections.binarySearch(entries, key, NAME_COMPARATOR);
        if (pos < 0) {
            throw new KeyNotFoundException("Key not found: " + name, name, "findByName");
        }
        return entries.get(pos);
    }

    public IndexEntry findById(long id) {
        IndexEntry entry = idMap.get(id);
        if (entry == null) {
            throw new IdNotFoundException("ID not found: " + id, String.valueOf(id), "findById");
        }
        return entry;
    }

    public List<IndexEntry> searchByPrefix(String prefix) {
        List<IndexEntry> result = new ArrayList<>();
        for (IndexEntry entry : entries) {
            if (entry.getName().startsWith(prefix)) {
                result.add(entry);
            }
        }
        return result;
    }

    /**
     * 列出前缀下的直接子键名
     * 例如 prefix="NetworkConfig.host" 返回 ["port", "timeout"]
     */
    public List<String> listChildren(String prefix) {
        List<String> children = new ArrayList<>();
        String dotPrefix = prefix.endsWith(".") ? prefix : prefix + ".";
        for (IndexEntry entry : entries) {
            String name = entry.getName();
            if (name.startsWith(dotPrefix)) {
                String rest = name.substring(dotPrefix.length());
                // 直接子键（不含更多点）或子树根
                int dotIdx = rest.indexOf('.');
                String child = dotIdx < 0 ? rest : rest.substring(0, dotIdx);
                if (!children.contains(child)) {
                    children.add(child);
                }
            }
        }
        return children;
    }

    /**
     * 检查前缀下是否有子键
     */
    public boolean hasChildren(String prefix) {
        String dotPrefix = prefix.endsWith(".") ? prefix : prefix + ".";
        for (IndexEntry entry : entries) {
            if (entry.getName().startsWith(dotPrefix)) {
                return true;
            }
        }
        return false;
    }

    public List<String> listNames() {
        List<String> names = new ArrayList<>();
        for (IndexEntry entry : entries) {
            names.add(entry.getName());
        }
        return names;
    }

    public List<Long> listIds() {
        List<Long> ids = new ArrayList<>();
        for (IndexEntry entry : entries) {
            ids.add(entry.getId());
        }
        return ids;
    }

    public int count() {
        return entries.size();
    }

    public List<IndexEntry> getEntries() {
        return new ArrayList<>(entries);
    }

    public void updateEntry(String name, int typeId, int offset, int length) {
        IndexEntry old = nameMap.get(name);
        if (old == null) {
            throw new KeyNotFoundException("Key not found: " + name, name, "updateEntry");
        }
        remove(name);
        add(new IndexEntry(old.getId(), name, typeId, offset, length));
    }

    public byte[] serialize() {
        int totalSize = 0;
        for (IndexEntry entry : entries) {
            totalSize += entry.getEntrySize();
        }
        ByteBuffer buffer = ByteBuffer.allocate(totalSize);
        for (IndexEntry entry : entries) {
            buffer.put(entry.serialize());
        }
        return buffer.array();
    }

    public static IndexTable deserialize(byte[] data, int count) {
        IndexTable table = new IndexTable();
        int[] offsetHolder = new int[]{0};
        for (int i = 0; i < count; i++) {
            IndexEntry entry = IndexEntry.deserialize(data, offsetHolder);
            table.add(entry);
        }
        return table;
    }
}
