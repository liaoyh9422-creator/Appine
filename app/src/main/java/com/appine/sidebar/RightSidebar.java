package com.appine.sidebar;

import android.app.Activity;
import android.graphics.Color;
import android.graphics.Typeface;
import android.util.Log;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.appine.sidebar.panels.OpenCodeConfigsPanel;
import com.appine.sidebar.panels.OpenCodePanel;
import com.appine.sidebar.panels.ShortcutsPanel;
import com.appine.sidebar.panels.SkillsPanel;
import com.appine.sidebar.panels.SystemMonitorPanel;
import com.appine.ui.UiTheme;

import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/**
 * Right-hand sidebar with fixed tabs implemented in Java. There is no tab JSON
 * configuration and no file watcher: the tab list only changes when the app is rebuilt.
 */
public final class RightSidebar {

    public interface Panel {
        View onCreateView(ViewGroup parent);

        default void onShow() {
        }

        default void onHide() {
        }
    }

    private static final String[] LABELS = {"系统监控", "快捷指令", "模型配置", "配置管理", "技能管理"};

    private final Activity activity;
    private final LinearLayout rail;
    private final FrameLayout content;
    private final Host host;

    private final List<Panel> panels = new ArrayList<>();
    private final List<View> bodies = new ArrayList<>();
    private final List<TextView> tabs = new ArrayList<>();

    private int selected = -1;

    public RightSidebar(Activity activity, LinearLayout rail, FrameLayout content, Host host) {
        this.activity = activity;
        this.rail = rail;
        this.content = content;
        this.host = host;

        for (int i = 0; i < LABELS.length; i++) {
            panels.add(null);
            bodies.add(null);
        }
        buildRail();
        select(0);
    }

    /** Stop the visible panel; called from the host Activity. */
    public void release() {
        if (selected >= 0 && selected < panels.size() && panels.get(selected) != null) {
            panels.get(selected).onHide();
        }
    }

    /** Host actions available to panels, may be null in previews. */
    public Host host() {
        return host;
    }

    private void buildRail() {
        rail.removeAllViews();
        tabs.clear();
        int sideMargin = UiTheme.dp(activity, 10);
        int rowGap = UiTheme.dp(activity, 4);
        for (int i = 0; i < LABELS.length; i++) {
            final int index = i;
            TextView tab = new TextView(activity);
            tab.setText(LABELS[i]);
            tab.setTextSize(13f);
            tab.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
            tab.setIncludeFontPadding(false);
            tab.setPadding(UiTheme.dp(activity, 14), 0, UiTheme.dp(activity, 14), 0);
            tab.setClickable(true);
            tab.setFocusable(true);
            tab.setOnClickListener(v -> select(index));
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, UiTheme.dp(activity, 46));
            params.setMargins(sideMargin, rowGap, sideMargin, rowGap);
            rail.addView(tab, params);
            tabs.add(tab);
        }
    }

    private void select(int index) {
        if (index < 0 || index >= LABELS.length || index == selected) return;
        if (selected >= 0 && panels.get(selected) != null) panels.get(selected).onHide();
        selected = index;
        for (int i = 0; i < tabs.size(); i++) styleTab(tabs.get(i), i == index);
        show(index);
    }

    private void show(int index) {
        View body = bodies.get(index);
        if (body == null) {
            Panel panel = createPanel(index);
            panels.set(index, panel);
            body = panel.onCreateView(content);
            bodies.set(index, body);
        }
        content.removeAllViews();
        if (body.getParent() != null) ((ViewGroup) body.getParent()).removeView(body);
        content.addView(body, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        Panel panel = panels.get(index);
        if (panel != null) panel.onShow();
    }

    private Panel createPanel(int index) {
        try {
            switch (index) {
                case 0:
                    return new SystemMonitorPanel(activity, host, new JSONObject());
                case 1:
                    return new ShortcutsPanel(activity, host);
                case 2:
                    return new OpenCodePanel(activity, host);
                case 3:
                    return new OpenCodeConfigsPanel(activity, host);
                case 4:
                    return new SkillsPanel(activity, host);
                default:
                    throw new IllegalArgumentException("未知 tab: " + index);
            }
        } catch (Throwable failure) {
            Log.w("RightSidebar", "panel create failed", failure);
            return new ErrorPanel(activity, LABELS[index], failure);
        }
    }

    private static final class ErrorPanel implements Panel {
        private final String message;

        ErrorPanel(Activity activity, String label, Throwable failure) {
            String detail = failure == null || failure.getMessage() == null
                    ? "面板创建失败" : failure.getMessage();
            this.message = label + "\n\n" + detail;
        }

        @Override
        public View onCreateView(ViewGroup parent) {
            TextView view = new TextView(parent.getContext());
            view.setText(message);
            view.setTextColor(Color.parseColor(UiTheme.C_RED));
            view.setTextSize(12f);
            view.setPadding(UiTheme.dp(parent.getContext(), 14),
                    UiTheme.dp(parent.getContext(), 14),
                    UiTheme.dp(parent.getContext(), 14),
                    UiTheme.dp(parent.getContext(), 14));
            return view;
        }
    }

    private void styleTab(TextView tab, boolean active) {
        tab.setTextColor(Color.parseColor(active ? UiTheme.C_TEXT : UiTheme.C_DIM));
        tab.setTypeface(active ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
        tab.setBackground(active
                ? UiTheme.roundRect(activity, UiTheme.C_SURFACE_ALT, UiTheme.C_BLUE, 1, 8)
                : null);
    }
}
