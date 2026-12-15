package com.appine;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.os.PowerManager;
import android.provider.Settings;
import android.view.Gravity;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.core.app.NotificationManagerCompat;

import com.appine.ui.UiTheme;

import java.util.ArrayList;
import java.util.List;
import java.util.function.BooleanSupplier;

public class MoreActivity extends Activity {
    private final List<StatusRow> statusRows = new ArrayList<>();
    private LinearLayout list;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        UiTheme.setupImmersiveStatusBar(this);
        setContentView(R.layout.activity_more);

        findViewById(R.id.btn_more_back).setOnClickListener(v -> finish());
        list = findViewById(R.id.more_list);
        buildList();
    }

    @Override
    protected void onResume() {
        super.onResume();
        for (StatusRow row : statusRows) row.refresh();
    }

    private void buildList() {
        addGroup("连接与调试");
        addRow("设备访问", "开无线调试，授权 Shizuku 与 Root",
                () -> startActivity(new Intent(this, DeviceAccessActivity.class)));
        addRow("GitHub", "安装 gh、登录并克隆仓库",
                () -> startActivity(new Intent(this, GitHubActivity.class)));
        addRow("SSH 服务端", "把手机变成 SSH 服务器",
                () -> startActivity(new Intent(this, SshServerActivity.class)));
        addRow("SSH 客户端", "连接远程 Linux 主机",
                () -> startActivity(new Intent(this, SshClientActivity.class)));

        addGroup("系统与集成");
        addRow("存储挂载", "把手机目录映射进 Linux",
                () -> startActivity(new Intent(this, StorageMountActivity.class)));
        addStatusRow("文件访问", "存储挂载需要读取全盘", this::allFilesGranted,
                "已允许", "去开启", this::openAllFilesSettings);
        addRow("环境变量", "给终端和命令行工具注入变量",
                () -> startActivity(new Intent(this, EnvironmentVariableActivity.class)));
        addRow("插件中心", "安装工具链插件，可看日志",
                () -> startActivity(new Intent(this, PluginCenterActivity.class)));
        addStatusRow("电池优化", "防止后台终端被系统清理", this::batteryIgnoring,
                "已开启", "去开启", this::openBatterySettings);

        addGroup("界面与提醒");
        addRow("图标", "更换桌面图标",
                () -> startActivity(new Intent(this, IconSettingsActivity.class)));
        addStatusRow("通知", "会话状态与停止按钮", this::notificationsEnabled,
                "已开启", "去开启", this::openNotificationSettings);
    }

    private void addGroup(String label) {
        TextView header = new TextView(this);
        header.setText(label);
        header.setTextColor(Color.parseColor(UiTheme.C_DIM));
        header.setTextSize(11f);
        header.setLetterSpacing(0.08f);
        header.setIncludeFontPadding(false);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        params.leftMargin = UiTheme.dp(this, 24);
        params.rightMargin = UiTheme.dp(this, 24);
        params.topMargin = UiTheme.dp(this, 20);
        header.setLayoutParams(params);
        list.addView(header);
    }

    private void addRow(String title, String subtitle, Runnable action) {
        list.addView(createRow(title, subtitle, action, null));
    }

    private void addStatusRow(String title, String subtitle, BooleanSupplier state,
                              String onText, String offText, Runnable action) {
        TextView badge = createBadge();
        StatusRow statusRow = new StatusRow(badge, state, onText, offText);
        statusRows.add(statusRow);
        list.addView(createRow(title, subtitle, action, badge));
        statusRow.refresh();
    }

    private LinearLayout createRow(String title, String subtitle, Runnable action, TextView badge) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setBackground(UiTheme.roundRect(this, UiTheme.C_SURFACE, UiTheme.C_BORDER, 1, 8));
        row.setPadding(UiTheme.dp(this, 16), UiTheme.dp(this, 14),
                UiTheme.dp(this, 12), UiTheme.dp(this, 14));
        row.setClickable(true);
        row.setFocusable(true);
        row.setOnClickListener(v -> action.run());

        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        params.leftMargin = UiTheme.dp(this, 12);
        params.rightMargin = UiTheme.dp(this, 12);
        params.topMargin = UiTheme.dp(this, 8);
        row.setLayoutParams(params);

        LinearLayout text = new LinearLayout(this);
        text.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams textParams = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        text.setLayoutParams(textParams);

        TextView titleView = new TextView(this);
        titleView.setText(title);
        titleView.setTextColor(Color.parseColor(UiTheme.C_TEXT));
        titleView.setTextSize(14f);
        titleView.setTypeface(Typeface.DEFAULT_BOLD);
        titleView.setIncludeFontPadding(false);
        text.addView(titleView);

        TextView subtitleView = new TextView(this);
        subtitleView.setText(subtitle);
        subtitleView.setTextColor(Color.parseColor(UiTheme.C_DIM));
        subtitleView.setTextSize(12f);
        subtitleView.setPadding(0, UiTheme.dp(this, 3), 0, 0);
        text.addView(subtitleView);
        row.addView(text);

        if (badge != null) row.addView(badge);

        TextView chevron = new TextView(this);
        chevron.setText("›");
        chevron.setTextColor(Color.parseColor(UiTheme.C_DIM));
        chevron.setTextSize(18f);
        chevron.setIncludeFontPadding(false);
        chevron.setPadding(UiTheme.dp(this, badge == null ? 8 : 6), 0, 0, 0);
        row.addView(chevron);

        return row;
    }

    private TextView createBadge() {
        TextView badge = new TextView(this);
        badge.setTextSize(10f);
        badge.setIncludeFontPadding(false);
        badge.setGravity(Gravity.CENTER);
        badge.setPadding(UiTheme.dp(this, 8), UiTheme.dp(this, 3),
                UiTheme.dp(this, 8), UiTheme.dp(this, 3));
        return badge;
    }

    private boolean notificationsEnabled() {
        return NotificationManagerCompat.from(this).areNotificationsEnabled();
    }

    private boolean batteryIgnoring() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) return true;
        PowerManager power = (PowerManager) getSystemService(POWER_SERVICE);
        return power != null && power.isIgnoringBatteryOptimizations(getPackageName());
    }

    private boolean allFilesGranted() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return true;
        return Environment.isExternalStorageManager();
    }

    private void openNotificationSettings() {
        try {
            Intent intent;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                intent = new Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                        .putExtra(Settings.EXTRA_APP_PACKAGE, getPackageName());
            } else {
                intent = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                        Uri.parse("package:" + getPackageName()));
            }
            startActivity(intent);
        } catch (Throwable failure) {
            openAppDetails();
        }
    }

    private void openBatterySettings() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && !batteryIgnoring()) {
            try {
                startActivity(new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                        Uri.parse("package:" + getPackageName())));
                return;
            } catch (Throwable ignored) {
            }
        }
        try {
            startActivity(new Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS));
        } catch (Throwable failure) {
            openAppDetails();
        }
    }

    private void openAllFilesSettings() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            try {
                startActivity(new Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                        Uri.parse("package:" + getPackageName())));
                return;
            } catch (Throwable ignored) {
                try {
                    startActivity(new Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION));
                    return;
                } catch (Throwable ignored2) {
                }
            }
        }
        openAppDetails();
    }

    private void openAppDetails() {
        try {
            startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.parse("package:" + getPackageName())));
        } catch (Throwable ignored) {
        }
    }

    private final class StatusRow {
        private final TextView badge;
        private final BooleanSupplier state;
        private final String onText;
        private final String offText;

        StatusRow(TextView badge, BooleanSupplier state, String onText, String offText) {
            this.badge = badge;
            this.state = state;
            this.onText = onText;
            this.offText = offText;
        }

        void refresh() {
            boolean on = state.getAsBoolean();
            badge.setText(on ? onText : offText);
            badge.setTextColor(Color.parseColor(on ? UiTheme.C_DIM : UiTheme.C_YELLOW));
            badge.setBackground(UiTheme.roundRect(MoreActivity.this,
                    on ? UiTheme.C_SURFACE_ALT : UiTheme.C_YELLOW_BG, null, 0, 10));
        }
    }
}
