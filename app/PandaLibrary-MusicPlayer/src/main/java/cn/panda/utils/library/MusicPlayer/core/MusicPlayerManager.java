package cn.panda.utils.library.MusicPlayer.core;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import androidx.annotation.Nullable;
import androidx.media3.common.MediaItem;
import androidx.media3.common.PlaybackException;
import androidx.media3.common.Player;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import cn.panda.utils.library.MusicPlayer.callback.LyricCallback;
import cn.panda.utils.library.MusicPlayer.callback.PlayerStateCallback;
import cn.panda.utils.library.MusicPlayer.callback.ProgressCallback;
import cn.panda.utils.library.MusicPlayer.config.PlayerConfig;
import cn.panda.utils.library.MusicPlayer.exception.PlayerException;
import cn.panda.utils.library.MusicPlayer.lyric.LyricSyncManager;
import cn.panda.utils.library.MusicPlayer.model.LyricLine;
import cn.panda.utils.library.MusicPlayer.model.MusicTrack;
import cn.panda.utils.library.MusicPlayer.playlist.PlayListManager;
import cn.panda.utils.library.MusicPlayer.playlist.PlayMode;
import cn.panda.utils.library.MusicPlayer.session.MediaSessionManager;

/**
 * 音乐播放器管理器（门面类）
 * 单例模式，提供全局唯一的播放控制入口
 */
public class MusicPlayerManager {
    private static final String TAG = "MusicPlayerManager";
    private static final int PROGRESS_UPDATE_INTERVAL = 1000; // 进度更新间隔（1秒）

    private static volatile MusicPlayerManager instance;

    private PlayerEngine playerEngine;
    private PlayListManager playListManager;
    private MediaSessionManager mediaSessionManager;
    private LyricSyncManager lyricSyncManager;
    private PlayerConfig config;
    private Context applicationContext;

    // 回调接口 - 改为支持多回调
    private final List<PlayerStateCallback> playerStateCallbacks = new CopyOnWriteArrayList<>();
    private ProgressCallback progressCallback;
    private LyricCallback lyricCallback;

    // 内部状态
    private PlayMode currentPlayMode = PlayMode.SEQUENCE;
    private Handler progressHandler;
    private Runnable progressRunnable;
    private boolean isInitialized = false;

    private MusicPlayerManager() {
        playListManager = new PlayListManager();
        progressHandler = new Handler(Looper.getMainLooper());
    }

    public static MusicPlayerManager getInstance() {
        if (instance == null) {
            synchronized (MusicPlayerManager.class) {
                if (instance == null) {
                    instance = new MusicPlayerManager();
                }
            }
        }
        return instance;
    }

    /**
     * 初始化（应用启动时调用一次，必须在主线程）
     */
    public void initialize(Context context, PlayerConfig config) {
        if (isInitialized) {
            Log.w(TAG, "Already initialized");
            return;
        }

        this.applicationContext = context.getApplicationContext();
        this.config = config;

        // 初始化播放引擎
        playerEngine = new PlayerEngine();
        playerEngine.initialize(applicationContext, config);

        // 初始化歌词同步管理器
        lyricSyncManager = new LyricSyncManager();
        setupLyricCallback();

        // 初始化 MediaSession（后台播放必需）
        if (config.isEnableMediaSession()) {
            mediaSessionManager = new MediaSessionManager();
            mediaSessionManager.initialize(applicationContext, playerEngine.getExoPlayer());
        }

        // 设置 ExoPlayer 监听器
        setupPlayerListeners();

        // 启动进度监听
        startProgressLoop();

        isInitialized = true;
    }

    /**
     * 设置歌词回调代理
     */
    private void setupLyricCallback() {
        lyricSyncManager.setLyricCallback(new LyricCallback() {
            @Override
            public void onLyricLoaded(List<LyricLine> lyricLines) {
                if (lyricCallback != null) {
                    lyricCallback.onLyricLoaded(lyricLines);
                }
            }

            @Override
            public void onLyricUpdate(int currentLineIndex, LyricLine currentLine) {
                if (lyricCallback != null) {
                    lyricCallback.onLyricUpdate(currentLineIndex, currentLine);
                }
            }

            @Override
            public void onLyricLoadError(String errorMsg) {
                if (lyricCallback != null) {
                    lyricCallback.onLyricLoadError(errorMsg);
                }
            }
        });
    }

    // ==================== 播放控制 ====================

    /**
     * 设置播放列表并准备播放
     */
    public void setPlayList(List<MusicTrack> tracks, int startIndex) {
        if (!isInitialized) {
            throw new PlayerException(PlayerException.ERROR_INIT, "Player not initialized");
        }

        playListManager.setPlayList(tracks);
        List<MediaItem> mediaItems = playListManager.getMediaItems();
        if (!mediaItems.isEmpty() && startIndex >= 0 && startIndex < mediaItems.size()) {
            playerEngine.setPlaylist(mediaItems, startIndex);
            // 加载当前歌曲的歌词
            loadCurrentTrackLyric();
            notifyPlaylistChanged();
        }
    }

    /**
     * 播放指定 ID 的歌曲
     */
    public void playTrack(String trackId) {
        int index = playListManager.getIndexById(trackId);
        if (index == -1) {
            throw new PlayerException(PlayerException.ERROR_PLAY, "Track not found: " + trackId);
        }
        playTrack(index);
    }

    /**
     * 播放指定索引的歌曲
     */
    public void playTrack(int index) {
        if (!isInitialized) {
            throw new PlayerException(PlayerException.ERROR_INIT, "Player not initialized");
        }

        List<MediaItem> mediaItems = playListManager.getMediaItems();
        if (index < 0 || index >= mediaItems.size()) {
            throw new IndexOutOfBoundsException("Invalid track index: " + index);
        }

        playerEngine.setPlaylist(mediaItems, index);
        playerEngine.play();
        // 加载新歌的歌词
        loadCurrentTrackLyric();
    }

    /**
     * 开始播放
     */
    public void play() {
        if (!isInitialized) {
            throw new PlayerException(PlayerException.ERROR_INIT, "Player not initialized");
        }
        playerEngine.play();
    }

    /**
     * 暂停播放
     */
    public void pause() {
        if (!isInitialized) {
            throw new PlayerException(PlayerException.ERROR_INIT, "Player not initialized");
        }
        playerEngine.pause();
    }

    /**
     * 停止播放
     */
    public void stop() {
        if (!isInitialized) {
            throw new PlayerException(PlayerException.ERROR_INIT, "Player not initialized");
        }
        playerEngine.stop();
        lyricSyncManager.stopSync();
        notifyPlayStop();
    }

    /**
     * 下一首
     */
    public void next() {
        if (!isInitialized) {
            throw new PlayerException(PlayerException.ERROR_INIT, "Player not initialized");
        }
        int currentIndex = playerEngine.getCurrentWindowIndex();
        int nextIndex = playListManager.getNextIndex(currentIndex);
        if (nextIndex != -1) {
            playerEngine.seekTo(nextIndex, 0);
            playerEngine.play();
            // 加载新歌的歌词
            loadCurrentTrackLyric();
        }
    }

    /**
     * 上一首
     */
    public void previous() {
        if (!isInitialized) {
            throw new PlayerException(PlayerException.ERROR_INIT, "Player not initialized");
        }
        int currentIndex = playerEngine.getCurrentWindowIndex();
        int prevIndex = playListManager.getPreviousIndex(currentIndex);
        if (prevIndex != -1) {
            playerEngine.seekTo(prevIndex, 0);
            playerEngine.play();
            // 加载新歌的歌词
            loadCurrentTrackLyric();
        }
    }

    /**
     * 跳转到指定进度
     */
    public void seekTo(long positionMs) {
        if (!isInitialized) {
            throw new PlayerException(PlayerException.ERROR_INIT, "Player not initialized");
        }
        playerEngine.seekTo(positionMs);
        lyricSyncManager.seekTo(positionMs);
    }

    /**
     * 跳转到指定歌曲的指定进度
     */
    public void seekTo(int index, long positionMs) {
        if (!isInitialized) {
            throw new PlayerException(PlayerException.ERROR_INIT, "Player not initialized");
        }
        List<MediaItem> mediaItems = playListManager.getMediaItems();
        if (index < 0 || index >= mediaItems.size()) {
            throw new IndexOutOfBoundsException("Invalid track index: " + index);
        }
        playerEngine.seekTo(index, positionMs);
        lyricSyncManager.seekTo(positionMs);
    }

    // ==================== 播放模式 ====================

    /**
     * 设置播放模式
     */
    public void setPlayMode(PlayMode playMode) {
        if (!isInitialized) {
            throw new PlayerException(PlayerException.ERROR_INIT, "Player not initialized");
        }
        this.currentPlayMode = playMode;
        playListManager.setPlayMode(playMode);

        // 更新 ExoPlayer 重复模式
        switch (playMode) {
            case LOOP_SINGLE:
                playerEngine.setRepeatMode(Player.REPEAT_MODE_ONE);
                break;
            case LOOP_LIST:
                playerEngine.setRepeatMode(Player.REPEAT_MODE_ALL);
                break;
            case RANDOM:
                playerEngine.setShuffleModeEnabled(true);
                break;
            default:
                playerEngine.setRepeatMode(Player.REPEAT_MODE_OFF);
                playerEngine.setShuffleModeEnabled(false);
                break;
        }

        notifyPlayModeChange(playMode);
    }

    // ==================== 查询方法 ====================

    /**
     * 获取当前播放索引
     * @return 当前播放的歌曲索引，未初始化或无效时返回 -1
     */
    public int getCurrentIndex() {
        if (!isInitialized) return -1;
        return playerEngine.getCurrentWindowIndex();
    }

    /**
     * 获取当前播放歌曲
     */
    public MusicTrack getCurrentTrack() {
        if (!isInitialized) return null;
        MediaItem currentMediaItem = playerEngine.getCurrentMediaItem();
        return currentMediaItem != null ? MusicTrack.fromMediaItem(currentMediaItem) : null;
    }

    /**
     * 获取播放列表大小
     */
    public int getPlayListSize() {
        return playListManager.getTrackCount();
    }

    /**
     * 判断播放列表是否为空
     */
    public boolean isPlayListEmpty() {
        return playListManager.isEmpty();
    }

    // ==================== 播放列表操作（通过 ID）====================

    /**
     * 添加歌曲到播放列表末尾
     */
    public void addTrack(MusicTrack track) {
        if (!isInitialized) {
            throw new PlayerException(PlayerException.ERROR_INIT, "Player not initialized");
        }
        playListManager.addTrack(track);
        playerEngine.addMediaItem(track.toMediaItem());
        notifyPlaylistChanged();
    }

    /**
     * 插入歌曲到指定位置
     */
    public void addTrack(int index, MusicTrack track) {
        if (!isInitialized) {
            throw new PlayerException(PlayerException.ERROR_INIT, "Player not initialized");
        }
        playListManager.addTrack(index, track);
        // 重新设置整个列表到播放器（ExoPlayer 的插入操作较复杂，这里简化处理）
        playerEngine.setPlaylist(playListManager.getMediaItems(), getCurrentIndex());
        notifyPlaylistChanged();
    }

    /**
     * 批量添加歌曲
     */
    public void addTracks(List<MusicTrack> tracks) {
        if (!isInitialized) {
            throw new PlayerException(PlayerException.ERROR_INIT, "Player not initialized");
        }
        playListManager.addTracks(tracks);
        for (MusicTrack track : tracks) {
            playerEngine.addMediaItem(track.toMediaItem());
        }
        notifyPlaylistChanged();
    }

    /**
     * 从播放列表移除指定 ID 的歌曲
     */
    public void removeTrack(String trackId) {
        if (!isInitialized) {
            throw new PlayerException(PlayerException.ERROR_INIT, "Player not initialized");
        }
        int index = playListManager.getIndexById(trackId);
        if (index != -1) {
            removeTrack(index);
        }
    }

    /**
     * 从播放列表移除指定索引的歌曲
     */
    public void removeTrack(int index) {
        if (!isInitialized) {
            throw new PlayerException(PlayerException.ERROR_INIT, "Player not initialized");
        }
        if (index < 0 || index >= playListManager.getTrackCount()) {
            throw new IndexOutOfBoundsException("Invalid track index: " + index);
        }

        int currentIndex = getCurrentIndex();
        playListManager.removeTrack(index);
        playerEngine.removeMediaItem(index);

        // 如果删除的是当前播放的歌曲，停止播放或切换到下一首
        if (index == currentIndex) {
            if (!playListManager.isEmpty()) {
                int newIndex = Math.min(index, playListManager.getTrackCount() - 1);
                playTrack(newIndex);
            } else {
                stop();
            }
        }

        notifyPlaylistChanged();
    }

    /**
     * 移动指定 ID 的歌曲到指定位置
     */
    public void moveTrack(String trackId, int toIndex) {
        int fromIndex = playListManager.getIndexById(trackId);
        if (fromIndex != -1) {
            moveTrack(fromIndex, toIndex);
        }
    }

    /**
     * 移动指定索引的歌曲到指定位置
     */
    public void moveTrack(int fromIndex, int toIndex) {
        if (!isInitialized) {
            throw new PlayerException(PlayerException.ERROR_INIT, "Player not initialized");
        }
        playListManager.moveTrack(fromIndex, toIndex);
        playerEngine.moveMediaItem(fromIndex, toIndex);
        notifyPlaylistChanged();
    }

    /**
     * 替换指定 ID 的歌曲
     */
    public void updateTrack(String trackId, MusicTrack newTrack) {
        int index = playListManager.getIndexById(trackId);
        if (index != -1) {
            updateTrack(index, newTrack);
        }
    }

    /**
     * 替换指定索引的歌曲
     */
    public void updateTrack(int index, MusicTrack newTrack) {
        if (!isInitialized) {
            throw new PlayerException(PlayerException.ERROR_INIT, "Player not initialized");
        }
        playListManager.updateTrack(index, newTrack);
        // ExoPlayer 没有直接替换方法，先移除再插入
        playerEngine.removeMediaItem(index);
        playerEngine.addMediaItem(index, newTrack.toMediaItem());
        notifyPlaylistChanged();
    }

    /**
     * 检查歌曲是否在播放列表（通过 ID）
     */
    public boolean containsTrack(String trackId) {
        return playListManager.containsTrack(trackId);
    }

    /**
     * 检查指定索引是否有效
     */
    public boolean isValidIndex(int index) {
        return index >= 0 && index < playListManager.getTrackCount();
    }

    /**
     * 通过 ID 获取歌曲索引
     */
    public int getIndexById(String trackId) {
        return playListManager.getIndexById(trackId);
    }

    /**
     * 通过 ID 获取歌曲信息
     */
    public MusicTrack getTrackById(String trackId) {
        return playListManager.getTrackById(trackId);
    }

    /**
     * 通过索引获取歌曲信息
     */
    public MusicTrack getTrack(int index) {
        return playListManager.getTrack(index);
    }

    /**
     * 清空播放列表
     */
    public void clearPlayList() {
        if (!isInitialized) {
            throw new PlayerException(PlayerException.ERROR_INIT, "Player not initialized");
        }
        stop();
        playListManager.clear();
        notifyPlaylistChanged();
    }

    /**
     * 获取完整播放列表
     */
    public List<MusicTrack> getPlayList() {
        return playListManager.getPlayList();
    }

    // ==================== 歌词功能 ====================

    /**
     * 加载歌词（支持 [00:39.51] 和 [00:39.510] 格式）
     * @param lrcText LRC格式歌词文本
     */
    public void loadLyric(String lrcText) {
        if (!isInitialized) {
            throw new PlayerException(PlayerException.ERROR_INIT, "Player not initialized");
        }
        lyricSyncManager.setLyric(lrcText);
    }

    /**
     * 加载当前歌曲的歌词（从 MusicTrack 中获取）
     */
    public void loadCurrentTrackLyric() {
        MusicTrack track = getCurrentTrack();
        if (track != null && track.getLyricText() != null) {
            loadLyric(track.getLyricText());
        } else {
            // 清空歌词
            lyricSyncManager.setLyric(null);
        }
    }

    /**
     * 获取歌词同步管理器（用于高级操作）
     */
    public LyricSyncManager getLyricSyncManager() {
        return lyricSyncManager;
    }

    /**
     * 获取当前歌词行索引
     */
    public int getCurrentLyricIndex() {
        return lyricSyncManager.getCurrentLineIndex();
    }

    /**
     * 获取当前歌词行
     */
    public LyricLine getCurrentLyricLine() {
        return lyricSyncManager.getCurrentLine();
    }

    // ==================== 回调设置（支持多回调）====================

    /**
     * 添加播放状态回调（支持多回调，不会覆盖）
     * @deprecated 使用 addPlayerStateCallback 替代
     */
    @Deprecated
    public void setPlayerStateCallback(PlayerStateCallback callback) {
        addPlayerStateCallback(callback);
    }

    /**
     * 添加播放状态回调（支持多回调，不会覆盖）
     */
    public void addPlayerStateCallback(PlayerStateCallback callback) {
        if (callback != null && !playerStateCallbacks.contains(callback)) {
            playerStateCallbacks.add(callback);
        }
    }

    /**
     * 移除播放状态回调
     */
    public void removePlayerStateCallback(PlayerStateCallback callback) {
        playerStateCallbacks.remove(callback);
    }

    /**
     * 设置进度回调（保持单回调，因为通常是数据流）
     */
    public void setProgressCallback(ProgressCallback callback) {
        this.progressCallback = callback;
    }

    /**
     * 设置歌词回调
     */
    public void setLyricCallback(LyricCallback callback) {
        this.lyricCallback = callback;
    }

    // ==================== 通知方法（内部使用）====================

    private void notifyPlayStart(MusicTrack track) {
        for (PlayerStateCallback callback : playerStateCallbacks) {
            try {
                callback.onPlayStart(track);
            } catch (Exception e) {
                Log.e(TAG, "Error in onPlayStart callback", e);
            }
        }
    }

    private void notifyPlayPause(MusicTrack track) {
        for (PlayerStateCallback callback : playerStateCallbacks) {
            try {
                callback.onPlayPause(track);
            } catch (Exception e) {
                Log.e(TAG, "Error in onPlayPause callback", e);
            }
        }
    }

    private void notifyPlayStop() {
        for (PlayerStateCallback callback : playerStateCallbacks) {
            try {
                callback.onPlayStop();
            } catch (Exception e) {
                Log.e(TAG, "Error in onPlayStop callback", e);
            }
        }
    }

    private void notifyPlayComplete(MusicTrack track) {
        for (PlayerStateCallback callback : playerStateCallbacks) {
            try {
                callback.onPlayComplete(track);
            } catch (Exception e) {
                Log.e(TAG, "Error in onPlayComplete callback", e);
            }
        }
    }

    private void notifyPlayError(MusicTrack track, int errorCode, String errorMsg) {
        for (PlayerStateCallback callback : playerStateCallbacks) {
            try {
                callback.onPlayError(track, errorCode, errorMsg);
            } catch (Exception e) {
                Log.e(TAG, "Error in onPlayError callback", e);
            }
        }
    }

    private void notifyPlayModeChange(PlayMode mode) {
        for (PlayerStateCallback callback : playerStateCallbacks) {
            try {
                callback.onPlayModeChange(mode);
            } catch (Exception e) {
                Log.e(TAG, "Error in onPlayModeChange callback", e);
            }
        }
    }

    private void notifyPlaylistChanged() {
        for (PlayerStateCallback callback : playerStateCallbacks) {
            try {
                callback.onPlaylistChanged();
            } catch (Exception e) {
                Log.e(TAG, "Error in onPlaylistChanged callback", e);
            }
        }
    }

    // ==================== 释放资源 ====================

    /**
     * 释放播放器资源
     */
    public void release() {
        if (!isInitialized) return;

        // 停止进度监听
        stopProgressLoop();

        // 释放歌词管理器
        if (lyricSyncManager != null) {
            lyricSyncManager.release();
        }

        // 释放播放引擎
        if (playerEngine != null) {
            playerEngine.release();
        }

        // 释放 MediaSession
        if (mediaSessionManager != null) {
            mediaSessionManager.release();
        }

        // 清空回调
        playerStateCallbacks.clear();
        progressCallback = null;
        lyricCallback = null;

        isInitialized = false;
    }

    // ==================== 内部方法（关键修复）====================

    /**
     * 设置播放器监听器 - 修复回调问题
     * 关键修复：新增 onIsPlayingChanged 监听，这是最可靠的播放状态监听
     */
    private void setupPlayerListeners() {
        playerEngine.addListener(new Player.Listener() {
            
            /**
             * 关键修复：新增 onIsPlayingChanged 监听
             * 这是 ExoPlayer 2.10+ 提供的专门用于监听播放状态变化的回调
             * 无论何种原因导致播放状态变化，都会触发此回调
             */
            @Override
            public void onIsPlayingChanged(boolean isPlaying) {
                Log.d(TAG, "onIsPlayingChanged: " + isPlaying);
                MusicTrack currentTrack = getCurrentTrack();
                if (currentTrack == null) return;
                
                if (isPlaying) {
                    notifyPlayStart(currentTrack);
                } else {
                    // 只有在非停止状态下才通知暂停
                    if (playerEngine.getPlaybackState() != Player.STATE_IDLE) {
                        notifyPlayPause(currentTrack);
                    }
                }
            }

            @Override
            public void onPlaybackStateChanged(int playbackState) {
                Log.d(TAG, "onPlaybackStateChanged: " + playbackState);
                switch (playbackState) {
                    case Player.STATE_IDLE:
                        Log.d(TAG, "Player state: IDLE");
                        break;
                    case Player.STATE_BUFFERING:
                        Log.d(TAG, "Player state: BUFFERING");
                        break;
                    case Player.STATE_READY:
                        Log.d(TAG, "Player state: READY");
                        // 现在主要靠 onIsPlayingChanged 处理播放状态
                        break;
                    case Player.STATE_ENDED:
                        Log.d(TAG, "Player state: ENDED");
                        break;
                }
            }

            @Override
            public void onPlayWhenReadyChanged(boolean playWhenReady, int reason) {
                Log.d(TAG, "onPlayWhenReadyChanged: " + playWhenReady + ", reason=" + reason);
                // 现在主要靠 onIsPlayingChanged 处理，这里作为备用和日志记录
            }

            @Override
            public void onMediaItemTransition(@Nullable MediaItem mediaItem, int reason) {
                Log.d(TAG, "onMediaItemTransition, reason=" + reason);
                if (reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO) {
                    MusicTrack completedTrack = MusicTrack.fromMediaItem(mediaItem);
                    if (completedTrack != null) {
                        notifyPlayComplete(completedTrack);
                    }
                    // 自动播放下一首
                    next();
                } else if (reason == Player.MEDIA_ITEM_TRANSITION_REASON_SEEK) {
                    // 用户手动切换或代码跳转
                    MusicTrack track = MusicTrack.fromMediaItem(mediaItem);
                    if (track != null) {
                        notifyPlayStart(track);
                    }
                    // 切换歌曲时加载新歌的歌词
                    loadCurrentTrackLyric();
                }
            }

            @Override
            public void onPlayerError(PlaybackException error) {
                MusicTrack currentTrack = getCurrentTrack();
                if (currentTrack != null) {
                    notifyPlayError(currentTrack, error.errorCode, error.getMessage());
                }
            }
        });
    }

    /**
     * 启动进度循环监听
     */
    private void startProgressLoop() {
        stopProgressLoop();

        progressRunnable = new Runnable() {
            @Override
            public void run() {
                if (!isInitialized) return;

                long currentPos = playerEngine.getCurrentPosition();
                long duration = playerEngine.getDuration();
                int percent = duration > 0 ? (int) (currentPos * 100 / duration) : 0;

                // 更新歌词同步
                if (playerEngine.isPlaying()) {
                    lyricSyncManager.startSync(new LyricSyncManager.PositionProvider() {
                        @Override
                        public long getCurrentPosition() {
                            return playerEngine.getCurrentPosition();
                        }
                    });
                } else {
                    lyricSyncManager.stopSync();
                }

                if (progressCallback != null) {
                    progressCallback.onProgressUpdate(currentPos, duration, percent);
                }

                progressHandler.postDelayed(this, PROGRESS_UPDATE_INTERVAL);
            }
        };

        progressHandler.post(progressRunnable);
    }

    /**
     * 停止进度循环监听
     */
    private void stopProgressLoop() {
        if (progressRunnable != null) {
            progressHandler.removeCallbacks(progressRunnable);
            progressRunnable = null;
        }
    }

    // ==================== 辅助方法 ====================

    /**
     * 检查播放器是否处于暂停状态
     * @return true 表示已暂停（已准备好但未播放），false 表示正在播放或未准备好
     */
    public boolean isPaused() {
        return isInitialized && playerEngine.isPaused();
    }

    /**
     * 获取当前播放状态
     * @return 0-未初始化/空闲, 1-播放中, 2-暂停, 3-缓冲中, 4-已结束
     */
    public int getPlaybackState() {
        if (!isInitialized) return 0;
        return playerEngine.getPlaybackState();
    }

    public boolean isPlaying() {
        return isInitialized && playerEngine.isPlaying();
    }

    public boolean isInitialized() {
        return isInitialized;
    }

    public PlayMode getCurrentPlayMode() {
        return currentPlayMode;
    }

    public long getCurrentProgress() {
        return isInitialized ? playerEngine.getCurrentPosition() : 0;
    }

    public long getDuration() {
        return isInitialized ? playerEngine.getDuration() : 0;
    }
}
