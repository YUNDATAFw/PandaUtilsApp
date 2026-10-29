package io.watch;

import android.view.View;

/**
 * 按钮配置
 */
public class ButtonConfig {
    private CharSequence text;
    private View.OnClickListener listener;
    private int style; // STYLE_PRIMARY, STYLE_SECONDARY, STYLE_DANGER
    
    public static final int STYLE_PRIMARY = 0;
    public static final int STYLE_SECONDARY = 1;
    public static final int STYLE_DANGER = 2;

    public ButtonConfig() {
        this.style = STYLE_PRIMARY;
    }

    public CharSequence getText() {
        return text;
    }

    public void setText(CharSequence text) {
        this.text = text;
    }

    public View.OnClickListener getListener() {
        return listener;
    }

    public void setListener(View.OnClickListener listener) {
        this.listener = listener;
    }

    public int getStyle() {
        return style;
    }

    public void setStyle(int style) {
        this.style = style;
    }
}
