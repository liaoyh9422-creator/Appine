package com.appine.sidebar.panels;

import android.content.Context;
import android.graphics.Color;
import android.graphics.Typeface;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.appine.sidebar.Host;
import com.appine.sidebar.RightSidebar;
import com.appine.ui.UiTheme;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/** Runs one command from tabN.json params.command on tap. */
public final class CommandPanel implements RightSidebar.Panel {

    private final Context context;
    private final Host host;
    private final String command;
    private final SimpleDateFormat clock = new SimpleDateFormat("HH:mm:ss", Locale.US);

    private TextView status;

    public CommandPanel(Context context, Host host, String command) {
        this.context = context.getApplicationContext();
        this.host = host;
        this.command = command == null ? "" : command.trim();
    }

    @Override
    public View onCreateView(ViewGroup parent) {
        LinearLayout root = new LinearLayout(context);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(14), dp(12), dp(14), dp(14));

        TextView title = new TextView(context);
        title.setText("命令");
        title.setTextColor(Color.parseColor(UiTheme.C_DIM));
        title.setTextSize(10f);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        root.addView(title);

        TextView body = new TextView(context);
        body.setText(command);
        body.setTextColor(Color.parseColor(UiTheme.C_TEXT));
        body.setTextSize(12f);
        body.setTypeface(Typeface.MONOSPACE);
        body.setTextIsSelectable(true);
        body.setPadding(dp(10), dp(10), dp(10), dp(10));
        body.setBackground(UiTheme.roundRect(context,
                UiTheme.C_SURFACE_ALT, UiTheme.C_BORDER, 1, 8));
        LinearLayout.LayoutParams bodyParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        bodyParams.topMargin = dp(6);
        root.addView(body, bodyParams);

        TextView run = UiTheme.createButton(context, "运行", UiTheme.C_TEXT,
                UiTheme.C_SURFACE_ALT, UiTheme.C_BORDER, 8);
        run.setTextSize(13f);
        LinearLayout.LayoutParams runParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(40));
        runParams.topMargin = dp(10);
        run.setOnClickListener(v -> execute());
        root.addView(run, runParams);

        status = new TextView(context);
        status.setText("点击后发送到当前终端会话");
        status.setTextColor(Color.parseColor(UiTheme.C_DIM));
        status.setTextSize(11f);
        LinearLayout.LayoutParams statusParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        statusParams.topMargin = dp(8);
        root.addView(status, statusParams);
        return root;
    }

    @Override
    public void onShow() {
        if (status != null && command.isEmpty()) status.setText("params.command 为空");
    }

    private void execute() {
        if (command.isEmpty()) {
            if (host != null) host.toast("params.command 为空");
            return;
        }
        if (host == null) {
            status.setText("宿主不可用");
            return;
        }
        host.runInTerminal(command);
        status.setText("已发送 · " + clock.format(new Date()));
    }

    private int dp(int value) {
        return UiTheme.dp(context, value);
    }
}
