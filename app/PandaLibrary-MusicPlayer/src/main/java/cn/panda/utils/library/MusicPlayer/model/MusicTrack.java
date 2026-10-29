package cn.panda.utils.library.MusicPlayer.model;

import android.net.Uri;
import android.os.Bundle;
import android.os.Parcel;
import android.os.Parcelable;

import androidx.media3.common.MediaItem;
import androidx.media3.common.MediaMetadata;

import java.io.Serializable;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;

/**
 * 音乐实体类
 * 用于映射到 ExoPlayer 的 MediaItem，包含所有音乐元数据
 */
public class MusicTrack implements Serializable, Parcelable {
    private String trackId;           // 唯一标识（必需，用于列表管理）
    private String title;             // 歌曲名
    private String artist;            // 艺术家
    private String album;             // 专辑名
    private String coverUrl;          // 封面图 URL
    private String audioUrl;          // 音频 URL（必需）
    private long duration;            // 时长（毫秒）
    private String lyricText;         // LRC 格式歌词文本
    private Map<String, String> extras; // 扩展字段（用于携带业务数据）

    protected MusicTrack(Parcel in) {
        trackId = in.readString();
        title = in.readString();
        artist = in.readString();
        album = in.readString();
        coverUrl = in.readString();
        audioUrl = in.readString();
        duration = in.readLong();
        lyricText = in.readString();
        extras = (Map<String, String>) in.readSerializable();
    }

    public static final Creator<MusicTrack> CREATOR = new Creator<MusicTrack>() {
        @Override
        public MusicTrack createFromParcel(Parcel in) {
            return new MusicTrack(in);
        }

        @Override
        public MusicTrack[] newArray(int size) {
            return new MusicTrack[size];
        }
    };

    private MusicTrack(Builder builder) {
        this.trackId = builder.trackId;
        this.title = builder.title;
        this.artist = builder.artist;
        this.album = builder.album;
        this.coverUrl = builder.coverUrl;
        this.audioUrl = builder.audioUrl;
        this.duration = builder.duration;
        this.lyricText = builder.lyricText;
        this.extras = builder.extras != null ? builder.extras : new HashMap<>();
    }

    public static Builder builder() {
        return new Builder();
    }

    /**
     * 转换为 ExoPlayer 的 MediaItem
     * 使用 trackId 作为 MediaItem 的 mediaId，便于列表管理
     */
    public MediaItem toMediaItem() {
        MediaItem.Builder builder = new MediaItem.Builder()
                .setMediaId(trackId)  // 关键：使用 trackId 作为唯一标识
                .setUri(audioUrl)
                .setMediaMetadata(
                        new MediaMetadata.Builder()
                                .setTitle(title)
                                .setArtist(artist)
                                .setAlbumTitle(album)
                                .setArtworkUri(coverUrl != null ? Uri.parse(coverUrl) : null)
                                .setDurationMs(duration)
                                .build()
                );

        // 将原始 MusicTrack 存入 extras，便于后续取出
        Bundle extrasBundle = new Bundle();
        extrasBundle.putSerializable("music_track", this);
        builder.setRequestMetadata(
                new MediaItem.RequestMetadata.Builder()
                        .setExtras(extrasBundle)
                        .build()
        );

        return builder.build();
    }

    /**
     * 从 MediaItem 还原 MusicTrack
     */
    public static MusicTrack fromMediaItem(MediaItem mediaItem) {
        Bundle extras = mediaItem.requestMetadata.extras;
        if (extras != null && extras.containsKey("music_track")) {
            return (MusicTrack) extras.getSerializable("music_track");
        }

        // 如果没有存入 extras，则从 MediaMetadata 重建
        return MusicTrack.builder()
                .setTrackId(mediaItem.mediaId)
                .setTitle(mediaItem.mediaMetadata.title != null ?
                        mediaItem.mediaMetadata.title.toString() : null)
                .setArtist(mediaItem.mediaMetadata.artist != null ?
                        mediaItem.mediaMetadata.artist.toString() : null)
                .setAlbum(mediaItem.mediaMetadata.albumTitle != null ?
                        mediaItem.mediaMetadata.albumTitle.toString() : null)
                .setAudioUrl(mediaItem.localConfiguration != null ?
                        mediaItem.localConfiguration.uri.toString() : null)
                .setDuration(mediaItem.mediaMetadata.durationMs != null ?
                        mediaItem.mediaMetadata.durationMs : 0)
                .build();
    }

    // Builder 类
    public static class Builder {
        private String trackId;
        private String title;
        private String artist;
        private String album;
        private String coverUrl;
        private String audioUrl;
        private long duration;
        private String lyricText;
        private Map<String, String> extras;

        public Builder setTrackId(String trackId) {
            this.trackId = trackId;
            return this;
        }

        public Builder setTitle(String title) {
            this.title = title;
            return this;
        }

        public Builder setArtist(String artist) {
            this.artist = artist;
            return this;
        }

        public Builder setAlbum(String album) {
            this.album = album;
            return this;
        }

        public Builder setCoverUrl(String coverUrl) {
            this.coverUrl = coverUrl;
            return this;
        }

        public Builder setAudioUrl(String audioUrl) {
            this.audioUrl = audioUrl;
            return this;
        }

        public Builder setDuration(long durationMs) {
            this.duration = durationMs;
            return this;
        }

        public Builder setLyricText(String lyricText) {
            this.lyricText = lyricText;
            return this;
        }

        public Builder setExtras(Map<String, String> extras) {
            this.extras = extras;
            return this;
        }

        public MusicTrack build() {
            if (trackId == null || trackId.isEmpty()) {
                throw new IllegalArgumentException("trackId cannot be null or empty");
            }
            if (audioUrl == null || audioUrl.isEmpty()) {
                throw new IllegalArgumentException("audioUrl cannot be null or empty");
            }
            return new MusicTrack(this);
        }
    }

    // Getters
    public String getTrackId() {
        return trackId;
    }

    public String getTitle() {
        return title;
    }

    public String getArtist() {
        return artist;
    }

    public String getAlbum() {
        return album;
    }

    public String getCoverUrl() {
        return coverUrl;
    }

    public String getAudioUrl() {
        return audioUrl;
    }

    public long getDuration() {
        return duration;
    }

    public String getLyricText() {
        return lyricText;
    }

    public Map<String, String> getExtras() {
        return extras;
    }

    // 实现 equals 和 hashCode，基于 trackId 判断相等性
    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (o == null || getClass() != o.getClass()) return false;
        MusicTrack that = (MusicTrack) o;
        return Objects.equals(trackId, that.trackId);
    }

    @Override
    public int hashCode() {
        return Objects.hash(trackId);
    }

    @Override
    public int describeContents() {
        return 0;
    }

    @Override
    public void writeToParcel(Parcel dest, int flags) {
        dest.writeString(trackId);
        dest.writeString(title);
        dest.writeString(artist);
        dest.writeString(album);
        dest.writeString(coverUrl);
        dest.writeString(audioUrl);
        dest.writeLong(duration);
        dest.writeString(lyricText);
        dest.writeSerializable((java.io.Serializable) extras);
    }
}