package cn.panda.utils.library.MusicPlayer.core;

import android.content.Context;

import androidx.media3.common.AudioAttributes;
import androidx.media3.common.C;
import androidx.media3.common.MediaItem;
import androidx.media3.common.PlaybackParameters;
import androidx.media3.common.Player;
import androidx.media3.exoplayer.ExoPlayer;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import cn.panda.utils.library.MusicPlayer.config.PlayerConfig;

/**
 * ExoPlayer 引擎封装
 * 内部类，不对外暴露，通过 MusicPlayerManager 调用
 */
class PlayerEngine {
    private static final String TAG = "PlayerEngine";

    private ExoPlayer exoPlayer;
    private CacheManager cacheManager;
    private PlayerConfig config;

    // 监听器集合
    private final List<Player.Listener> listeners = new CopyOnWriteArrayList<>();

    void initialize(Context context, PlayerConfig config) {
        this.config = config;

        // 初始化缓存
        if (config.isEnableCache()) {
            cacheManager = CacheManager.getInstance();
            cacheManager.initialize(context, config);
        }

        // 构建 ExoPlayer
        ExoPlayer.Builder builder = new ExoPlayer.Builder(context);

        // 音频焦点处理
        if (config.isEnableAudioFocus()) {
            AudioAttributes audioAttributes = new AudioAttributes.Builder()
                    .setUsage(C.USAGE_MEDIA)
                    .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
                    .build();
            builder.setAudioAttributes(audioAttributes, true);
        }

        // 启用均衡器
        if (config.isEnableEqualizer()) {
            // 通过 AudioProcessor 实现，需自定义 RenderersFactory
            // 这里简化处理，实际项目中可扩展
        }

        exoPlayer = builder.build();

        // 设置重复模式（由 PlayListManager 控制，这里默认不重复）
        exoPlayer.setRepeatMode(Player.REPEAT_MODE_OFF);
    }

    /**
     * 设置播放列表到 ExoPlayer
     */
    void setPlaylist(List<MediaItem> mediaItems, int startIndex) {
        if (exoPlayer == null) return;

        exoPlayer.setMediaItems(mediaItems, startIndex, 0);
        exoPlayer.prepare();
    }

    /**
     * 添加单个 MediaItem
     */
    void addMediaItem(MediaItem mediaItem) {
        if (exoPlayer != null) {
            exoPlayer.addMediaItem(mediaItem);
        }
    }

    /**
     * 移除指定索引
     */
    void removeMediaItem(int index) {
        if (exoPlayer != null && index >= 0 && index < exoPlayer.getMediaItemCount()) {
            exoPlayer.removeMediaItem(index);
        }
    }

    /**
     * 移动到指定索引
     */
    void moveMediaItem(int currentIndex, int newIndex) {
        if (exoPlayer != null) {
            exoPlayer.moveMediaItem(currentIndex, newIndex);
        }
    }

    void play() {
        if (exoPlayer != null) {
            exoPlayer.play();
        }
    }

    void pause() {
        if (exoPlayer != null) {
            exoPlayer.pause();
        }
    }

    void stop() {
        if (exoPlayer != null) {
            exoPlayer.stop();
        }
    }

    void seekTo(long positionMs) {
        if (exoPlayer != null) {
            exoPlayer.seekTo(positionMs);
        }
    }

    void seekTo(int windowIndex, long positionMs) {
        if (exoPlayer != null) {
            exoPlayer.seekTo(windowIndex, positionMs);
        }
    }

    void skipToNext() {
        if (exoPlayer != null) {
            exoPlayer.seekToNext();
        }
    }

    void skipToPrevious() {
        if (exoPlayer != null) {
            exoPlayer.seekToPrevious();
        }
    }

    boolean isPlaying() {
        return exoPlayer != null && exoPlayer.isPlaying();
    }

    boolean isPaused() {
        return exoPlayer != null &&
                exoPlayer.getPlaybackState() == Player.STATE_READY &&
                !exoPlayer.isPlaying();
    }

    long getCurrentPosition() {
        return exoPlayer != null ? exoPlayer.getCurrentPosition() : 0;
    }

    long getDuration() {
        return exoPlayer != null ? exoPlayer.getDuration() : 0;
    }

    int getCurrentWindowIndex() {
        return exoPlayer != null ? exoPlayer.getCurrentWindowIndex() : -1;
    }

    MediaItem getCurrentMediaItem() {
        return exoPlayer != null ? exoPlayer.getCurrentMediaItem() : null;
    }

    void setRepeatMode(int repeatMode) {
        if (exoPlayer != null) {
            exoPlayer.setRepeatMode(repeatMode);
        }
    }

    void setShuffleModeEnabled(boolean enabled) {
        if (exoPlayer != null) {
            exoPlayer.setShuffleModeEnabled(enabled);
        }
    }

    void setPlaybackSpeed(float speed) {
        if (exoPlayer != null) {
            exoPlayer.setPlaybackParameters(new PlaybackParameters(speed));
        }
    }

    void addListener(Player.Listener listener) {
        if (exoPlayer != null) {
            exoPlayer.addListener(listener);
            listeners.add(listener);
        }
    }

    void removeListener(Player.Listener listener) {
        if (exoPlayer != null) {
            exoPlayer.removeListener(listener);
            listeners.remove(listener);
        }
    }

    ExoPlayer getExoPlayer() {
        return exoPlayer;
    }

    void release() {
        if (exoPlayer != null) {
            // 移除所有监听器
            for (Player.Listener listener : listeners) {
                exoPlayer.removeListener(listener);
            }
            listeners.clear();

            exoPlayer.release();
            exoPlayer = null;
        }

        if (cacheManager != null) {
            cacheManager.release();
        }
    }

    /**
     * 在指定位置插入 MediaItem
     */
    void addMediaItem(int index, MediaItem mediaItem) {
        if (exoPlayer != null && index >= 0 && index <= exoPlayer.getMediaItemCount()) {
            exoPlayer.addMediaItem(index, mediaItem);
        }
    }

    /**
     * 获取 ExoPlayer 原始播放状态
     */
    int getPlaybackState() {
        return exoPlayer != null ? exoPlayer.getPlaybackState() : Player.STATE_IDLE;
    }

}