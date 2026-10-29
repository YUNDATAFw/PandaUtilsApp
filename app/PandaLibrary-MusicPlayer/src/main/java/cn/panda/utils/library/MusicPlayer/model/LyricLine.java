package cn.panda.utils.library.MusicPlayer.model;

/**
 * 歌词行实体
 */
public class LyricLine {
    private long timeMs;      // 歌词时间戳（毫秒）
    private String text;      // 歌词文本
    private int lineNumber;   // 行号

    public LyricLine(long timeMs, String text, int lineNumber) {
        this.timeMs = timeMs;
        this.text = text;
        this.lineNumber = lineNumber;
    }

    // Getters & Setters
    public long getTimeMs() {
        return timeMs;
    }

    public void setTimeMs(long timeMs) {
        this.timeMs = timeMs;
    }

    public String getText() {
        return text;
    }

    public void setText(String text) {
        this.text = text;
    }

    public int getLineNumber() {
        return lineNumber;
    }

    public void setLineNumber(int lineNumber) {
        this.lineNumber = lineNumber;
    }
}