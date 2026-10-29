package cn.panda.utils.library.MusicPlayer.playlist;

import android.util.Log;

import androidx.media3.common.MediaItem;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

import cn.panda.utils.library.MusicPlayer.model.MusicTrack;

/**
 * 歌单管理器
 * 基于 ExoPlayer 的 MediaItem 列表管理，提供丰富的查询操作方法
 */
public class PlayListManager {
    private static final String TAG = "PlayListManager";

    // 使用 LinkedList 便于插入删除，使用 CopyOnWriteArrayList 保证线程安全
    private final List<MediaItem> mediaItems;
    private final Map<String, Integer> idIndexMap; // trackId -> index 映射，加速查询
    private final Object lock = new Object();

    private PlayMode playMode = PlayMode.SEQUENCE;
    private Random random = new Random();
    private List<Integer> randomHistory; // 随机播放历史，防止重复

    public PlayListManager() {
        this.mediaItems = new CopyOnWriteArrayList<>();
        this.idIndexMap = new ConcurrentHashMap<>();
        this.randomHistory = new ArrayList<>();
    }

    // ==================== 基础歌单操作 ====================

    /**
     * 设置整个歌单（替换现有歌单）
     */
    public void setPlayList(List<MusicTrack> tracks) {
        synchronized (lock) {
            mediaItems.clear();
            idIndexMap.clear();
            randomHistory.clear();

            if (tracks != null) {
                for (int i = 0; i < tracks.size(); i++) {
                    MusicTrack track = tracks.get(i);
                    MediaItem mediaItem = track.toMediaItem();
                    mediaItems.add(mediaItem);
                    idIndexMap.put(track.getTrackId(), i);
                }
            }
        }
    }

    /**
     * 添加单首歌曲到末尾
     */
    public void addTrack(MusicTrack track) {
        synchronized (lock) {
            if (containsTrack(track.getTrackId())) {
                Log.w(TAG, "Track already exists: " + track.getTrackId());
                return;
            }
            int index = mediaItems.size();
            mediaItems.add(track.toMediaItem());
            idIndexMap.put(track.getTrackId(), index);
            rebuildIndexMap(); // 重建索引映射
        }
    }

    /**
     * 插入到指定位置
     */
    public void addTrack(int index, MusicTrack track) {
        synchronized (lock) {
            if (containsTrack(track.getTrackId())) {
                Log.w(TAG, "Track already exists: " + track.getTrackId());
                return;
            }
            if (index < 0 || index > mediaItems.size()) {
                throw new IndexOutOfBoundsException("Invalid index: " + index);
            }
            mediaItems.add(index, track.toMediaItem());
            rebuildIndexMap();
        }
    }

    /**
     * 批量添加歌曲
     */
    public void addTracks(List<MusicTrack> tracks) {
        synchronized (lock) {
            for (MusicTrack track : tracks) {
                if (!containsTrack(track.getTrackId())) {
                    int index = mediaItems.size();
                    mediaItems.add(track.toMediaItem());
                    idIndexMap.put(track.getTrackId(), index);
                }
            }
            rebuildIndexMap();
        }
    }

    // ==================== 删除操作 ====================

    /**
     * 删除指定索引的歌曲
     */
    public void removeTrack(int index) {
        synchronized (lock) {
            if (index < 0 || index >= mediaItems.size()) return;
            MediaItem removed = mediaItems.remove(index);
            if (removed != null && removed.mediaId != null) {
                idIndexMap.remove(removed.mediaId);
            }
            rebuildIndexMap();
        }
    }

    /**
     * 删除指定 ID 的歌曲
     */
    public boolean removeTrack(String trackId) {
        synchronized (lock) {
            Integer index = idIndexMap.get(trackId);
            if (index != null) {
                removeTrack(index);
                return true;
            }
            return false;
        }
    }

    /**
     * 删除指定歌曲（基于 trackId）
     */
    public boolean removeTrack(MusicTrack track) {
        return removeTrack(track.getTrackId());
    }

    /**
     * 清空歌单
     */
    public void clear() {
        synchronized (lock) {
            mediaItems.clear();
            idIndexMap.clear();
            randomHistory.clear();
        }
    }

    // ==================== 修改操作 ====================

    /**
     * 移动歌曲位置
     */
    public void moveTrack(int fromIndex, int toIndex) {
        synchronized (lock) {
            if (fromIndex < 0 || fromIndex >= mediaItems.size() ||
                    toIndex < 0 || toIndex >= mediaItems.size()) {
                throw new IndexOutOfBoundsException("Invalid index range");
            }

            MediaItem item = mediaItems.remove(fromIndex);
            mediaItems.add(toIndex, item);
            rebuildIndexMap();
        }
    }

    /**
     * 替换指定位置的歌曲
     */
    public void updateTrack(int index, MusicTrack track) {
        synchronized (lock) {
            if (index < 0 || index >= mediaItems.size()) {
                throw new IndexOutOfBoundsException("Invalid index: " + index);
            }
            String oldId = mediaItems.get(index).mediaId;
            idIndexMap.remove(oldId);

            mediaItems.set(index, track.toMediaItem());
            idIndexMap.put(track.getTrackId(), index);
        }
    }

    // ==================== 查询操作（实用性方法） ====================

    /**
     * 【核心方法】通过 ID 判断音乐是否在播放列表
     */
    public boolean containsTrack(String trackId) {
        return idIndexMap.containsKey(trackId);
    }

    /**
     * 通过 ID 获取歌曲索引，不存在返回 -1
     */
    public int getIndexById(String trackId) {
        Integer index = idIndexMap.get(trackId);
        return index != null ? index : -1;
    }

    /**
     * 通过 ID 获取歌曲信息
     */
    public MusicTrack getTrackById(String trackId) {
        Integer index = idIndexMap.get(trackId);
        if (index != null && index >= 0 && index < mediaItems.size()) {
            return MusicTrack.fromMediaItem(mediaItems.get(index));
        }
        return null;
    }

    /**
     * 获取指定索引的歌曲
     */
    public MusicTrack getTrack(int index) {
        if (index < 0 || index >= mediaItems.size()) return null;
        return MusicTrack.fromMediaItem(mediaItems.get(index));
    }

    /**
     * 获取完整歌单
     */
    public List<MusicTrack> getPlayList() {
        List<MusicTrack> tracks = new ArrayList<>();
        for (MediaItem item : mediaItems) {
            tracks.add(MusicTrack.fromMediaItem(item));
        }
        return tracks;
    }

    /**
     * 获取 MediaItem 列表（供 ExoPlayer 使用）
     */
    public List<MediaItem> getMediaItems() {
        return new ArrayList<>(mediaItems);
    }

    /**
     * 获取歌曲数量
     */
    public int getTrackCount() {
        return mediaItems.size();
    }

    /**
     * 判断歌单是否为空
     */
    public boolean isEmpty() {
        return mediaItems.isEmpty();
    }

    /**
     * 获取当前播放模式
     */
    public PlayMode getPlayMode() {
        return playMode;
    }

    /**
     * 设置播放模式
     */
    public void setPlayMode(PlayMode mode) {
        this.playMode = mode;
        randomHistory.clear(); // 切换模式时清空随机历史
    }

    // ==================== 播放顺序控制（结合播放模式） ====================

    /**
     * 获取下一首索引（根据当前播放模式计算）
     */
    public int getNextIndex(int currentIndex) {
        if (mediaItems.isEmpty()) return -1;

        switch (playMode) {
            case SEQUENCE:
                return (currentIndex + 1 < mediaItems.size()) ? currentIndex + 1 : -1;

            case LOOP_LIST:
                return (currentIndex + 1) % mediaItems.size();

            case LOOP_SINGLE:
                return currentIndex;

            case RANDOM:
                return getRandomIndex(currentIndex);

            default:
                return -1;
        }
    }

    /**
     * 获取上一首索引
     */
    public int getPreviousIndex(int currentIndex) {
        if (mediaItems.isEmpty()) return -1;

        switch (playMode) {
            case SEQUENCE:
                return (currentIndex - 1 >= 0) ? currentIndex - 1 : -1;

            case LOOP_LIST:
                return (currentIndex - 1 + mediaItems.size()) % mediaItems.size();

            case LOOP_SINGLE:
                return currentIndex;

            case RANDOM:
                // 随机模式下返回历史记录中的上一首
                if (!randomHistory.isEmpty()) {
                    randomHistory.remove(randomHistory.size() - 1);
                    if (!randomHistory.isEmpty()) {
                        return randomHistory.get(randomHistory.size() - 1);
                    }
                }
                return getRandomIndex(currentIndex);

            default:
                return -1;
        }
    }

    /**
     * 跳转到指定 ID 的歌曲
     */
    public int jumpToTrack(String trackId) {
        return getIndexById(trackId);
    }

    /**
     * 获取随机索引（排除当前播放）
     */
    private int getRandomIndex(int currentIndex) {
        if (mediaItems.size() <= 1) return 0;

        int nextIndex;
        do {
            nextIndex = random.nextInt(mediaItems.size());
        } while (nextIndex == currentIndex);

        randomHistory.add(nextIndex);
        // 限制历史记录长度，防止内存无限增长
        if (randomHistory.size() > 100) {
            randomHistory.remove(0);
        }

        return nextIndex;
    }

    /**
     * 重建索引映射（内部维护，保证一致性）
     */
    private void rebuildIndexMap() {
        idIndexMap.clear();
        for (int i = 0; i < mediaItems.size(); i++) {
            MediaItem item = mediaItems.get(i);
            if (item.mediaId != null) {
                idIndexMap.put(item.mediaId, i);
            }
        }
    }
}