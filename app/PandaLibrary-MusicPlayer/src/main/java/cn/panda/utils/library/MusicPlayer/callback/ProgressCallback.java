package cn.panda.utils.library.MusicPlayer.callback;

/**
 * 播放进度回调
 */
public interface ProgressCallback {
    /**
     * 进度更新
     * @param currentPosition 当前进度（毫秒）
     * @param duration 总时长（毫秒）
     * @param percent 进度百分比（0-100）
     */
    void onProgressUpdate(long currentPosition, long duration, int percent);
}