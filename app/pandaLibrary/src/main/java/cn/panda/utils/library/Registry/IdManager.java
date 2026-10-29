package cn.panda.utils.library.Registry;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.atomic.AtomicLong;

public class IdManager {

    private final AtomicLong nextId;
    private final ConcurrentLinkedQueue<Long> freeIds;
    private volatile byte[] freeBitmap;

    public IdManager() {
        this.nextId = new AtomicLong(1);
        this.freeIds = new ConcurrentLinkedQueue<>();
        this.freeBitmap = new byte[0];
    }

    public long allocate() {
        Long reused = freeIds.poll();
        if (reused != null) {
            clearBitmapBit(reused);
            return reused;
        }
        return nextId.getAndIncrement();
    }

    public void free(long id) {
        if (id < 1) return;
        if (freeIds.contains(id)) return; // already freed
        setBitmapBit(id);
        freeIds.offer(id);
    }

    /**
     * 把指定 ID 标记为「已使用」。
     * <p>用于事务回滚等场景：条目先被 delete 释放了 ID，恢复时必须重新占用，
     * 否则下一次 allocate 会把同一个 ID 再发出去，产生重复 ID。
     */
    public void markUsed(long id) {
        if (id < 1) return;
        freeIds.remove(id);
        clearBitmapBit(id);
        nextId.updateAndGet(current -> Math.max(current, id + 1));
    }

    public boolean isFree(long id) {
        int index = (int) (id / 8);
        int bit = (int) (id % 8);
        byte[] bitmap = freeBitmap;
        return index < bitmap.length && (bitmap[index] & (1 << bit)) != 0;
    }

    public void reset() {
        nextId.set(1);
        freeIds.clear();
        freeBitmap = new byte[0];
    }

    public byte[] serialize() {
        long id = nextId.get();
        byte[] bitmap;
        synchronized (this) {
            bitmap = freeBitmap;
        }
        ByteBuffer buf = ByteBuffer.allocate(8 + bitmap.length);
        buf.putLong(id);
        buf.put(bitmap);
        return buf.array();
    }

    public void deserialize(byte[] data) {
        ByteBuffer buf = ByteBuffer.wrap(data);
        long id = buf.getLong();
        nextId.set(id);
        synchronized (this) {
            freeBitmap = new byte[buf.remaining()];
            buf.get(freeBitmap);
        }
        rebuildFreeIds();
    }

    public void compact() {
        nextId.set(1);
        freeIds.clear();
        synchronized (this) {
            freeBitmap = new byte[0];
        }
    }

    public byte[] bitmapBytes() {
        synchronized (this) {
            return freeBitmap;
        }
    }

    public int bitmapLength() {
        synchronized (this) {
            return freeBitmap.length;
        }
    }

    public long getNextId() {
        return nextId.get();
    }

    private void setBitmapBit(long id) {
        int index = (int) (id / 8);
        int bit = (int) (id % 8);
        synchronized (this) {
            if (index >= freeBitmap.length) {
                byte[] newBitmap = new byte[index + 1];
                System.arraycopy(freeBitmap, 0, newBitmap, 0, freeBitmap.length);
                freeBitmap = newBitmap;
            }
            freeBitmap[index] |= (1 << bit);
        }
    }

    private void clearBitmapBit(long id) {
        int index = (int) (id / 8);
        int bit = (int) (id % 8);
        synchronized (this) {
            if (index < freeBitmap.length) {
                freeBitmap[index] &= ~(1 << bit);
            }
        }
    }

    private void rebuildFreeIds() {
        freeIds.clear();
        long max = nextId.get();
        for (long i = 1; i < max; i++) {
            if (isFree(i)) {
                freeIds.offer(i);
            }
        }
    }
}