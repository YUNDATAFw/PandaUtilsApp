# Watch 手表端对话框模块使用文档

`PandaLibrary-Watch` 是 PandaUtilsApp 中的 **Java Android Library** 模块，提供一套**纯 `Fragment` 实现的手表端对话框方案**，用于替代原生 `android.app.Dialog`。它通过 `FragmentTransaction` 将 `WatchDialog` 直接添加到宿主 Activity 的 `android.R.id.content` 上，并内置了层级管理、显示队列、待显示缓存、Activity 安全检测、结构化日志与耗时统计、生命周期托管、防烧屏、自动关闭等手表场景能力。

> 本文档内容以仓库源码为准（`app/PandaLibrary-Watch/src/main/java/cn/panda/utils/library/watch/watch/` 下全部源码、`build.gradle.kts`、`AndroidManifest.xml`）。源码中未完成、未接线或存在签名不一致的部分已在「注意事项与已知局限」中如实标注。

## 目录

- [功能简介](#功能简介)
- [模块信息](#模块信息)
- [包名说明（重要）](#包名说明重要)
- [快速开始](#快速开始)
- [模块架构与层级图](#模块架构与层级图)
- [API 参考](#api-参考)
- [WatchDialog 使用详解](#watchdialog-使用详解)
- [DialogLayer 层级](#dialoglayer-层级)
- [DialogLayerManager](#dialoglayermanager)
- [DialogQueue 与 PendingDialogStore](#dialogqueue-与-pendingdialogstore)
- [安全检测与 Handler](#安全检测与-handler)
- [日志回调与日志模型](#日志回调与日志模型)
- [生命周期](#生命周期)
- [Java 示例](#java-示例)
- [注意事项与已知局限](#注意事项与已知局限)
- [相关文档](#相关文档)

## 功能简介

- **纯 Fragment 对话框**：`WatchDialog extends Fragment`，不使用 `Dialog`/`DialogFragment`/Window，直接添加到 `android.R.id.content`。
- **两种内容来源（设计上）**：动态默认布局（图标 + 标题 + 消息 + 最多 3 个按钮）或自定义布局（当前实现存在局限，见下文）。
- **层级管理**：`DialogLayer` 五级优先级（`BACKGROUND < NORMAL < ALERT < CRITICAL < OVERLAY`），由 `DialogLayerManager` 控制高优先级是否阻挡低优先级。
- **排队与待显示**：低层级被阻挡时进入 `DialogQueue`；`FragmentManager` 状态已保存时进入 `PendingDialogStore`。
- **安全检测**：`ActivitySafetyChecker` 校验 Activity 是否 finishing/destroyed；`SafeHandler` 延迟任务执行前再次校验。
- **结构化日志**：`DialogLogger` 支持注册多个 `DialogLogCallback`，`LogEntry` 带时间、级别、动作、tag、耗时、异常、扩展字段，可 `format()` 文本或 `toJSON()` 上传。
- **生命周期托管**：`bindLifecycle()` 在宿主销毁时自动 `dismiss()`；`bindView()`、`bindViewModel()`、`observe()` 提供视图/ViewModel/LiveData 接入。
- **手表拓展**：防烧屏微移、自动关闭、滑动关闭、触觉反馈开关（仅保存标志）、全屏/圆角/遮罩透明度/对齐/动画配置。

## 模块信息

| 项目 | 值 |
|------|----|
| Gradle 模块路径 | `:app:PandaLibrary-Watch` |
| 源码目录 | `app/PandaLibrary-Watch/src/main/java/cn/panda/utils/library/watch/watch/` |
| namespace | `cn.panda.utils.library.watch` |
| **源码实际 package** | **`io.watch`**（全部 24 个 `.java` 文件均为 `package io.watch;`） |
| 语言 | Java（source/targetCompatibility = Java 11） |
| compileSdk | 35 |
| minSdk | 24 |
| 依赖 | `androidx.appcompat:appcompat` 1.7.0、`com.google.android.material:material` 1.13.0（均为 `implementation`）；测试依赖 `junit`、`androidx.junit`、`espresso-core` |
| AndroidManifest | 空 manifest，未声明任何权限或组件 |
| 资源 | 模块无 `res/` 目录，无自定义布局/动画/主题资源 |

## 包名说明（重要）

- 模块 `build.gradle.kts` 中的 `namespace = "cn.panda.utils.library.watch"`，但**所有源码文件的 `package` 声明都是 `io.watch`**，源码目录路径 `cn/panda/utils/library/watch/watch/` 与 package 也不一致。
- 因此业务代码中必须按源码 package 导入：

```java
import io.watch.WatchDialog;
import io.watch.DialogLayer;
import io.watch.DialogLayerManager;
import io.watch.DialogQueue;
import io.watch.PendingDialogStore;
import io.watch.DialogLogger;
import io.watch.LogEntry;
import io.watch.LogLevel;
import io.watch.DialogAction;
import io.watch.ActivitySafetyChecker;
```

- `R` 类仍由 namespace 生成，为 `cn.panda.utils.library.watch.R`；但模块本身没有任何资源，通常无需引用该 `R`。
- 不要按目录路径误写 `import cn.panda.utils.library.watch.watch.WatchDialog;`，该包下不存在类。

## 快速开始

### 1. Gradle 依赖

仓库 `settings.gradle.kts` 已包含：

```kotlin
include(":app:PandaLibrary-Watch")
```

方式一：模块工程依赖：

```kotlin
// app/build.gradle.kts
dependencies {
    implementation(project(":app:PandaLibrary-Watch"))
}
```

方式二：使用 AAR：

```bash
./gradlew :app:PandaLibrary-Watch:assembleRelease
# 产物：app/PandaLibrary-Watch/build/outputs/aar/PandaLibrary-Watch-release.aar
```

```kotlin
// app/build.gradle.kts
dependencies {
    implementation(files("libs/PandaLibrary-Watch-release.aar"))
    // 本地 AAR 不解析传递依赖，需要宿主自行保证 AppCompat / Fragment / Lifecycle 可用
    implementation("androidx.appcompat:appcompat:1.7.0")
}
```

### 2. 宿主要求

- 使用 `FragmentActivity`（如 `AppCompatActivity`）作为宿主，因为 `show(FragmentActivity activity, String tag)` 依赖 `getSupportFragmentManager()` 与 `getViewLifecycleOwner()` 等 AndroidX Fragment/Lifecycle API。
- 宿主 Activity 需正常 `setContentView(...)`，确保 `android.R.id.content` 存在。
- 调用 `show()` / `dismiss()` 等涉及 Fragment 事务的方法需在主线程执行（Fragment 事务本身要求主线程）。
- 模块 `minSdk = 24`，宿主 `minSdk` 不得低于 24。

### 3. 最简单的调用

```java
import io.watch.OnDismissListener; // 可选
import io.watch.WatchDialog;

WatchDialog dialog = WatchDialog.create(this)
        .setTitle("提示")
        .setMessage("确定要开始运动吗？")
        .setPositiveButton("开始", v -> {
            // 点击后 WatchDialog 会自动 dismiss()
        })
        .setNegativeButton("取消", null)
        .setCancelableOnOutside(false);

dialog.show(this, "start_workout");
```

## 模块架构与层级图

```mermaid
flowchart LR
    WD["WatchDialog extends Fragment public"] --> DLM["DialogLayerManager 层级管理"]
    WD --> DQ["DialogQueue 队列管理"]
    WD --> PDS["PendingDialogStore 待显示存储"]
    WD --> ASC["ActivitySafetyChecker 安全检测"]
    WD --> LOG["DialogLogger 日志"]
    LOG --> LCB["DialogLogCallback 回调列表"]
    WD --> DT["DurationTracker 耗时统计"]
    WD --> VM["DialogViewModel / ViewModelBinder / ViewBinder"]
    DQ --> DLM
    WD --> SH["SafeHandler 安全延迟 Handler"]
    ASC --> LIFECYCLE["Fragment / FragmentActivity 生命周期"]
```

### 显示决策流程

```mermaid
flowchart TD
    SHOW["调用 show(activity, tag)"] --> ALIVE{"Activity 存活?"}
    ALIVE -- 否 --> L1["记录 SAFETY_CHECK_FAIL 日志并返回"]
    ALIVE -- 是 --> ADDED{"Fragment 已经 isAdded?"}
    ADDED -- 是 --> L2["记录 SHOW_FAILED 日志并返回"]
    ADDED -- 否 --> SAVED{"FragmentManager.isStateSaved()?"}
    SAVED -- 是 --> PENDING["PendingDialogStore.put 保存待显示"]
    SAVED -- 否 --> LAYER{"DialogLayerManager.canShow?"}
    LAYER -- 否 --> QUEUE["DialogQueue.enqueue 入队"]
    LAYER -- 是 --> RMOLD["移除同 tag 旧 Fragment"]
    RMOLD --> ADD["transaction.add(android.R.id.content) 并 commitNowAllowingStateLoss"]
    ADD --> REG["DialogLayerManager.onDialogShow 注册层级"]
    ADD --> SUCCESS["记录 SHOW_SUCCESS 日志"]
    REG --> RESUME["onResume 回调 onShowListener"]
    ADD --> ERROR{"抛出 IllegalStateException?"}
    ERROR -- 是 --> FALLBACK["记录 SHOW_FAILED 并 DialogQueue.enqueue"]
```

### 层级优先级

```mermaid
flowchart BT
    BACKGROUND["BACKGROUND 0 后台提示"] --> NORMAL["NORMAL 1 普通 默认"]
    NORMAL --> ALERT["ALERT 2 警告"]
    ALERT --> CRITICAL["CRITICAL 3 紧急"]
    CRITICAL --> OVERLAY["OVERLAY 4 最高层"]
```

> `DialogLayer` 顺序：`BACKGROUND(0)` < `NORMAL(1)` < `ALERT(2)` < `CRITICAL(3)` < `OVERLAY(4)`。

## API 参考

模块全部公开 API 位于 `io.watch` 包，按类划分如下，详细签名与行为见后续各节：

- `io.watch.WatchDialog`：见 [WatchDialog 使用详解](#watchdialog-使用详解)（公开方法、配置默认值、回调接口）。
- `io.watch.DialogLayer` / `io.watch.DialogLayerManager`：见 [DialogLayer 层级](#dialoglayer-层级)、[DialogLayerManager](#dialoglayermanager)。
- `io.watch.DialogQueue` / `io.watch.PendingDialogStore`：见 [DialogQueue 与 PendingDialogStore](#dialogqueue-与-pendingdialogstore)。
- `io.watch.ActivitySafetyChecker` / `io.watch.SafeHandler`：见 [安全检测与 Handler](#安全检测与-handler)。
- `io.watch.DialogLogger` / `io.watch.LogEntry` / `io.watch.LogLevel` / `io.watch.DialogAction` / `io.watch.DurationTracker` / `io.watch.DialogTimeUtils`：见 [日志回调与日志模型](#日志回调与日志模型)。
- `io.watch.DialogViewModel`：见 [DialogViewModel](#dialogviewmodel)。
- `io.watch.ButtonConfig` 及 `OnShowListener`、`OnDismissListener`、`OnItemClickListener`、`ToggleCallback`、`ViewBinder`、`ViewModelBinder<T>`、`DialogLogCallback` 等接口：见 [WatchDialog 使用详解](#watchdialog-使用详解) 中的「按钮样式」与「回调接口」。

## WatchDialog 使用详解

`WatchDialog` 位于源码 package `io.watch`，继承 `androidx.fragment.app.Fragment`。以下**除特别说明外均为 `public` 方法，可外部调用**。

### 创建入口（静态工厂）

| 方法签名 | 用途 | 当前实现说明 |
|----------|------|--------------|
| `public static WatchDialog create(Context context)` | 创建动态模式对话框 | `context` 未使用；仅把 `layoutRes = 0` 放入 arguments 并记录 `CREATE` 日志 |
| `public static WatchDialog create(Context context, @LayoutRes int layoutRes)` | 创建自定义布局对话框（设计意图） | 仅把 `layoutRes` 放入 arguments；**`WatchDialog` 内部从未读取 `getArguments()`，当前实际仍显示动态默认布局** |
| `public static WatchDialog create(Context context, @LayoutRes int layoutRes, @StyleRes int themeRes)` | 创建带主题的自定义布局对话框（设计意图） | 仅把 `layoutRes`、`themeRes` 放入 arguments；**同样未被读取，主题不会生效** |

### 显示、关闭与显隐

| 方法签名 | 用途 | 行为说明 |
|----------|------|----------|
| `public void show(FragmentActivity activity)` | 显示对话框，自动生成 tag `"watch_dialog_" + 当前毫秒时间戳` | 内部转发到 `show(activity, tag)` |
| `public void show(FragmentActivity activity, String tag)` | 指定 tag 显示 | 依次做 Activity 存活检查、`isAdded()` 检查、`FragmentManager.isStateSaved()` 检查（入 `PendingDialogStore`）、层级检查（入 `DialogQueue`）、移除同 tag 旧 Fragment、`add(android.R.id.content, this, tag)` + `commitNowAllowingStateLoss()`、注册层级并记录日志；`IllegalStateException` 时降级入队 |
| `public static void enqueue(WatchDialog dialog, FragmentActivity activity)` | 静态入队入口 | 以 tag `"queued_" + 当前毫秒时间戳` 调用 `DialogQueue.getInstance().enqueue(...)` |
| `public void dismiss()` | 关闭对话框 | 防重复（`dismissCalled`）；移除所有 Handler 回调；从 `DialogLayerManager` 注销；移除 Fragment（`commitNowAllowingStateLoss`，状态已保存时用 `commitAllowingStateLoss`）；清理 ViewModel 弱引用并重置 `dismissCalled`；触发 `OnDismissListener`；记录日志；在 Activity 存活时调用 `DialogQueue.dequeue(activity)` 显示下一个 |
| `public boolean isShowing()` | 是否正在显示 | `isAdded() && getView() != null && getView().getVisibility() == View.VISIBLE` |
| `public void hide()` | 隐藏但不销毁 | 将根 View 设为 `View.GONE` |
| `public void unhide()` | 取消隐藏 | 设为 `View.VISIBLE` 并 `bringToFront()` |
| `public void bringToFront()` | 置顶显示 | 通过 `detach` + `attach` 当前 Fragment 并 `commitNowAllowingStateLoss()`（会重建视图） |

### 动态内容与按钮配置

| 方法签名 | 用途 | 说明 |
|----------|------|------|
| `public WatchDialog setTitle(CharSequence title)` | 设置标题 | 视图已创建时立即更新并控制显隐（空标题隐藏）；否则在创建/恢复时应用 |
| `public WatchDialog setMessage(CharSequence message)` | 设置消息文本 | 视图已创建时立即更新 |
| `public WatchDialog setMessageGravity(int gravity)` | 设置消息对齐方式 | **仅在消息 TextView 已存在时生效**（即 show 之后调用），配置阶段调用无效 |
| `public WatchDialog setIcon(@DrawableRes int iconRes)` | 设置图标资源 | 视图已创建且 `iconRes != 0` 时设置并显示 |
| `public WatchDialog setButtonCount(int count)` | 设置按钮数量 | 只允许 `0..3`，否则抛 `IllegalArgumentException`；会补齐 `ButtonConfig`；视图创建时按数量生成按钮 |
| `public WatchDialog setButtonText(int index, CharSequence text)` | 设置第 `index` 个按钮文字 | `index` 必须在 `0..buttonCount-1` 内，否则抛 `IllegalArgumentException`；按钮已存在时同步更新 |
| `public WatchDialog setButtonClickListener(int index, View.OnClickListener listener)` | 设置第 `index` 个按钮点击监听 | `index` 越界抛 `IllegalArgumentException`；**点击后框架会自动调用 `dismiss()`**；仅在视图创建前设置才能绑定到按钮 |
| `public WatchDialog setButtonStyle(int index, int style)` | 设置按钮样式 | `style` 取 `ButtonConfig.STYLE_PRIMARY(0)` / `STYLE_SECONDARY(1)` / `STYLE_DANGER(2)`；`index` 越界抛 `IllegalArgumentException`；样式在视图创建时应用 |
| `public WatchDialog setPositiveButton(CharSequence text, View.OnClickListener listener)` | 快捷设置主按钮 | 确保 `buttonCount >= 1`，配置索引 `0` 的文字、监听和 `STYLE_PRIMARY` |
| `public WatchDialog setNegativeButton(CharSequence text, View.OnClickListener listener)` | 快捷设置取消按钮 | 确保 `buttonCount >= 2`，配置索引 `1` 的文字、监听和 `STYLE_SECONDARY` |

按钮样式（`ButtonConfig`）：`STYLE_PRIMARY = 0`（蓝底白字）、`STYLE_SECONDARY = 1`（透明底蓝框蓝字）、`STYLE_DANGER = 2`（红底白字）；默认样式为 `STYLE_PRIMARY`。

### 自定义布局操作

| 方法签名 | 用途 | 说明 |
|----------|------|------|
| `public <T extends View> T findViewById(@IdRes int id)` | 在对话框根视图内查找 View | 视图未创建时返回 `null` |
| `public WatchDialog bindView(ViewBinder binder)` | 绑定视图回调 | 在 `onViewCreated` 中调用 `binder.onBind(this, rootView)` |
| `public WatchDialog setText(@IdRes int id, CharSequence text)` | 查找并设置 TextView 文本 | 找不到或不是 `TextView` 时忽略 |
| `public WatchDialog setImageResource(@IdRes int id, @DrawableRes int res)` | 查找并设置 ImageView 图片 | 找不到或不是 `ImageView` 时忽略 |

> 由于自定义布局工厂当前未生效（`getArguments()` 未被读取），`findViewById` 只能找到动态默认布局中带 ID 的 View（默认布局各 View 未设置 ID，因此实际通常返回 `null`）。

### 外观与行为配置

| 方法签名 | 用途 | 默认值 / 说明 |
|----------|------|---------------|
| `public WatchDialog setCancelable(boolean cancelable)` | 返回键是否可关闭 | 默认 `true`；在 `onCreateView` 中通过根 View 的 `OnKeyListener` 拦截 `KEYCODE_BACK` 生效 |
| `public WatchDialog setCancelableOnOutside(boolean cancelable)` | 点击遮罩外部是否关闭 | 默认 `false`；遮罩点击监听只在 `onCreateView` 时根据该值决定是否注册，需在 `show` 前设置 |
| `public WatchDialog setWidthPercent(float percent)` | 设置内容宽高占屏幕比例（宽高都按该比例） | 默认 `1.0f`；当 `percent >= 1.0f` 时 `fullscreen` 置为 `true`，否则置为 `false` |
| `public WatchDialog setFullscreen(boolean fullscreen)` | 设置全屏模式 | 默认 `true`；为 `true` 时重置 `widthPercent = 1.0f`、`cornerRadius = 0` |
| `public WatchDialog setCornerRadius(int radiusDp)` | 非全屏圆角半径（dp） | 默认 `0`；仅非全屏生效 |
| `public WatchDialog setDimAmount(float amount)` | 遮罩透明度（0~1） | 默认 `0.6f`；按 `Color.argb((int)(255 * dimAmount), 0, 0, 0)` 计算 |
| `public WatchDialog setGravity(int gravity)` | 内容对齐方式 | 默认 `Gravity.CENTER`；在 `onCreateView` 创建内容容器时使用 |
| `public WatchDialog setAnimations(@AnimRes int enter, @AnimRes int exit)` | 设置 Fragment 进入/退出动画 | 默认 `0`；仅当 `enter != 0 && exit != 0` 时 `setCustomAnimations` 生效 |
| `public WatchDialog setBurnInProtection(boolean enable)` | 开启防烧屏 | 默认 `false`；`onResume` 后延迟 30 秒开始，每次在 ±2dp 范围内随机平移并恢复，之后每 30 秒重复 |
| `public WatchDialog setHapticFeedback(boolean enable)` | 触觉反馈开关 | 默认 `false`；**当前仅保存字段，源码中没有任何触觉反馈调用** |
| `public WatchDialog setAutoDismissDelay(long millis)` | 自动关闭延迟（毫秒） | 默认 `0`；`onResume` 时若 `> 0` 则 `postDelayed(autoDismissRunnable, delay)`，触发后记录 `AUTO_DISMISS` 并 `dismiss()`；`onPause` 会移除该任务 |
| `public WatchDialog setSwipeToDismiss(boolean enable)` | 开启向下滑动关闭 | 默认 `false`；**仅当调用时 `contentContainer != null`（即 show 之后）才注册触摸监听**；下滑超过 100px 跟手，松手超过高度 1/3 则关闭，否则回弹 |

### 内容组件预制

| 方法签名 | 用途 | 说明 / 风险 |
|----------|------|-------------|
| `public WatchDialog setItems(CharSequence[] items, OnItemClickListener listener)` | 预置列表项点击选择 | 会 `new LinearLayout(requireContext())`，**在 `show` 之前调用会抛 `IllegalStateException`（Fragment not attached）**；仅在 `contentContainer != null && rootView instanceof LinearLayout`（show 之后且为默认布局）时追加到根布局并隐藏消息；点击项后回调监听并 `dismiss()`；此外当前调用签名与 `OnItemClickListener` 接口不一致（见局限） |
| `public WatchDialog setProgress(int percent)` | 预置进度条显示 | 百分比会被裁剪到 `0..100`；同样在调用时立即使用 `requireContext()`，**不能在 `show` 之前调用**；仅在 show 后且根布局为 `LinearLayout` 时追加并隐藏消息；内部使用 `getDefaultDisplay().getWidth()` 计算屏幕宽度 |
| `public WatchDialog setToggle(CharSequence label, boolean checked, ToggleCallback callback)` | 预置开关（文本 + Switch） | 调用时立即 `requireContext()`，**不能在 `show` 之前调用**；仅在 show 后且根布局为 `LinearLayout` 时追加；当前调用 `callback.onToggle(isChecked)` 与 `ToggleCallback.onToggleChanged(boolean)` 接口不一致（见局限） |

### 层级、ViewModel、LiveData、回调与生命周期

| 方法签名 | 用途 | 说明 |
|----------|------|------|
| `public WatchDialog setLayer(DialogLayer layer)` | 设置对话框层级 | 传 `null` 会回退为 `DialogLayer.NORMAL`；默认 `NORMAL`；需在 `show` 前设置 |
| `public DialogLayer getLayer()` | 获取当前层级 | — |
| `public WatchDialog setViewModel(ViewModel viewModel)` | 设置 ViewModel（弱引用持有） | 视图销毁/关闭时清理弱引用 |
| `public <T extends ViewModel> T getViewModel()` | 获取 ViewModel | `viewModelRef == null` 或已被清理时返回 `null` |
| `public <T extends ViewModel> WatchDialog bindViewModel(T viewModel, ViewModelBinder<T> binder)` | 绑定 ViewModel 与绑定器 | 内部调用 `setViewModel`；`onViewCreated` 时回调 `binder.onBind(this, viewModel)` |
| `public <T> WatchDialog observe(LiveData<T> liveData, Observer<T> observer)` | 观察 LiveData | 调用时立即使用 `getViewLifecycleOwner()`，**只能在视图创建后（show 之后）调用**，否则抛 `IllegalStateException`；仅在未关闭且视图存在时转发 `onChanged` |
| `public WatchDialog bindLifecycle(LifecycleOwner owner)` | 绑定宿主生命周期 | 监听 `Lifecycle.Event.ON_DESTROY` 时自动 `dismiss()` |
| `public WatchDialog setOnShowListener(OnShowListener listener)` | 设置显示回调 | 在 `onResume()` 中调用 `listener.onShow(this)` |
| `public WatchDialog setOnDismissListener(OnDismissListener listener)` | 设置关闭回调 | `dismiss()` 末尾触发；若 Fragment 被外部移除导致 `onDestroyView` 时尚未 `dismissCalled`，也会在 `onDestroyView` 中触发 |
| `protected FragmentActivity getSafeActivity()` | 获取经过存活检测的 Activity | `protected`，非 `public`；子类可访问 |

### 配置默认值一览

| 字段 | 默认值 | 对应设置方法 |
|------|--------|--------------|
| `layoutRes` | `0`（动态默认布局） | 仅 `create(context, layoutRes)` / `create(context, layoutRes, themeRes)` 写入 arguments（当前未读取） |
| `themeRes` | `0` | 仅 `create(context, layoutRes, themeRes)` 写入 arguments（当前未使用） |
| `layer` | `DialogLayer.NORMAL` | `setLayer` |
| `widthPercent` | `1.0f` | `setWidthPercent` |
| `fullscreen` | `true` | `setFullscreen` / `setWidthPercent(< 1.0f)` |
| `cornerRadius` | `0`（dp） | `setCornerRadius` |
| `dimAmount` | `0.6f` | `setDimAmount` |
| `gravity` | `Gravity.CENTER` | `setGravity` |
| `enterAnim` / `exitAnim` | `0` / `0` | `setAnimations` |
| `cancelable` | `true` | `setCancelable` |
| `cancelableOnOutside` | `false` | `setCancelableOnOutside` |
| `autoDismissDelay` | `0`（不自动关闭） | `setAutoDismissDelay` |
| `hapticFeedback` | `false` | `setHapticFeedback`（未实际使用） |
| `burnInProtection` | `false` | `setBurnInProtection` |
| `swipeToDismiss` | `false` | `setSwipeToDismiss` |
| `iconRes` | `0`（不显示） | `setIcon` |
| `buttonCount` | `0` | `setButtonCount` / `setPositiveButton` / `setNegativeButton` |
| `title` / `message` | `null` | `setTitle` / `setMessage` |

### 回调接口

| 接口 | 方法签名 | 说明 |
|------|----------|------|
| `OnShowListener` | `void onShow(WatchDialog dialog)` | 对话框显示（`onResume`）时回调 |
| `OnDismissListener` | `void onDismiss(WatchDialog dialog)` | 对话框关闭/视图销毁时回调 |
| `OnItemClickListener` | `void onItemClick(WatchDialog dialog, int position)` | 列表项点击（**注意源码 `setItems` 内部调用了 3 参数版本，与接口不一致**） |
| `ToggleCallback` | `void onToggleChanged(boolean checked)` | 开关切换（**注意源码 `setToggle` 内部调用了 `onToggle(boolean)`，与接口不一致**） |
| `ViewBinder` | `void onBind(WatchDialog dialog, View rootView)` | `bindView` 绑定回调，视图创建后调用 |
| `ViewModelBinder<T extends ViewModel>` | `void onBind(WatchDialog dialog, T viewModel)` | `bindViewModel` 绑定回调，视图创建后调用 |
| `DialogLogCallback` | `void onLog(LogEntry entry)` | 结构化日志回调 |

## DialogLayer 层级

`io.watch.DialogLayer` 为公开枚举：

| 枚举值 | `getValue()` | 设计用途 |
|--------|--------------|----------|
| `BACKGROUND` | `0` | 后台提示，如数据同步进度 |
| `NORMAL` | `1` | 普通对话框，默认层级 |
| `ALERT` | `2` | 警告对话框，如电量低 |
| `CRITICAL` | `3` | 紧急对话框，如系统升级、重启确认 |
| `OVERLAY` | `4` | 最高层，如全局错误、安全验证 |

唯一公开方法：`public int getValue()`。

## DialogLayerManager

`io.watch.DialogLayerManager`，单例层级管理器，内部按 Activity Key 维护 `Map<String, TreeMap<Integer, WatchDialog>>`（Key 由 `WatchDialog` 使用 `activity.toString()` 生成）。

| 方法签名 | 用途 | 行为 |
|----------|------|------|
| `public static synchronized DialogLayerManager getInstance()` | 获取单例 | — |
| `public void onDialogShow(String activityKey, WatchDialog dialog)` | 注册对话框显示 | 以 `dialog.getLayer().getValue()` 为 key `put` 到该 Activity 的 `TreeMap`；**同一层级只保留一个对话框，同层后注册会覆盖前者** |
| `public void onDialogDismiss(String activityKey, WatchDialog dialog)` | 注销对话框 | 从值集合中移除该对话框；Map 为空时移除 Activity 条目 |
| `public boolean canShow(String activityKey, DialogLayer layer)` | 判断某层级当前是否可显示 | 该 Activity 无记录时返回 `true`；否则仅当 `layer.getValue() >= 当前最高层级值` 时返回 `true`（同层允许显示，低层被阻挡） |
| `public WatchDialog getTopDialog(String activityKey)` | 获取当前最顶层对话框 | 无则返回 `null` |
| `public void onActivityDestroyed(String activityKey)` | Activity 销毁时清理 | 移除该 Activity 的全部层级记录；**模块内部不会自动调用，需要宿主在 Activity 销毁时手动调用** |

调用关系：`WatchDialog.show()` 成功后调用 `onDialogShow`；`dismiss()` 与 `onDestroyView()` 中调用 `onDialogDismiss`；`onResume()` 中也会再次调用 `onDialogShow` 注册。

## DialogQueue 与 PendingDialogStore

### DialogQueue（`io.watch.DialogQueue`）

单例 FIFO 队列，按 `activity.toString()` 维护 `Map<String, Queue<QueueItem>>`。

| 方法签名 | 用途 | 行为 |
|----------|------|------|
| `public static synchronized DialogQueue getInstance()` | 获取单例 | — |
| `public void enqueue(FragmentActivity activity, WatchDialog dialog, String tag)` | 入队 | 以 `activity.toString()` 为 key 追加 `QueueItem(dialog, tag, dialog.getLayer())`，并记录 `QUEUE_ENQUEUE` 日志 |
| `public void dequeue(FragmentActivity activity)` | 出队并尝试显示下一个 | 取出队首；若 `DialogLayerManager.canShow` 为 `true` 则调用 `item.dialog.show(activity, item.tag)` 并记录 `QUEUE_DEQUEUE` 日志；否则放回队首 |
| `public void clear(String activityKey)` | 清理指定 Activity 的队列 | 直接移除该 key 的队列；**不会自动调用** |

- `dequeue` 仅在 `WatchDialog.dismiss()` 末尾被触发（且要求此时 Activity 仍存活）。
- 队列中元素类型为 `QueueItem`，公开字段：`public WatchDialog dialog`、`public String tag`、`public DialogLayer layer`，构造器 `public QueueItem(WatchDialog dialog, String tag, DialogLayer layer)`。

### PendingDialogStore（`io.watch.PendingDialogStore`）

单例待显示存储，按 `activity.toString()` 维护 `Map<String, Queue<PendingItem>>`。

| 方法签名 | 用途 | 行为 |
|----------|------|------|
| `public static synchronized PendingDialogStore getInstance()` | 获取单例 | — |
| `public void put(String activityKey, WatchDialog dialog, String tag)` | 存储待显示对话框 | 追加 `PendingItem(dialog, tag)` |
| `public Queue<PendingItem> take(String activityKey)` | 取出并移除某 Activity 的待显示队列 | 返回队列（可能为 `null`）并移除对应 key |

- `WatchDialog.show()` 仅在 `activity.getSupportFragmentManager().isStateSaved()` 为 `true` 时调用 `PendingDialogStore.put(...)`。
- **注意：模块内部没有任何地方调用 `take()`**，因此被暂存的对话框不会自动恢复显示，需要宿主在合适的时机（如 `onResume`/`onStart` 状态恢复后）手动 `take(activity.toString())` 并重新 `show`。
- 队列元素类型为 `PendingItem`，公开字段：`public WatchDialog dialog`、`public String tag`，构造器 `public PendingItem(WatchDialog dialog, String tag)`。

## 安全检测与 Handler

### ActivitySafetyChecker（`io.watch.ActivitySafetyChecker`）

全部为 `public static` 方法：

| 方法签名 | 用途 |
|----------|------|
| `public static boolean isActivityAlive(FragmentActivity activity)` | 校验 `null`、`isFinishing()`、`isDestroyed()`（API 17+） |
| `public static boolean isActivityAlive(Activity activity)` | 同上，兼容普通 `Activity` 重载 |
| `public static void safeRun(FragmentActivity activity, Runnable action)` | Activity 存活时在主线程 `runOnUiThread(action)`，否则静默丢弃 |
| `public static void safeRun(FragmentActivity activity, Runnable action, Runnable fallback)` | Activity 存活时执行 `action`，否则执行 `fallback`（非空时） |

### SafeHandler（`io.watch.SafeHandler`）

| 方法签名 | 用途 |
|----------|------|
| `public SafeHandler(FragmentActivity activity)` | 构造器，持有 Activity 弱引用与主线程 `Handler` |
| `public void postDelayed(Runnable runnable, long delayMillis)` | 延迟执行；真正执行前用 `ActivitySafetyChecker.isActivityAlive` 再检查，Activity 不可用时跳过 |
| `public void removeCallbacksAndMessages()` | 移除 Handler 所有回调与消息 |

## 日志回调与日志模型

### DialogLogger（`io.watch.DialogLogger`）

全部为 `public static` 方法，日志 TAG 固定为 `"WatchDialog"`：

| 方法签名 | 用途 |
|----------|------|
| `public static void log(LogEntry entry)` | 通知所有已注册回调；`entry == null` 时忽略；单个回调异常会被捕获并打印 `Error in log callback` |
| `public static void addCallback(DialogLogCallback callback)` | 添加日志回调（非空去重） |
| `public static void removeCallback(DialogLogCallback callback)` | 移除日志回调 |
| `public static void clearCallbacks()` | 清空所有回调后重新加入默认控制台回调 |

- 默认注册 `consoleCallback`，根据 `LogLevel` 分别调用 `Log.d` / `Log.i` / `Log.w` / `Log.e`，输出 `entry.format()`。
- 回调集合使用普通 `ArrayList`，未做线程同步。

### LogEntry（`io.watch.LogEntry`）

由 `LogEntry.Builder` 构建，字段只读。`Builder` 默认值：`timestamp = 当前毫秒`、`timestampNanos = 当前 nanoTime`、`level = LogLevel.DEBUG`、`message = ""`、`dialogTag = "unknown"`、`dialogClassName = "WatchDialog"`、`durationNanos = 0`。

| `LogEntry.Builder` 方法签名 | 用途 |
|-----------------------------|------|
| `public Builder setTimestamp(long timestamp)` | 毫秒时间戳 |
| `public Builder setTimestampNanos(long timestampNanos)` | 纳秒时间戳 |
| `public Builder setTimeZone(String timeZone)` | 时区 ID（默认系统时区 ID） |
| `public Builder setLevel(LogLevel level)` | 日志级别 |
| `public Builder setAction(DialogAction action)` | 行为动作（**必填**，`build()` 时为 `null` 抛 `IllegalArgumentException`） |
| `public Builder setMessage(String message)` | 日志消息（`null` 转为 `""`） |
| `public Builder setDialogTag(String dialogTag)` | 对话框 tag（`null` 转为 `"unknown"`） |
| `public Builder setDialogClassName(String dialogClassName)` | 对话框类名（`null` 转为 `"WatchDialog"`） |
| `public Builder setThrowable(Throwable throwable)` | 关联异常 |
| `public Builder putExtra(String key, Object value)` | 增加扩展键值 |
| `public Builder setDuration(long startNanos, long endNanos)` | 由起止 `nanoTime` 计算耗时（纳秒） |
| `public Builder setDurationNanos(long durationNanos)` | 直接设置耗时（纳秒） |
| `public LogEntry build()` | 构建 `LogEntry` |

| `LogEntry` 方法签名 | 用途 |
|---------------------|------|
| `public long getTimestamp()` | 毫秒时间戳 |
| `public long getTimestampNanos()` | 纳秒时间戳 |
| `public String getTimeFormatted()` | `yyyy-MM-dd HH:mm:ss.SSS` 格式时间 |
| `public String getTimeISO8601()` | ISO8601（UTC）时间 |
| `public String getTimeZone()` | 时区 ID |
| `public LogLevel getLevel()` / `public DialogAction getAction()` | 级别 / 动作 |
| `public String getMessage()` / `getDialogTag()` / `getDialogClassName()` | 消息 / tag / 类名 |
| `public Throwable getThrowable()` | 异常 |
| `public Map<String, Object> getExtras()` | 扩展字段 |
| `public long getDurationNanos()` / `getDurationMillis()` | 耗时（纳秒 / 毫秒） |
| `public String getRelativeTime()` | 相对时间描述（刚刚、N 秒前、N 分钟前、N 小时前、N 天前） |
| `public String format()` | 格式化文本：`[时间][级别][动作Code][tag] 消息 | Duration / Exception / Extras` |
| `public String toJSON()` | 输出 JSON 字符串，便于上报 |

### LogLevel（`io.watch.LogLevel`）

| 枚举值 | `getShortName()` | `getDescription()` |
|--------|------------------|--------------------|
| `DEBUG` | `"D"` | 调试 |
| `INFO` | `"I"` | 信息 |
| `WARN` | `"W"` | 警告 |
| `ERROR` | `"E"` | 错误 |

### DialogAction（`io.watch.DialogAction`）

公开方法：`public String getCode()`、`public String getDescription()`。

| 分组 | 枚举值（Code） |
|------|----------------|
| 创建与配置 | `CREATE`（Create）、`CONFIG_TITLE`（ConfigTitle）、`CONFIG_MESSAGE`（ConfigMessage）、`CONFIG_ICON`（ConfigIcon）、`CONFIG_BUTTON`（ConfigButton） |
| 显示相关 | `SHOW_ATTEMPT`（ShowAttempt）、`SAFETY_CHECK_PASS`（SafetyCheckPass）、`SAFETY_CHECK_FAIL`（SafetyCheckFail）、`SHOW_SUCCESS`（ShowSuccess）、`SHOW_FAILED`（ShowFailed） |
| 关闭相关 | `DISMISS_ATTEMPT`（DismissAttempt）、`DISMISS_SUCCESS`（DismissSuccess）、`DISMISS_FAILED`（DismissFailed）、`AUTO_DISMISS`（AutoDismiss） |
| 生命周期 | `RESUME`（Resume）、`PAUSE`（Pause）、`DESTROY`（Destroy） |
| 用户交互 | `BUTTON_CLICK_PRIMARY`（ButtonClickPrimary）、`BUTTON_CLICK_NEGATIVE`（ButtonClickNegative）、`BUTTON_CLICK_NEUTRAL`（ButtonClickNeutral）、`OUTSIDE_CLICK`（OutsideClick）、`SWIPE_DISMISS`（SwipeDismiss） |
| 层级与队列 | `LAYER_CHECK`（LayerCheck）、`QUEUE_ENQUEUE`（QueueEnqueue）、`QUEUE_DEQUEUE`（QueueDequeue） |
| 错误与异常 | `EXCEPTION_CAUGHT`（ExceptionCaught）、`ACTIVITY_DESTROYED`（ActivityDestroyed） |

> 注：`SAFETY_CHECK_PASS`、`BUTTON_CLICK_*`、`SWIPE_DISMISS`、`EXCEPTION_CAUGHT`、`ACTIVITY_DESTROYED` 当前源码中未实际产生日志；实际会记录的动作包括 `CREATE`、`CONFIG_*`、`SHOW_ATTEMPT`、`SAFETY_CHECK_FAIL`、`SHOW_SUCCESS`、`SHOW_FAILED`、`DISMISS_ATTEMPT`、`DISMISS_SUCCESS`、`DISMISS_FAILED`、`AUTO_DISMISS`、`RESUME`、`PAUSE`、`DESTROY`、`OUTSIDE_CLICK`、`LAYER_CHECK`、`QUEUE_ENQUEUE`、`QUEUE_DEQUEUE`。

### 耗时与时间工具

`DurationTracker`（`io.watch.DurationTracker`）：

| 方法签名 | 用途 |
|----------|------|
| `public void start(DialogAction action)` | 记录动作开始时间（`System.nanoTime()`） |
| `public long end(DialogAction action)` | 记录结束并返回耗时纳秒数（未开始过返回 `0`） |
| `public long elapsed(DialogAction action)` | 获取未结束动作的当前已耗时（纳秒） |

`DialogTimeUtils`（`io.watch.DialogTimeUtils`，final 工具类，私有构造）：

| 成员 | 说明 |
|------|------|
| 常量 `FORMAT_ISO8601` / `FORMAT_DEFAULT` / `FORMAT_COMPACT` / `FORMAT_TIME_ONLY` / `FORMAT_DATE_ONLY` | 时间格式常量 |
| 常量 `TIMEZONE_UTC = "UTC"` / `TIMEZONE_DEFAULT` | 时区常量（默认取系统时区 ID） |
| `public static long currentTimeMillis()` / `currentTimeNanos()` | 当前时间戳 |
| `public static String format(long timestamp, String pattern, String timeZoneId)` | 按模式与时区格式化 |
| `public static String formatDefault(long timestamp)` | 默认格式 |
| `public static String formatISO8601(long timestamp)` | ISO8601（UTC） |
| `public static long elapsedMillis(long startNanos, long endNanos)` / `elapsedMicros(...)` | 计算耗时（毫秒 / 微秒） |
| `public static String getRelativeTime(long timestamp)` | 相对时间描述 |

### DialogViewModel（`io.watch.DialogViewModel`）

继承 `androidx.lifecycle.ViewModel`，用于跨对话框共享数据：

| 方法签名 | 用途 | 说明 |
|----------|------|------|
| `public void postValue(String key, Object value)` | 写入键值并通知观察者 | 方法名虽为 `postValue`，实际调用的是 `sharedData.setValue(current)`，**必须在主线程调用**；且直接修改并复用当前 Map 实例 |
| `public LiveData<Object> getValue(String key)` | 获取指定 key 的 LiveData | 通过 `Transformations.map(sharedData, ...)` 实现 |
| `public LiveData<Map<String, Object>> getAllData()` | 获取全部共享数据的 LiveData | — |

> 模块不会自动在多个 `WatchDialog` 之间共享同一个 `DialogViewModel`，需要宿主自行创建并通过 `setViewModel` / `bindViewModel` 传入。

## 生命周期

`WatchDialog` 重写了 `Fragment` 的以下公开生命周期方法（由 FragmentManager 调度，业务代码通常无需直接调用）：

| 生命周期方法 | 主要行为 |
|--------------|----------|
| `onAttach(Context)` | 当 `context instanceof FragmentActivity` 时保存其弱引用到 `activityRef` |
| `onCreate(Bundle)` | `themeRes != 0` 时构造了带主题的 `ContextThemeWrapper` 但未使用；存在 `savedInstanceState` 时执行 `restoreState` |
| `onCreateView(...)` | 创建全屏遮罩容器（黑色 + `dimAmount` 透明度）与内容容器（全屏：MATCH_PARENT + 白色；非全屏：WRAP_CONTENT + 16dp padding + 白色圆角背景 + elevation 8dp）；`layoutRes != 0` 时 inflate 自定义布局（实际只有字段为 0 的默认路径可达）；否则创建默认动态布局（ImageView 图标 + TextView 标题 + TextView 消息 + 横向按钮容器，每次创建最多 3 个 Button）；按 `cancelableOnOutside` 设置遮罩点击关闭；设置根 View 可聚焦并拦截返回键（`cancelable` 时 `dismiss()`） |
| `onViewCreated(...)` | 依次回调 `viewBinder.onBind(this, rootView)`、`viewModelBinder.onBind(this, viewModel)`；非恢复状态时调用 `applyConfigToView()` 应用尺寸、圆角、遮罩透明度、标题/消息/图标 |
| `onResume()` | 恢复状态时重新应用配置；`autoDismissDelay > 0` 时投递自动关闭任务；`burnInProtection` 时延迟 30 秒启动防烧屏任务；再次向 `DialogLayerManager.onDialogShow` 注册；回调 `onShowListener.onShow(this)` |
| `onPause()` | 移除所有 Handler 回调与消息（停止自动关闭与防烧屏）；记录 `PAUSE` 日志 |
| `onDestroyView()` | 移除 Handler 回调；若尚未 `dismissCalled` 则触发 `onDismissListener`；向 `DialogLayerManager.onDialogDismiss` 注销；清理 ViewModel 弱引用与 Activity 弱引用；记录 `DESTROY` 日志 |
| `onSaveInstanceState(Bundle)` | 保存 `layer`、`tag`、`cancelable`、`cancelableOnOutside`、`widthPercent`、`fullscreen`、`cornerRadius`、`dimAmount`、`autoDismissDelay`、`dismissCalled`、`title`、`message`、`buttonCount`（记录动作写的是 `PAUSE`） |

**状态恢复说明**：`restoreState` 会恢复上述字段，并通过 `DialogLayer.values()[layerValue]` 还原层级（依赖当前枚举 ordinal 与 `getValue()` 一致），设置 `needRestore = true` 在下次 `onResume` 时重新 `applyConfigToView()`。**不会恢复** `buttonConfigs` 内容/监听、`iconRes`、`themeRes`、`layoutRes`、`burnInProtection`、`hapticFeedback`、`swipeToDismiss`、ViewModel 引用等。

**关闭时机说明**：

- 主动调用 `dismiss()`：先置 `dismissCalled = true`，移除 Fragment 后清理并重置 `dismissCalled = false`；此时 Fragment 的 `onDestroyView` 因 `dismissCalled` 为 `true` 不会再次触发 `onDismissListener`。
- 宿主销毁/外部移除 Fragment：`onDestroyView` 中若 `!dismissCalled` 则触发 `onDismissListener`，但**不会**调用 `DialogQueue.dequeue`。

## Java 示例

### 示例 1：普通确认对话框

```java
import android.os.Bundle;

import androidx.appcompat.app.AppCompatActivity;

import io.watch.OnDismissListener;
import io.watch.WatchDialog;

public class WatchDemoActivity extends AppCompatActivity {

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        WatchDialog dialog = WatchDialog.create(this)
                .setTitle("确认退出")
                .setMessage("确定要结束本次运动吗？")
                .setIcon(android.R.drawable.ic_dialog_alert)
                .setPositiveButton("确定", v -> {
                    // 业务处理；点击后框架会自动 dismiss()
                })
                .setNegativeButton("取消", v -> {
                    // 业务处理；点击后框架同样会自动 dismiss()
                })
                .setCancelable(true)
                .setCancelableOnOutside(false)
                .setOnShowListener(d -> {
                    // 已显示（onResume 时触发）
                })
                .setOnDismissListener(new OnDismissListener() {
                    @Override
                    public void onDismiss(WatchDialog d) {
                        // 已关闭
                    }
                });

        dialog.show(this, "confirm_exit");
    }
}
```

### 示例 2：高优先级告警（层级、自动关闭、防烧屏、非全屏圆角）

```java
import io.watch.DialogLayer;
import io.watch.WatchDialog;

WatchDialog alert = WatchDialog.create(this)
        .setLayer(DialogLayer.CRITICAL)
        .setTitle("电量低")
        .setMessage("当前电量低于 10%，请尽快充电")
        .setFullscreen(false)
        .setWidthPercent(0.9f)
        .setCornerRadius(16)
        .setDimAmount(0.7f)
        .setAutoDismissDelay(5000L)   // 5 秒后自动关闭
        .setBurnInProtection(true)    // 30 秒后开始微移防烧屏
        .setPositiveButton("知道了", null);

alert.show(this, "low_battery");
```

### 示例 3：注册日志回调并上传 JSON

```java
import android.util.Log;

import io.watch.DialogAction;
import io.watch.DialogLogger;
import io.watch.DialogLogCallback;
import io.watch.LogEntry;
import io.watch.LogLevel;

DialogLogCallback uploader = new DialogLogCallback() {
    @Override
    public void onLog(LogEntry entry) {
        if (entry.getLevel() == LogLevel.ERROR) {
            Log.e("WatchDialogUpload", entry.toJSON());
        }
        if (entry.getAction() == DialogAction.SHOW_FAILED) {
            // 上报显示失败
        }
    }
};

// 建议在 Application 或模块初始化时注册，退出时移除
DialogLogger.addCallback(uploader);

// 不再需要时：
// DialogLogger.removeCallback(uploader);
```

### 示例 4：绑定生命周期、视图与 ViewModel

```java
import androidx.lifecycle.ViewModelProvider;

import io.watch.DialogViewModel;
import io.watch.WatchDialog;

DialogViewModel vm = new ViewModelProvider(this).get(DialogViewModel.class);

WatchDialog dialog = WatchDialog.create(this)
        .setTitle("同步中")
        .setMessage("正在同步运动记录…")
        .bindLifecycle(this) // 宿主 ON_DESTROY 时自动 dismiss()
        .bindView((d, rootView) -> {
            // 视图已创建，可在这里操作 rootView
        })
        .bindViewModel(vm, (d, viewModel) -> {
            // ViewModel 已绑定，可在这里初始化数据
        });

dialog.show(this, "syncing");

// observe() 内部会调用 getViewLifecycleOwner()，必须在 show 之后（视图创建后）调用
dialog.observe(vm.getValue("progress"), value -> {
    if (value instanceof String) {
        dialog.setMessage((String) value);
    }
});
```

### 示例 5：安全延迟执行与清理

```java
import io.watch.ActivitySafetyChecker;
import io.watch.DialogQueue;
import io.watch.DialogLayerManager;
import io.watch.SafeHandler;

FragmentActivity activity = this; // 示例中的当前 FragmentActivity
SafeHandler safeHandler = new SafeHandler(activity);
safeHandler.postDelayed(() -> {
    // 仅在 Activity 仍存活时执行
}, 3000L);

ActivitySafetyChecker.safeRun(activity,
        () -> { /* 主线程执行 */ },
        () -> { /* Activity 不可用时的降级逻辑 */ });

// Activity 销毁时如果希望释放层级/队列缓存，需要手动调用（模块不会自动清理）：
// DialogLayerManager.getInstance().onActivityDestroyed(activity.toString());
// DialogQueue.getInstance().clear(activity.toString());
```

## 注意事项与已知局限

1. **包名与 namespace 不一致（重要）**：模块 namespace 为 `cn.panda.utils.library.watch`，但全部 24 个源码文件均为 `package io.watch;`，源码文件也放在 `cn/panda/utils/library/watch/watch/` 目录下。业务必须 `import io.watch.*`；若按 namespace 或目录包名导入会找不到类。
2. **当前源码存在两处接口签名不一致，可能导致编译失败**：
   - `WatchDialog.setItems` 在第 1071 行调用 `listener.onItemClick(this, index, items[index])`（3 参数），而 `OnItemClickListener` 接口只声明了 `onItemClick(WatchDialog dialog, int position)`（2 参数）。
   - `WatchDialog.setToggle` 在第 1200 行调用 `callback.onToggle(isChecked)`，而 `ToggleCallback` 接口只声明了 `onToggleChanged(boolean checked)`。
   - 因此在修复源码前，`setItems` / `setToggle` 无法按当前接口定义正常编译使用；修复时需统一接口与调用方签名。
3. **自定义布局与主题工厂当前未生效**：`create(context)` / `create(context, layoutRes)` / `create(context, layoutRes, themeRes)` 只是把参数写入 `Fragment` 的 arguments（`setArguments`），但 `WatchDialog` 全文没有调用 `getArguments()`，`layoutRes`、`themeRes` 字段始终保持默认值 `0`，`onCreateView` 中 `if (layoutRes != 0)` 自定义布局分支实际不可达；`onCreate` 中构造的 `ContextThemeWrapper` 也未使用。**当前所有对话框实际都使用动态生成的默认布局**。如需自定义布局，需要先修改模块源码接通 arguments 或提供直接设置字段的入口。
4. **预制内容方法只能在 `show` 之后调用，且 `setItems`/`setToggle` 存在编译问题**：`setItems`、`setProgress`、`setToggle` 在方法体开头立即调用 `requireContext()`，而 `Fragment.requireContext()` 在 `attach` 之前会抛 `IllegalStateException("Fragment ... not attached to a context")`。因此按常规链式写法在 `show` 前调用会直接崩溃；并且它们只有在 `contentContainer != null && rootView instanceof LinearLayout`（即 show 之后、使用默认布局）时才会真正把视图追加到根布局。`setItems`/`setProgress` 还会把消息 TextView 设为 `GONE`。
5. **多数外观配置只在视图创建时生效**：`setCancelableOnOutside`、`setCancelable`、`setWidthPercent`、`setFullscreen`、`setCornerRadius`、`setDimAmount`、`setGravity`、`setAnimations`、`setLayer` 等字段是在 `onCreateView`/`onViewCreated` 或 `show` 时读取的，必须在 `show` 之前设置；`show` 之后再改大多不会刷新现有视图。`setSwipeToDismiss(true)` 只有在调用时 `contentContainer != null`（即 show 之后）才注册触摸监听。`setMessageGravity` 也只在视图已存在时生效。
6. **按钮相关限制**：`setButtonCount` 必须在 `setButtonText` / `setButtonClickListener` / `setButtonStyle` 之前调用，否则因 `index >= buttonCount` 抛 `IllegalArgumentException`。按钮在 `onCreateView` 中按 `buttonCount` 一次性创建：`show` 之后调用 `setButtonCount` 不会重建按钮；`show` 之后调用 `setButtonClickListener` 只修改配置，不会绑定到已创建的 Button；只有 `setButtonText` 会同步更新已存在按钮的文字。所有按钮点击后框架都会自动 `dismiss()`。
7. **`setHapticFeedback` 仅保存字段**：源码中没有任何 `performHapticFeedback` 或 Vibrator 调用，开启后没有实际效果。
8. **`PendingDialogStore` 不会自动恢复**：`FragmentManager.isStateSaved()` 为 `true` 时 `show` 会把对话框放入 `PendingDialogStore` 并直接返回；但模块内没有任何 `take()` 调用，需要宿主自行在合适时机取出并重新 `show(activity, tag)`。
9. **层级管理器与队列不会自动清理**：`DialogLayerManager.onActivityDestroyed(activityKey)` 与 `DialogQueue.clear(activityKey)` 均为公开方法但模块不会自动调用，且内部 Map 以 `activity.toString()` 为 key 强引用 `WatchDialog`，若在 Activity 销毁时未手动清理可能造成泄漏。`PendingDialogStore` 同样无自动清理入口（仅 `take` 会移除 key）。
10. **同层级只保留一个对话框**：`DialogLayerManager` 使用 `TreeMap<Integer, WatchDialog>` 以层级值为 key，同一层级后 `show` 的对话框会覆盖 Map 中前一个记录；同层级 `canShow` 返回 `true`，不会排队。`canShow` 仅比较请求层级与当前最高层级（`>=` 即可显示）。被阻挡的低层级对话框进入 `DialogQueue`，仅在已有对话框 `dismiss()` 时触发 `dequeue`；若对话框是通过宿主销毁等非 `dismiss()` 路径移除，队列不会自动推进。
11. **`show()` 为同步事务**：使用 `commitNowAllowingStateLoss()` 立即提交，移除同 tag 旧 Fragment 同样使用 `commitNowAllowingStateLoss()`；这些 Fragment 操作要求在主线程调用（源码未显式校验线程）。`show()` 在 `isAdded()` 为真时直接返回，不会把已显示的 Fragment 重新挂载。`bringToFront()` 通过 `detach` + `attach` 重建视图。
12. **`dismiss()` 的表单清理细节**：`dismiss()` 中会 `mainHandler.removeCallbacksAndMessages(null)`，会清掉该 Handler 上的所有消息；`onCleanup()` 会清空 `viewModelRef` 并把 `dismissCalled` 重置为 `false`。`onPause()` 也会移除自动关闭/防烧屏任务，恢复后 `onResume()` 重新安排。
13. **状态保存不完整**：`onSaveInstanceState` / `restoreState` 只恢复基础配置、标题、消息、按钮数量等；按钮文字、监听器、图标资源、`layoutRes`/`themeRes`、防烧屏/触觉/滑动开关、ViewModel 等不会恢复。`restoreState` 通过 `DialogLayer.values()[layerValue]` 还原层级，依赖枚举 ordinal 与 value 一致。
14. **`observe()` 只能在 show 之后调用**：内部立即调用 `getViewLifecycleOwner()`，在视图创建前调用会抛 `IllegalStateException`；`bindView` 与 `bindViewModel` 可以提前设置，回调会在 `onViewCreated` 触发。
15. **`DialogViewModel.postValue` 实际是同步 `setValue`**：必须在主线程调用，且复用了当前 Map 实例，连续写入时需注意观察者收到的是同一可变 Map。
16. **`DialogLogger` 回调列表非线程安全**：`callbacks` 是普通 `ArrayList`，建议在主线程统一注册/移除回调；`clearCallbacks()` 会保留默认控制台回调。部分 `DialogAction` 枚举值当前未被日志使用（见上文日志章节）。
17. **无前台/后台限制与权限处理**：模块 manifest 为空，不含任何权限或组件；展示对话框需宿主 Activity 位于前台且已创建 `android.R.id.content`。
18. **无单元测试覆盖**：模块只包含模板化的 `ExampleUnitTest` 与 `ExampleInstrumentedTest`，没有针对 `WatchDialog`、层级、队列的专门测试。

## 相关文档

- [返回文档首页](../README.md)
- [MusicPlayer 音乐播放模块使用文档](../musicplayer/README.md)
- [AAR 升级迁移指南（pandaLibrary 主库）](../migration/AAR_MIGRATION_GUIDE.md)
