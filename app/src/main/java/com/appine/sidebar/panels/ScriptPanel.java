package com.appine.sidebar.panels;

import android.content.Context;
import android.graphics.Color;
import android.graphics.Typeface;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import com.appine.sidebar.Host;
import com.appine.sidebar.RightSidebar;
import com.appine.ui.UiTheme;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Generic command panel: every row, its title and the command it runs come from
 * tabN.json, so new "features" need no Java changes.
 *
 *   {"label":"自定义","panel":"script","params":{
 *      "interval": 3000,
 *      "rows": [
 *        {"name":"负载","command":"cut -d' ' -f1-3 /proc/loadavg"},
 *        {"name":"温度","command":"cat /sys/class/thermal/thermal_zone0/temp"}
 *      ]}}
 *
 * Commands run inside the Ubuntu sandbox through Host.runCommand.
 */
public final class ScriptPanel implements RightSidebar.Panel {

    private static final int MAX_ROWS = 8;
    private static final int MAX_OUTPUT = 4000;

    private final Context context;
    private final Host host;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final List<RowSpec> specs = new ArrayList<>();
    private final List<TextView> outputs = new ArrayList<>();
    private final AtomicInteger pending = new AtomicInteger(0);

    private boolean visible;
    private long intervalMs = 3000L;

    private final Runnable ticker = new Runnable() {
        @Override
        public void run() {
            if (!visible) return;
            if (pending.get() == 0) refreshAll();
            main.postDelayed(this, intervalMs);
        }
    };

    public ScriptPanel(Context context, Host host, JSONObject params) {
        this.context = context.getApplicationContext();
        this.host = host;
        if (params != null) {
            intervalMs = Math.max(1000, Math.min(30000, params.optInt("interval", 3000)));
            parseRows(params.optJSONArray("rows"));
        }
    }

    private void parseRows(JSONArray rows) {
        if (rows == null) return;
        for (int i = 0; i < rows.length() && specs.size() < MAX_ROWS; i++) {
            JSONObject object = rows.optJSONObject(i);
            if (object == null) continue;
            String name = object.optString("name", "").trim();
            String command = object.optString("command", "").trim();
            if (command.isEmpty()) continue;
            if (name.isEmpty() || name.length() > 16) name = "输出 " + (specs.size() + 1);
            if (command.length() > 300) command = command.substring(0, 300);
            specs.add(new RowSpec(name, command));
        }
    }

    @Override
    public View onCreateView(ViewGroup parent) {
        LinearLayout root = new LinearLayout(context);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(14), dp(10), dp(14), dp(14));

        if (specs.isEmpty()) {
            TextView hint = new TextView(context);
            hint.setText("params.rows 为空。\n\n示例：\n\"rows\": [\n  {\"name\": \"负载\", \"command\": \"cut -d' ' -f1-3 /proc/loadavg\"}\n]");
            hint.setTextColor(Color.parseColor(UiTheme.C_DIM));
            hint.setTextSize(11f);
            hint.setLineSpacing(dp(3), 1f);
            root.addView(hint);
        }

        for (RowSpec spec : specs) {
            TextView title = new TextView(context);
            title.setText(spec.name);
            title.setTextColor(Color.parseColor(UiTheme.C_DIM));
            title.setTextSize(10f);
            title.setTypeface(Typeface.DEFAULT_BOLD);
            LinearLayout.LayoutParams titleParams = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            titleParams.topMargin = dp(root.getChildCount() == 0 ? 0 : 12);
            root.addView(title, titleParams);

            TextView value = new TextView(context);
            value.setText("…");
            value.setTextColor(Color.parseColor(UiTheme.C_TEXT));
            value.setTextSize(11f);
            value.setTypeface(Typeface.MONOSPACE);
            value.setTextIsSelectable(true);
            value.setLineSpacing(dp(2), 1f);
            LinearLayout.LayoutParams valueParams = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            valueParams.topMargin = dp(3);
            root.addView(value, valueParams);
            outputs.add(value);
        }

        ScrollView scroll = new ScrollView(context);
        scroll.setFillViewport(true);
        scroll.addView(root, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        return scroll;
    }

    @Override
    public void onShow() {
        visible = true;
        main.removeCallbacks(ticker);
        ticker.run();
    }

    @Override
    public void onHide() {
        visible = false;
        main.removeCallbacks(ticker);
    }

    private void refreshAll() {
        if (host == null) return;
        pending.set(specs.size());
        for (int i = 0; i < specs.size(); i++) {
            final int index = i;
            host.runCommand(specs.get(i).command, (exit, output) -> {
                if (index < outputs.size()) outputs.get(index).setText(render(exit, output));
                pending.decrementAndGet();
            });
        }
    }

    private static String render(int exit, String output) {
        String text = output == null ? "" : output.trim();
        if (text.isEmpty()) text = exit == 0 ? "(无输出)" : "(exit " + exit + ")";
        else if (exit != 0) text = text + "\n(exit " + exit + ")";
        if (text.length() > MAX_OUTPUT) text = text.substring(0, MAX_OUTPUT) + "\n…";
        return text;
    }

    private int dp(int value) {
        return UiTheme.dp(context, value);
    }

    private static final class RowSpec {
        final String name;
        final String command;

        RowSpec(String name, String command) {
            this.name = name;
            this.command = command;
        }
    }
}
