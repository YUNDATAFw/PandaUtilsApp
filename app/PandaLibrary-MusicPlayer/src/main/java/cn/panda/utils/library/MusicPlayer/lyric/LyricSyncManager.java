package cn.panda.utils.library.MusicPlayer.lyric;

import android.os.Handler;
import android.os.Looper;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import cn.panda.utils.library.MusicPlayer.callback.LyricCallback;
import cn.panda.utils.library.MusicPlayer.model.LyricLine;

/**
 * 歌词同步管理器
 * 负责歌词解析、时间同步、回调分发
 */
public class LyricSyncManager {
    private static final String TAG = "LyricSyncManager";
    private static final long UPDATE_INTERVAL = 100; // 更新间隔 100ms

    private Handler syncHandler;
    private Runnable syncRunnable;
    private List<LyricLine> lyricLines;
    private LyricCallback lyricCallback;

    private int currentLineIndex = -1;
    private long currentPositionMs = 0;
    private boolean isRunning = false;

    // 进度获取接口（由外部实现，通常是播放器）
    public interface PositionProvider {
        long getCurrentPosition();
    }
    private PositionProvider positionProvider;

    public LyricSyncManager() {
        this.syncHandler = new Handler(Looper.getMainLooper());
        this.lyricLines = new CopyOnWriteArrayList<>();
    }

    /**
     * 设置歌词内容并解析
     * @param lrcText LRC格式歌词文本
     */
    public void setLyric(String lrcText) {
        stopSync();
        currentLineIndex = -1;

        if (lrcText == null || lrcText.isEmpty()) {
            lyricLines.clear();
            if (lyricCallback != null) {
                lyricCallback.onLyricLoaded(lyricLines);
            }
            return;
        }

        // 解析歌词（支持 [00:39.51] 和 [00:39.510]）
        lyricLines = LyricParser.parse(lrcText);

        if (lyricCallback != null) {
            lyricCallback.onLyricLoaded(lyricLines);
        }

        // 如果正在播放，立即同步一次
        if (isRunning) {
            syncLyric();
        }
    }

    /**
     * 开始歌词同步
     */
    public void startSync(PositionProvider provider) {
        this.positionProvider = provider;
        if (isRunning) return;

        isRunning = true;
        startSyncLoop();
    }

    /**
     * 停止歌词同步
     */
    public void stopSync() {
        isRunning = false;
        if (syncRunnable != null) {
            syncHandler.removeCallbacks(syncRunnable);
        }
    }

    /**
     * 跳转到指定位置（用于用户拖动进度条时）
     */
    public void seekTo(long positionMs) {
        this.currentPositionMs = positionMs;
        if (!lyricLines.isEmpty()) {
            int newIndex = LyricParser.findCurrentLineIndex(lyricLines, positionMs);
            updateCurrentLine(newIndex);
        }
    }

    /**
     * 设置歌词回调
     */
    public void setLyricCallback(LyricCallback callback) {
        this.lyricCallback = callback;
    }

    /**
     * 获取当前歌词列表
     */
    public List<LyricLine> getLyricLines() {
        return lyricLines;
    }

    /**
     * 获取当前行索引
     */
    public int getCurrentLineIndex() {
        return currentLineIndex;
    }

    /**
     * 获取当前行歌词
     */
    public LyricLine getCurrentLine() {
        if (currentLineIndex >= 0 && currentLineIndex < lyricLines.size()) {
            return lyricLines.get(currentLineIndex);
        }
        return null;
    }

    /**
     * 启动同步循环
     */
    private void startSyncLoop() {
        syncRunnable = new Runnable() {
            @Override
            public void run() {
                if (!isRunning) return;

                syncLyric();
                syncHandler.postDelayed(this, UPDATE_INTERVAL);
            }
        };
        syncHandler.post(syncRunnable);
    }

    /**
     * 执行同步
     */
    private void syncLyric() {
        if (positionProvider == null || lyricLines.isEmpty()) return;

        long position = positionProvider.getCurrentPosition();
        if (position < 0) position = 0;

        currentPositionMs = position;

        int newIndex = LyricParser.findCurrentLineIndex(lyricLines, position);

        // 只有当行号变化时才回调
        if (newIndex != currentLineIndex) {
            updateCurrentLine(newIndex);
        }
    }

    /**
     * 更新当前行并回调
     */
    private void updateCurrentLine(int newIndex) {
        currentLineIndex = newIndex;

        if (lyricCallback != null && newIndex >= 0 && newIndex < lyricLines.size()) {
            LyricLine currentLine = lyricLines.get(newIndex);
            lyricCallback.onLyricUpdate(newIndex, currentLine);
        }
    }

    /**
     * 释放资源
     */
    public void release() {
        stopSync();
        lyricLines.clear();
        lyricCallback = null;
        positionProvider = null;
    }
}
