package cn.panda.utils.library.MusicPlayer.playlist;

/**
 * 播放模式枚举
 */
public enum PlayMode {
    SEQUENCE(0),    // 顺序播放
    LOOP_LIST(1),   // 列表循环
    LOOP_SINGLE(2), // 单曲循环
    RANDOM(3);      // 随机播放

    private final int mode;

    PlayMode(int mode) {
        this.mode = mode;
    }

    public int getMode() {
        return mode;
    }

    public static PlayMode fromInt(int mode) {
        switch (mode) {
            case 1: return LOOP_LIST;
            case 2: return LOOP_SINGLE;
            case 3: return RANDOM;
            default: return SEQUENCE;
        }
    }
}