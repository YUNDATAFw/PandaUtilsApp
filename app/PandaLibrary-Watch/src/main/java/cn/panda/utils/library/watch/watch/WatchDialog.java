package io.watch;

import android.content.Context;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.DrawableRes;
import androidx.annotation.IdRes;
import androidx.annotation.LayoutRes;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.annotation.StyleRes;
import androidx.fragment.app.Fragment;
import androidx.fragment.app.FragmentActivity;
import androidx.fragment.app.FragmentManager;
import androidx.fragment.app.FragmentTransaction;
import androidx.lifecycle.Lifecycle;
import androidx.lifecycle.LifecycleOwner;
import androidx.lifecycle.LifecycleRegistry;
import androidx.lifecycle.Observer;
import androidx.lifecycle.ViewModel;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.List;

/**
 * 手表端纯 Fragment 对话框方案,完全替代原生 Dialog
 */
public class WatchDialog extends Fragment {
    private static final String TAG = "WatchDialog";
    
    // ========== 配置参数 ==========
    private int layoutRes = 0;
    private int themeRes = 0;
    private DialogLayer layer = DialogLayer.NORMAL;
    private float widthPercent = 1.0f; // 默认全屏
    private boolean fullscreen = true; // 默认全屏模式
    private int cornerRadius = 0; // 全屏时圆角为0
    private float dimAmount = 0.6f;
    private int gravity = Gravity.CENTER;
    private int enterAnim = 0;
    private int exitAnim = 0;
    private boolean cancelable = true;
    private boolean cancelableOnOutside = false;
    private long autoDismissDelay = 0;
    private boolean hapticFeedback = false;
    private boolean burnInProtection = false;
    private boolean swipeToDismiss = false;
    
    // ========== 动态内容 ==========
    private CharSequence title;
    private CharSequence message;
    private int iconRes = 0;
    private int buttonCount = 0;
    private List<ButtonConfig> buttonConfigs = new ArrayList<>();
    
    // ========== 视图引用 ==========
    private View rootView;
    private FrameLayout maskContainer;
    private FrameLayout contentContainer;
    private TextView tvTitle;
    private TextView tvMessage;
    private ImageView ivIcon;
    private LinearLayout buttonContainer;
    
    // ========== 回调 ==========
    private OnShowListener onShowListener;
    private OnDismissListener onDismissListener;
    private ViewBinder viewBinder;
    
    // ========== ViewModel ==========
    private WeakReference<ViewModel> viewModelRef;
    private ViewModelBinder viewModelBinder;
    
    // ========== 安全相关 ==========
    private WeakReference<FragmentActivity> activityRef;
    private volatile boolean dismissCalled = false;
    private Handler mainHandler = new Handler(Looper.getMainLooper());
    private DurationTracker durationTracker = new DurationTracker();
    private String currentTag;
    private boolean needRestore = false;
    
    // ========== 自动关闭任务 ==========
    private Runnable autoDismissRunnable = new Runnable() {
        @Override
        public void run() {
            if (dismissCalled) return;
            
            FragmentActivity activity = getSafeActivity();
            if (activity != null) {
                DialogLogger.log(new LogEntry.Builder()
                    .setLevel(LogLevel.INFO)
                    .setAction(DialogAction.AUTO_DISMISS)
                    .setMessage("Auto dismiss triggered")
                    .setDialogTag(currentTag)
                    .build());
                dismiss();
            } else {
                dismissCalled = true;
                onCleanup();
            }
        }
    };
    
    // ========== 防烧屏任务 ==========
    private Runnable burnInProtectionRunnable = new Runnable() {
        @Override
        public void run() {
            if (!burnInProtection || dismissCalled || contentContainer == null) return;
            
            // 微移 ±2dp
            float offset = (float) (Math.random() * 4 - 2);
            contentContainer.animate()
                .translationX(offset)
                .translationY(offset)
                .setDuration(500)
                .withEndAction(() -> {
                    if (!dismissCalled && contentContainer != null) {
                        contentContainer.animate()
                            .translationX(0)
                            .translationY(0)
                            .setDuration(500)
                            .start();
                    }
                })
                .start();
            
            // 30秒后再次执行
            if (!dismissCalled) {
                mainHandler.postDelayed(this, 30000);
            }
        }
    };

    // ==================== 工厂方法 ====================
    
    /**
     * 创建动态模式对话框
     */
    public static WatchDialog create(Context context) {
        WatchDialog dialog = new WatchDialog();
        Bundle args = new Bundle();
        args.putInt("layoutRes", 0);
        dialog.setArguments(args);
        
        DialogLogger.log(new LogEntry.Builder()
            .setLevel(LogLevel.DEBUG)
            .setAction(DialogAction.CREATE)
            .setMessage("Dialog created (dynamic mode)")
            .build());
        
        return dialog;
    }
    
    /**
     * 创建自定义布局对话框
     */
    public static WatchDialog create(Context context, @LayoutRes int layoutRes) {
        WatchDialog dialog = new WatchDialog();
        Bundle args = new Bundle();
        args.putInt("layoutRes", layoutRes);
        dialog.setArguments(args);
        
        DialogLogger.log(new LogEntry.Builder()
            .setLevel(LogLevel.DEBUG)
            .setAction(DialogAction.CREATE)
            .setMessage("Dialog created with layout: " + layoutRes)
            .build());
        
        return dialog;
    }
    
    /**
     * 创建带主题的自定义布局对话框
     */
    public static WatchDialog create(Context context, @LayoutRes int layoutRes, @StyleRes int themeRes) {
        WatchDialog dialog = new WatchDialog();
        Bundle args = new Bundle();
        args.putInt("layoutRes", layoutRes);
        args.putInt("themeRes", themeRes);
        dialog.setArguments(args);
        
        DialogLogger.log(new LogEntry.Builder()
            .setLevel(LogLevel.DEBUG)
            .setAction(DialogAction.CREATE)
            .setMessage("Dialog created with layout: " + layoutRes + ", theme: " + themeRes)
            .build());
        
        return dialog;
    }

    // ==================== 显示/关闭方法 ====================
    
    /**
     * 显示对话框(自动生成tag)
     */
    public void show(FragmentActivity activity) {
        show(activity, "watch_dialog_" + System.currentTimeMillis());
    }
    
    /**
     * 显示对话框(指定tag)
     */
    public void show(FragmentActivity activity, String tag) {
        durationTracker.start(DialogAction.SHOW_ATTEMPT);
        currentTag = tag;
        
        // 1. 前置检查:Activity 是否存活
        if (!ActivitySafetyChecker.isActivityAlive(activity)) {
            DialogLogger.log(new LogEntry.Builder()
                .setLevel(LogLevel.WARN)
                .setAction(DialogAction.SAFETY_CHECK_FAIL)
                .setMessage("Activity is not alive, skip show()")
                .setDialogTag(tag)
                .build());
            return;
        }
        
        // 2. 前置检查:是否已添加
        if (isAdded()) {
            DialogLogger.log(new LogEntry.Builder()
                .setLevel(LogLevel.WARN)
                .setAction(DialogAction.SHOW_FAILED)
                .setMessage("Dialog already added, skip show()")
                .setDialogTag(tag)
                .build());
            return;
        }
        
        // 3. 前置检查:FragmentManager 状态
        if (activity.getSupportFragmentManager().isStateSaved()) {
            DialogLogger.log(new LogEntry.Builder()
                .setLevel(LogLevel.WARN)
                .setAction(DialogAction.SHOW_FAILED)
                .setMessage("FragmentManager state saved, store to pending")
                .setDialogTag(tag)
                .build());
            PendingDialogStore.getInstance().put(activity.toString(), this, tag);
            return;
        }
        
        // 4. 层级检查
        if (!DialogLayerManager.getInstance().canShow(activity.toString(), this.layer)) {
            DialogLogger.log(new LogEntry.Builder()
                .setLevel(LogLevel.DEBUG)
                .setAction(DialogAction.LAYER_CHECK)
                .setMessage("Layer blocked, enqueue")
                .setDialogTag(tag)
                .build());
            DialogQueue.getInstance().enqueue(activity, this, tag);
            return;
        }
        
        // 5. 移除同 tag 旧实例
        FragmentManager fm = activity.getSupportFragmentManager();
        Fragment old = fm.findFragmentByTag(tag);
        if (old != null) {
            fm.beginTransaction().remove(old).commitNowAllowingStateLoss();
        }
        
        // 6. 安全提交
        try {
            FragmentTransaction transaction = fm.beginTransaction()
                .add(android.R.id.content, this, tag);
            
            if (enterAnim != 0 && exitAnim != 0) {
                transaction.setCustomAnimations(enterAnim, exitAnim);
            }
            
            transaction.commitNowAllowingStateLoss();
            
            // 7. 注册层级
            DialogLayerManager.getInstance().onDialogShow(activity.toString(), this);
            
            long durationNanos = durationTracker.end(DialogAction.SHOW_ATTEMPT);
            DialogLogger.log(new LogEntry.Builder()
                .setLevel(LogLevel.INFO)
                .setAction(DialogAction.SHOW_SUCCESS)
                .setMessage("Dialog shown with tag: " + tag + ", layer: " + layer.name())
                .setDialogTag(tag)
                .setDurationNanos(durationNanos)
                .putExtra("layer", layer.name())
                .putExtra("width_percent", widthPercent)
                .putExtra("corner_radius", cornerRadius)
                .build());
                
        } catch (IllegalStateException e) {
            DialogLogger.log(new LogEntry.Builder()
                .setLevel(LogLevel.ERROR)
                .setAction(DialogAction.SHOW_FAILED)
                .setMessage("Failed to show dialog: " + e.getMessage())
                .setDialogTag(tag)
                .setThrowable(e)
                .build());
            // 降级:入队等待
            DialogQueue.getInstance().enqueue(activity, this, tag);
        }
    }
    
    /**
     * 关闭对话框
     */
    public void dismiss() {
        // 1. 防止重复调用
        if (dismissCalled) return;
        dismissCalled = true;
        
        durationTracker.start(DialogAction.DISMISS_ATTEMPT);
        
        // 2. 清理延时任务
        mainHandler.removeCallbacksAndMessages(null);
        
        // 3. 注销层级(不依赖 Activity 存活)
        String activityKey = getActivityKey();
        if (activityKey != null) {
            DialogLayerManager.getInstance().onDialogDismiss(activityKey, this);
        }
        
        // 4. 安全移除 Fragment
        if (!isAdded()) {
            onCleanup();
            return;
        }
        
        try {
            FragmentManager fm = getParentFragmentManager();
            if (!fm.isStateSaved()) {
                fm.beginTransaction()
                  .remove(this)
                  .commitNowAllowingStateLoss();
            } else {
                fm.beginTransaction()
                  .remove(this)
                  .commitAllowingStateLoss();
            }
        } catch (IllegalStateException e) {
            DialogLogger.log(new LogEntry.Builder()
                .setLevel(LogLevel.ERROR)
                .setAction(DialogAction.DISMISS_FAILED)
                .setMessage("Failed to dismiss dialog: " + e.getMessage())
                .setDialogTag(currentTag)
                .setThrowable(e)
                .build());
        } finally {
            onCleanup();
        }
        
        // 5. 触发回调(不依赖 UI)
        if (onDismissListener != null) {
            onDismissListener.onDismiss(this);
        }
        
        long durationNanos = durationTracker.end(DialogAction.DISMISS_ATTEMPT);
        DialogLogger.log(new LogEntry.Builder()
            .setLevel(LogLevel.INFO)
            .setAction(DialogAction.DISMISS_SUCCESS)
            .setMessage("Dialog dismissed successfully")
            .setDialogTag(currentTag)
            .setDurationNanos(durationNanos)
            .build());
        
        // 6. 触发队列下一个
        FragmentActivity activity = getSafeActivity();
        if (activity != null) {
            DialogQueue.getInstance().dequeue(activity);
        }
    }
    
    /**
     * 判断是否正在显示
     */
    public boolean isShowing() {
        return isAdded() && getView() != null && getView().getVisibility() == View.VISIBLE;
    }
    
    /**
     * 隐藏对话框(不销毁)
     */
    public void hide() {
        if (getView() != null) {
            getView().setVisibility(View.GONE);
        }
    }
    
    /**
     * 取消隐藏
     */
    public void unhide() {
        if (getView() != null) {
            getView().setVisibility(View.VISIBLE);
            bringToFront();
        }
    }
    
    /**
     * 置顶显示
     */
    public void bringToFront() {
        if (!isAdded()) return;
        FragmentManager fm = getParentFragmentManager();
        fm.beginTransaction()
          .detach(this)
          .attach(this)
          .commitNowAllowingStateLoss();
    }

    // ==================== 生命周期方法 ====================
    
    @Override
    public void onAttach(@NonNull Context context) {
        super.onAttach(context);
        if (context instanceof FragmentActivity) {
            activityRef = new WeakReference<>((FragmentActivity) context);
        }
    }
    
    @Override
    public void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        
        // 应用主题
        if (themeRes != 0) {
            Context themedContext = new android.view.ContextThemeWrapper(requireContext(), themeRes);
            // 主题已在构造时应用
        }
        
        if (savedInstanceState != null) {
            // 恢复状态
            restoreState(savedInstanceState);
        }
    }
    
    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container, @Nullable Bundle savedInstanceState) {
        // 如果设置了主题,使用带主题的Inflater
        LayoutInflater themedInflater = inflater;
        if (themeRes != 0) {
            themedInflater = inflater.cloneInContext(new android.view.ContextThemeWrapper(requireContext(), themeRes));
        }
        
        // 创建遮罩层(全屏)
        maskContainer = new FrameLayout(requireContext());
        FrameLayout.LayoutParams maskParams = new FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT
        );
        maskContainer.setLayoutParams(maskParams);
        maskContainer.setBackgroundColor(Color.argb((int)(255 * dimAmount), 0, 0, 0));
        
        // 创建内容容器
        contentContainer = new FrameLayout(requireContext());
        FrameLayout.LayoutParams contentParams = new FrameLayout.LayoutParams(
            fullscreen ? ViewGroup.LayoutParams.MATCH_PARENT : ViewGroup.LayoutParams.WRAP_CONTENT,
            fullscreen ? ViewGroup.LayoutParams.MATCH_PARENT : ViewGroup.LayoutParams.WRAP_CONTENT
        );
        contentParams.gravity = gravity;
        contentContainer.setLayoutParams(contentParams);
        
        // 非全屏时才设置padding和圆角
        if (!fullscreen) {
            contentContainer.setPadding(dpToPx(16), dpToPx(16), dpToPx(16), dpToPx(16));
            
            // 设置圆角背景
            GradientDrawable drawable = new GradientDrawable();
            drawable.setCornerRadius(dpToPx(cornerRadius));
            drawable.setColor(Color.WHITE);
            contentContainer.setBackground(drawable);
            contentContainer.setElevation(dpToPx(8));
            contentContainer.setClipToOutline(true);
        } else {
            // 全屏时使用白色背景
            contentContainer.setBackgroundColor(Color.WHITE);
        }
        
        maskContainer.addView(contentContainer);
        
        // 根据是否有自定义布局决定内容
        if (layoutRes != 0) {
            // 使用自定义布局
            rootView = themedInflater.inflate(layoutRes, contentContainer, false);
            contentContainer.addView(rootView);
        } else {
            // 动态生成默认布局
            rootView = createDefaultLayout(themedInflater, contentContainer);
        }
        
        // 点击外部关闭
        if (cancelableOnOutside) {
            maskContainer.setOnClickListener(v -> {
                DialogLogger.log(new LogEntry.Builder()
                    .setLevel(LogLevel.DEBUG)
                    .setAction(DialogAction.OUTSIDE_CLICK)
                    .setMessage("Outside clicked, dismiss")
                    .setDialogTag(currentTag)
                    .build());
                dismiss();
            });
            
            // 阻止内容区域点击事件穿透到遮罩层
            contentContainer.setOnClickListener(v -> {
                // 消费点击事件
            });
        }
        
        // 拦截返回键
        rootView.setFocusableInTouchMode(true);
        rootView.requestFocus();
        rootView.setOnKeyListener((v, keyCode, event) -> {
            if (keyCode == KeyEvent.KEYCODE_BACK && event.getAction() == KeyEvent.ACTION_UP) {
                if (cancelable) {
                    dismiss();
                    return true;
                }
            }
            return false;
        });
        
        return maskContainer;
    }
    
    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);
        
        // 绑定 View
        if (viewBinder != null && rootView != null) {
            viewBinder.onBind(this, rootView);
        }
        
        // 绑定 ViewModel
        if (viewModelBinder != null && viewModelRef != null && viewModelRef.get() != null) {
            viewModelBinder.onBind(this, viewModelRef.get());
        }
        
        // 应用配置到视图
        if (!needRestore) {
            applyConfigToView();
        }
    }
    
    @Override
    public void onResume() {
        super.onResume();
        
        // 如果是恢复状态,重新应用配置
        if (needRestore && getView() != null) {
            applyConfigToView();
            needRestore = false;
        }
        
        // 启动自动关闭计时器
        if (autoDismissDelay > 0 && !dismissCalled) {
            mainHandler.postDelayed(autoDismissRunnable, autoDismissDelay);
            
            DialogLogger.log(new LogEntry.Builder()
                .setLevel(LogLevel.DEBUG)
                .setAction(DialogAction.RESUME)
                .setMessage("Dialog resumed, auto-dismiss scheduled in " + autoDismissDelay + "ms")
                .setDialogTag(currentTag)
                .build());
        }
        
        // 启动防烧屏
        if (burnInProtection && !dismissCalled) {
            mainHandler.postDelayed(burnInProtectionRunnable, 30000);
        }
        
        // 注册层级
        FragmentActivity activity = getSafeActivity();
        if (activity != null) {
            DialogLayerManager.getInstance().onDialogShow(activity.toString(), this);
        }
        
        // 触发显示回调
        if (onShowListener != null) {
            onShowListener.onShow(this);
        }
    }
    
    @Override
    public void onPause() {
        super.onPause();
        
        // 停止所有延时任务
        mainHandler.removeCallbacksAndMessages(null);
        
        DialogLogger.log(new LogEntry.Builder()
            .setLevel(LogLevel.DEBUG)
            .setAction(DialogAction.PAUSE)
            .setMessage("Dialog paused")
            .setDialogTag(currentTag)
            .build());
    }
    
    @Override
    public void onDestroyView() {
        super.onDestroyView();
        
        // 1. 清理延时任务
        mainHandler.removeCallbacksAndMessages(null);
        
        // 2. 触发 dismiss 回调(如果还没触发过)
        if (onDismissListener != null && !dismissCalled) {
            onDismissListener.onDismiss(this);
        }
        
        // 3. 注销层级
        String activityKey = getActivityKey();
        if (activityKey != null) {
            DialogLayerManager.getInstance().onDialogDismiss(activityKey, this);
        }
        
        // 4. 清理 ViewModel 引用
        if (viewModelRef != null) {
            viewModelRef.clear();
        }
        
        // 5. 清理 Activity 弱引用
        if (activityRef != null) {
            activityRef.clear();
        }
        
        DialogLogger.log(new LogEntry.Builder()
            .setLevel(LogLevel.DEBUG)
            .setAction(DialogAction.DESTROY)
            .setMessage("Dialog destroyed")
            .setDialogTag(currentTag)
            .build());
    }
    
    @Override
    public void onSaveInstanceState(@NonNull Bundle outState) {
        super.onSaveInstanceState(outState);
        
        // 保存配置状态
        outState.putInt("layer", layer != null ? layer.getValue() : DialogLayer.NORMAL.getValue());
        outState.putString("tag", currentTag);
        outState.putBoolean("cancelable", cancelable);
        outState.putBoolean("cancelableOnOutside", cancelableOnOutside);
        outState.putFloat("widthPercent", widthPercent);
        outState.putBoolean("fullscreen", fullscreen);
        outState.putInt("cornerRadius", cornerRadius);
        outState.putFloat("dimAmount", dimAmount);
        outState.putLong("autoDismissDelay", autoDismissDelay);
        outState.putBoolean("dismissCalled", dismissCalled);
        
        // 保存动态内容
        outState.putString("title", title != null ? title.toString() : null);
        outState.putString("message", message != null ? message.toString() : null);
        outState.putInt("buttonCount", buttonCount);
        
        DialogLogger.log(new LogEntry.Builder()
            .setLevel(LogLevel.DEBUG)
            .setAction(DialogAction.PAUSE)
            .setMessage("State saved")
            .setDialogTag(currentTag)
            .build());
    }

    // ==================== 动态组件配置方法 ====================
    
    /**
     * 设置标题
     */
    public WatchDialog setTitle(CharSequence title) {
        this.title = title;
        
        DialogLogger.log(new LogEntry.Builder()
            .setLevel(LogLevel.DEBUG)
            .setAction(DialogAction.CONFIG_TITLE)
            .setMessage("Title configured: " + title)
            .setDialogTag(currentTag)
            .build());
        
        if (tvTitle != null) {
            tvTitle.setText(title);
            tvTitle.setVisibility(title == null || title.length() == 0 ? View.GONE : View.VISIBLE);
        }
        return this;
    }
    
    /**
     * 设置消息
     */
    public WatchDialog setMessage(CharSequence message) {
        this.message = message;
        
        DialogLogger.log(new LogEntry.Builder()
            .setLevel(LogLevel.DEBUG)
            .setAction(DialogAction.CONFIG_MESSAGE)
            .setMessage("Message configured")
            .setDialogTag(currentTag)
            .build());
        
        if (tvMessage != null) {
            tvMessage.setText(message);
        }
        return this;
    }
    
    /**
     * 设置消息对齐方式
     */
    public WatchDialog setMessageGravity(int gravity) {
        if (tvMessage != null) {
            tvMessage.setGravity(gravity);
        }
        return this;
    }
    
    /**
     * 设置图标
     */
    public WatchDialog setIcon(@DrawableRes int iconRes) {
        this.iconRes = iconRes;
        
        DialogLogger.log(new LogEntry.Builder()
            .setLevel(LogLevel.DEBUG)
            .setAction(DialogAction.CONFIG_ICON)
            .setMessage("Icon configured: " + iconRes)
            .setDialogTag(currentTag)
            .build());
        
        if (ivIcon != null && iconRes != 0) {
            ivIcon.setImageResource(iconRes);
            ivIcon.setVisibility(View.VISIBLE);
        }
        return this;
    }
    
    /**
     * 设置按钮数量
     */
    public WatchDialog setButtonCount(int count) {
        if (count < 0 || count > 3) {
            throw new IllegalArgumentException("Button count must be between 0 and 3");
        }
        this.buttonCount = count;
        
        // 初始化按钮配置
        while (buttonConfigs.size() < count) {
            buttonConfigs.add(new ButtonConfig());
        }
        
        return this;
    }
    
    /**
     * 设置按钮文本
     */
    public WatchDialog setButtonText(int index, CharSequence text) {
        if (index < 0 || index >= buttonCount) {
            throw new IllegalArgumentException("Invalid button index: " + index);
        }
        
        buttonConfigs.get(index).setText(text);
        
        DialogLogger.log(new LogEntry.Builder()
            .setLevel(LogLevel.DEBUG)
            .setAction(DialogAction.CONFIG_BUTTON)
            .setMessage("Button configured: index=" + index + ", text=" + text)
            .setDialogTag(currentTag)
            .build());
        
        // 如果视图已创建,直接更新
        if (buttonContainer != null && index < buttonContainer.getChildCount()) {
            Button button = (Button) buttonContainer.getChildAt(index);
            button.setText(text);
        }
        
        return this;
    }
    
    /**
     * 设置按钮点击监听
     */
    public WatchDialog setButtonClickListener(int index, View.OnClickListener listener) {
        if (index < 0 || index >= buttonCount) {
            throw new IllegalArgumentException("Invalid button index: " + index);
        }
        
        buttonConfigs.get(index).setListener(v -> {
            if (listener != null) {
                listener.onClick(v);
            }
            // 默认自动关闭
            dismiss();
        });
        
        return this;
    }
    
    /**
     * 设置按钮样式
     */
    public WatchDialog setButtonStyle(int index, int style) {
        if (index < 0 || index >= buttonCount) {
            throw new IllegalArgumentException("Invalid button index: " + index);
        }
        
        buttonConfigs.get(index).setStyle(style);
        return this;
    }
    
    /**
     * 设置主按钮(快捷方法)
     */
    public WatchDialog setPositiveButton(CharSequence text, View.OnClickListener listener) {
        setButtonCount(Math.max(buttonCount, 1));
        setButtonText(0, text);
        setButtonClickListener(0, listener);
        setButtonStyle(0, ButtonConfig.STYLE_PRIMARY);
        return this;
    }
    
    /**
     * 设置取消按钮(快捷方法)
     */
    public WatchDialog setNegativeButton(CharSequence text, View.OnClickListener listener) {
        setButtonCount(Math.max(buttonCount, 2));
        setButtonText(1, text);
        setButtonClickListener(1, listener);
        setButtonStyle(1, ButtonConfig.STYLE_SECONDARY);
        return this;
    }

    // ==================== 自定义布局操作方法 ====================
    
    /**
     * 查找视图
     */
    @SuppressWarnings("unchecked")
    public <T extends View> T findViewById(@IdRes int id) {
        if (rootView == null) return null;
        return (T) rootView.findViewById(id);
    }
    
    /**
     * 绑定视图
     */
    public WatchDialog bindView(ViewBinder binder) {
        this.viewBinder = binder;
        return this;
    }
    
    /**
     * 设置文本
     */
    public WatchDialog setText(@IdRes int id, CharSequence text) {
        View view = findViewById(id);
        if (view instanceof TextView) {
            ((TextView) view).setText(text);
        }
        return this;
    }
    
    /**
     * 设置图片资源
     */
    public WatchDialog setImageResource(@IdRes int id, @DrawableRes int res) {
        View view = findViewById(id);
        if (view instanceof ImageView) {
            ((ImageView) view).setImageResource(res);
        }
        return this;
    }

    // ==================== 外观/行为配置 ====================
    
    /**
     * 设置点击外部可关闭
     */
    public WatchDialog setCancelableOnOutside(boolean cancelable) {
        this.cancelableOnOutside = cancelable;
        return this;
    }
    
    /**
     * 设置可关闭(返回键)
     */
    public WatchDialog setCancelable(boolean cancelable) {
        this.cancelable = cancelable;
        return this;
    }
    
    /**
     * 设置宽度百分比
     */
    public WatchDialog setWidthPercent(float percent) {
        this.widthPercent = percent;
        this.fullscreen = (percent >= 1.0f);
        return this;
    }
    
    /**
     * 设置全屏模式
     */
    public WatchDialog setFullscreen(boolean fullscreen) {
        this.fullscreen = fullscreen;
        if (fullscreen) {
            this.widthPercent = 1.0f;
            this.cornerRadius = 0;
        }
        return this;
    }
    
    /**
     * 设置圆角半径(dp)
     */
    public WatchDialog setCornerRadius(int radiusDp) {
        this.cornerRadius = radiusDp;
        return this;
    }
    
    /**
     * 设置遮罩透明度
     */
    public WatchDialog setDimAmount(float amount) {
        this.dimAmount = amount;
        return this;
    }
    
    /**
     * 设置对齐方式
     */
    public WatchDialog setGravity(int gravity) {
        this.gravity = gravity;
        return this;
    }
    
    /**
     * 设置动画
     */
    public WatchDialog setAnimations(@AnimRes int enter, @AnimRes int exit) {
        this.enterAnim = enter;
        this.exitAnim = exit;
        return this;
    }

    // ==================== 手表专用拓展方法 ====================
    
    /**
     * 设置防烧屏
     */
    public WatchDialog setBurnInProtection(boolean enable) {
        this.burnInProtection = enable;
        return this;
    }
    
    /**
     * 设置触觉反馈
     */
    public WatchDialog setHapticFeedback(boolean enable) {
        this.hapticFeedback = enable;
        return this;
    }
    
    /**
     * 设置自动关闭延迟(毫秒)
     */
    public WatchDialog setAutoDismissDelay(long millis) {
        this.autoDismissDelay = millis;
        return this;
    }
    
    /**
     * 设置滑动关闭
     */
    public WatchDialog setSwipeToDismiss(boolean enable) {
        this.swipeToDismiss = enable;
        
        if (enable && contentContainer != null) {
            // 实现滑动手势检测
            final float[] startY = {0};
            final float[] startX = {0};
            
            contentContainer.setOnTouchListener((v, event) -> {
                switch (event.getAction()) {
                    case android.view.MotionEvent.ACTION_DOWN:
                        startY[0] = event.getY();
                        startX[0] = event.getX();
                        return true;
                        
                    case android.view.MotionEvent.ACTION_MOVE:
                        float deltaY = event.getY() - startY[0];
                        float deltaX = event.getX() - startX[0];
                        
                        // 如果垂直滑动距离大于水平滑动，且向下滑动超过100px
                        if (Math.abs(deltaY) > Math.abs(deltaX) && deltaY > 100) {
                            v.setTranslationY(deltaY);
                            v.setAlpha(1 - (deltaY / v.getHeight()));
                        }
                        return true;
                        
                    case android.view.MotionEvent.ACTION_UP:
                        float finalDeltaY = event.getY() - startY[0];
                        
                        // 如果向下滑动超过屏幕高度的1/3，则关闭
                        if (finalDeltaY > v.getHeight() / 3) {
                            dismiss();
                        } else {
                            // 否则恢复原位
                            v.animate()
                                .translationY(0)
                                .alpha(1)
                                .setDuration(200)
                                .start();
                        }
                        return true;
                }
                return false;
            });
        }
        
        return this;
    }

    // ==================== 内容组件预制 ====================
    
    /**
     * 设置列表项
     */
    public WatchDialog setItems(CharSequence[] items, OnItemClickListener listener) {
        if (items == null || items.length == 0) return this;
        
        // 创建垂直的LinearLayout作为列表容器
        LinearLayout listContainer = new LinearLayout(requireContext());
        listContainer.setOrientation(LinearLayout.VERTICAL);
        listContainer.setPadding(dpToPx(16), dpToPx(16), dpToPx(16), dpToPx(16));
        
        for (int i = 0; i < items.length; i++) {
            final int index = i;
            TextView itemView = new TextView(requireContext());
            itemView.setText(items[i]);
            itemView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
            itemView.setPadding(dpToPx(12), dpToPx(12), dpToPx(12), dpToPx(12));
            itemView.setGravity(Gravity.CENTER_VERTICAL);
            
            // 添加分隔线（除了最后一项）
            if (i < items.length - 1) {
                View divider = new View(requireContext());
                divider.setLayoutParams(new ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    1
                ));
                divider.setBackgroundColor(Color.parseColor("#E0E0E0"));
                listContainer.addView(divider);
            }
            
            // 点击事件
            itemView.setOnClickListener(v -> {
                if (listener != null) {
                    listener.onItemClick(this, index, items[index]);
                }
                dismiss();
            });
            
            listContainer.addView(itemView);
        }
        
        // 如果rootView存在，将列表添加到其中
        if (contentContainer != null && rootView instanceof LinearLayout) {
            LinearLayout rootLayout = (LinearLayout) rootView;
            // 移除旧的内容视图（如果有）
            if (tvMessage != null) {
                tvMessage.setVisibility(View.GONE);
            }
            rootLayout.addView(listContainer);
        }
        
        DialogLogger.log(new LogEntry.Builder()
            .setLevel(LogLevel.DEBUG)
            .setAction(DialogAction.CONFIG_MESSAGE)
            .setMessage("List items configured: count=" + items.length)
            .setDialogTag(currentTag)
            .build());
        
        return this;
    }
    
    /**
     * 设置进度
     */
    public WatchDialog setProgress(int percent) {
        if (percent < 0) percent = 0;
        if (percent > 100) percent = 100;
        
        // 创建进度条容器
        LinearLayout progressContainer = new LinearLayout(requireContext());
        progressContainer.setOrientation(LinearLayout.VERTICAL);
        progressContainer.setPadding(dpToPx(16), dpToPx(16), dpToPx(16), dpToPx(16));
        progressContainer.setGravity(Gravity.CENTER);
        
        // 创建进度条背景
        View progressBarBg = new View(requireContext());
        progressBarBg.setLayoutParams(new ViewGroup.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            dpToPx(8)
        ));
        progressBarBg.setBackgroundColor(Color.parseColor("#E0E0E0"));
        
        // 创建进度条前景
        View progressBarFg = new View(requireContext());
        ViewGroup.LayoutParams fgParams = new ViewGroup.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            dpToPx(8)
        );
        progressBarFg.setLayoutParams(fgParams);
        progressBarFg.setBackgroundColor(Color.parseColor("#2196F3"));
        
        // 设置进度宽度
        WindowManager wm = (WindowManager) requireContext().getSystemService(Context.WINDOW_SERVICE);
        int screenWidth = wm.getDefaultDisplay().getWidth();
        int progressWidth = (int) ((screenWidth - dpToPx(32)) * (percent / 100.0f));
        fgParams.width = progressWidth;
        
        // 创建进度文本
        TextView progressText = new TextView(requireContext());
        progressText.setText(percent + "%");
        progressText.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        progressText.setGravity(Gravity.CENTER);
        progressText.setPadding(0, dpToPx(8), 0, 0);
        
        // 组装视图
        FrameLayout progressWrapper = new FrameLayout(requireContext());
        progressWrapper.setLayoutParams(new ViewGroup.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            dpToPx(8)
        ));
        progressWrapper.addView(progressBarBg);
        progressWrapper.addView(progressBarFg);
        
        progressContainer.addView(progressWrapper);
        progressContainer.addView(progressText);
        
        // 如果rootView存在，将进度条添加到其中
        if (contentContainer != null && rootView instanceof LinearLayout) {
            LinearLayout rootLayout = (LinearLayout) rootView;
            // 移除旧的内容视图（如果有）
            if (tvMessage != null) {
                tvMessage.setVisibility(View.GONE);
            }
            rootLayout.addView(progressContainer);
        }
        
        DialogLogger.log(new LogEntry.Builder()
            .setLevel(LogLevel.DEBUG)
            .setAction(DialogAction.CONFIG_MESSAGE)
            .setMessage("Progress configured: " + percent + "%")
            .setDialogTag(currentTag)
            .build());
        
        return this;
    }
    
    /**
     * 设置开关
     */
    public WatchDialog setToggle(CharSequence label, boolean checked, ToggleCallback callback) {
        // 创建开关容器
        LinearLayout toggleContainer = new LinearLayout(requireContext());
        toggleContainer.setOrientation(LinearLayout.HORIZONTAL);
        toggleContainer.setPadding(dpToPx(16), dpToPx(16), dpToPx(16), dpToPx(16));
        toggleContainer.setGravity(Gravity.CENTER_VERTICAL);
        
        // 创建标签
        TextView labelView = new TextView(requireContext());
        labelView.setText(label);
        labelView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        LinearLayout.LayoutParams labelParams = new LinearLayout.LayoutParams(
            0,
            ViewGroup.LayoutParams.WRAP_CONTENT,
            1
        );
        labelView.setLayoutParams(labelParams);
        
        // 创建Switch控件
        android.widget.Switch switchView = new android.widget.Switch(requireContext());
        switchView.setChecked(checked);
        switchView.setOnCheckedChangeListener((buttonView, isChecked) -> {
            if (callback != null) {
                callback.onToggle(isChecked);
            }
        });
        
        toggleContainer.addView(labelView);
        toggleContainer.addView(switchView);
        
        // 如果rootView存在，将开关添加到其中
        if (contentContainer != null && rootView instanceof LinearLayout) {
            LinearLayout rootLayout = (LinearLayout) rootView;
            rootLayout.addView(toggleContainer);
        }
        
        DialogLogger.log(new LogEntry.Builder()
            .setLevel(LogLevel.DEBUG)
            .setAction(DialogAction.CONFIG_BUTTON)
            .setMessage("Toggle configured: " + label + ", checked=" + checked)
            .setDialogTag(currentTag)
            .build());
        
        return this;
    }

    // ==================== 层级管理 ====================
    
    /**
     * 设置层级
     */
    public WatchDialog setLayer(DialogLayer layer) {
        this.layer = layer != null ? layer : DialogLayer.NORMAL;
        return this;
    }
    
    /**
     * 获取层级
     */
    public DialogLayer getLayer() {
        return layer;
    }

    // ==================== ViewModel 集成 ====================
    
    /**
     * 设置 ViewModel
     */
    public WatchDialog setViewModel(ViewModel viewModel) {
        this.viewModelRef = new WeakReference<>(viewModel);
        return this;
    }
    
    /**
     * 获取 ViewModel
     */
    @SuppressWarnings("unchecked")
    public <T extends ViewModel> T getViewModel() {
        return viewModelRef != null ? (T) viewModelRef.get() : null;
    }
    
    /**
     * 绑定 ViewModel
     */
    public <T extends ViewModel> WatchDialog bindViewModel(T viewModel, ViewModelBinder<T> binder) {
        setViewModel(viewModel);
        this.viewModelBinder = (ViewModelBinder<ViewModel>) binder;
        return this;
    }
    
    /**
     * 观察 LiveData
     */
    public <T> WatchDialog observe(androidx.lifecycle.LiveData<T> liveData, Observer<T> observer) {
        if (liveData != null && observer != null) {
            liveData.observe(getViewLifecycleOwner(), data -> {
                // 安全执行
                if (!dismissCalled && getView() != null) {
                    observer.onChanged(data);
                }
            });
        }
        return this;
    }

    // ==================== 队列与生命周期 ====================
    
    /**
     * 入队(静态方法)
     */
    public static void enqueue(WatchDialog dialog, FragmentActivity activity) {
        DialogQueue.getInstance().enqueue(activity, dialog, "queued_" + System.currentTimeMillis());
    }
    
    /**
     * 绑定生命周期
     */
    public WatchDialog bindLifecycle(LifecycleOwner owner) {
        owner.getLifecycle().addObserver(new androidx.lifecycle.LifecycleEventObserver() {
            @Override
            public void onStateChanged(@NonNull LifecycleOwner source, @NonNull Lifecycle.Event event) {
                if (event == Lifecycle.Event.ON_DESTROY) {
                    dismiss();
                }
            }
        });
        return this;
    }

    // ==================== 回调设置 ====================
    
    /**
     * 设置显示监听
     */
    public WatchDialog setOnShowListener(OnShowListener listener) {
        this.onShowListener = listener;
        return this;
    }
    
    /**
     * 设置关闭监听
     */
    public WatchDialog setOnDismissListener(OnDismissListener listener) {
        this.onDismissListener = listener;
        return this;
    }

    // ==================== 内部辅助方法 ====================
    
    /**
     * 获取安全的 Activity 引用
     */
    protected FragmentActivity getSafeActivity() {
        FragmentActivity activity = activityRef != null ? activityRef.get() : null;
        if (!ActivitySafetyChecker.isActivityAlive(activity)) {
            return null;
        }
        return activity;
    }
    
    /**
     * 获取 Activity Key
     */
    private String getActivityKey() {
        FragmentActivity activity = getSafeActivity();
        return activity != null ? activity.toString() : null;
    }
    
    /**
     * 清理资源
     */
    private void onCleanup() {
        // 清理 ViewModel 引用
        if (viewModelRef != null) {
            viewModelRef.clear();
        }
        // 重置标志,支持复用
        dismissCalled = false;
    }
    
    /**
     * 恢复状态
     */
    private void restoreState(Bundle savedInstanceState) {
        // 恢复层级
        int layerValue = savedInstanceState.getInt("layer", DialogLayer.NORMAL.getValue());
        this.layer = DialogLayer.values()[layerValue];
        
        // 恢复 tag
        this.currentTag = savedInstanceState.getString("tag");
        
        // 恢复配置
        this.cancelable = savedInstanceState.getBoolean("cancelable", true);
        this.cancelableOnOutside = savedInstanceState.getBoolean("cancelableOnOutside", false);
        this.widthPercent = savedInstanceState.getFloat("widthPercent", 1.0f);
        this.fullscreen = savedInstanceState.getBoolean("fullscreen", true);
        this.cornerRadius = savedInstanceState.getInt("cornerRadius", 0);
        this.dimAmount = savedInstanceState.getFloat("dimAmount", 0.6f);
        this.autoDismissDelay = savedInstanceState.getLong("autoDismissDelay", 0);
        this.dismissCalled = savedInstanceState.getBoolean("dismissCalled", false);
        
        // 恢复内容
        this.title = savedInstanceState.getString("title");
        this.message = savedInstanceState.getString("message");
        this.buttonCount = savedInstanceState.getInt("buttonCount", 0);
        
        // 标记需要恢复显示
        this.needRestore = true;
    }
    
    /**
     * 应用配置到视图
     */
    private void applyConfigToView() {
        if (contentContainer == null) return;
        
        // 应用宽度和高度(仅非全屏模式)
        if (!fullscreen) {
            WindowManager wm = (WindowManager) requireContext().getSystemService(Context.WINDOW_SERVICE);
            int screenWidth = wm.getDefaultDisplay().getWidth();
            int screenHeight = wm.getDefaultDisplay().getHeight();
            int dialogWidth = (int) (screenWidth * widthPercent);
            int dialogHeight = (int) (screenHeight * widthPercent); // 高度也按比例
            ViewGroup.LayoutParams params = contentContainer.getLayoutParams();
            params.width = dialogWidth;
            params.height = dialogHeight;
            contentContainer.setLayoutParams(params);
            
            // 应用圆角
            GradientDrawable drawable = new GradientDrawable();
            drawable.setCornerRadius(dpToPx(cornerRadius));
            drawable.setColor(Color.WHITE);
            contentContainer.setBackground(drawable);
        } else {
            // 全屏模式
            ViewGroup.LayoutParams params = contentContainer.getLayoutParams();
            params.width = ViewGroup.LayoutParams.MATCH_PARENT;
            params.height = ViewGroup.LayoutParams.MATCH_PARENT;
            contentContainer.setLayoutParams(params);
            contentContainer.setBackgroundColor(Color.WHITE);
        }
        
        // 应用遮罩透明度
        maskContainer.setBackgroundColor(Color.argb((int)(255 * dimAmount), 0, 0, 0));
        
        // 应用内容
        if (tvTitle != null && title != null) {
            tvTitle.setText(title);
            tvTitle.setVisibility(View.VISIBLE);
        }
        if (tvMessage != null && message != null) {
            tvMessage.setText(message);
        }
        if (ivIcon != null && iconRes != 0) {
            ivIcon.setImageResource(iconRes);
            ivIcon.setVisibility(View.VISIBLE);
        }
    }
    
    /**
     * 创建默认布局
     */
    private View createDefaultLayout(LayoutInflater inflater, ViewGroup parent) {
        LinearLayout linearLayout = new LinearLayout(requireContext());
        linearLayout.setOrientation(LinearLayout.VERTICAL);
        linearLayout.setPadding(dpToPx(16), dpToPx(16), dpToPx(16), dpToPx(16));
        
        // 图标
        ivIcon = new ImageView(requireContext());
        ivIcon.setLayoutParams(new LinearLayout.LayoutParams(dpToPx(32), dpToPx(32)));
        ivIcon.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
        ivIcon.setVisibility(View.GONE);
        ivIcon.setGravity(Gravity.CENTER_HORIZONTAL);
        linearLayout.addView(ivIcon);
        
        // 标题
        tvTitle = new TextView(requireContext());
        tvTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        tvTitle.setTypeface(tvTitle.getTypeface(), android.graphics.Typeface.BOLD);
        tvTitle.setGravity(Gravity.CENTER);
        tvTitle.setPadding(0, 0, 0, dpToPx(8));
        tvTitle.setVisibility(View.GONE);
        linearLayout.addView(tvTitle);
        
        // 消息
        tvMessage = new TextView(requireContext());
        tvMessage.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        tvMessage.setGravity(Gravity.CENTER);
        tvMessage.setMaxLines(4);
        tvMessage.setEllipsize(android.text.TextUtils.TruncateAt.END);
        tvMessage.setPadding(dpToPx(12), dpToPx(12), dpToPx(12), dpToPx(12));
        linearLayout.addView(tvMessage);
        
        // 按钮容器
        buttonContainer = new LinearLayout(requireContext());
        buttonContainer.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams btnContainerParams = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        );
        btnContainerParams.topMargin = dpToPx(16);
        buttonContainer.setLayoutParams(btnContainerParams);
        linearLayout.addView(buttonContainer);
        
        // 创建按钮
        for (int i = 0; i < buttonCount; i++) {
            Button button = new Button(requireContext());
            LinearLayout.LayoutParams btnParams = new LinearLayout.LayoutParams(
                0,
                dpToPx(48),
                1
            );
            btnParams.rightMargin = i < buttonCount - 1 ? dpToPx(8) : 0;
            button.setLayoutParams(btnParams);
            button.setMinHeight(dpToPx(48));
            
            // 应用配置
            ButtonConfig config = buttonConfigs.get(i);
            if (config.getText() != null) {
                button.setText(config.getText());
            }
            if (config.getListener() != null) {
                button.setOnClickListener(config.getListener());
            }
            
            // 应用样式
            applyButtonStyle(button, config.getStyle());
            
            buttonContainer.addView(button);
        }
        
        return linearLayout;
    }
    
    /**
     * 应用按钮样式
     */
    private void applyButtonStyle(Button button, int style) {
        GradientDrawable drawable = new GradientDrawable();
        drawable.setCornerRadius(dpToPx(8));
        
        switch (style) {
            case ButtonConfig.STYLE_PRIMARY:
                drawable.setColor(Color.parseColor("#2196F3")); // 蓝色
                button.setTextColor(Color.WHITE);
                break;
            case ButtonConfig.STYLE_SECONDARY:
                drawable.setColor(Color.TRANSPARENT);
                drawable.setStroke(dpToPx(1), Color.parseColor("#2196F3"));
                button.setTextColor(Color.parseColor("#2196F3"));
                break;
            case ButtonConfig.STYLE_DANGER:
                drawable.setColor(Color.parseColor("#F44336")); // 红色
                button.setTextColor(Color.WHITE);
                break;
        }
        
        button.setBackground(drawable);
    }
    
    /**
     * dp 转 px
     */
    private int dpToPx(int dp) {
        float density = requireContext().getResources().getDisplayMetrics().density;
        return Math.round(dp * density);
    }
}
