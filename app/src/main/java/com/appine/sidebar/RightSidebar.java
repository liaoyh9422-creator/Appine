package com.appine.sidebar;

import android.app.Activity;
import android.graphics.Color;
import android.os.FileObserver;
import android.os.Handler;
import android.util.Log;
import android.os.Looper;
import android.graphics.Typeface;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.appine.sidebar.panels.CommandPanel;
import com.appine.sidebar.panels.EmptyPanel;
import com.appine.sidebar.dsl.DslPanel;
import com.appine.sidebar.panels.ScriptPanel;
import com.appine.sidebar.panels.SystemMonitorPanel;
import com.appine.sidebar.panels.TextPanel;
import com.appine.ui.UiTheme;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

/**
 * Right-hand sidebar shell: a vertical list of fixed tabs plus a content area.
 * Each tab's name, panel type and parameters come from files/tabN.json, so a
 * change is picked up on resume without rebuilding the APK.
 */
public final class RightSidebar {

    public interface Panel {
        View onCreateView(ViewGroup parent);

        default void onShow() {
        }

        default void onHide() {
        }
    }

    private final Activity activity;
    private final LinearLayout rail;
    private final FrameLayout content;
    private final Host host;

    private final List<Panel> panels = new ArrayList<>();
    private final List<View> bodies = new ArrayList<>();
    private final List<TextView> tabs = new ArrayList<>();
    private TabSpec[] specs;

    private final Handler debounce = new Handler(Looper.getMainLooper());
    private final Runnable reloadTask = this::refreshConfig;
    private FileObserver watcher;

    private int selected = -1;

    public RightSidebar(Activity activity, LinearLayout rail, FrameLayout content, Host host) {
        this.activity = activity;
        this.rail = rail;
        this.content = content;
        this.host = host;

        specs = SidebarConfig.load(activity);
        for (int i = 0; i < specs.length; i++) {
            panels.add(null);
            bodies.add(null);
        }
        buildRail();
        select(0);
        startWatcher();
    }

    /** Live reload: watch files/tabN.json so edits apply without backgrounding. */
    private void startWatcher() {
        if (watcher != null) return;
        try {
            watcher = new FileObserver(
                    new File(activity.getFilesDir(), "tabs").getAbsolutePath(),
                    FileObserver.CREATE | FileObserver.DELETE | FileObserver.MODIFY
                            | FileObserver.MOVED_TO | FileObserver.MOVED_FROM
                            | FileObserver.CLOSE_WRITE) {
                @Override
                public void onEvent(int event, String path) {
                    if (path == null || !path.startsWith("tab") || !path.endsWith(".json")) return;
                    debounce.removeCallbacks(reloadTask);
                    debounce.postDelayed(reloadTask, 300L);
                }
            };
            watcher.startWatching();
        } catch (Throwable ignored) {
        }
    }

    /** Stop watching; called from the host Activity. */
    public void release() {
        if (selected >= 0 && selected < panels.size() && panels.get(selected) != null) {
            panels.get(selected).onHide();
        }
        if (watcher != null) {
            watcher.stopWatching();
            watcher = null;
        }
        debounce.removeCallbacks(reloadTask);
    }

    /** Host actions available to panels, may be null in previews. */
    public Host host() {
        return host;
    }

    /** Re-read all tab files: labels update in place, panel changes rebuild the slot. */
    public void refreshConfig() {
        TabSpec[] fresh = SidebarConfig.load(activity);
        boolean rebuildSelected = false;
        for (int i = 0; i < fresh.length && i < tabs.size(); i++) {
            if (!fresh[i].label.equals(specs[i].label)) {
                tabs.get(i).setText(fresh[i].label);
            }
            if (!fresh[i].samePanel(specs[i])) {
                Panel panel = panels.get(i);
                if (panel != null) panel.onHide();
                panels.set(i, null);
                bodies.set(i, null);
                if (i == selected) rebuildSelected = true;
            }
        }
        specs = fresh;
        if (selected >= 0 && rebuildSelected) show(selected);
    }

    private void buildRail() {
        rail.removeAllViews();
        tabs.clear();
        int sideMargin = UiTheme.dp(activity, 10);
        int rowGap = UiTheme.dp(activity, 4);
        for (int i = 0; i < specs.length; i++) {
            final int index = i;
            TextView tab = new TextView(activity);
            tab.setText(specs[i].label);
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
        if (index < 0 || index >= specs.length || index == selected) return;
        if (selected >= 0 && panels.get(selected) != null) panels.get(selected).onHide();
        selected = index;
        for (int i = 0; i < tabs.size(); i++) styleTab(tabs.get(i), i == index);
        show(index);
    }

    private void show(int index) {
        View body = bodies.get(index);
        if (body == null) {
            Panel panel = createPanel(specs[index], index);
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

    private Panel createPanel(TabSpec spec, int index) {
        try {
            return createPanelUnsafe(spec, index);
        } catch (Throwable failure) {
            Log.w("RightSidebar", "panel create failed", failure);
            return new ErrorPanel(activity, spec, failure);
        }
    }

    private Panel createPanelUnsafe(TabSpec spec, int index) {
        switch (spec.panel) {
            case SidebarConfig.PANEL_MONITOR:
                return new SystemMonitorPanel(activity, host, spec.params);
            case SidebarConfig.PANEL_COMMAND:
                return new CommandPanel(activity, host, spec.text("command", ""));
            case SidebarConfig.PANEL_TEXT:
                return new TextPanel(activity, spec.text("text", ""));
            case SidebarConfig.PANEL_SCRIPT:
                return new ScriptPanel(activity, host, spec.params);
            case SidebarConfig.PANEL_UI:
                return new DslPanel(activity, host, spec.params);
            default:
                return new EmptyPanel(activity, spec, index);
        }
    }

    private static final class ErrorPanel implements Panel {
        private final String message;

        ErrorPanel(Activity activity, TabSpec spec, Throwable failure) {
            String detail = failure == null || failure.getMessage() == null
                    ? "面板创建失败" : failure.getMessage();
            this.message = spec.label + "\n\n" + detail;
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
