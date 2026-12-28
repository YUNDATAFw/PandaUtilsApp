# MusicPlayer 音乐播放模块使用文档

`PandaLibrary-MusicPlayer` 是 PandaUtilsApp 中的 **Java Android Library** 模块，基于 **AndroidX Media3（ExoPlayer 1.9.3）** 封装了一套单例门面式的音乐播放能力，提供播放控制、播放列表管理、播放模式、进度回调、LRC 歌词解析与同步、MediaSession 以及基于 Media3 `SimpleCache` 的缓存管理。

> 本文档内容以仓库源码为准（`app/PandaLibrary-MusicPlayer/src/main/java/cn/panda/utils/library/MusicPlayer/` 下全部源码、`build.gradle.kts`、`AndroidManifest.xml`）。源码中未实现或未接线的能力已在「注意事项与已知局限」中如实标注。

## 目录

- [功能简介](#功能简介)
- [模块信息](#模块信息)
- [快速开始](#快速开始)
- [模块架构](#模块架构)
- [初始化流程](#初始化流程)
- [PlayerConfig 配置项](#playerconfig-配置项)
- [API 参考](#api-参考)
- [回调接口](#回调接口)
- [异常类型](#异常类型)
- [播放流程](#播放流程)
- [完整 Java 示例](#完整-java-示例)
- [注意事项与已知局限](#注意事项与已知局限)
- [相关文档](#相关文档)

## 功能简介

- 全局单例 `MusicPlayerManager`，统一管理播放引擎、播放列表、歌词同步与 MediaSession。
- 基于 Media3 `ExoPlayer`，支持 `setMediaItems` 歌单播放、`play/pause/stop`、上一首/下一首、跳转进度。
- 播放列表管理：按 `trackId` 增删改查、移动、批量添加、索引映射。
- 四种播放模式：顺序播放、列表循环、单曲循环、随机播放。
- 回调体系：多播的 `PlayerStateCallback`、单回调的 `ProgressCallback`（主线程 1 秒轮询）和 `LyricCallback`（100ms 歌词同步）。
- 歌词：解析 `[mm:ss.xx]` / `[mm:ss.xxx]` 标准 LRC，支持一行多时间标签、按时间排序、二分查找当前行。
- MediaSession：配置 `enableMediaSession = true`（默认）时创建 Media3 `MediaSession`。
- 缓存：单例 `CacheManager` 封装 `SimpleCache`（LRU 淘汰）与 `CacheDataSource.Factory`，并提供 `preloadAudio` 预加载入口。

## 模块信息

| 项目 | 值 |
|------|----|
| Gradle 模块路径 | `:app:PandaLibrary-MusicPlayer` |
| 源码目录 | `app/PandaLibrary-MusicPlayer/` |
| namespace | `cn.panda.utils.library.MusicPlayer` |
| 源码包前缀 | `cn.panda.utils.library.MusicPlayer.*`（`core` / `config` / `callback` / `model` / `playlist` / `lyric` / `session` / `exception`） |
| 语言 | Java（source/targetCompatibility = Java 11） |
| compileSdk | 35 |
| minSdk | 24 |
| 主要依赖 | `androidx.media3:media3-exoplayer`、`media3-datasource`、`media3-ui`、`media3-session`、`media3-effect`、`media3-exoplayer-dash`、`media3-exoplayer-hls`（均为 `api`，版本 1.9.3）；`okhttp` 4.12.0（`api`）；`appcompat`、`material`（`implementation`） |
| AndroidManifest | 空 manifest，未声明任何权限、Service 或组件 |

## 快速开始

### 1. Gradle 依赖

仓库 `settings.gradle.kts` 已包含：

```kotlin
include(":app:PandaLibrary-MusicPlayer")
```

方式一：模块工程依赖（推荐，仓库内使用）：

```kotlin
// app/build.gradle.kts
dependencies {
    implementation(project(":app:PandaLibrary-MusicPlayer"))
}
```

方式二：使用 AAR：

```bash
./gradlew :app:PandaLibrary-MusicPlayer:assembleRelease
# 产物：app/PandaLibrary-MusicPlayer/build/outputs/aar/PandaLibrary-MusicPlayer-release.aar
```

将 AAR 放入 `app/libs/` 后引用：

```kotlin
// app/build.gradle.kts
dependencies {
    implementation(files("libs/PandaLibrary-MusicPlayer-release.aar"))
    // 本地 AAR 不会自动解析其传递依赖，需要手动补充 Media3（1.9.3）
    implementation("androidx.media3:media3-exoplayer:1.9.3")
    implementation("androidx.media3:media3-datasource:1.9.3")
    implementation("androidx.media3:media3-session:1.9.3")
    implementation("androidx.media3:media3-ui:1.9.3")
    implementation("androidx.media3:media3-exoplayer-dash:1.9.3")
    implementation("androidx.media3:media3-exoplayer-hls:1.9.3")
    implementation("androidx.media3:media3-effect:1.9.3")
}
```

### 2. 权限与宿主准备

- 模块 manifest 为空。播放网络音频时，宿主 App 需自行声明 `android.permission.INTERNET`。
- 模块未提供前台 Service / 通知实现；若需要真正的后台持续播放，请在宿主 App 侧结合前台服务自行实现并声明相应权限。
- 宿主 `minSdk` 不得低于 24。

### 3. 在 Application 中初始化

`MusicPlayerManager.initialize(context, config)` 按源码注释要求**必须在主线程调用**，且在同一个进程内只需调用一次（重复调用会打印警告并直接返回）：

```java
public class MyApp extends Application {
    @Override
    public void onCreate() {
        super.onCreate();

        PlayerConfig config = PlayerConfig.builder()
                .setCacheEnabled(true)
                .setMaxCacheSize(256L * 1024 * 1024)
                .setEnableAudioFocus(true)
                .setEnableMediaSession(true)
                .build();

        MusicPlayerManager.getInstance().initialize(getApplicationContext(), config);
    }
}
```

### 4. 创建歌曲并播放

```java
MusicTrack track = MusicTrack.builder()
        .setTrackId("1001")                     // 必需，不能为空
        .setTitle("示例歌曲")
        .setArtist("示例歌手")
        .setAlbum("示例专辑")
        .setAudioUrl("https://example.com/a.mp3") // 必需，不能为空
        .setCoverUrl("https://example.com/a.jpg")
        .setDuration(240_000L)                  // 毫秒
        .setLyricText("[00:00.00]示例歌词\n[00:05.00]第二句")
        .build();

MusicPlayerManager player = MusicPlayerManager.getInstance();
player.setPlayList(Collections.singletonList(track), 0);
player.play();
```

## 模块架构

```mermaid
flowchart TD
    APP["业务代码 Activity / Service"] --> MPM["MusicPlayerManager 单例门面 public"]
    MPM --> PE["PlayerEngine 包内可见 非 public"]
    MPM --> PLM["PlayListManager public"]
    MPM --> LSM["LyricSyncManager public"]
    MPM --> MSM["MediaSessionManager public 内部创建"]
    MPM --> CALLBACK["PlayerStateCallback / ProgressCallback / LyricCallback"]
    PE --> EXO["Media3 ExoPlayer public 依赖"]
    PE --> CM["CacheManager 单例 public"]
    CM --> CACHE["Media3 SimpleCache + CacheDataSource.Factory"]
    PLM --> TRACK["MusicTrack / MediaItem"]
    LSM --> PARSER["LyricParser 静态工具"]
    LSM --> LINE["LyricLine"]
    MSM --> SESSION["Media3 MediaSession"]
```

### 类可见性一览

| 类 / 接口 | 包 | 可见性 | 说明 |
|-----------|----|--------|------|
| `MusicPlayerManager` | `cn.panda.utils.library.MusicPlayer.core` | `public` | 对外唯一门面，单例；所有 `public` 方法均可外部调用 |
| `PlayerEngine` | `cn.panda.utils.library.MusicPlayer.core` | 包级私有（非 `public`） | ExoPlayer 封装，仅 `core` 包内可用，外部无法直接调用 |
| `CacheManager` | `cn.panda.utils.library.MusicPlayer.core` | `public` | 单例，可外部通过 `getInstance()` 调用缓存与预加载方法 |
| `PlayerConfig` / `PlayerConfig.Builder` | `cn.panda.utils.library.MusicPlayer.config` | `public` | 播放器配置与构建者 |
| `PlayListManager` | `cn.panda.utils.library.MusicPlayer.playlist` | `public` | 歌单管理器，可独立使用，但门面内部已持有一个实例 |
| `PlayMode` | `cn.panda.utils.library.MusicPlayer.playlist` | `public enum` | 播放模式枚举 |
| `MusicTrack` / `MusicTrack.Builder` | `cn.panda.utils.library.MusicPlayer.model` | `public` | 歌曲实体，`Serializable` + `Parcelable` |
| `LyricLine` | `cn.panda.utils.library.MusicPlayer.model` | `public` | 歌词行实体 |
| `LyricParser` | `cn.panda.utils.library.MusicPlayer.lyric` | `public` | 歌词解析静态工具 |
| `LyricSyncManager` | `cn.panda.utils.library.MusicPlayer.lyric` | `public` | 歌词同步管理器，可由 `MusicPlayerManager.getLyricSyncManager()` 获取 |
| `PlayerStateCallback` / `ProgressCallback` / `LyricCallback` | `cn.panda.utils.library.MusicPlayer.callback` | `public interface` | 回调接口 |
| `MediaSessionManager` | `cn.panda.utils.library.MusicPlayer.session` | `public` | 可独立 `new` 使用；`MusicPlayerManager` 内部的实例未暴露 getter |
| `PlayerException` | `cn.panda.utils.library.MusicPlayer.exception` | `public` | 运行时异常封装 |
| `PlayList` | `cn.panda.utils.library.MusicPlayer.playlist` | 无类 | `PlayList.java` 为 **0 字节空文件**，未被任何源码引用 |

## 初始化流程

`MusicPlayerManager.initialize(Context context, PlayerConfig config)` 的实际执行顺序：

1. 若 `isInitialized == true`，打印 `Already initialized` 警告并返回；不校验 `config` 是否为 `null`（为 `null` 会在后续抛 `NullPointerException`）。
2. 保存 `applicationContext` 与 `config`。
3. 创建 `PlayerEngine` 并调用 `playerEngine.initialize(applicationContext, config)`：
   - 若 `enableCache == true`：获取 `CacheManager` 单例并 `initialize(context, config)`（同步创建 `SimpleCache` 与 `CacheDataSource.Factory`）。
   - 创建 `ExoPlayer.Builder(context)`；若 `enableAudioFocus == true`，设置 `USAGE_MEDIA` / `AUDIO_CONTENT_TYPE_MUSIC` 音频属性并启用音频焦点处理（`setAudioAttributes(audioAttributes, true)`）。
   - 构建 `ExoPlayer`，默认 `REPEAT_MODE_OFF`。
   - 注意：`enableEqualizer` 分支为空注释，未实现任何均衡器逻辑。
4. 创建 `LyricSyncManager`，并把内部 `LyricCallback` 代理转发到门面外部设置的 `lyricCallback`。
5. 若 `config.isEnableMediaSession()` 为 `true`：创建 `MediaSessionManager` 并调用 `initialize(applicationContext, playerEngine.getExoPlayer())`。
6. `setupPlayerListeners()` 注册 ExoPlayer 监听器（`onIsPlayingChanged`、`onPlaybackStateChanged`、`onPlayWhenReadyChanged`、`onMediaItemTransition`、`onPlayerError`）。
7. `startProgressLoop()` 在主线程 `Handler` 上立即投递进度任务，之后每 1000ms 执行一次：读取当前位置/时长、计算百分比、在播放时启动歌词同步否则停止同步、回调 `ProgressCallback`。
8. 设置 `isInitialized = true`。

> 源码注释要求 `initialize` 在**主线程**调用，但代码内部没有 `Looper` 校验；同时 `CacheManager.initialize` 的注释写着「必须在后台线程调用，避免 ANR」，而它实际是在 `initialize` 中同步执行的，见「注意事项与已知局限」。

## PlayerConfig 配置项

通过 `PlayerConfig.builder()` 获取 `PlayerConfig.Builder`，链式设置后调用 `build()`。`PlayerConfig` 构造器为私有，无 setter，仅提供 getter。

| 配置项 | Builder 方法（签名） | Getter（签名） | 默认值 | 实际作用（按源码） |
|--------|----------------------|----------------|--------|--------------------|
| 边播边缓存开关 | `Builder setCacheEnabled(boolean enable)` | `boolean isEnableCache()` | `true` | 为 `true` 时初始化 `CacheManager`（仅创建缓存对象，未接入 ExoPlayer 数据源） |
| 最大缓存大小（字节） | `Builder setMaxCacheSize(long sizeBytes)` | `long getMaxCacheSize()` | `512 * 1024 * 1024`（512MB） | 传给 `LeastRecentlyUsedCacheEvictor`；`<= 0` 时回退为 512MB |
| 缓存目录 | `Builder setCacheDirectory(String path)` | `String getCacheDir()` | `null` | 非空时使用该目录，否则使用 `context.getCacheDir()/audio_cache` |
| 预加载开关 | `Builder setPreloadEnabled(boolean enable)` | `boolean isEnablePreload()` | `true` | 仅保存，模块内未使用 |
| 音质等级（0 标准 / 1 高品质 / 2 无损） | `Builder setAudioQuality(int quality)` | `int getAudioQuality()` | `0` | 仅保存，模块内未使用 |
| 均衡器开关 | `Builder setEnableEqualizer(boolean enable)` | `boolean isEnableEqualizer()` | `false` | `PlayerEngine` 中为空分支，未实现 |
| 音频焦点处理 | `Builder setEnableAudioFocus(boolean enable)` | `boolean isEnableAudioFocus()` | `true` | 为 `true` 时给 ExoPlayer 设置音频属性并启用音频焦点 |
| 预加载歌曲数量 | `Builder setPreloadCount(int count)` | `int getPreloadCount()` | `2` | 仅保存，模块内未使用 |
| 预加载缓存大小 | 无 Builder 方法 | `long getPreloadCacheSize()` | `50 * 1024 * 1024`（50MB） | 仅保存，模块内未使用 |
| MediaSession 开关 | `Builder setEnableMediaSession(boolean enable)` | `boolean isEnableMediaSession()` | `true` | 为 `true` 时创建 `MediaSession` |
| 通知渠道 ID | `Builder setNotificationChannelId(String channelId)` | `String getNotificationChannelId()` | `"music_player_channel"` | 仅保存，模块内未使用（模块不创建通知） |

## API 参考

### MusicPlayerManager（`cn.panda.utils.library.MusicPlayer.core.MusicPlayerManager`）

单例门面。以下**全部为 `public` 方法，外部可直接调用**。任何标有「未初始化时」的方法在 `initialize()` 之前调用且源码未做保护的，请务必先初始化。

#### 生命周期与状态

| 方法签名 | 用途 | 备注 |
|----------|------|------|
| `public static MusicPlayerManager getInstance()` | 获取全局单例（double-checked locking） | 线程安全 |
| `public void initialize(Context context, PlayerConfig config)` | 初始化播放器、歌词、可选 MediaSession、监听器与进度循环 | 仅首次生效；按注释要求在主线程调用 |
| `public void release()` | 停止进度循环，释放歌词管理器、播放引擎（含 CacheManager）、MediaSession，清空回调和 `isInitialized` | 未初始化时直接返回；引用未置空；释放后可再次 `initialize()` |
| `public boolean isInitialized()` | 是否已初始化 | — |
| `public boolean isPlaying()` | 是否正在播放 | 未初始化返回 `false` |
| `public boolean isPaused()` | 是否为已准备好但暂停 | 条件：`STATE_READY && !isPlaying` |
| `public int getPlaybackState()` | 获取 ExoPlayer 播放状态 | 未初始化返回 `0`；初始化后直接返回 Media3 `Player.STATE_IDLE(1)` / `STATE_BUFFERING(2)` / `STATE_READY(3)` / `STATE_ENDED(4)`（注意与源码 Javadoc 的 0-4 描述不一致，以实际返回值为准） |
| `public PlayMode getCurrentPlayMode()` | 当前播放模式 | 初始为 `SEQUENCE` |
| `public long getCurrentProgress()` | 当前播放位置（毫秒） | 未初始化返回 `0` |
| `public long getDuration()` | 当前歌曲总时长（毫秒） | 未初始化返回 `0`；未准备完成时可能为 Media3 的未知时长负值 |

#### 播放控制

| 方法签名 | 用途 | 备注 |
|----------|------|------|
| `public void setPlayList(List<MusicTrack> tracks, int startIndex)` | 设置播放列表并准备播放（不自动 `play()`） | 未初始化抛 `PlayerException(ERROR_INIT)`；`startIndex` 越界或列表为空时不会调用引擎，仅保存列表 |
| `public void playTrack(String trackId)` | 播放指定 `trackId` 的歌曲 | 找不到抛 `PlayerException(ERROR_PLAY)` |
| `public void playTrack(int index)` | 播放指定索引歌曲并开始播放 | 未初始化抛 `PlayerException(ERROR_INIT)`；索引越界抛 `IndexOutOfBoundsException` |
| `public void play()` | 开始/继续播放 | 未初始化抛 `PlayerException(ERROR_INIT)` |
| `public void pause()` | 暂停播放 | 未初始化抛 `PlayerException(ERROR_INIT)` |
| `public void stop()` | 停止播放、停止歌词同步并触发 `onPlayStop()` | 未初始化抛 `PlayerException(ERROR_INIT)` |
| `public void next()` | 按当前播放模式切到下一首并播放 | 无下一首（返回 `-1`）时不动作 |
| `public void previous()` | 按当前播放模式切到上一首并播放 | 无上一首（返回 `-1`）时不动作 |
| `public void seekTo(long positionMs)` | 跳转当前歌曲到指定位置（毫秒），同步歌词 | 未初始化抛 `PlayerException(ERROR_INIT)` |
| `public void seekTo(int index, long positionMs)` | 跳到指定索引歌曲的指定位置（毫秒） | 未初始化抛 `PlayerException(ERROR_INIT)`；索引越界抛 `IndexOutOfBoundsException` |
| `public void setPlayMode(PlayMode playMode)` | 设置播放模式并同步 ExoPlayer 重复/随机模式，触发 `onPlayModeChange` | 未初始化抛 `PlayerException(ERROR_INIT)`；`null` 会在 `switch` 处抛 `NullPointerException`；具体映射见下表 |

`setPlayMode` 对 ExoPlayer 的实际设置：

| 模式 | ExoPlayer 设置 |
|------|----------------|
| `LOOP_SINGLE` | `setRepeatMode(REPEAT_MODE_ONE)` |
| `LOOP_LIST` | `setRepeatMode(REPEAT_MODE_ALL)` |
| `RANDOM` | 仅 `setShuffleModeEnabled(true)`（不会重置此前设置的 repeatMode） |
| 其它（`SEQUENCE`） | `setRepeatMode(REPEAT_MODE_OFF)` 且 `setShuffleModeEnabled(false)` |

#### 查询

| 方法签名 | 用途 | 备注 |
|----------|------|------|
| `public int getCurrentIndex()` | 当前播放索引 | 未初始化返回 `-1` |
| `public MusicTrack getCurrentTrack()` | 当前播放歌曲 | 未初始化或为空返回 `null`；由 `MusicTrack.fromMediaItem` 还原 |
| `public int getPlayListSize()` | 播放列表歌曲数 | — |
| `public boolean isPlayListEmpty()` | 播放列表是否为空 | — |
| `public boolean containsTrack(String trackId)` | 列表中是否包含指定 `trackId` | — |
| `public boolean isValidIndex(int index)` | 索引是否在列表范围内 | — |
| `public int getIndexById(String trackId)` | 由 `trackId` 查索引，不存在返回 `-1` | — |
| `public MusicTrack getTrackById(String trackId)` | 由 `trackId` 取歌曲 | 不存在返回 `null` |
| `public MusicTrack getTrack(int index)` | 由索引取歌曲 | 越界返回 `null` |
| `public List<MusicTrack> getPlayList()` | 获取完整播放列表（新列表） | — |

#### 播放列表操作（通过门面）

| 方法签名 | 用途 | 备注 |
|----------|------|------|
| `public void addTrack(MusicTrack track)` | 追加歌曲到末尾 | 未初始化抛 `PlayerException(ERROR_INIT)`；重复 `trackId` 的同步问题见「注意事项」 |
| `public void addTrack(int index, MusicTrack track)` | 在指定位置插入歌曲 | 未初始化抛 `PlayerException(ERROR_INIT)`；会重建引擎歌单并定位到当前索引 |
| `public void addTracks(List<MusicTrack> tracks)` | 批量追加歌曲 | 未初始化抛 `PlayerException(ERROR_INIT)`；同上存在重复 ID 同步问题 |
| `public void removeTrack(String trackId)` | 按 `trackId` 移除歌曲 | 不存在时忽略；未初始化抛 `PlayerException(ERROR_INIT)` |
| `public void removeTrack(int index)` | 按索引移除歌曲 | 未初始化抛 `PlayerException(ERROR_INIT)`；索引越界抛 `IndexOutOfBoundsException`；移除当前歌曲会切到新位置或清空后停止 |
| `public void moveTrack(String trackId, int toIndex)` | 按 `trackId` 移动歌曲到目标索引 | 不存在时忽略 |
| `public void moveTrack(int fromIndex, int toIndex)` | 按索引移动歌曲 | 未初始化抛 `PlayerException(ERROR_INIT)`；索引非法时 `PlayListManager` 抛 `IndexOutOfBoundsException` |
| `public void updateTrack(String trackId, MusicTrack newTrack)` | 按 `trackId` 替换歌曲 | 不存在时忽略 |
| `public void updateTrack(int index, MusicTrack newTrack)` | 按索引替换歌曲 | 未初始化抛 `PlayerException(ERROR_INIT)`；先移除再插入 ExoPlayer，随后 `notifyPlaylistChanged()` |
| `public void clearPlayList()` | 清空播放列表 | 内部先 `stop()` 再清空；未初始化抛 `PlayerException(ERROR_INIT)` |

#### 歌词

| 方法签名 | 用途 | 备注 |
|----------|------|------|
| `public void loadLyric(String lrcText)` | 加载并解析 LRC 歌词文本 | 未初始化抛 `PlayerException(ERROR_INIT)`；`null`/空串会清空歌词并回调 `onLyricLoaded(空列表)` |
| `public void loadCurrentTrackLyric()` | 从当前 `MusicTrack.getLyricText()` 加载歌词 | 当前无歌曲或无歌词时清空歌词 |
| `public LyricSyncManager getLyricSyncManager()` | 获取歌词同步管理器做高级操作 | 未初始化时为 `null` |
| `public int getCurrentLyricIndex()` | 当前歌词行索引 | 未初始化时会在 `lyricSyncManager` 上抛 `NullPointerException` |
| `public LyricLine getCurrentLyricLine()` | 当前歌词行 | 未初始化时会在 `lyricSyncManager` 上抛 `NullPointerException`；无当前行返回 `null` |

#### 回调注册

| 方法签名 | 用途 | 备注 |
|----------|------|------|
| `@Deprecated public void setPlayerStateCallback(PlayerStateCallback callback)` | 旧接口，内部转发到 `addPlayerStateCallback` | 已标注 `@Deprecated` |
| `public void addPlayerStateCallback(PlayerStateCallback callback)` | 添加播放状态回调（多回调、去重、`CopyOnWriteArrayList`） | `null` 忽略 |
| `public void removePlayerStateCallback(PlayerStateCallback callback)` | 移除播放状态回调 | — |
| `public void setProgressCallback(ProgressCallback callback)` | 设置进度回调（单回调，直接覆盖） | 主线程每 1 秒回调；传 `null` 可取消 |
| `public void setLyricCallback(LyricCallback callback)` | 设置歌词回调（单回调，直接覆盖） | 需要在加载歌词前设置 |

> 门面内部的 `setupLyricCallback`、`notify*`、`setupPlayerListeners`、`startProgressLoop`、`stopProgressLoop` 均为 `private`，不属于公开 API。

### PlayerConfig

- `public static PlayerConfig.Builder builder()`
- `PlayerConfig.Builder` 全部 setter 见「[PlayerConfig 配置项](#playerconfig-配置项)」，末尾 `public PlayerConfig build()`。
- 全部配置 getter 见上表。

### MusicTrack（`cn.panda.utils.library.MusicPlayer.model.MusicTrack`）

实现 `Serializable` 与 `Parcelable`，`equals`/`hashCode` 基于 `trackId`。

| 成员 | 签名 | 说明 |
|------|------|------|
| 静态工厂 | `public static MusicTrack.Builder builder()` | 获取构建者 |
| 构建者 | `Builder setTrackId(String)` / `setTitle(String)` / `setArtist(String)` / `setAlbum(String)` / `setCoverUrl(String)` / `setAudioUrl(String)` / `setDuration(long durationMs)` / `setLyricText(String)` / `setExtras(Map<String, String>)` / `build()` | `build()` 校验 `trackId` 与 `audioUrl` 非空，否则抛 `IllegalArgumentException` |
| 转 MediaItem | `public MediaItem toMediaItem()` | `mediaId = trackId`，`uri = audioUrl`，写入 `MediaMetadata`（title/artist/album/artworkUri/durationMs），并把当前对象序列化存入 `requestMetadata.extras` 的 `"music_track"` 键 |
| 还原 | `public static MusicTrack fromMediaItem(MediaItem mediaItem)` | 优先从 extras 反序列化；缺失时从 `MediaMetadata`/`localConfiguration` 重建（此路径不还原 `coverUrl`、`lyricText`、`extras`） |
| Getter | `getTrackId()` / `getTitle()` / `getArtist()` / `getAlbum()` / `getCoverUrl()` / `getAudioUrl()` / `getDuration()` / `getLyricText()` / `getExtras()` | — |

### PlayMode（`cn.panda.utils.library.MusicPlayer.playlist.PlayMode`）

| 枚举值 | `getMode()` 值 | 含义 |
|--------|----------------|------|
| `SEQUENCE` | `0` | 顺序播放 |
| `LOOP_LIST` | `1` | 列表循环 |
| `LOOP_SINGLE` | `2` | 单曲循环 |
| `RANDOM` | `3` | 随机播放 |

- `public int getMode()`
- `public static PlayMode fromInt(int mode)`：`1/2/3` 对应 `LOOP_LIST/LOOP_SINGLE/RANDOM`，其它值返回 `SEQUENCE`。

### PlayListManager（`cn.panda.utils.library.MusicPlayer.playlist.PlayListManager`）

可直接 `new PlayListManager()` 独立使用；门面内部持有一个实例并在其上层转发。以下均为 `public` 方法：

| 方法签名 | 用途 |
|----------|------|
| `public void setPlayList(List<MusicTrack> tracks)` | 替换整个歌单并重建 ID 索引 |
| `public void addTrack(MusicTrack track)` | 末尾追加（`trackId` 已存在时仅打印警告并忽略） |
| `public void addTrack(int index, MusicTrack track)` | 指定位置插入（重复 ID 忽略；索引越界抛 `IndexOutOfBoundsException`） |
| `public void addTracks(List<MusicTrack> tracks)` | 批量追加并跳过重复 ID |
| `public void removeTrack(int index)` | 按索引移除（越界直接返回） |
| `public boolean removeTrack(String trackId)` | 按 ID 移除，返回是否移除成功 |
| `public boolean removeTrack(MusicTrack track)` | 按对象 `trackId` 移除 |
| `public void clear()` | 清空歌单与随机历史 |
| `public void moveTrack(int fromIndex, int toIndex)` | 移动元素，索引非法抛 `IndexOutOfBoundsException` |
| `public void updateTrack(int index, MusicTrack track)` | 替换元素，索引非法抛 `IndexOutOfBoundsException` |
| `public boolean containsTrack(String trackId)` | 是否包含指定 ID |
| `public int getIndexById(String trackId)` | 由 ID 取索引，不存在返回 `-1` |
| `public MusicTrack getTrackById(String trackId)` | 由 ID 取歌曲，不存在返回 `null` |
| `public MusicTrack getTrack(int index)` | 由索引取歌曲，越界返回 `null` |
| `public List<MusicTrack> getPlayList()` | 返回还原后的歌曲列表（新列表） |
| `public List<MediaItem> getMediaItems()` | 返回供 ExoPlayer 使用的 `MediaItem` 列表（新列表） |
| `public int getTrackCount()` | 歌曲数量 |
| `public boolean isEmpty()` | 是否为空 |
| `public PlayMode getPlayMode()` | 当前模式 |
| `public void setPlayMode(PlayMode mode)` | 设置模式并清空随机历史 |
| `public int getNextIndex(int currentIndex)` | 按模式计算下一首索引，无则返回 `-1` |
| `public int getPreviousIndex(int currentIndex)` | 按模式计算上一首索引，无则返回 `-1`（随机模式使用历史栈） |
| `public int jumpToTrack(String trackId)` | 返回指定 ID 的索引（即 `getIndexById`） |

### 歌词相关 API

#### LyricParser（`cn.panda.utils.library.MusicPlayer.lyric.LyricParser`）

| 方法签名 | 用途 |
|----------|------|
| `public static List<LyricLine> parse(String lrcText)` | 解析 LRC 文本：支持 `[mm:ss.xx]` 与 `[mm:ss.xxx]`，支持一行多时间标签；忽略无时间标签的行（如元数据）；按时间排序后重排 `lineNumber`；空文本返回空列表 |
| `public static int findCurrentLineIndex(List<LyricLine> lyricLines, long currentTimeMs)` | 二分查找最后一个时间戳 `<= currentTimeMs` 的行索引，无匹配或空列表返回 `-1` |
| `public static List<LyricLine> getLinesAround(List<LyricLine> lyricLines, int currentIndex, int beforeCount, int afterCount)` | 取当前行前后若干行用于展示；`currentIndex < 0` 返回空列表 |

#### LyricLine（`cn.panda.utils.library.MusicPlayer.model.LyricLine`）

- 构造器：`public LyricLine(long timeMs, String text, int lineNumber)`
- `getTimeMs()` / `setTimeMs(long)`、`getText()` / `setText(String)`、`getLineNumber()` / `setLineNumber(int)`。

#### LyricSyncManager（`cn.panda.utils.library.MusicPlayer.lyric.LyricSyncManager`）

| 方法签名 | 用途 |
|----------|------|
| `public LyricSyncManager()` | 构造器，内部创建主线程 `Handler` |
| `public interface PositionProvider { long getCurrentPosition(); }` | 进度提供接口（公开嵌套接口） |
| `public void setLyric(String lrcText)` | 停止同步、重置当前行索引、解析歌词并回调 `onLyricLoaded` |
| `public void startSync(PositionProvider provider)` | 启动 100ms 同步循环（已在运行则直接返回，但仍会更新 provider） |
| `public void stopSync()` | 停止同步循环 |
| `public void seekTo(long positionMs)` | 跳转位置并立即刷新当前行 |
| `public void setLyricCallback(LyricCallback callback)` | 设置歌词回调（单回调） |
| `public List<LyricLine> getLyricLines()` | 当前歌词列表 |
| `public int getCurrentLineIndex()` | 当前行索引，初始 `-1` |
| `public LyricLine getCurrentLine()` | 当前行，无则 `null` |
| `public void release()` | 停止同步、清空歌词、清空回调与 provider |

### MediaSessionManager（`cn.panda.utils.library.MusicPlayer.session.MediaSessionManager`）

| 方法签名 | 用途 |
|----------|------|
| `public void initialize(Context context, Player player)` | 创建 Media3 `MediaSession`；已创建则跳过；将 App 启动 Intent（`getLaunchIntentForPackage`）包装为 `PendingIntent` 设置为 `sessionActivity` |
| `public MediaSession getMediaSession()` | 获取 `MediaSession` 实例（未初始化时为 `null`） |
| `public void release()` | 释放并置空 `MediaSession` |

> `MusicPlayerManager` 内部会按配置创建 `MediaSessionManager`，但**没有提供公开 getter**；外部若需直接使用该类，可自行 `new MediaSessionManager()`，但需自行提供 `Player`（模块未公开内部 `ExoPlayer` 实例）。

### CacheManager（`cn.panda.utils.library.MusicPlayer.core.CacheManager`）

单例，`MusicPlayerManager.initialize()` 在 `enableCache == true` 时会自动初始化它；也可在初始化后通过 `CacheManager.getInstance()` 直接调用以下 `public` 方法：

| 方法签名 | 用途 | 备注 |
|----------|------|------|
| `public static synchronized CacheManager getInstance()` | 获取单例 | — |
| `public void initialize(Context context, PlayerConfig config)` | 创建缓存目录、`StandaloneDatabaseProvider`、`LeastRecentlyUsedCacheEvictor`、`SimpleCache`、`CacheDataSource.Factory` | 已初始化则直接返回；目录默认 `cacheDir/audio_cache`；`FLAG_IGNORE_CACHE_ON_ERROR` |
| `public CacheDataSource.Factory getCacheDataSourceFactory()` | 获取带缓存的数据源工厂 | 未初始化抛 `IllegalStateException("CacheManager not initialized")` |
| `public void preloadAudio(String url, String cacheKey)` | 后台线程用 `CacheWriter` 预加载 URL 前 `50 * 1024` 字节 | 未初始化或 `isCached(cacheKey)` 为真时忽略；失败仅打日志 |
| `public boolean isCached(String cacheKey)` | 是否已有缓存分段 | 未初始化返回 `false` |
| `public long getCacheSize()` | 当前缓存占用字节数 | 未初始化返回 `0` |
| `public void clearCache()` | 释放并置空 `SimpleCache`（不会置空 `cacheDataSourceFactory`） | — |
| `public void release()` | 关闭数据库并 `clearCache()` | — |

## 回调接口

### PlayerStateCallback（`cn.panda.utils.library.MusicPlayer.callback.PlayerStateCallback`）

支持多回调（`addPlayerStateCallback` 添加），门面分发时对每个回调做 `try/catch`，单个回调异常不会影响其他回调。

| 方法签名 | 触发时机（按门面实现） |
|----------|------------------------|
| `void onPlayStart(MusicTrack track)` | ExoPlayer `onIsPlayingChanged(true)`；或 `onMediaItemTransition` 原因为 `MEDIA_ITEM_TRANSITION_REASON_SEEK` 时 |
| `void onPlayStateChanged(boolean isPlaying, MusicTrack track)` | **当前 `MusicPlayerManager` 源码中从未调用此方法**（接口要求实现） |
| `void onPlayPause(MusicTrack track)` | `onIsPlayingChanged(false)` 且当前状态不是 `STATE_IDLE` 时 |
| `void onPlayStop()` | 调用 `MusicPlayerManager.stop()` / `clearPlayList()` 触发 `stop()` 时 |
| `void onPlayComplete(MusicTrack track)` | `onMediaItemTransition` 原因为 `MEDIA_ITEM_TRANSITION_REASON_AUTO` 时，对参数 `mediaItem` 还原出的歌曲回调 |
| `void onPlayError(MusicTrack track, int errorCode, String errorMsg)` | ExoPlayer `onPlayerError`，`errorCode` 为 `PlaybackException.errorCode`；当前歌曲为 `null` 时不通知 |
| `void onPlayModeChange(PlayMode playMode)` | `setPlayMode()` 成功后 |
| `void onPlaylistChanged()` | `setPlayList()` 成功、增删改移歌曲、`clearPlayList()` 后 |

### ProgressCallback（`cn.panda.utils.library.MusicPlayer.callback.ProgressCallback`）

| 方法签名 | 说明 |
|----------|------|
| `void onProgressUpdate(long currentPosition, long duration, int percent)` | 主线程每 1000ms 回调一次；`percent = duration > 0 ? (int)(currentPosition * 100 / duration) : 0`；参数单位均为毫秒 |

### LyricCallback（`cn.panda.utils.library.MusicPlayer.callback.LyricCallback`）

| 方法签名 | 说明 |
|----------|------|
| `void onLyricLoaded(List<LyricLine> lyricLines)` | `setLyric()` 完成后回调（包括空文本清空时回调空列表） |
| `void onLyricUpdate(int currentLineIndex, LyricLine currentLine)` | 歌词同步循环检测到行号变化，或 `seekTo` 后行号变化时回调 |
| `void onLyricLoadError(String errorMsg)` | 接口预留；**当前源码中没有任何位置调用此方法**（`setLyric` 不抛错） |

## 异常类型

### PlayerException（`cn.panda.utils.library.MusicPlayer.exception.PlayerException`）

继承 `RuntimeException`，非受检异常。

| 常量 | 值 | 含义 | 当前源码是否抛出 |
|------|----|------|------------------|
| `PlayerException.ERROR_INIT` | `1001` | 初始化失败 | 是：各播放/歌单/歌词方法在 `isInitialized == false` 时抛出 `new PlayerException(ERROR_INIT, "Player not initialized")` |
| `PlayerException.ERROR_PLAY` | `1002` | 播放失败 | 是：`playTrack(String trackId)` 找不到歌曲时抛出 `new PlayerException(ERROR_PLAY, "Track not found: " + trackId)` |
| `PlayerException.ERROR_CACHE` | `1003` | 缓存错误 | 否（仅定义常量） |
| `PlayerException.ERROR_AUDIO_FOCUS` | `1004` | 音频焦点错误 | 否（仅定义常量） |
| `PlayerException.ERROR_MEDIA_SESSION` | `1005` | MediaSession 错误 | 否（仅定义常量） |

| 成员 | 签名 |
|------|------|
| 构造器 | `public PlayerException(int errorCode, String message)`、`public PlayerException(int errorCode, String message, Throwable cause)` |
| 获取错误码 | `public int getErrorCode()` |

其它可能抛出的标准异常：

| 异常 | 触发场景 |
|------|----------|
| `IndexOutOfBoundsException` | `playTrack(int)`、`seekTo(int, long)`、`removeTrack(int)` 索引越界；`PlayListManager.moveTrack/updateTrack/addTrack(int, ...)` 索引非法 |
| `IllegalArgumentException` | `MusicTrack.Builder.build()` 缺少 `trackId` 或 `audioUrl` |
| `IllegalStateException` | `CacheManager.getCacheDataSourceFactory()` 在未初始化时调用 |
| `NullPointerException` | `initialize` 传入 `config == null`；未初始化时调用 `getCurrentLyricIndex()`/`getCurrentLyricLine()`；`setPlayMode(null)` |

## 播放流程

```mermaid
flowchart TD
    START["业务调用 initialize 或 setPlayList"] --> INIT{"已 initialize?"}
    INIT -- 否 --> INITCALL["initialize(context, config) 创建引擎与监听器"]
    INIT -- 是 --> SETLIST["setPlayList(tracks, startIndex)"]
    INITCALL --> SETLIST
    SETLIST --> CHECKIDX{"startIndex 有效且列表非空?"}
    CHECKIDX -- 否 --> END1["仅保存列表 不调用引擎"]
    CHECKIDX -- 是 --> ENGINE["PlayerEngine.setPlaylist: setMediaItems + prepare"]
    ENGINE --> LYRIC["loadCurrentTrackLyric 加载歌词"]
    LYRIC --> NOTIFY["notifyPlaylistChanged"]
    NOTIFY --> PLAY["play() 或 playTrack(index)"]
    PLAY --> PLAYING["ExoPlayer 播放"]
    PLAYING --> EVENTS["ExoPlayer 回调事件"]
    EVENTS --> ISPLAY["onIsPlayingChanged: 分发 onPlayStart 或 onPlayPause"]
    EVENTS --> TRANS["onMediaItemTransition: AUTO 时 onPlayComplete + next 或 SEEK 时 onPlayStart"]
    EVENTS --> ERR["onPlayerError: 分发 onPlayError"]
    PLAYING --> LOOP["主线程每 1 秒进度循环"]
    LOOP --> PROG["ProgressCallback.onProgressUpdate"]
    LOOP --> SYNC["播放中 startSync 否则 stopSync 驱动 LyricCallback"]
```

## 完整 Java 示例

```java
package com.example.demo;

import android.os.Bundle;

import androidx.appcompat.app.AppCompatActivity;

import java.util.ArrayList;
import java.util.List;

import cn.panda.utils.library.MusicPlayer.callback.LyricCallback;
import cn.panda.utils.library.MusicPlayer.callback.PlayerStateCallback;
import cn.panda.utils.library.MusicPlayer.callback.ProgressCallback;
import cn.panda.utils.library.MusicPlayer.config.PlayerConfig;
import cn.panda.utils.library.MusicPlayer.core.MusicPlayerManager;
import cn.panda.utils.library.MusicPlayer.exception.PlayerException;
import cn.panda.utils.library.MusicPlayer.model.LyricLine;
import cn.panda.utils.library.MusicPlayer.model.MusicTrack;
import cn.panda.utils.library.MusicPlayer.playlist.PlayMode;

public class MusicDemoActivity extends AppCompatActivity {

    private final MusicPlayerManager player = MusicPlayerManager.getInstance();

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        // 1. 主线程初始化（建议放到 Application.onCreate，这里仅演示）
        PlayerConfig config = PlayerConfig.builder()
                .setCacheEnabled(true)
                .setMaxCacheSize(256L * 1024 * 1024)
                .setEnableAudioFocus(true)
                .setEnableMediaSession(true)
                .build();
        if (!player.isInitialized()) {
            player.initialize(getApplicationContext(), config);
        }

        // 2. 注册回调（PlayerStateCallback 支持多个）
        player.addPlayerStateCallback(new PlayerStateCallback() {
            @Override
            public void onPlayStart(MusicTrack track) {
                // 开始播放 / 切歌
            }

            @Override
            public void onPlayStateChanged(boolean isPlaying, MusicTrack track) {
                // 注意：当前实现不会调用此回调，仍需实现接口方法
            }

            @Override
            public void onPlayPause(MusicTrack track) {
                // 暂停
            }

            @Override
            public void onPlayStop() {
                // 停止
            }

            @Override
            public void onPlayComplete(MusicTrack track) {
                // 单曲自然播放完成
            }

            @Override
            public void onPlayError(MusicTrack track, int errorCode, String errorMsg) {
                // 播放出错
            }

            @Override
            public void onPlayModeChange(PlayMode playMode) {
                // 模式变化
            }

            @Override
            public void onPlaylistChanged() {
                // 列表变化
            }
        });

        player.setProgressCallback(new ProgressCallback() {
            @Override
            public void onProgressUpdate(long currentPosition, long duration, int percent) {
                // 主线程每 1 秒回调
            }
        });

        player.setLyricCallback(new LyricCallback() {
            @Override
            public void onLyricLoaded(List<LyricLine> lyricLines) {
                // 歌词解析完成
            }

            @Override
            public void onLyricUpdate(int currentLineIndex, LyricLine currentLine) {
                // 当前歌词行变化
            }

            @Override
            public void onLyricLoadError(String errorMsg) {
                // 预留回调，当前实现未触发
            }
        });

        // 3. 构建歌曲
        MusicTrack first = MusicTrack.builder()
                .setTrackId("1001")
                .setTitle("示例歌曲一")
                .setArtist("示例歌手")
                .setAudioUrl("https://example.com/audio1.mp3")
                .setLyricText("[00:00.00]第一句\n[00:05.00]第二句")
                .build();

        MusicTrack second = MusicTrack.builder()
                .setTrackId("1002")
                .setTitle("示例歌曲二")
                .setAudioUrl("https://example.com/audio2.mp3")
                .build();

        List<MusicTrack> tracks = new ArrayList<>();
        tracks.add(first);
        tracks.add(second);

        // 4. 设置歌单并播放
        try {
            player.setPlayList(tracks, 0);
            player.setPlayMode(PlayMode.LOOP_LIST);
            player.play();

            // 5. 常用控制
            player.pause();
            player.play();
            player.seekTo(30_000L);            // 当前歌曲跳到 30 秒
            player.next();                     // 下一首
            player.previous();                 // 上一首
            player.setPlayMode(PlayMode.RANDOM);
            player.setPlayMode(PlayMode.SEQUENCE);

            // 6. 歌单操作
            player.addTrack(MusicTrack.builder()
                    .setTrackId("1003")
                    .setTitle("新增歌曲")
                    .setAudioUrl("https://example.com/audio3.mp3")
                    .build());
            player.moveTrack("1003", 0);
            player.removeTrack("1002");
            boolean contains = player.containsTrack("1001");
            MusicTrack current = player.getCurrentTrack();
            int index = player.getCurrentIndex();
            long position = player.getCurrentProgress();
            long duration = player.getDuration();

            // 7. 手动加载歌词（或直接依赖 MusicTrack.lyricText 自动加载）
            player.loadLyric("[00:00.00]手动加载的歌词");
        } catch (PlayerException e) {
            int code = e.getErrorCode(); // 如 ERROR_INIT / ERROR_PLAY
        }

        // 8. 歌词同步高级用法
        cn.panda.utils.library.MusicPlayer.lyric.LyricSyncManager lyricManager =
                player.getLyricSyncManager();
        if (lyricManager != null) {
            List<LyricLine> lines = lyricManager.getLyricLines();
            LyricLine currentLine = lyricManager.getCurrentLine();
        }
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        // 单例为全局资源：仅在确定整个应用不再需要播放时调用 release()
        // player.release();
    }
}
```

仅使用缓存/预加载入口的示例：

```java
// 需先完成 MusicPlayerManager.getInstance().initialize(...) 且 enableCache = true
CacheManager cache = CacheManager.getInstance();
cache.preloadAudio("https://example.com/audio1.mp3", "audio1");
boolean cached = cache.isCached("audio1");
long usedBytes = cache.getCacheSize();
```

## 注意事项与已知局限

1. **`PlayList.java` 为 0 字节空文件**：路径为 `app/PandaLibrary-MusicPlayer/src/main/java/cn/panda/utils/library/MusicPlayer/playlist/PlayList.java`，内容为空、无 `package`、无类定义，全仓库源码中没有任何地方引用它。实际歌单能力全部在 `PlayListManager` 中，且 `PlayListManager` 底层直接操作 `MediaItem` 列表而非 `PlayList` 对象。
2. **初始化线程要求**：源码注释要求 `initialize` 必须在主线程调用；代码未做 Looper 校验。另一方面 `CacheManager.initialize` 的注释要求后台线程避免 ANR，但它会在 `initialize` 中于调用线程同步创建 `SimpleCache` / 数据库，存在主线程耗时风险。
3. **缓存未接入播放链路**：`PlayerEngine` 只创建了 `CacheManager` 与 `CacheDataSource.Factory`，构建 `ExoPlayer` 时并未使用该 Factory 作为数据源，因此普通 `setPlayList`/`play` 播放**不会**走 `CacheManager` 的边播边缓存；`CacheManager.getCacheDataSourceFactory()`、`preloadAudio()` 等需要业务侧手动使用。另外 `clearCache()` 只释放并置空 `SimpleCache`，未清空 `cacheDataSourceFactory`，之后 `getCacheDataSourceFactory()` 仍会返回旧工厂。
4. **仅保存未使用的配置项**：`enablePreload`、`audioQuality`、`preloadCount`、`preloadCacheSize`（且无 Builder setter）、`notificationChannelId` 在模块内没有任何读取逻辑；`enableEqualizer` 分支为空实现（未创建均衡器）。
5. **MediaSession 未配套前台服务/通知**：`MediaSessionManager` 只创建 Media3 `MediaSession` 并设置 `sessionActivity`，未创建通知渠道、通知或前台 Service；`MusicPlayerManager` 也未提供获取 `MediaSession` 的公开方法。真正的后台播放需要宿主 App 自行实现前台服务并在 manifest 声明权限/组件。
6. **`PlayerStateCallback.onPlayStateChanged` 不会被调用**：虽然接口声明了该方法，但 `MusicPlayerManager` 中没有任何 `notify` 调用它，实现类仍需空实现。`LyricCallback.onLyricLoadError` 同样从未被触发。
7. **`getPlaybackState()` 返回值与 Javadoc 不一致**：Javadoc 写的是 `0-未初始化/空闲, 1-播放中, 2-暂停, 3-缓冲中, 4-已结束`，但实现直接返回 Media3 `Player.STATE_*`（`1=IDLE, 2=BUFFERING, 3=READY, 4=ENDED`，未初始化返回 `0`）。判断播放/暂停请使用 `isPlaying()` / `isPaused()`。
8. **播放模式切换残留**：`setPlayMode(RANDOM)` 只开启 shuffle，未关闭之前可能设置的 `REPEAT_MODE_ONE/ALL`；`setPlayMode(LOOP_*)` 也未显式关闭 shuffle；只有 `SEQUENCE` 分支同时重置 repeat 与 shuffle。
9. **重复 `trackId` 的歌单同步问题**：`PlayListManager.addTrack/addTracks` 会按 `trackId` 去重并忽略重复项，但 `MusicPlayerManager.addTrack(MusicTrack)` 与 `addTracks(List)` 在调用 `PlayListManager` 后仍会无条件向 ExoPlayer 追加 `MediaItem`，可能造成门面歌单与引擎实际列表不一致。新增歌曲前建议先 `containsTrack(trackId)` 判断。
10. **自动切歌调用链**：`onMediaItemTransition` 在 `MEDIA_ITEM_TRANSITION_REASON_AUTO` 时先回调 `onPlayComplete`，随后调用 `next()`；`next()` 又按 `PlayListManager` 索引 `seekTo` + `play()`。在列表末尾且 `SEQUENCE` 模式下 `next()` 找不到下一首而不会播放。源码注释也提到这是特殊处理逻辑，接入时请按实际模式验证切歌行为。
11. **初始化/释放**：`initialize` 重复调用会被忽略；`release()` 会清空所有回调并把 `isInitialized` 置 `false`，之后可重新 `initialize`，但需要重新注册回调。`release()` 未把 `playerEngine` / `mediaSessionManager` / `lyricSyncManager` 字段置空。未初始化时调用 `getCurrentLyricIndex()` / `getCurrentLyricLine()` 会抛 `NullPointerException`。
12. **进度循环常驻**：`initialize()` 后主线程每 1 秒执行一次进度任务（即使没有歌曲），未播放时每次也会调用 `lyricSyncManager.stopSync()`；`release()` 时停止。
13. **未公开的引擎能力**：`PlayerEngine` 中有 `setPlaybackSpeed(float)`、`skipToNext()`、`skipToPrevious()` 等包内方法，但 `MusicPlayerManager` 未暴露对应公开 API，外部无法直接设置倍速或调用这两个 skip 方法。
14. **`seekTo(int index, long positionMs)`**：实际调用 `playerEngine.seekTo(index, positionMs)`（定位到窗口索引与位置），且只同步歌词位置，不更新当前歌曲的 `MusicTrack` 歌词加载逻辑。
15. **本地 AAR 传递依赖**：模块内 Media3 依赖虽声明为 `api`，但以 `files("*.aar")` 方式引入时 Gradle 不会自动解析 AAR 的 POM 传递依赖，需手动补充 Media3 依赖（版本 1.9.3）。

## 相关文档

- [返回文档首页](../README.md)
- [AAR 升级迁移指南（pandaLibrary 主库）](../migration/AAR_MIGRATION_GUIDE.md)
