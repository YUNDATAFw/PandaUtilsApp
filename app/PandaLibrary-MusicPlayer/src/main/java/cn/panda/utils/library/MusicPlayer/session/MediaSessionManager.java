package cn.panda.utils.library.MusicPlayer.session;

import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.os.Build;

import androidx.media3.common.Player;
import androidx.media3.session.MediaSession;

/**
 * MediaSession 管理（后台播放必需）
 */
public class MediaSessionManager {
    private MediaSession mediaSession;

    /**
     * 初始化 MediaSession
     */
    public void initialize(Context context, Player player) {
        if (mediaSession != null) return;

        // 创建 MediaSession
        MediaSession.Builder builder = new MediaSession.Builder(context, player);

        // 创建启动应用的 PendingIntent（替换为你的主 Activity）
        Intent intent = context.getPackageManager().getLaunchIntentForPackage(context.getPackageName());
        if (intent != null) {
            intent.setFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
            int flags = Build.VERSION.SDK_INT >= Build.VERSION_CODES.M
                    ? PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT
                    : PendingIntent.FLAG_UPDATE_CURRENT;
            PendingIntent pendingIntent = PendingIntent.getActivity(context, 0, intent, flags);
            builder.setSessionActivity(pendingIntent);
        }

        mediaSession = builder.build();
    }

    /**
     * 获取 MediaSession 实例
     */
    public MediaSession getMediaSession() {
        return mediaSession;
    }

    /**
     * 释放 MediaSession
     */
    public void release() {
        if (mediaSession != null) {
            mediaSession.release();
            mediaSession = null;
        }
    }
}
