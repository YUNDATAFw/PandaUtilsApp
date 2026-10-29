package cn.panda.utils.library.MusicPlayer.config;

/**
 * 播放器配置类
 * 使用构建者模式创建，支持缓存、预加载、音质等配置
 */
public class PlayerConfig {
    // 缓存配置
    private boolean enableCache;           // 是否启用边播边缓存
    private long maxCacheSize;             // 最大缓存大小（字节），默认 512MB
    private String cacheDir;               // 缓存目录路径
    private boolean enablePreload;         // 是否启用预加载

    // 音频配置
    private int audioQuality;              // 音质等级（0-标准，1-高品质，2-无损）
    private boolean enableEqualizer;       // 是否启用均衡器
    private boolean enableAudioFocus;      // 是否处理音频焦点

    // 预加载配置
    private int preloadCount;              // 预加载歌曲数量（默认 2 首）
    private long preloadCacheSize;         // 预加载缓存大小

    // MediaSession 配置
    private boolean enableMediaSession;    // 是否启用 MediaSession（后台播放必需）
    private String notificationChannelId;  // 通知渠道 ID

    private PlayerConfig(Builder builder) {
        this.enableCache = builder.enableCache;
        this.maxCacheSize = builder.maxCacheSize;
        this.cacheDir = builder.cacheDir;
        this.enablePreload = builder.enablePreload;
        this.audioQuality = builder.audioQuality;
        this.enableEqualizer = builder.enableEqualizer;
        this.enableAudioFocus = builder.enableAudioFocus;
        this.preloadCount = builder.preloadCount;
        this.preloadCacheSize = builder.preloadCacheSize;
        this.enableMediaSession = builder.enableMediaSession;
        this.notificationChannelId = builder.notificationChannelId;
    }

    public static Builder builder() {
        return new Builder();
    }

    public static class Builder {
        private boolean enableCache = true;
        private long maxCacheSize = 512 * 1024 * 1024;  // 512MB
        private String cacheDir = null;
        private boolean enablePreload = true;
        private int audioQuality = 0;
        private boolean enableEqualizer = false;
        private boolean enableAudioFocus = true;
        private int preloadCount = 2;
        private long preloadCacheSize = 50 * 1024 * 1024; // 50MB
        private boolean enableMediaSession = true;
        private String notificationChannelId = "music_player_channel";

        public Builder setCacheEnabled(boolean enable) {
            this.enableCache = enable;
            return this;
        }

        public Builder setMaxCacheSize(long sizeBytes) {
            this.maxCacheSize = sizeBytes;
            return this;
        }

        public Builder setCacheDirectory(String path) {
            this.cacheDir = path;
            return this;
        }

        public Builder setPreloadEnabled(boolean enable) {
            this.enablePreload = enable;
            return this;
        }

        public Builder setAudioQuality(int quality) {
            this.audioQuality = quality;
            return this;
        }

        public Builder setEnableEqualizer(boolean enable) {
            this.enableEqualizer = enable;
            return this;
        }

        public Builder setEnableAudioFocus(boolean enable) {
            this.enableAudioFocus = enable;
            return this;
        }

        public Builder setPreloadCount(int count) {
            this.preloadCount = count;
            return this;
        }

        public Builder setEnableMediaSession(boolean enable) {
            this.enableMediaSession = enable;
            return this;
        }

        public Builder setNotificationChannelId(String channelId) {
            this.notificationChannelId = channelId;
            return this;
        }

        public PlayerConfig build() {
            return new PlayerConfig(this);
        }
    }

    // Getters
    public boolean isEnableCache() {
        return enableCache;
    }

    public long getMaxCacheSize() {
        return maxCacheSize;
    }

    public String getCacheDir() {
        return cacheDir;
    }

    public boolean isEnablePreload() {
        return enablePreload;
    }

    public int getAudioQuality() {
        return audioQuality;
    }

    public boolean isEnableEqualizer() {
        return enableEqualizer;
    }

    public boolean isEnableAudioFocus() {
        return enableAudioFocus;
    }

    public int getPreloadCount() {
        return preloadCount;
    }

    public long getPreloadCacheSize() {
        return preloadCacheSize;
    }

    public boolean isEnableMediaSession() {
        return enableMediaSession;
    }

    public String getNotificationChannelId() {
        return notificationChannelId;
    }
}