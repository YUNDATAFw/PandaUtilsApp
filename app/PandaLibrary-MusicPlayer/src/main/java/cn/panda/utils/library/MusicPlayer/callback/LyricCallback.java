package cn.panda.utils.library.MusicPlayer.callback;

import java.util.List;

import cn.panda.utils.library.MusicPlayer.model.LyricLine;

/**
 * 歌词同步回调
 */
public interface LyricCallback {
    /**
     * 歌词加载完成
     */
    void onLyricLoaded(List<LyricLine> lyricLines);

    /**
     * 歌词进度更新
     */
    void onLyricUpdate(int currentLineIndex, LyricLine currentLine);

    /**
     * 歌词加载失败
     */
    void onLyricLoadError(String errorMsg);
}