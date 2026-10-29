package io.watch;

/**
 * 对话框行为枚举
 */
public enum DialogAction {
    // 创建和配置
    CREATE("Create", "创建对话框"),
    CONFIG_TITLE("ConfigTitle", "配置标题"),
    CONFIG_MESSAGE("ConfigMessage", "配置消息"),
    CONFIG_ICON("ConfigIcon", "配置图标"),
    CONFIG_BUTTON("ConfigButton", "配置按钮"),
    
    // 显示相关
    SHOW_ATTEMPT("ShowAttempt", "尝试显示"),
    SAFETY_CHECK_PASS("SafetyCheckPass", "安全检查通过"),
    SAFETY_CHECK_FAIL("SafetyCheckFail", "安全检查失败"),
    SHOW_SUCCESS("ShowSuccess", "显示成功"),
    SHOW_FAILED("ShowFailed", "显示失败"),
    
    // 关闭相关
    DISMISS_ATTEMPT("DismissAttempt", "尝试关闭"),
    DISMISS_SUCCESS("DismissSuccess", "关闭成功"),
    DISMISS_FAILED("DismissFailed", "关闭失败"),
    AUTO_DISMISS("AutoDismiss", "自动关闭"),
    
    // 生命周期
    RESUME("Resume", "恢复"),
    PAUSE("Pause", "暂停"),
    DESTROY("Destroy", "销毁"),
    
    // 用户交互
    BUTTON_CLICK_PRIMARY("ButtonClickPrimary", "主按钮点击"),
    BUTTON_CLICK_NEGATIVE("ButtonClickNegative", "取消按钮点击"),
    BUTTON_CLICK_NEUTRAL("ButtonClickNeutral", "中性按钮点击"),
    OUTSIDE_CLICK("OutsideClick", "外部点击"),
    SWIPE_DISMISS("SwipeDismiss", "滑动关闭"),
    
    // 层级管理
    LAYER_CHECK("LayerCheck", "层级检查"),
    QUEUE_ENQUEUE("QueueEnqueue", "入队"),
    QUEUE_DEQUEUE("QueueDequeue", "出队"),
    
    // 错误和异常
    EXCEPTION_CAUGHT("ExceptionCaught", "捕获异常"),
    ACTIVITY_DESTROYED("ActivityDestroyed", "Activity已销毁");

    private final String code;
    private final String description;

    DialogAction(String code, String description) {
        this.code = code;
        this.description = description;
    }

    public String getCode() {
        return code;
    }

    public String getDescription() {
        return description;
    }
}
