package cn.panda.utils.library.MusicPlayer.exception;

/**
 * 播放器异常封装
 */
public class PlayerException extends RuntimeException {
    public static final int ERROR_INIT = 1001;      // 初始化失败
    public static final int ERROR_PLAY = 1002;      // 播放失败
    public static final int ERROR_CACHE = 1003;     // 缓存错误
    public static final int ERROR_AUDIO_FOCUS = 1004;// 音频焦点错误
    public static final int ERROR_MEDIA_SESSION = 1005;// MediaSession错误

    private final int errorCode;

    public PlayerException(int errorCode, String message) {
        super(message);
        this.errorCode = errorCode;
    }

    public PlayerException(int errorCode, String message, Throwable cause) {
        super(message, cause);
        this.errorCode = errorCode;
    }

    public int getErrorCode() {
        return errorCode;
    }
}