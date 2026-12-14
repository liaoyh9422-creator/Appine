package com.appine.sidebar.panels;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.graphics.Color;
import android.graphics.Typeface;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import com.appine.shortcuts.ShortcutStore;
import com.appine.sidebar.Host;
import com.appine.sidebar.RightSidebar;
import com.appine.ui.UiTheme;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/** Java implementation of the fixed shortcuts tab. */
public final class ShortcutsPanel implements RightSidebar.Panel {

    private final Activity activity;
    private final Context context;
    private final Host host;
    private final ShortcutStore store;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final SimpleDateFormat clockFormat =
            new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US);

    private TextView clock;
    private LinearLayout customList;
    private boolean visible;

    private final Runnable ticker = new Runnable() {
        @Override
        public void run() {
            if (!visible) return;
            refreshClock();
            main.postDelayed(this, 1000L);
        }
    };

    public ShortcutsPanel(Activity activity, Host host) {
        this.activity = activity;
        this.context = activity.getApplicationContext();
        this.host = host;
        this.store = new ShortcutStore(context);
    }

    @Override
    public View onCreateView(ViewGroup parent) {
        LinearLayout root = new LinearLayout(context);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(14), dp(10), dp(14), dp(14));

        TextView title = new TextView(context);
        title.setText("快捷指令");
        title.setTextColor(Color.parseColor(UiTheme.C_TEXT));
        title.setTextSize(16f);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        root.addView(title);

        TextView hint = new TextView(context);
        hint.setText("点击后发送到当前终端会话");
        hint.setTextColor(Color.parseColor(UiTheme.C_DIM));
        hint.setTextSize(11f);
        hint.setPadding(0, dp(2), 0, dp(2));
        root.addView(hint);

        section(root, "系统");
        row(root, "磁盘", "df -h", "内存", "free -h");
        row(root, "进程数",
                "printf '可见进程: '; ls /proc | grep -cE '^[0-9]+$'",
                "系统信息", "uname -a");

        section(root, "开发");
        row(root, "更新软件源", "apt update", "清理缓存", "apt clean");
        row(root, "Node 版本", "node -v 2>/dev/null || echo '未安装 node'",
                "Git 状态", "git status 2>/dev/null || echo '当前目录不是仓库'");

        section(root, "常用目录");
        row(root, "Download", "cd /sdcard/Download && pwd",
                "根目录", "cd / && pwd");

        section(root, "自定义");
        TextView add = UiTheme.createButton(context, "添加快捷命令",
                UiTheme.C_TEXT, UiTheme.C_BLUE_BG, UiTheme.C_BLUE, 8);
        add.setOnClickListener(v -> showEditor(null));
        LinearLayout.LayoutParams addParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(38));
        addParams.topMargin = dp(6);
        root.addView(add, addParams);

        customList = new LinearLayout(context);
        customList.setOrientation(LinearLayout.VERTICAL);
        root.addView(customList, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        renderCustom();

        section(root, "当前时间");
        LinearLayout clockRow = new LinearLayout(context);
        clockRow.setOrientation(LinearLayout.HORIZONTAL);
        clockRow.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams clockParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        clockParams.topMargin = dp(6);
        root.addView(clockRow, clockParams);

        clock = new TextView(context);
        clock.setText("—");
        clock.setTextColor(Color.parseColor(UiTheme.C_TEXT));
        clock.setTextSize(12f);
        clock.setTypeface(Typeface.MONOSPACE);
        clockRow.addView(clock, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView copy = UiTheme.createButton(context, "复制路径",
                UiTheme.C_TEXT, UiTheme.C_SURFACE_ALT, UiTheme.C_BORDER, 8);
        copy.setOnClickListener(v -> copyPath("/sdcard/Download"));
        clockRow.addView(copy, new LinearLayout.LayoutParams(dp(92), dp(32)));

        ScrollView scroll = new ScrollView(context);
        scroll.setFillViewport(true);
        scroll.addView(root, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        return scroll;
    }

    @Override
    public void onShow() {
        visible = true;
        renderCustom();
        main.removeCallbacks(ticker);
        main.post(ticker);
    }

    @Override
    public void onHide() {
        visible = false;
        main.removeCallbacks(ticker);
    }

    private void refreshClock() {
        if (!visible || clock == null) return;
        clock.setText(clockFormat.format(new Date()));
    }

    private void row(LinearLayout parent, String leftText, String leftCommand,
                     String rightText, String rightCommand) {
        LinearLayout row = new LinearLayout(context);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        params.topMargin = dp(6);
        parent.addView(row, params);

        TextView left = UiTheme.createButton(context, leftText,
                UiTheme.C_TEXT, UiTheme.C_SURFACE_ALT, UiTheme.C_BORDER, 8);
        left.setOnClickListener(v -> run(leftCommand));
        LinearLayout.LayoutParams leftParams = new LinearLayout.LayoutParams(0, dp(40), 1f);
        leftParams.setMargins(0, 0, dp(4), 0);
        row.addView(left, leftParams);

        TextView right = UiTheme.createButton(context, rightText,
                UiTheme.C_TEXT, UiTheme.C_SURFACE_ALT, UiTheme.C_BORDER, 8);
        right.setOnClickListener(v -> run(rightCommand));
        LinearLayout.LayoutParams rightParams = new LinearLayout.LayoutParams(0, dp(40), 1f);
        rightParams.setMargins(dp(4), 0, 0, 0);
        row.addView(right, rightParams);
    }

    private void section(LinearLayout parent, String text) {
        TextView view = new TextView(context);
        view.setText(text);
        view.setTextColor(Color.parseColor(UiTheme.C_DIM));
        view.setTextSize(10f);
        view.setTypeface(Typeface.DEFAULT_BOLD);
        view.setPadding(0, dp(14), 0, 0);
        parent.addView(view);
    }

    private void run(String command) {
        if (host == null || command == null || command.isEmpty()) return;
        host.runInTerminal(command);
    }


    private void renderCustom() {
        if (customList == null) return;
        customList.removeAllViews();
        List<ShortcutStore.Shortcut> items = store.list();
        if (items.isEmpty()) {
            TextView empty = new TextView(context);
            empty.setText("还没有自定义快捷命令");
            empty.setTextColor(Color.parseColor(UiTheme.C_DIM));
            empty.setTextSize(11f);
            empty.setPadding(0, dp(8), 0, dp(2));
            customList.addView(empty);
            return;
        }
        for (ShortcutStore.Shortcut item : items) {
            customList.addView(customCard(item));
        }
    }

    private View customCard(ShortcutStore.Shortcut item) {
        LinearLayout card = new LinearLayout(context);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(10), dp(9), dp(10), dp(9));
        card.setBackground(UiTheme.roundRect(context,
                UiTheme.C_SURFACE_ALT, UiTheme.C_BORDER, 1, 8));
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        params.topMargin = dp(6);
        card.setLayoutParams(params);

        LinearLayout head = new LinearLayout(context);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);

        TextView name = new TextView(context);
        name.setText(item.name);
        name.setTextColor(Color.parseColor(UiTheme.C_TEXT));
        name.setTextSize(12.5f);
        name.setTypeface(Typeface.DEFAULT_BOLD);
        head.addView(name, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView mode = new TextView(context);
        mode.setText(item.autoEnter ? "回车" : "不回车");
        mode.setTextColor(Color.parseColor(item.autoEnter ? UiTheme.C_GREEN : UiTheme.C_DIM));
        mode.setTextSize(9.5f);
        mode.setPadding(dp(6), dp(1), dp(6), dp(1));
        mode.setBackground(UiTheme.roundRect(context,
                UiTheme.C_SURFACE, UiTheme.C_BORDER, 1, 6));
        head.addView(mode);
        card.addView(head);

        TextView command = new TextView(context);
        command.setText(item.command);
        command.setTextColor(Color.parseColor(UiTheme.C_DIM));
        command.setTextSize(10.5f);
        command.setTypeface(Typeface.MONOSPACE);
        command.setMaxLines(2);
        command.setPadding(0, dp(3), 0, 0);
        card.addView(command);

        LinearLayout actions = new LinearLayout(context);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        actions.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams actionsParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        actionsParams.topMargin = dp(6);
        card.addView(actions, actionsParams);

        TextView run = UiTheme.createButton(context, "运行",
                UiTheme.C_TEXT, UiTheme.C_BLUE_BG, UiTheme.C_BLUE, 7);
        run.setOnClickListener(v -> runShortcut(item));
        actions.addView(run, new LinearLayout.LayoutParams(0, dp(32), 1f));

        TextView edit = UiTheme.createButton(context, "编辑",
                UiTheme.C_DIM, UiTheme.C_SURFACE, UiTheme.C_BORDER, 7);
        edit.setOnClickListener(v -> showEditor(item));
        LinearLayout.LayoutParams editParams = new LinearLayout.LayoutParams(dp(58), dp(32));
        editParams.leftMargin = dp(6);
        actions.addView(edit, editParams);

        TextView delete = UiTheme.createButton(context, "删除",
                UiTheme.C_RED, UiTheme.C_SURFACE, UiTheme.C_BORDER, 7);
        delete.setOnClickListener(v -> confirmDelete(item));
        LinearLayout.LayoutParams deleteParams = new LinearLayout.LayoutParams(dp(58), dp(32));
        deleteParams.leftMargin = dp(6);
        actions.addView(delete, deleteParams);
        return card;
    }

    private void showEditor(ShortcutStore.Shortcut existing) {
        LinearLayout content = new LinearLayout(activity);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(dp(16), dp(4), dp(16), 0);

        TextView nameLabel = new TextView(activity);
        nameLabel.setText("名称");
        nameLabel.setTextColor(Color.parseColor(UiTheme.C_DIM));
        nameLabel.setTextSize(10f);
        content.addView(nameLabel);

        EditText name = dialogInput("可选，默认取命令前 16 字", InputType.TYPE_CLASS_TEXT);
        content.addView(name);

        TextView commandLabel = new TextView(activity);
        commandLabel.setText("命令");
        commandLabel.setTextColor(Color.parseColor(UiTheme.C_DIM));
        commandLabel.setTextSize(10f);
        commandLabel.setPadding(0, dp(10), 0, 0);
        content.addView(commandLabel);

        EditText command = dialogInput("例如：git status", InputType.TYPE_CLASS_TEXT
                | InputType.TYPE_TEXT_FLAG_MULTI_LINE);
        command.setSingleLine(false);
        command.setMinLines(2);
        command.setMaxLines(5);
        command.setGravity(Gravity.TOP | Gravity.START);
        content.addView(command);

        CheckBox enter = new CheckBox(activity);
        enter.setText("自动回车（发送后立即执行）");
        enter.setTextColor(Color.parseColor(UiTheme.C_TEXT));
        enter.setTextSize(11.5f);
        enter.setChecked(existing == null || existing.autoEnter);
        enter.setPadding(0, dp(8), 0, 0);
        content.addView(enter);

        if (existing != null) {
            name.setText(existing.name);
            command.setText(existing.command);
        }

        AlertDialog dialog = new AlertDialog.Builder(activity)
                .setTitle(existing == null ? "添加快捷命令" : "编辑快捷命令")
                .setView(content)
                .setPositiveButton("保存", null)
                .setNegativeButton("取消", null)
                .create();
        dialog.setOnShowListener(d -> dialog.getButton(AlertDialog.BUTTON_POSITIVE)
                .setOnClickListener(v -> {
                    String commandText = command.getText().toString().trim();
                    if (commandText.isEmpty()) {
                        Toast.makeText(context, "命令不能为空", Toast.LENGTH_SHORT).show();
                        return;
                    }
                    String nameText = name.getText().toString().trim();
                    if (existing == null) {
                        store.add(nameText, commandText, enter.isChecked());
                    } else {
                        store.update(existing.id, nameText, commandText, enter.isChecked());
                    }
                    renderCustom();
                    dialog.dismiss();
                }));
        dialog.show();
    }

    private EditText dialogInput(String hint, int inputType) {
        EditText view = new EditText(activity);
        view.setHint(hint);
        view.setInputType(inputType);
        view.setTextSize(12f);
        view.setTextColor(Color.parseColor(UiTheme.C_TEXT));
        view.setHintTextColor(Color.parseColor(UiTheme.C_DIM));
        view.setPadding(dp(10), dp(8), dp(10), dp(8));
        view.setBackground(UiTheme.roundRect(activity,
                UiTheme.C_SURFACE_ALT, UiTheme.C_BORDER, 1, 8));
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        params.topMargin = dp(4);
        view.setLayoutParams(params);
        return view;
    }

    private void runShortcut(ShortcutStore.Shortcut item) {
        if (host == null) return;
        host.runInTerminal(item.command, item.autoEnter);
        if (!item.autoEnter) {
            Toast.makeText(context, "已填入，未自动回车", Toast.LENGTH_SHORT).show();
        }
    }

    private void confirmDelete(ShortcutStore.Shortcut item) {
        new AlertDialog.Builder(activity)
                .setTitle("删除快捷命令")
                .setMessage(item.name)
                .setPositiveButton("删除", (dialog, which) -> {
                    store.delete(item.id);
                    renderCustom();
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void copyPath(String path) {
        ClipboardManager manager = (ClipboardManager) context.getSystemService(Context.CLIPBOARD_SERVICE);
        if (manager == null) return;
        manager.setPrimaryClip(ClipData.newPlainText("Appine", path));
        Toast.makeText(context, "已复制", Toast.LENGTH_SHORT).show();
    }

    private int dp(int value) {
        return UiTheme.dp(context, value);
    }
}
