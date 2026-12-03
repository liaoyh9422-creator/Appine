package com.appine;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Color;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.core.app.NotificationManagerCompat;

import com.appine.ui.UiTheme;

public class MoreActivity extends Activity {
    private TextView rowNotifications;
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        UiTheme.setupImmersiveStatusBar(this);
        setContentView(R.layout.activity_more);

        findViewById(R.id.btn_more_back).setOnClickListener(v -> finish());

        TextView rowDevice = findViewById(R.id.row_device);
        rowDevice.setText("ADB / 设备访问\n无线调试、Shizuku、Root");
        rowDevice.setTextColor(Color.parseColor(UiTheme.C_TEXT));
        rowDevice.setTextSize(14f);
        rowDevice.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        rowDevice.setLineSpacing(UiTheme.dp(this, 3), 1f);
        rowDevice.setBackground(UiTheme.roundRect(this, UiTheme.C_SURFACE, UiTheme.C_BORDER, 1, 8));
        rowDevice.setClickable(true);
        rowDevice.setFocusable(true);
        rowDevice.setOnClickListener(v -> startActivity(new Intent(this, DeviceAccessActivity.class)));

        TextView rowGithub = findViewById(R.id.row_github);
        rowGithub.setText("GitHub\n安装 gh、登录、克隆仓库");
        rowGithub.setTextColor(Color.parseColor(UiTheme.C_TEXT));
        rowGithub.setTextSize(14f);
        rowGithub.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        rowGithub.setLineSpacing(UiTheme.dp(this, 3), 1f);
        rowGithub.setBackground(UiTheme.roundRect(this, UiTheme.C_SURFACE, UiTheme.C_BORDER, 1, 8));
        rowGithub.setClickable(true);
        rowGithub.setFocusable(true);
        rowGithub.setOnClickListener(v -> startActivity(new Intent(this, GitHubActivity.class)));

        TextView rowStorage = findViewById(R.id.row_storage);
        rowStorage.setText("存储挂载与共享\nAndroid 目录映射进 Linux（-b /sdcard）");
        rowStorage.setTextColor(Color.parseColor(UiTheme.C_TEXT));
        rowStorage.setTextSize(14f);
        rowStorage.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        rowStorage.setLineSpacing(UiTheme.dp(this, 3), 1f);
        rowStorage.setBackground(UiTheme.roundRect(this, UiTheme.C_SURFACE, UiTheme.C_BORDER, 1, 8));
        rowStorage.setClickable(true);
        rowStorage.setFocusable(true);
        rowStorage.setOnClickListener(v -> startActivity(new Intent(this, StorageMountActivity.class)));

        TextView rowEnv = findViewById(R.id.row_env);
        rowEnv.setText("环境变量\n为终端、GitHub、ADB 注入用户变量");
        rowEnv.setTextColor(Color.parseColor(UiTheme.C_TEXT));
        rowEnv.setTextSize(14f);
        rowEnv.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        rowEnv.setLineSpacing(UiTheme.dp(this, 3), 1f);
        rowEnv.setBackground(UiTheme.roundRect(this, UiTheme.C_SURFACE, UiTheme.C_BORDER, 1, 8));
        rowEnv.setClickable(true);
        rowEnv.setFocusable(true);
        rowEnv.setOnClickListener(v -> startActivity(new Intent(this, EnvironmentVariableActivity.class)));

        TextView rowSshServer = findViewById(R.id.row_ssh_server);
        rowSshServer.setText("SSH 服务端\n手机当 SSH 服务器（root@IP:8022）");
        rowSshServer.setTextColor(Color.parseColor(UiTheme.C_TEXT));
        rowSshServer.setTextSize(14f);
        rowSshServer.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        rowSshServer.setLineSpacing(UiTheme.dp(this, 3), 1f);
        rowSshServer.setBackground(UiTheme.roundRect(this, UiTheme.C_SURFACE, UiTheme.C_BORDER, 1, 8));
        rowSshServer.setClickable(true);
        rowSshServer.setFocusable(true);
        rowSshServer.setOnClickListener(v -> startActivity(new Intent(this, SshServerActivity.class)));

        TextView rowSshClient = findViewById(R.id.row_ssh_client);
        rowSshClient.setText("SSH 客户端\n连接远程 Linux 服务器");
        rowSshClient.setTextColor(Color.parseColor(UiTheme.C_TEXT));
        rowSshClient.setTextSize(14f);
        rowSshClient.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        rowSshClient.setLineSpacing(UiTheme.dp(this, 3), 1f);
        rowSshClient.setBackground(UiTheme.roundRect(this, UiTheme.C_SURFACE, UiTheme.C_BORDER, 1, 8));
        rowSshClient.setClickable(true);
        rowSshClient.setFocusable(true);
        rowSshClient.setOnClickListener(v -> startActivity(new Intent(this, SshClientActivity.class)));

        TextView rowZakoai = findViewById(R.id.row_zakoai);
        rowZakoai.setText("Zakoai Proxy\n内置 AI API 中转与 Web 控制台");
        rowZakoai.setTextColor(Color.parseColor(UiTheme.C_TEXT));
        rowZakoai.setTextSize(14f);
        rowZakoai.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        rowZakoai.setLineSpacing(UiTheme.dp(this, 3), 1f);
        rowZakoai.setBackground(UiTheme.roundRect(this, UiTheme.C_SURFACE, UiTheme.C_BORDER, 1, 8));
        rowZakoai.setClickable(true);
        rowZakoai.setFocusable(true);
        rowZakoai.setOnClickListener(v -> startActivity(new Intent(this, ZakoaiActivity.class)));

        TextView rowPlugins = findViewById(R.id.row_plugins);
        rowPlugins.setText("插件中心\n导入 .appplugin、安装/卸载/日志");
        rowPlugins.setTextColor(Color.parseColor(UiTheme.C_TEXT));
        rowPlugins.setTextSize(14f);
        rowPlugins.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        rowPlugins.setLineSpacing(UiTheme.dp(this, 3), 1f);
        rowPlugins.setBackground(UiTheme.roundRect(this, UiTheme.C_SURFACE, UiTheme.C_BORDER, 1, 8));
        rowPlugins.setClickable(true);
        rowPlugins.setFocusable(true);
        rowPlugins.setOnClickListener(v -> startActivity(new Intent(this, PluginCenterActivity.class)));

        TextView rowIcon = findViewById(R.id.row_icon);
        rowIcon.setText("图标设置\n切换桌面应用图标");
        rowIcon.setTextColor(Color.parseColor(UiTheme.C_TEXT));
        rowIcon.setTextSize(14f);
        rowIcon.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        rowIcon.setLineSpacing(UiTheme.dp(this, 3), 1f);
        rowIcon.setBackground(UiTheme.roundRect(this, UiTheme.C_SURFACE, UiTheme.C_BORDER, 1, 8));
        rowIcon.setClickable(true);
        rowIcon.setFocusable(true);
        rowIcon.setOnClickListener(v -> startActivity(new Intent(this, IconSettingsActivity.class)));

        rowNotifications = findViewById(R.id.row_notifications);
        rowNotifications.setTextSize(14f);
        rowNotifications.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        rowNotifications.setLineSpacing(UiTheme.dp(this, 3), 1f);
        rowNotifications.setBackground(UiTheme.roundRect(this, UiTheme.C_SURFACE, UiTheme.C_BORDER, 1, 8));
        rowNotifications.setClickable(true);
        rowNotifications.setFocusable(true);
        rowNotifications.setOnClickListener(v -> openNotificationSettings());
    }

    @Override
    protected void onResume() {
        super.onResume();
        updateNotificationRow();
    }

    private void updateNotificationRow() {
        boolean enabled = NotificationManagerCompat.from(this).areNotificationsEnabled();
        rowNotifications.setText("通知\n" + (enabled ? "已开启 · 点击打开通知设置" : "已关闭 · 点击去开启"));
        rowNotifications.setTextColor(Color.parseColor(enabled ? UiTheme.C_TEXT : UiTheme.C_YELLOW));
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
            try {
                startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                        Uri.parse("package:" + getPackageName())));
            } catch (Throwable ignored) {
            }
        }
    }
}
