package com.appine.sidebar.panels;

import android.content.Context;
import android.graphics.Color;
import android.graphics.Typeface;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.appine.sidebar.RightSidebar;
import com.appine.sidebar.SidebarConfig;
import com.appine.sidebar.TabSpec;
import com.appine.ui.UiTheme;

/** Shown when tabN.json has no usable panel configured. */
public final class EmptyPanel implements RightSidebar.Panel {

    private final Context context;
    private final TabSpec spec;
    private final int index;

    public EmptyPanel(Context context, TabSpec spec, int index) {
        this.context = context.getApplicationContext();
        this.spec = spec;
        this.index = index;
    }

    @Override
    public View onCreateView(ViewGroup parent) {
        LinearLayout root = new LinearLayout(context);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(14), dp(16), dp(14), dp(16));

        TextView title = new TextView(context);
        title.setText(spec.label);
        title.setTextColor(Color.parseColor(UiTheme.C_TEXT));
        title.setTextSize(16f);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        root.addView(title);

        TextView hint = new TextView(context);
        hint.setText("此 tab 没有配置面板。\n\n在 tab" + (index + 1)
                + ".json 里设置 panel：\n"
                + "  " + SidebarConfig.PANEL_MONITOR + "   系统监控\n"
                + "  " + SidebarConfig.PANEL_COMMAND + "   执行一条命令\n"
                + "  " + SidebarConfig.PANEL_TEXT + "      显示一段文字");
        hint.setTextColor(Color.parseColor(UiTheme.C_DIM));
        hint.setTextSize(11f);
        hint.setLineSpacing(dp(3), 1f);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        params.topMargin = dp(10);
        root.addView(hint, params);
        return root;
    }

    private int dp(int value) {
        return UiTheme.dp(context, value);
    }
}
