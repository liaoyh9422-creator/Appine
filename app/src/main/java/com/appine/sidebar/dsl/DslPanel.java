package com.appine.sidebar.dsl;

import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.FileObserver;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;

import com.appine.sidebar.Host;
import com.appine.sidebar.RightSidebar;
import com.appine.ui.UiTheme;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Interprets a UI DSL document into native views.
 *
 * Java provides the capabilities (commands, metrics, files) and the widget
 * implementations; the JSON document decides what to show, where, and what
 * happens on tap. Structure changes rebuild the tree, data changes only update
 * values.
 */
public final class DslPanel implements RightSidebar.Panel {
    private static final String TAG = "DslPanel";
    private static final Pattern BINDING = Pattern.compile("\\{\\{([^{}]+)\\}\\}");
    private static final int MAX_OUTPUT = 4000;

    private final Activity activity;
    private final Host host;
    private final JSONObject params;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final MetricsSampler metrics = new MetricsSampler();
    private final Map<String, String> vars = new LinkedHashMap<>();
    private final List<TextBind> textBinds = new ArrayList<>();
    private final List<ProgressBind> progressBinds = new ArrayList<>();
    private final List<OutputBind> outputs = new ArrayList<>();
    private final Map<String, CachedFile> fileCache = new HashMap<>();

    private UiSpec spec;
    private MetricsSampler.Snapshot buildSnapshot;
    private MetricsSampler.Snapshot lastSnapshot;
    private ScrollView scroller;
    private String uiPath;
    private String lastLoadedText;
    private boolean visible;
    private FileObserver watcher;
    private long lastFileStamp = -1;

    private final Runnable reloadTask = () -> reload();

    private final Runnable ticker = new Runnable() {
        @Override
        public void run() {
            if (!visible) return;
            refresh();
            long interval = spec == null ? 1000L : spec.refreshMs;
            main.postDelayed(this, interval);
        }
    };

    public DslPanel(Activity activity, Host host, JSONObject params) {
        this.activity = activity;
        this.host = host;
        this.params = params == null ? new JSONObject() : params;
    }

    @Override
    public View onCreateView(ViewGroup parent) {
        View content;
        try {
            loadInitial();
            buildSnapshot = metrics.sample(activity, host, null);
            content = buildNode(spec.root, null);
        } catch (Throwable failure) {
            content = errorView(failure);
        }
        scroller = new ScrollView(activity);
        scroller.setFillViewport(true);
        scroller.addView(content, new ScrollView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        return scroller;
    }

    @Override
    public void onShow() {
        visible = true;
        if (spec == null) {
            try {
                loadInitial();
                buildSnapshot = metrics.sample(activity, host, null);
                applySpec(spec, lastLoadedText);
            } catch (Throwable ignored) {
            }
        } else {
            reload();
        }
        main.removeCallbacks(ticker);
        main.post(ticker);
        startWatcher();
    }

    @Override
    public void onHide() {
        visible = false;
        main.removeCallbacks(ticker);
        stopWatcher();
    }

    // ---------------------------------------------------------------- loading

    private void loadInitial() throws Exception {
        String file = params.optString("file", "").trim();
        String text;
        if (!file.isEmpty()) {
            File resolved = resolve(file);
            uiPath = resolved.getAbsolutePath();
            lastFileStamp = resolved.lastModified();
            text = readText(resolved, UiParser.MAX_FILE);
        } else {
            JSONObject inline = params.optJSONObject("ui");
            if (inline == null) throw new IllegalArgumentException("params 缺少 file 或 ui");
            text = inline.toString();
        }
        UiSpec parsed = UiParser.parse(text);
        spec = parsed;
        lastLoadedText = text;
        mergeVars(parsed.initialVars);
    }

    private void reload() {
        if (spec == null || visible == false) return;
        String file = params.optString("file", "").trim();
        if (file.isEmpty()) return;
        try {
            File resolved = resolve(file);
            String text = readText(resolved, UiParser.MAX_FILE);
            if (text.equals(lastLoadedText)) return;
            UiSpec parsed = UiParser.parse(text);
            applySpec(parsed, text);
            lastFileStamp = resolved.lastModified();
        } catch (Throwable failure) {
            Log.w(TAG, "reload failed: " + failure.getMessage());
        }
    }

    private void applySpec(UiSpec parsed, String text) {
        spec = parsed;
        mergeVars(parsed.initialVars);
        textBinds.clear();
        progressBinds.clear();
        outputs.clear();
        buildSnapshot = metrics.sample(activity, host, null);
        View content = buildNode(parsed.root, null);
        if (scroller != null) {
            scroller.removeAllViews();
            scroller.addView(content, new ScrollView.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        }
        lastLoadedText = text;
        refresh();
    }

    private void mergeVars(JSONObject initial) {
        if (initial == null) return;
        Iterator<String> keys = initial.keys();
        while (keys.hasNext()) {
            String key = keys.next();
            if (vars.containsKey(key)) continue;
            vars.put(key, initial.optString(key, ""));
        }
    }

    private File resolve(String relative) throws IOException {
        if (relative.startsWith("/") || relative.contains("..")) {
            throw new IllegalArgumentException("非法路径: " + relative);
        }
        File root = activity.getFilesDir().getCanonicalFile();
        File target = new File(root, relative).getCanonicalFile();
        if (!target.getPath().startsWith(root.getPath() + File.separator)) {
            throw new IllegalArgumentException("路径越界: " + relative);
        }
        return target;
    }

    private static String readText(File file, int limit) throws IOException {
        long length = Math.min(limit, file.length());
        if (length <= 0) return "";
        byte[] buffer = new byte[(int) length];
        try (FileInputStream input = new FileInputStream(file)) {
            int read = input.read(buffer);
            return new String(buffer, 0, Math.max(0, read), "UTF-8");
        }
    }

    // ---------------------------------------------------------------- watcher

    private void startWatcher() {
        if (uiPath == null || watcher != null) return;
        File file = new File(uiPath);
        File dir = file.getParentFile();
        if (dir == null || !dir.isDirectory()) return;
        try {
            watcher = new FileObserver(dir.getAbsolutePath(),
                    FileObserver.CLOSE_WRITE | FileObserver.MODIFY | FileObserver.MOVED_TO
                            | FileObserver.CREATE | FileObserver.DELETE) {
                @Override
                public void onEvent(int event, String path) {
                    if (path == null || !path.equals(file.getName())) return;
                    main.removeCallbacks(reloadTask);
                    main.postDelayed(reloadTask, 300L);
                }
            };
            watcher.startWatching();
        } catch (Throwable ignored) {
        }
    }

    private void stopWatcher() {
        if (watcher == null) return;
        watcher.stopWatching();
        watcher = null;
    }

    // ---------------------------------------------------------------- refresh

    private void refresh() {
        if (spec == null) return;
        MetricsSampler.Snapshot snapshot = metrics.sample(activity, host, null);
        lastSnapshot = snapshot;
        for (TextBind bind : textBinds) {
            bind.view.setText(eval(bind.template, snapshot));
        }
        for (ProgressBind bind : progressBinds) {
            double value = evalNumber(bind.valueExpr, snapshot);
            if (Double.isNaN(value)) continue;
            int max = bind.bar.getMax();
            int progress = (int) Math.round(Math.max(0, Math.min(1.0, value / bind.range)) * max);
            bind.bar.setProgress(progress);
        }
        long now = SystemClock.elapsedRealtime();
        for (OutputBind output : outputs) {
            if (now < output.nextAt) continue;
            runOutput(output, snapshot);
            output.nextAt = now + output.intervalMs;
        }
    }

    private String eval(String template, MetricsSampler.Snapshot snapshot) {
        if (template == null || template.isEmpty()) return "";
        Matcher matcher = BINDING.matcher(template);
        StringBuilder out = new StringBuilder();
        int last = 0;
        while (matcher.find()) {
            out.append(template, last, matcher.start());
            out.append(resolve(matcher.group(1).trim(), snapshot));
            last = matcher.end();
        }
        out.append(template.substring(last));
        return out.toString();
    }

    private String resolve(String expression, MetricsSampler.Snapshot snapshot) {
        if (expression.startsWith("metric:")) {
            return MetricsSampler.text(expression.substring(7).trim(), snapshot);
        }
        if (expression.startsWith("var:")) {
            String value = vars.get(expression.substring(4).trim());
            return value == null ? "" : value;
        }
        if (expression.startsWith("file:")) {
            return readFileValue(expression.substring(5).trim());
        }
        if ("session:count".equals(expression)) {
            return String.valueOf(snapshot.sessions);
        }
        return "?";
    }

    private double evalNumber(String expression, MetricsSampler.Snapshot snapshot) {
        if (expression == null) return Double.NaN;
        Matcher matcher = BINDING.matcher(expression.trim());
        if (matcher.matches()) {
            String inner = matcher.group(1).trim();
            if (inner.startsWith("metric:")) {
                return MetricsSampler.number(inner.substring(7).trim(), snapshot);
            }
            if (inner.startsWith("var:")) {
                return parseNumber(vars.get(inner.substring(4).trim()));
            }
        }
        return parseNumber(eval(expression, snapshot));
    }

    private static double parseNumber(String text) {
        if (text == null) return Double.NaN;
        Matcher matcher = Pattern.compile("-?\\d+(\\.\\d+)?").matcher(text);
        if (!matcher.find()) return Double.NaN;
        try {
            return Double.parseDouble(matcher.group());
        } catch (Throwable ignored) {
            return Double.NaN;
        }
    }

    private String readFileValue(String relative) {
        try {
            File file = resolve(relative);
            CachedFile cached = fileCache.get(relative);
            long stamp = file.lastModified();
            if (cached != null && cached.stamp == stamp) return cached.value;
            String raw = readText(file, 4096);
            String value = raw.replace('\n', ' ').replace('\r', ' ').trim();
            if (value.length() > 200) value = value.substring(0, 200) + "…";
            fileCache.put(relative, new CachedFile(stamp, value));
            return value;
        } catch (Throwable ignored) {
            return "—";
        }
    }

    // ---------------------------------------------------------------- actions

    private void runActions(JSONArray actions, MetricsSampler.Snapshot snapshot) {
        if (actions == null) return;
        for (int i = 0; i < actions.length(); i++) {
            JSONObject action = actions.optJSONObject(i);
            if (action == null) continue;
            try {
                switch (action.optString("action", "")) {
                    case "run":
                        if (host != null) {
                            host.runInTerminal(eval(action.optString("command", ""), snapshot));
                        }
                        break;
                    case "toast":
                        if (host != null) host.toast(eval(action.optString("text", ""), snapshot));
                        break;
                    case "set":
                        vars.put(action.optString("var", ""),
                                eval(action.optString("value", ""), snapshot));
                        break;
                    case "copy":
                        copyToClipboard(eval(action.optString("text", ""), snapshot));
                        break;
                    case "open":
                        openUrl(eval(action.optString("url", ""), snapshot));
                        break;
                    case "refresh":
                        refresh();
                        break;
                    case "daemon":
                        if (host != null) {
                            host.runDetached(eval(action.optString("command", ""), snapshot));
                        }
                        break;
                    default:
                        break;
                }
            } catch (Throwable failure) {
                Log.w(TAG, "action failed: " + failure.getMessage());
            }
        }
    }

    private void copyToClipboard(String text) {
        if (text == null || text.isEmpty()) return;
        ClipboardManager manager = (ClipboardManager) activity.getSystemService(Context.CLIPBOARD_SERVICE);
        if (manager != null) manager.setPrimaryClip(ClipData.newPlainText("Appine", text));
    }

    private void openUrl(String url) {
        if (url == null || !(url.startsWith("http://") || url.startsWith("https://"))) return;
        try {
            activity.startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
        } catch (Throwable ignored) {
        }
    }

    private void runOutput(OutputBind output, MetricsSampler.Snapshot snapshot) {
        if (host == null) return;
        String command = eval(output.command, snapshot == null
                ? metrics.sample(activity, host, null) : snapshot).trim();
        if (command.isEmpty()) return;
        host.runCommand(command, (code, raw) -> {
            String text = raw == null ? "" : raw.trim();
            if (text.isEmpty()) {
                text = code == 0 ? "(无输出)" : "(exit " + code + ")";
            } else if (code != 0) {
                text = text + "\n(exit " + code + ")";
            }
            if (text.length() > MAX_OUTPUT) text = text.substring(0, MAX_OUTPUT) + "…";
            final String value = text;
            main.post(() -> {
                if (visible) output.view.setText(value);
            });
        });
    }

    // ---------------------------------------------------------------- widgets

    private View buildNode(UiNode node, ViewGroup parent) {
        switch (node.type) {
            case "column":
                return buildLinear(node, LinearLayout.VERTICAL);
            case "row":
                return buildLinear(node, LinearLayout.HORIZONTAL);
            case "stack":
                return buildStack(node);
            case "text":
                return buildText(node);
            case "button":
                return buildButton(node);
            case "progress":
                return buildProgress(node);
            case "output":
                return buildOutput(node);
            case "divider":
                return buildDivider(node);
            case "spacer":
                return buildSpacer(node);
            default:
                return buildPlaceholder(node);
        }
    }

    private View buildLinear(UiNode node, int orientation) {
        LinearLayout layout = new LinearLayout(activity);
        layout.setOrientation(orientation);
        applyPadding(layout, node);
        applyBackground(layout, node);
        layout.setGravity(gravity(node, orientation));
        int gap = dp(node.integer("gap", 0));
        for (int i = 0; i < node.children.size(); i++) {
            UiNode child = node.children.get(i);
            View view = buildNode(child, layout);
            int flex = child.integer("flex", 0);
            int width;
            int height;
            if (orientation == LinearLayout.HORIZONTAL) {
                width = flex > 0 ? 0 : dim(child, "width", ViewGroup.LayoutParams.WRAP_CONTENT);
                height = dim(child, "height", ViewGroup.LayoutParams.WRAP_CONTENT);
                if (isPlainView(child) && flex <= 0
                        && width == ViewGroup.LayoutParams.WRAP_CONTENT) {
                    width = dp(child.integer("width", "divider".equals(child.type) ? 1 : 0));
                }
            } else {
                width = dim(child, "width", ViewGroup.LayoutParams.MATCH_PARENT);
                height = flex > 0 ? 0 : dim(child, "height", ViewGroup.LayoutParams.WRAP_CONTENT);
                // A bare View under AT_MOST expands to the whole available height; give
                // structural views an explicit size instead of wrap_content.
                if (isPlainView(child) && flex <= 0
                        && height == ViewGroup.LayoutParams.WRAP_CONTENT) {
                    height = dp(child.integer("height", "divider".equals(child.type) ? 1 : 0));
                }
            }
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(width, height);
            if (flex > 0) params.weight = flex;
            if (i > 0) {
                if (orientation == LinearLayout.HORIZONTAL) {
                    params.leftMargin = gap;
                } else {
                    params.topMargin = gap;
                }
            }
            layout.addView(view, params);
        }
        return layout;
    }

    private View buildStack(UiNode node) {
        FrameLayout layout = new FrameLayout(activity);
        applyPadding(layout, node);
        applyBackground(layout, node);
        for (UiNode child : node.children) {
            View view = buildNode(child, layout);
            FrameLayout.LayoutParams params = new FrameLayout.LayoutParams(
                    dim(child, "width", ViewGroup.LayoutParams.WRAP_CONTENT),
                    dim(child, "height", ViewGroup.LayoutParams.WRAP_CONTENT));
            if ("absolute".equals(child.text("position", ""))) {
                params.leftMargin = dp(child.integer("x", 0));
                params.topMargin = dp(child.integer("y", 0));
                params.gravity = Gravity.TOP | Gravity.START;
            } else {
                params.gravity = stackGravity(child);
            }
            layout.addView(view, params);
        }
        return layout;
    }

    private View buildText(UiNode node) {
        TextView view = new TextView(activity);
        String template = node.text("text", "");
        if (template.contains("{{")) {
            textBinds.add(new TextBind(view, template));
            view.setText(eval(template, snapshot()));
        } else {
            view.setText(template);
        }
        view.setTextColor(color(node.text("color", "text"), "text"));
        view.setTextSize(node.integer("size", 12));
        applyWeight(view, node.text("weight", "normal"));
        int lines = node.integer("lines", 0);
        if (lines > 0) view.setMaxLines(lines);
        view.setTextIsSelectable(node.bool("selectable", true));
        view.setLineSpacing(dp(2), 1f);
        return view;
    }

    private View buildButton(UiNode node) {
        TextView view = new TextView(activity);
        String template = node.text("text", "");
        if (template.contains("{{")) {
            textBinds.add(new TextBind(view, template));
            view.setText(eval(template, snapshot()));
        } else {
            view.setText(template);
        }
        view.setTextColor(color(node.text("color", "text"), "text"));
        view.setTextSize(node.integer("size", 13));
        view.setGravity(Gravity.CENTER);
        view.setIncludeFontPadding(false);
        view.setPadding(dp(10), 0, dp(10), 0);
        String background = node.text("background", "surface");
        GradientDrawable drawable = new GradientDrawable();
        drawable.setColor(token(background, UiTheme.C_SURFACE_ALT));
        drawable.setCornerRadius(dp(node.integer("radius", 8)));
        drawable.setStroke(dp(1), token("border", UiTheme.C_BORDER));
        view.setBackground(drawable);
        view.setClickable(true);
        view.setFocusable(true);
        JSONArray actions = node.props.optJSONArray("onClick");
        if (actions != null) {
            view.setOnClickListener(v -> runActions(actions, snapshot()));
        }
        return view;
    }

    private View buildProgress(UiNode node) {
        ProgressBar bar = new ProgressBar(activity, null, android.R.attr.progressBarStyleHorizontal);
        int max = Math.max(1, node.integer("max", 100));
        bar.setMax(max * 10);
        bar.setProgressTintList(ColorStateList.valueOf(color(node.text("color", "accent"), "accent")));
        bar.setProgressBackgroundTintList(ColorStateList.valueOf(token("border", UiTheme.C_BORDER)));
        String value = node.text("value", "0");
        ProgressBind bind = new ProgressBind(bar, value, max);
        progressBinds.add(bind);
        double initial = evalNumber(value, snapshot());
        if (!Double.isNaN(initial)) {
            bar.setProgress((int) Math.round(Math.max(0, Math.min(1.0, initial / max)) * bar.getMax()));
        }
        return bar;
    }

    private View buildOutput(UiNode node) {
        TextView view = new TextView(activity);
        view.setText("…");
        view.setTextColor(color(node.text("color", "text"), "text"));
        view.setTextSize(node.integer("size", 11));
        view.setTypeface(node.bool("monospace", true) ? Typeface.MONOSPACE : Typeface.DEFAULT);
        view.setTextIsSelectable(true);
        view.setLineSpacing(dp(2), 1f);
        int lines = node.integer("maxLines", 0);
        if (lines > 0) view.setMaxLines(lines);
        long interval = Math.max(500, Math.min(60000, node.integer("interval", 3000)));
        outputs.add(new OutputBind(view, node.text("command", ""), interval, 0));
        return view;
    }

    private View buildDivider(UiNode node) {
        View view = new View(activity);
        view.setBackgroundColor(color(node.text("color", "border"), "border"));
        int height = Math.max(1, node.integer("height", 1));
        view.setMinimumHeight(dp(height));
        return view;
    }

    private View buildSpacer(UiNode node) {
        View view = new View(activity);
        int height = node.integer("height", 0);
        if (height > 0) view.setMinimumHeight(dp(height));
        return view;
    }

    private View buildPlaceholder(UiNode node) {
        TextView view = new TextView(activity);
        view.setText("未知控件: " + node.type);
        view.setTextColor(color("red", "red"));
        view.setTextSize(11);
        return view;
    }

    // ---------------------------------------------------------------- helpers

    private void applyPadding(View view, UiNode node) {
        int padding = dp(node.integer("padding", 0));
        view.setPadding(padding, padding, padding, padding);
    }

    private void applyBackground(View view, UiNode node) {
        String tokenName = node.text("background", "");
        if (tokenName.isEmpty()) return;
        view.setBackgroundColor(token(tokenName, UiTheme.C_BG));
    }

    private int gravity(UiNode node, int orientation) {
        int gravity = 0;
        String align = node.text("align", "start");
        String justify = node.text("justify", "start");
        if (orientation == LinearLayout.VERTICAL) {
            gravity |= alignGravity(align, true);
            gravity |= alignGravity(justify, false);
        } else {
            gravity |= alignGravity(align, false);
            gravity |= alignGravity(justify, true);
        }
        return gravity;
    }

    private int stackGravity(UiNode node) {
        return alignGravity(node.text("align", "start"), true)
                | alignGravity(node.text("justify", "start"), false);
    }

    /** Views without their own onMeasure; wrap_content would swallow the available space. */
    private static boolean isPlainView(UiNode node) {
        return "divider".equals(node.type) || "spacer".equals(node.type);
    }

    private static int alignGravity(String value, boolean horizontal) {
        switch (value) {
            case "center":
                return horizontal ? Gravity.CENTER_HORIZONTAL : Gravity.CENTER_VERTICAL;
            case "end":
                return horizontal ? Gravity.END : Gravity.BOTTOM;
            case "stretch":
                return horizontal ? Gravity.FILL_HORIZONTAL : Gravity.FILL_VERTICAL;
            default:
                return horizontal ? Gravity.START : Gravity.TOP;
        }
    }

    private int dim(UiNode node, String key, int fallback) {
        String value = node.props.optString(key, "").trim();
        if (value.isEmpty()) return fallback;
        if ("match".equals(value) || "fill".equals(value)) return ViewGroup.LayoutParams.MATCH_PARENT;
        if ("wrap".equals(value)) return ViewGroup.LayoutParams.WRAP_CONTENT;
        try {
            return dp(Integer.parseInt(value));
        } catch (NumberFormatException ignored) {
            return fallback;
        }
    }

    private void applyWeight(TextView view, String weight) {
        switch (weight) {
            case "bold":
                view.setTypeface(Typeface.DEFAULT_BOLD);
                break;
            case "mono":
                view.setTypeface(Typeface.MONOSPACE);
                break;
            default:
                break;
        }
    }

    private int color(String value, String fallback) {
        return token(value == null || value.isEmpty() ? fallback : value, UiTheme.C_TEXT);
    }

    private int token(String name, String fallbackHex) {
        if (name == null || name.isEmpty()) return Color.parseColor(fallbackHex);
        if (name.startsWith("#")) {
            try {
                return Color.parseColor(name);
            } catch (Throwable ignored) {
                return Color.parseColor(fallbackHex);
            }
        }
        switch (name) {
            case "text":
                return Color.parseColor(UiTheme.C_TEXT);
            case "dim":
                return Color.parseColor(UiTheme.C_DIM);
            case "accent":
                return Color.parseColor(UiTheme.C_BLUE);
            case "green":
                return Color.parseColor(UiTheme.C_GREEN);
            case "red":
                return Color.parseColor(UiTheme.C_RED);
            case "yellow":
                return Color.parseColor(UiTheme.C_YELLOW);
            case "bg":
                return Color.parseColor(UiTheme.C_BG);
            case "surface":
                return Color.parseColor(UiTheme.C_SURFACE);
            case "border":
                return Color.parseColor(UiTheme.C_BORDER);
            default:
                return Color.parseColor(fallbackHex);
        }
    }

    private MetricsSampler.Snapshot snapshot() {
        if (lastSnapshot != null) return lastSnapshot;
        return buildSnapshot;
    }

    private int dp(int value) {
        return UiTheme.dp(activity, value);
    }

    private View errorView(Throwable failure) {
        TextView view = new TextView(activity);
        String message = failure == null || failure.getMessage() == null
                ? "UI 加载失败" : failure.getMessage();
        view.setText("UI 加载失败\n" + message + (uiPath == null ? "" : "\n" + uiPath));
        view.setTextColor(color("red", "red"));
        view.setTextSize(12);
        view.setPadding(dp(14), dp(14), dp(14), dp(14));
        return view;
    }

    private static final class TextBind {
        final TextView view;
        final String template;

        TextBind(TextView view, String template) {
            this.view = view;
            this.template = template;
        }
    }

    private static final class ProgressBind {
        final ProgressBar bar;
        final String valueExpr;
        final double range;

        ProgressBind(ProgressBar bar, String valueExpr, double range) {
            this.bar = bar;
            this.valueExpr = valueExpr;
            this.range = range <= 0 ? 100 : range;
        }
    }

    private static final class OutputBind {
        final TextView view;
        final String command;
        final long intervalMs;
        long nextAt;

        OutputBind(TextView view, String command, long intervalMs, long nextAt) {
            this.view = view;
            this.command = command;
            this.intervalMs = intervalMs;
            this.nextAt = nextAt;
        }
    }

    private static final class CachedFile {
        final long stamp;
        final String value;

        CachedFile(long stamp, String value) {
            this.stamp = stamp;
            this.value = value;
        }
    }
}
