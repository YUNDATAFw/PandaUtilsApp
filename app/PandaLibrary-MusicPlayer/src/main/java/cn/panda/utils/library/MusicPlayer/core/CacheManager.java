package cn.panda.utils.library.MusicPlayer.core;

import android.content.Context;
import android.net.Uri;
import android.util.Log;

import androidx.media3.database.StandaloneDatabaseProvider;
import androidx.media3.datasource.DefaultDataSource;
import androidx.media3.datasource.cache.CacheDataSource;
import androidx.media3.datasource.cache.CacheWriter;
import androidx.media3.datasource.cache.LeastRecentlyUsedCacheEvictor;
import androidx.media3.datasource.cache.SimpleCache;
import androidx.media3.datasource.DataSpec;

import java.io.File;
import java.io.IOException;

import cn.panda.utils.library.MusicPlayer.config.PlayerConfig;

/**
 * 缓存管理器
 * 封装 ExoPlayer 的 SimpleCache，实现音频边播边缓存
 */
public class CacheManager {
    private static final String TAG = "CacheManager";
    private static final String DEFAULT_CACHE_DIR = "audio_cache";
    private static final long DEFAULT_MAX_CACHE_SIZE = 512 * 1024 * 1024; // 512MB

    private static CacheManager instance;
    private SimpleCache cache;
    private CacheDataSource.Factory cacheDataSourceFactory;
    private StandaloneDatabaseProvider databaseProvider;

    private CacheManager() {
    }

    public static synchronized CacheManager getInstance() {
        if (instance == null) {
            instance = new CacheManager();
        }
        return instance;
    }

    /**
     * 初始化缓存（必须在后台线程调用，避免 ANR）
     */
    public void initialize(Context context, PlayerConfig config) {
        if (cache != null) return;

        File cacheDir = config.getCacheDir() != null ?
                new File(config.getCacheDir()) :
                new File(context.getCacheDir(), DEFAULT_CACHE_DIR);

        if (!cacheDir.exists()) {
            cacheDir.mkdirs();
        }

        long maxSize = config.getMaxCacheSize() > 0 ?
                config.getMaxCacheSize() : DEFAULT_MAX_CACHE_SIZE;

        databaseProvider = new StandaloneDatabaseProvider(context);

        // 使用 LRU 淘汰策略
        LeastRecentlyUsedCacheEvictor evictor = new LeastRecentlyUsedCacheEvictor(maxSize);

        cache = new SimpleCache(cacheDir, evictor, databaseProvider);

        // 创建带缓存的数据源工厂
        DefaultDataSource.Factory upstreamFactory = new DefaultDataSource.Factory(context);
        cacheDataSourceFactory = new CacheDataSource.Factory()
                .setCache(cache)
                .setUpstreamDataSourceFactory(upstreamFactory)
                .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR); // 缓存错误时回退到网络
    }

    /**
     * 获取带缓存的数据源工厂
     */
    public CacheDataSource.Factory getCacheDataSourceFactory() {
        if (cacheDataSourceFactory == null) {
            throw new IllegalStateException("CacheManager not initialized");
        }
        return cacheDataSourceFactory;
    }

    /**
     * 预加载指定 URL 的音频（静默缓存，不播放）
     */
    public void preloadAudio(String url, String cacheKey) {
        if (cache == null || isCached(cacheKey)) return;

        // 使用 CacheWriter 进行预加载
        DataSpec dataSpec = new DataSpec.Builder()
                .setUri(Uri.parse(url))
                .setKey(cacheKey)
                .setLength(50 * 1024) // 预加载前 50KB（足够开始播放）
                .build();

        // 在后台线程执行
        new Thread(() -> {
            try {
                CacheDataSource dataSource = cacheDataSourceFactory.createDataSource();
                CacheWriter cacheWriter = new CacheWriter(dataSource, dataSpec, null, null);
                cacheWriter.cache();
            } catch (IOException e) {
                Log.e(TAG, "Preload failed: " + url, e);
            }
        }).start();
    }

    /**
     * 检查是否已缓存
     */
    public boolean isCached(String cacheKey) {
        if (cache == null) return false;
        return !cache.getCachedSpans(cacheKey).isEmpty();
    }

    /**
     * 获取缓存大小
     */
    public long getCacheSize() {
        return cache != null ? cache.getCacheSpace() : 0;
    }

    /**
     * 清除所有缓存
     */
    public void clearCache() {
        if (cache != null) {
            try {
                cache.release();
                cache = null;
            } catch (Exception e) {
                Log.e(TAG, "Clear cache failed", e);
            }
        }
    }

    /**
     * 释放资源
     */
    public void release() {
        if (databaseProvider != null) {
            databaseProvider.close();
        }
        clearCache();
    }
}