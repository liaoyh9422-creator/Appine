package com.appine;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.database.Cursor;
import android.graphics.Color;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.OpenableColumns;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import com.appine.plugin.InstalledPlugin;
import com.appine.plugin.PluginManifest;
import com.appine.plugin.PluginStore;
import com.appine.ui.UiTheme;

import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Import and manage Appine .appplugin packages. */
public class PluginCenterActivity extends Activity {
    private static final int IMPORT_PLUGIN = 2001;

    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private PluginStore store;

    private ImageView importButton;
    private LinearLayout importCard;
    private TextView importTitle;
    private TextView importMessage;
    private TextView importLog;
    private ProgressBar importProgress;
    private TextView importConfirm;
    private TextView importClose;
    private TextView count;
    private TextView empty;
    private LinearLayout list;

    private Uri pendingUri;
    private String pendingName;
    private PluginManifest pendingManifest;
    private volatile boolean busy;
    private final StringBuilder logBuffer = new StringBuilder();
    private final Runnable pollInstall = new Runnable() {
        @Override
        public void run() {
            if (!busy) return;
            if (PluginInstallService.running) {
                String name = pendingManifest == null ? "插件" : pendingManifest.name;
                int percent = PluginInstallService.progressPercent;
                String verb = "uninstall".equals(PluginInstallService.operation) ? "正在卸载 " : "正在安装 ";
                importTitle.setText(percent > 0
                        ? verb + name + " · " + percent + "%"
                        : verb + name);
                importMessage.setText(PluginInstallService.stateMessage);
                importLog.setText(tail(PluginInstallService.stateLog, 6000));
                main.postDelayed(this, 400);
            } else if (PluginInstallService.finished) {
                finishInstallUi();
            } else {
                main.postDelayed(this, 400);
            }
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        UiTheme.setupImmersiveStatusBar(this);
        setContentView(R.layout.activity_plugin_center);
        store = new PluginStore(this);

        findViewById(R.id.btn_plugin_back).setOnClickListener(v -> finish());
        importButton = findViewById(R.id.btn_plugin_import);
        importButton.setColorFilter(Color.parseColor(UiTheme.C_TEXT));
        importButton.setOnClickListener(v -> {
            if (busy) {
                toast("当前操作还没完成");
                return;
            }
            Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
            intent.addCategory(Intent.CATEGORY_OPENABLE);
            intent.setType("*/*");
            startActivityForResult(intent, IMPORT_PLUGIN);
        });

        importCard = findViewById(R.id.plugin_import_card);
        importTitle = findViewById(R.id.tv_plugin_import_title);
        importMessage = findViewById(R.id.tv_plugin_import_message);
        importLog = findViewById(R.id.tv_plugin_import_log);
        importProgress = findViewById(R.id.pb_plugin_import);
        importConfirm = findViewById(R.id.btn_plugin_import_confirm);
        importClose = findViewById(R.id.btn_plugin_import_close);
        count = findViewById(R.id.tv_plugin_count);
        empty = findViewById(R.id.tv_plugin_empty);
        list = findViewById(R.id.ll_plugins);

        importConfirm.setOnClickListener(v -> startInstall());
        importClose.setOnClickListener(v -> {
            if (!busy) {
                clearImport();
                loadList();
            }
        });
        loadList();
        handleIntent(getIntent());
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        if (busy) {
            toast("当前操作还没完成");
            return;
        }
        handleIntent(intent);
    }

    private void handleIntent(Intent intent) {
        Uri initial = intent == null ? null : intent.getData();
        if (initial == null) return;
        pendingUri = initial;
        pendingName = displayName(initial);
        inspect();
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode != IMPORT_PLUGIN || resultCode != RESULT_OK || data == null || data.getData() == null) return;
        pendingUri = data.getData();
        pendingName = displayName(pendingUri);
        pendingManifest = null;
        inspect();
    }

    private void inspect() {
        if (pendingUri == null) return;
        busy = true;
        importButton.setEnabled(false);
        importCard.setVisibility(View.VISIBLE);
        importConfirm.setVisibility(View.GONE);
        importClose.setVisibility(View.GONE);
        importProgress.setVisibility(View.VISIBLE);
        importLog.setVisibility(View.GONE);
        importTitle.setText("正在读取插件");
        importMessage.setText(pendingName + "：读取 manifest.json，尚未安装");
        worker.execute(() -> {
            try {
                PluginManifest manifest = store.inspect(pendingUri);
                main.post(() -> {
                    pendingManifest = manifest;
                    busy = false;
                    importButton.setEnabled(true);
                    importProgress.setVisibility(View.GONE);
                    importTitle.setText(manifest.name + " · " + manifest.version);
                    importMessage.setText(manifest.description + "\n"
                            + "Schema " + manifest.schemaVersion + " · " + manifest.launchType
                            + " · 命令 " + manifest.commandLinks.size() + " 个");
                    importConfirm.setVisibility(View.VISIBLE);
                    importClose.setVisibility(View.VISIBLE);
                    showConfirm();
                });
            } catch (Throwable failure) {
                main.post(() -> failed("读取失败：" + message(failure)));
            }
        });
    }

    private void showConfirm() {
        if (pendingManifest == null) return;
        StringBuilder commands = new StringBuilder();
        for (String command : pendingManifest.commandLinks) {
            if (commands.length() > 0) commands.append(", ");
            commands.append(command);
        }
        new AlertDialog.Builder(this)
                .setTitle("安装插件")
                .setMessage(pendingManifest.name + " v" + pendingManifest.version + "\n\n"
                        + pendingManifest.description + "\n\n"
                        + "命令：" + (commands.length() == 0 ? "无" : commands) + "\n"
                        + "安装脚本会在 Ubuntu 沙箱里执行。")
                .setPositiveButton("安装", (dialog, which) -> startInstall())
                .setNegativeButton("取消", (dialog, which) -> {
                    clearImport();
                    loadList();
                })
                .show();
    }

    private void startInstall() {
        if (busy || pendingManifest == null || pendingUri == null) return;
        busy = true;
        importButton.setEnabled(false);
        importConfirm.setVisibility(View.GONE);
        importClose.setVisibility(View.GONE);
        importProgress.setVisibility(View.VISIBLE);
        importLog.setVisibility(View.VISIBLE);
        importTitle.setText("正在安装 " + pendingManifest.name);
        importMessage.setText("解压、安装、验证中；大型插件可能需要几分钟");
        logBuffer.setLength(0);
        importLog.setText("");
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        PluginInstallService.resetState();
        Intent intent = new Intent(this, PluginInstallService.class)
                .setAction(PluginInstallService.ACTION_INSTALL)
                .putExtra(PluginInstallService.EXTRA_URI, pendingUri.toString())
                .putExtra(PluginInstallService.EXTRA_MANIFEST, pendingManifest.toJson().toString())
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            startForegroundService(intent);
        } else {
            startService(intent);
        }
        main.removeCallbacks(pollInstall);
        main.postDelayed(pollInstall, 300);
    }

    private void finishInstallUi() {
        busy = false;
        getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        importButton.setEnabled(true);
        importProgress.setVisibility(View.GONE);
        importConfirm.setVisibility(View.GONE);
        importClose.setVisibility(View.VISIBLE);
        boolean success = PluginInstallService.success;
        boolean uninstall = "uninstall".equals(PluginInstallService.operation);
        if (success) {
            String name = pendingManifest == null ? "插件" : pendingManifest.name;
            String version = pendingManifest == null ? "" : pendingManifest.version;
            importTitle.setText(uninstall ? "已卸载" : "安装完成");
            importMessage.setText(uninstall
                    ? name + " 已卸载"
                    : name + (version.isEmpty() ? "" : " v" + version) + " 已安装");
        } else {
            importTitle.setText("插件操作失败");
            importMessage.setText(PluginInstallService.stateError);
        }
        importLog.setText(tail(PluginInstallService.stateLog, 6000));
        loadList();
        PluginInstallService.resetState();
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (PluginInstallService.running) {
            busy = true;
            importButton.setEnabled(false);
            importCard.setVisibility(View.VISIBLE);
            importProgress.setVisibility(View.VISIBLE);
            importLog.setVisibility(View.VISIBLE);
            importConfirm.setVisibility(View.GONE);
            importClose.setVisibility(View.GONE);
            getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
            main.removeCallbacks(pollInstall);
            main.post(pollInstall);
        }
    }

    private void failed(String text) {
        busy = false;
        getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        importButton.setEnabled(true);
        importProgress.setVisibility(View.GONE);
        importTitle.setText("插件操作失败");
        importMessage.setText(text);
        importClose.setVisibility(View.VISIBLE);
        appendLog(text);
        loadList();
    }

    private void clearImport() {
        pendingUri = null;
        pendingName = null;
        pendingManifest = null;
        logBuffer.setLength(0);
        importCard.setVisibility(View.GONE);
        importConfirm.setVisibility(View.GONE);
        importClose.setVisibility(View.VISIBLE);
        importLog.setText("");
    }

    private void loadList() {
        List<InstalledPlugin> plugins = store.list();
        count.setText(String.valueOf(plugins.size()));
        empty.setVisibility(plugins.isEmpty() ? View.VISIBLE : View.GONE);
        list.removeAllViews();
        for (InstalledPlugin plugin : plugins) list.addView(pluginRow(plugin));
    }

    private View pluginRow(InstalledPlugin plugin) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(UiTheme.roundRect(this, UiTheme.C_SURFACE, UiTheme.C_BORDER, 1, 14));
        card.setPadding(UiTheme.dp(this, 16), UiTheme.dp(this, 14),
                UiTheme.dp(this, 16), UiTheme.dp(this, 14));
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        params.bottomMargin = UiTheme.dp(this, 6);
        card.setLayoutParams(params);

        LinearLayout title = new LinearLayout(this);
        title.setOrientation(LinearLayout.HORIZONTAL);
        title.setGravity(Gravity.CENTER_VERTICAL);
        TextView name = new TextView(this);
        name.setText(plugin.manifest.name + "  v" + plugin.manifest.version);
        name.setTextColor(Color.parseColor(UiTheme.C_TEXT));
        name.setTextSize(13.5f);
        name.setTypeface(Typeface.DEFAULT_BOLD);
        title.addView(name, new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        TextView status = new TextView(this);
        status.setText(plugin.installed ? "已安装" : "安装失败");
        status.setTextColor(Color.parseColor(plugin.installed ? UiTheme.C_GREEN : UiTheme.C_RED));
        status.setTextSize(10f);
        status.setTypeface(Typeface.DEFAULT_BOLD);
        status.setBackground(UiTheme.roundRect(this,
                plugin.installed ? UiTheme.C_GREEN_BG : UiTheme.C_RED_BG, null, 0, 5));
        status.setPadding(UiTheme.dp(this, 6), UiTheme.dp(this, 2),
                UiTheme.dp(this, 6), UiTheme.dp(this, 2));
        title.addView(status);
        card.addView(title);

        TextView id = new TextView(this);
        id.setText(plugin.manifest.id + " · " + plugin.manifest.commandLinks.size() + " 个命令");
        id.setTextColor(Color.parseColor(UiTheme.C_DIM));
        id.setTextSize(11f);
        id.setTypeface(Typeface.MONOSPACE);
        id.setPadding(0, UiTheme.dp(this, 3), 0, 0);
        card.addView(id);
        if (!plugin.installed && plugin.error != null && !plugin.error.isEmpty()) {
            TextView error = new TextView(this);
            error.setText(plugin.error);
            error.setTextColor(Color.parseColor(UiTheme.C_RED));
            error.setTextSize(11f);
            error.setPadding(0, UiTheme.dp(this, 3), 0, 0);
            card.addView(error);
        }

        LinearLayout actions = new LinearLayout(this);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        actions.setGravity(Gravity.CENTER_VERTICAL);
        actions.setPadding(0, UiTheme.dp(this, 8), 0, 0);
        TextView logs = button("日志");
        logs.setOnClickListener(v -> showLogs(plugin));
        actions.addView(logs);
        TextView uninstall = button("卸载");
        LinearLayout.LayoutParams uninstallParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        uninstallParams.leftMargin = UiTheme.dp(this, 8);
        uninstall.setOnClickListener(v -> confirmUninstall(plugin));
        actions.addView(uninstall, uninstallParams);
        card.addView(actions);
        return card;
    }

    private void showLogs(InstalledPlugin plugin) {
        TextView text = new TextView(this);
        text.setText(store.readLog(plugin).isEmpty() ? "暂无日志" : store.readLog(plugin));
        text.setTextColor(Color.parseColor(UiTheme.C_TEXT));
        text.setTextSize(10.5f);
        text.setTypeface(Typeface.MONOSPACE);
        text.setPadding(UiTheme.dp(this, 12), UiTheme.dp(this, 12),
                UiTheme.dp(this, 12), UiTheme.dp(this, 12));
        ScrollView scroll = new ScrollView(this);
        scroll.addView(text);
        new AlertDialog.Builder(this)
                .setTitle(plugin.manifest.name + " 日志")
                .setView(scroll)
                .setPositiveButton("关闭", null)
                .show();
    }

    private void confirmUninstall(InstalledPlugin plugin) {
        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle("卸载 " + plugin.manifest.name + "？")
                .setMessage("会删除插件程序和 /app/bin 命令入口。用户数据默认保留。")
                .setPositiveButton("保留数据卸载", (d, which) -> uninstall(plugin, false))
                .setNeutralButton("同时删除数据", (d, which) -> uninstall(plugin, true))
                .setNegativeButton("取消", null)
                .create();
        dialog.show();
    }

    private void uninstall(InstalledPlugin plugin, boolean deleteData) {
        if (busy) return;
        busy = true;
        pendingManifest = plugin.manifest;
        importCard.setVisibility(View.VISIBLE);
        importConfirm.setVisibility(View.GONE);
        importClose.setVisibility(View.GONE);
        importProgress.setVisibility(View.VISIBLE);
        importLog.setVisibility(View.GONE);
        importTitle.setText("正在卸载 " + plugin.manifest.name);
        importMessage.setText(deleteData ? "删除程序和数据" : "删除程序，保留数据");
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        PluginInstallService.resetState();
        Intent intent = new Intent(this, PluginInstallService.class)
                .setAction(PluginInstallService.ACTION_UNINSTALL)
                .putExtra(PluginInstallService.EXTRA_ID, plugin.manifest.id)
                .putExtra(PluginInstallService.EXTRA_DELETE_DATA, deleteData);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            startForegroundService(intent);
        } else {
            startService(intent);
        }
        main.removeCallbacks(pollInstall);
        main.postDelayed(pollInstall, 300);
    }

    private TextView button(String text) {
        TextView view = new TextView(this);
        view.setText(text);
        view.setTextColor(Color.parseColor(UiTheme.C_TEXT));
        view.setTextSize(12f);
        view.setGravity(Gravity.CENTER);
        view.setPadding(UiTheme.dp(this, 12), UiTheme.dp(this, 7),
                UiTheme.dp(this, 12), UiTheme.dp(this, 7));
        view.setBackground(UiTheme.roundRect(this, UiTheme.C_SURFACE_ALT, UiTheme.C_BORDER, 1, 8));
        view.setClickable(true);
        view.setFocusable(true);
        return view;
    }

    private void appendLog(String line) {
        if (line == null || line.trim().isEmpty()) return;
        if (logBuffer.length() > 0) logBuffer.append('\n');
        logBuffer.append(line);
        if (logBuffer.length() > 12000) logBuffer.delete(0, logBuffer.length() - 12000);
        importLog.setText(logBuffer.toString());
    }

    private String displayName(Uri uri) {
        try (Cursor cursor = getContentResolver().query(uri, null, null, null, null)) {
            if (cursor != null && cursor.moveToFirst()) {
                int index = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME);
                if (index >= 0) return cursor.getString(index);
            }
        } catch (Throwable ignored) {
        }
        return "plugin.appplugin";
    }

    private static String tail(String text, int max) {
        if (text == null) return "";
        return text.length() <= max ? text : text.substring(text.length() - max);
    }

    private static String message(Throwable failure) {
        if (failure == null) return "未知错误";
        return failure.getMessage() == null ? failure.toString() : failure.getMessage();
    }

    private void toast(String text) {
        Toast.makeText(this, text, Toast.LENGTH_SHORT).show();
    }

    @Override
    protected void onDestroy() {
        main.removeCallbacks(pollInstall);
        if (!busy) worker.shutdownNow();
        super.onDestroy();
    }
}
