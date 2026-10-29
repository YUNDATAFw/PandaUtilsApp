package cn.panda.utils.library.MusicPlayer.callback;

import cn.panda.utils.library.MusicPlayer.model.MusicTrack;
import cn.panda.utils.library.MusicPlayer.playlist.PlayMode;

/**
 * 播放状态回调
 */
public interface PlayerStateCallback {
    /**
     * 播放开始/歌曲切换
     */
    void onPlayStart(MusicTrack track);
    
    /**
     * 播放状态变化
     */
    void onPlayStateChanged(boolean isPlaying, MusicTrack track);

    /**
     * 播放暂停
     */
    void onPlayPause(MusicTrack track);

    /**
     * 播放停止
     */
    void onPlayStop();

    /**
     * 播放完成
     */
    void onPlayComplete(MusicTrack track);

    /**
     * 播放错误
     */
    void onPlayError(MusicTrack track, int errorCode, String errorMsg);

    /**
     * 播放模式改变
     */
    void onPlayModeChange(PlayMode playMode);

    /**
     * 播放列表改变
     */
    void onPlaylistChanged();
}
