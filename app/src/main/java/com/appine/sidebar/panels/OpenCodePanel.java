package com.appine.sidebar.panels;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import com.appine.PluginCenterActivity;
import com.appine.PluginInstallService;
import com.appine.opencode.OpenCodeProfile;
import com.appine.opencode.OpenCodeStore;
import com.appine.plugin.InstalledPlugin;
import com.appine.plugin.PluginManifest;
import com.appine.plugin.PluginPackageArchive;
import com.appine.plugin.PluginStore;
import com.appine.rootfs.UbuntuInstaller;
import com.appine.sidebar.Host;
import com.appine.sidebar.RightSidebar;
import com.appine.ubuntu.UbuntuShell;
import com.appine.ui.UiTheme;

import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;

/**
 * OpenCode setup panel: checks the sandbox prerequisites, installs the bundled OpenCode plugin,
 * then writes a provider/model configuration for a user-supplied endpoint.
 */
public final class OpenCodePanel implements RightSidebar.Panel {
    private static final String TAG = "OpenCodePanel";
    private static final Pattern PROVIDER_ID = Pattern.compile("^[a-z0-9][a-z0-9-]{0,63}$");
    private static final String PLUGIN_ASSET = "plugins/opencode-2.4.4.appplugin";

    private final Activity activity;
    private final Context context;
    private final OpenCodeStore store;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final OkHttpClient http = new OkHttpClient.Builder()
            .connectTimeout(8, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .build();

    private TextView rootfsStatus;
    private TextView nodeStatus;
    private TextView opencodeStatus;
    private TextView networkStatus;
    private TextView installStatus;
    private TextView installButton;
    private TextView nodeButton;
    private TextView detectButton;
    private TextView fetchButton;
    private TextView generateButton;
    private EditText nameInput;
    private EditText idInput;
    private EditText urlInput;
    private EditText keyInput;
    private EditText modelInput;
    private EditText reasoningInput;
    private EditText contextInput;
    private EditText outputInput;
    private TextView logView;

    private boolean visible;
    private boolean busy;
    private boolean nodeMissing;
    private boolean installRunning;
    private int installPolls;

    public OpenCodePanel(Activity activity, Host host) {
        this.activity = activity;
        this.context = activity.getApplicationContext();
        this.store = new OpenCodeStore(context);
    }

    @Override
    public View onCreateView(ViewGroup parent) {
        ScrollView scroll = new ScrollView(activity);
        scroll.setFillViewport(true);

        LinearLayout root = new LinearLayout(activity);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(14), dp(10), dp(14), dp(16));
        scroll.addView(root, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        TextView title = new TextView(activity);
        title.setText("OpenCode");
        title.setTextColor(Color.parseColor(UiTheme.C_TEXT));
        title.setTextSize(17f);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        root.addView(title);

        TextView subtitle = new TextView(activity);
        subtitle.setText("检测沙箱、安装 CLI、配置自定义模型");
        subtitle.setTextColor(Color.parseColor(UiTheme.C_DIM));
        subtitle.setTextSize(11f);
        subtitle.setPadding(0, dp(2), 0, dp(4));
        root.addView(subtitle);

        section(root, "环境");
        rootfsStatus = statusRow(root, "Ubuntu RootFS");
        nodeStatus = statusRow(root, "Node.js / npm");
        opencodeStatus = statusRow(root, "OpenCode");
        networkStatus = statusRow(root, "网络");

        LinearLayout envButtons = row(root);
        detectButton = buttonInRow(envButtons, "重新检测", false);
        detectButton.setOnClickListener(v -> checkAll());
        installButton = buttonInRow(envButtons, "安装 OpenCode", true);
        installButton.setEnabled(false);
        installButton.setAlpha(0.45f);
        installButton.setOnClickListener(v -> installOpenCode());

        nodeButton = buttonFull(root, "安装 Node.js 插件", false);
        nodeButton.setVisibility(View.GONE);
        nodeButton.setOnClickListener(v -> openPluginCenter());
        LinearLayout.LayoutParams nodeParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(38));
        nodeParams.topMargin = dp(6);
        nodeButton.setLayoutParams(nodeParams);

        installStatus = new TextView(activity);
        installStatus.setTextColor(Color.parseColor(UiTheme.C_DIM));
        installStatus.setTextSize(11f);
        installStatus.setPadding(0, dp(6), 0, dp(2));
        root.addView(installStatus);

        section(root, "模型接入");
        nameInput = input(root, "配置名称", "自定义配置1", InputType.TYPE_CLASS_TEXT);
        idInput = input(root, "Provider ID", "custom1", InputType.TYPE_CLASS_TEXT);
        urlInput = input(root, "Base URL", "https://example.com/v1",
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        keyInput = input(root, "API Key", "sk-...", InputType.TYPE_CLASS_TEXT
                | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        modelInput = input(root, "模型 ID", "模型名称", InputType.TYPE_CLASS_TEXT);
        reasoningInput = input(root, "思考等级", "high", InputType.TYPE_CLASS_TEXT);

        LinearLayout limitRow = new LinearLayout(activity);
        limitRow.setOrientation(LinearLayout.HORIZONTAL);
        limitRow.setPadding(0, dp(6), 0, 0);
        contextInput = smallInput(limitRow, "上下文", "128000");
        outputInput = smallInput(limitRow, "输出", "8192");
        root.addView(limitRow);

        LinearLayout modelButtons = row(root);
        fetchButton = buttonInRow(modelButtons, "获取模型", false);
        fetchButton.setOnClickListener(v -> fetchModels());
        generateButton = buttonInRow(modelButtons, "生成配置", true);
        generateButton.setOnClickListener(v -> generateConfig());

        section(root, "日志");
        logView = new TextView(activity);
        logView.setTextColor(Color.parseColor(UiTheme.C_DIM));
        logView.setTextSize(10.5f);
        logView.setTypeface(Typeface.MONOSPACE);
        logView.setTextIsSelectable(true);
        logView.setPadding(dp(10), dp(8), dp(10), dp(8));
        logView.setBackground(UiTheme.roundRect(activity,
                UiTheme.C_SURFACE_ALT, UiTheme.C_BORDER, 1, 8));
        logView.setText("等待检测…");
        LinearLayout.LayoutParams logParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        logParams.topMargin = dp(4);
        root.addView(logView, logParams);

        prefill();
        return scroll;
    }

    @Override
    public void onShow() {
        visible = true;
        checkAll();
        if (installRunning) main.postDelayed(pollInstall, 600);
    }

    @Override
    public void onHide() {
        visible = false;
        main.removeCallbacks(pollInstall);
    }

    // ---------------------------------------------------------------- status

    private void checkAll() {
        if (busy) return;
        setBusy(true);
        installButton.setEnabled(false);
        installButton.setAlpha(0.45f);
        setStatus(rootfsStatus, "检测中…", null);
        setStatus(nodeStatus, "检测中…", null);
        setStatus(opencodeStatus, "检测中…", null);
        setStatus(networkStatus, "检测中…", null);
        appendLog("开始检测环境");

        new Thread(() -> {
            final boolean rootfs = UbuntuInstaller.isInstalled(context);
            boolean node = false;
            boolean opencode = false;
            String version = "";
            String detail = "";
            if (rootfs) {
                try {
                    InstalledPlugin nodePlugin = new PluginStore(context).find("nodejs-suite");
                    node = nodePlugin != null && nodePlugin.installed;
                } catch (Throwable ignored) {
                }
                if (!node) {
                    UbuntuShell.Result result = UbuntuShell.exec(context,
                            "command -v node >/dev/null 2>&1 && command -v npm >/dev/null 2>&1",
                            20, true, null);
                    node = result.ok();
                }
                try {
                    InstalledPlugin oc = new PluginStore(context).find("opencode");
                    opencode = oc != null && oc.installed;
                } catch (Throwable ignored) {
                }
                UbuntuShell.Result result = UbuntuShell.exec(context,
                        "command -v opencode >/dev/null 2>&1 && opencode --version 2>/dev/null | head -n 1",
                        25, true, null);
                if (result.ok()) {
                    version = stripAnsi(result.output);
                    if (!version.isEmpty()) opencode = true;
                }
                detail = stripAnsi(result.output);
            }
            final boolean fNode = node;
            final boolean fOpencode = opencode;
            final String fVersion = version;
            final String fDetail = detail;
            final boolean network = ping();
            main.post(() -> {
                setBusy(false);
                nodeMissing = rootfs && !fNode;
                setStatus(rootfsStatus, rootfs ? "已安装" : "未安装", rootfs);
                setStatus(nodeStatus, fNode ? "已安装" : "未安装", fNode);
                setStatus(opencodeStatus, fOpencode
                        ? (fVersion.isEmpty() ? "已安装" : fVersion) : "未安装", fOpencode);
                setStatus(networkStatus, network ? "可用" : "不可用", network);
                installButton.setEnabled(!installRunning && !busy && rootfs
                        && fNode && network && !fOpencode);
                installButton.setAlpha(installButton.isEnabled() ? 1f : 0.45f);
                nodeButton.setVisibility(nodeMissing ? View.VISIBLE : View.GONE);
                if (!rootfs) {
                    appendLog("Ubuntu rootfs 未安装，请先在 Appine 安装 Ubuntu");
                } else if (!fNode) {
                    appendLog("缺少 Node.js / npm，请先安装 nodejs-suite 插件");
                } else if (!fOpencode) {
                    appendLog("OpenCode 未安装，满足条件后可点击安装");
                } else {
                    appendLog("OpenCode 已就绪" + (fDetail.isEmpty() ? "" : "：" + fDetail));
                }
            });
        }, "opencode-check").start();
    }

    private boolean ping() {
        String[] urls = {"https://registry.npmjs.org/-/ping", "https://opencode.ai/"};
        for (String url : urls) {
            try (Response response = http.newCall(new Request.Builder().url(url).get().build()).execute()) {
                if (response.isSuccessful()) return true;
            } catch (Throwable ignored) {
            }
        }
        return false;
    }

    // ---------------------------------------------------------------- install

    private void installOpenCode() {
        if (busy) return;
        if (PluginInstallService.running) {
            toast("已有插件正在安装");
            return;
        }
        if (nodeMissing) {
            openPluginCenter();
            return;
        }
        if (!UbuntuInstaller.isInstalled(context)) {
            toast("请先在 Appine 安装 Ubuntu");
            return;
        }
        setBusy(true);
        installButton.setEnabled(false);
        installStatus.setText("准备安装 OpenCode…");
        appendLog("开始安装 OpenCode 插件");

        new Thread(() -> {
            try {
                File target = new File(activity.getCacheDir(), "opencode-2.4.4.appplugin");
                try (InputStream input = activity.getAssets().open(PLUGIN_ASSET);
                     FileOutputStream output = new FileOutputStream(target)) {
                    byte[] buffer = new byte[8192];
                    int read;
                    while ((read = input.read(buffer)) > 0) output.write(buffer, 0, read);
                }
                PluginManifest manifest;
                try (InputStream input = new FileInputStream(target)) {
                    manifest = PluginPackageArchive.inspect(input);
                }
                main.post(() -> startInstallService(target, manifest));
            } catch (Throwable failure) {
                main.post(() -> {
                    setBusy(false);
                    installStatus.setText("安装准备失败：" + message(failure));
                    appendLog("安装准备失败：" + message(failure));
                    checkAll();
                });
            }
        }, "opencode-install").start();
    }

    private void startInstallService(File target, PluginManifest manifest) {
        try {
            PluginInstallService.resetState();
            installRunning = true;
            installPolls = 0;
            Intent intent = new Intent(activity, PluginInstallService.class)
                    .setAction(PluginInstallService.ACTION_INSTALL)
                    .putExtra(PluginInstallService.EXTRA_URI, Uri.fromFile(target).toString())
                    .putExtra(PluginInstallService.EXTRA_MANIFEST, manifest.toJson().toString());
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                activity.startForegroundService(intent);
            } else {
                activity.startService(intent);
            }
            appendLog("安装服务已启动，下载体积较大，请保持网络");
            setBusy(false);
            main.postDelayed(pollInstall, 600);
        } catch (Throwable failure) {
            installRunning = false;
            setBusy(false);
            installStatus.setText("无法启动安装：" + message(failure));
            appendLog("无法启动安装：" + message(failure));
            checkAll();
        }
    }

    private final Runnable pollInstall = new Runnable() {
        @Override
        public void run() {
            if (!visible) return;
            if (PluginInstallService.running) {
                installPolls = 0;
                installStatus.setText("安装中 " + PluginInstallService.progressPercent
                        + "% · " + PluginInstallService.stateMessage);
                main.postDelayed(this, 700);
                return;
            }
            if (PluginInstallService.finished) {
                installRunning = false;
                boolean ok = PluginInstallService.success;
                installStatus.setText(ok ? "安装完成" : "安装失败：" + PluginInstallService.stateError);
                appendLog(ok ? "OpenCode 安装完成" : "OpenCode 安装失败：" + PluginInstallService.stateError);
                setBusy(false);
                checkAll();
                return;
            }
            if (installRunning) {
                installPolls++;
                if (installPolls > 600) {
                    installRunning = false;
                    setBusy(false);
                    installStatus.setText("安装服务未响应");
                    appendLog("安装服务未响应，请稍后重试");
                    checkAll();
                } else {
                    main.postDelayed(this, 700);
                }
            }
        }
    };

    private void openPluginCenter() {
        try {
            activity.startActivity(new Intent(activity, PluginCenterActivity.class));
        } catch (Throwable failure) {
            toast("无法打开插件中心");
        }
    }

    // ---------------------------------------------------------------- models

    private void fetchModels() {
        if (busy) return;
        String base = normalize(urlInput.getText().toString());
        String key = keyInput.getText().toString().trim();
        if (base.isEmpty() || key.isEmpty()) {
            toast("先填写 Base URL 和 API Key");
            return;
        }
        if (!base.startsWith("http://") && !base.startsWith("https://")) {
            toast("Base URL 需要以 http:// 或 https:// 开头");
            return;
        }
        setBusy(true);
        appendLog("获取模型列表…");
        new Thread(() -> {
            List<String> models = new ArrayList<>();
            String error = "";
            String[] candidates = base.endsWith("/v1")
                    ? new String[]{base} : new String[]{base, base + "/v1"};
            for (String candidate : candidates) {
                try {
                    Request request = new Request.Builder()
                            .url(candidate + "/models")
                            .header("Authorization", "Bearer " + key)
                            .header("Accept", "application/json")
                            .get()
                            .build();
                    try (Response response = http.newCall(request).execute()) {
                        if (!response.isSuccessful()) {
                            error = "HTTP " + response.code();
                            continue;
                        }
                        String body = response.body() == null ? "" : response.body().string();
                        JSONObject json = new JSONObject(body);
                        JSONArray data = json.optJSONArray("data");
                        if (data == null) data = json.optJSONArray("models");
                        if (data != null) {
                            for (int i = 0; i < data.length(); i++) {
                                Object item = data.opt(i);
                                String id = "";
                                if (item instanceof JSONObject) {
                                    id = ((JSONObject) item).optString("id", "").trim();
                                } else if (item != null) {
                                    id = String.valueOf(item).trim();
                                }
                                if (!id.isEmpty() && !models.contains(id)) models.add(id);
                            }
                        }
                        if (!models.isEmpty()) {
                            error = "";
                            break;
                        }
                        error = "返回中没有模型";
                    }
                } catch (Throwable failure) {
                    error = message(failure);
                }
            }
            final String fError = error;
            final List<String> fModels = models;
            main.post(() -> {
                setBusy(false);
                if (fModels.isEmpty()) {
                    appendLog("获取模型失败：" + (fError.isEmpty() ? "没有可用模型" : fError));
                    toast("没有获取到模型，可手动填写");
                    return;
                }
                appendLog("获取到 " + fModels.size() + " 个模型");
                showModelDialog(fModels);
            });
        }, "opencode-models").start();
    }

    private void showModelDialog(List<String> models) {
        String[] items = models.toArray(new String[0]);
        new AlertDialog.Builder(activity)
                .setTitle("选择模型")
                .setItems(items, (dialog, which) -> modelInput.setText(items[which]))
                .setNegativeButton("取消", null)
                .show();
    }

    // ---------------------------------------------------------------- config

    private void generateConfig() {
        if (busy) return;
        if (!UbuntuInstaller.isInstalled(context)) {
            toast("请先在 Appine 安装 Ubuntu");
            return;
        }
        String name = nameInput.getText().toString().trim();
        String id = idInput.getText().toString().trim();
        String url = normalize(urlInput.getText().toString());
        String key = keyInput.getText().toString().trim();
        String model = modelInput.getText().toString().trim();
        String reasoningText = reasoningInput.getText().toString().trim();
        final String reasoning = reasoningText.isEmpty() ? "high" : reasoningText;
        if (name.isEmpty()) {
            toast("填写配置名称");
            return;
        }
        if (!PROVIDER_ID.matcher(id).matches()) {
            toast("Provider ID 只能使用小写字母、数字和 -");
            return;
        }
        for (OpenCodeProfile existing : store.listProfiles()) {
            if (existing.id.equals(id)) {
                toast("Provider ID 已存在，请在配置管理中编辑");
                return;
            }
        }
        if (url.isEmpty() || key.isEmpty()) {
            toast("填写 Base URL 和 API Key");
            return;
        }
        if (!url.startsWith("http://") && !url.startsWith("https://")) {
            toast("Base URL 需要以 http:// 或 https:// 开头");
            return;
        }
        if (model.isEmpty()) {
            toast("填写或获取模型 ID");
            return;
        }
        int contextLimit = parseLimit(contextInput, 128000);
        int outputLimit = parseLimit(outputInput, 8192);

        setBusy(true);
        appendLog("生成配置…");
        new Thread(() -> {
            try {
                OpenCodeProfile profile = new OpenCodeProfile(id);
                profile.name = name;
                profile.baseUrl = url;
                profile.models.add(model);
                profile.modelEnabled.put(model, true);
                profile.active = true;
                profile.activeModel = model;
                profile.reasoningEffort = reasoning;
                profile.contextLimit = contextLimit;
                profile.outputLimit = outputLimit;
                store.saveProfile(profile, key, true);
                main.post(() -> {
                    setBusy(false);
                    appendLog("配置已写入并校验：" + OpenCodeStore.configFile(context).getAbsolutePath());
                    appendLog("Key 已写入配置（并保留私有备份）");
                    appendLog("已创建 " + id + "，可在配置管理里编辑/启用");
                    clearForNext();
                });
            } catch (Throwable failure) {
                main.post(() -> {
                    setBusy(false);
                    appendLog("生成失败：" + message(failure));
                    toast("生成失败：" + message(failure));
                });
            }
        }, "opencode-config").start();
    }

    // ---------------------------------------------------------------- ui

    private void prefill() {
        clearForNext();
    }

    private void clearForNext() {
        int index = store.nextIndex();
        nameInput.setText("自定义配置" + index);
        idInput.setText("custom" + index);
        urlInput.setText("");
        keyInput.setText("");
        modelInput.setText("");
        reasoningInput.setText("high");
        contextInput.setText("128000");
        outputInput.setText("8192");
    }

    private void setBusy(boolean value) {
        busy = value;
        detectButton.setEnabled(!value);
        fetchButton.setEnabled(!value);
        generateButton.setEnabled(!value);
        float alpha = value ? 0.5f : 1f;
        detectButton.setAlpha(alpha);
        fetchButton.setAlpha(alpha);
        generateButton.setAlpha(alpha);
    }

    private void setStatus(TextView view, String text, Boolean ok) {
        view.setText(text);
        if (ok == null) {
            view.setTextColor(Color.parseColor(UiTheme.C_DIM));
        } else {
            view.setTextColor(Color.parseColor(ok ? UiTheme.C_GREEN : UiTheme.C_RED));
        }
    }

    private TextView statusRow(LinearLayout parent, String label) {
        LinearLayout row = new LinearLayout(activity);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, dp(3), 0, dp(3));

        TextView name = new TextView(activity);
        name.setText(label);
        name.setTextColor(Color.parseColor(UiTheme.C_DIM));
        name.setTextSize(11.5f);
        row.addView(name, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView value = new TextView(activity);
        value.setText("—");
        value.setTextColor(Color.parseColor(UiTheme.C_DIM));
        value.setTextSize(11.5f);
        value.setTypeface(Typeface.MONOSPACE);
        row.addView(value);
        parent.addView(row);
        return value;
    }

    private EditText input(LinearLayout parent, String label, String hint, int inputType) {
        TextView caption = new TextView(activity);
        caption.setText(label);
        caption.setTextColor(Color.parseColor(UiTheme.C_DIM));
        caption.setTextSize(10f);
        caption.setPadding(0, dp(8), 0, dp(3));
        parent.addView(caption);

        EditText view = new EditText(activity);
        view.setHint(hint);
        view.setSingleLine(true);
        view.setInputType(inputType);
        view.setTextSize(12f);
        view.setTextColor(Color.parseColor(UiTheme.C_TEXT));
        view.setHintTextColor(Color.parseColor(UiTheme.C_DIM));
        view.setPadding(dp(10), dp(8), dp(10), dp(8));
        view.setBackground(UiTheme.roundRect(activity,
                UiTheme.C_SURFACE_ALT, UiTheme.C_BORDER, 1, 8));
        parent.addView(view, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        return view;
    }

    private EditText smallInput(LinearLayout parent, String label, String hint) {
        LinearLayout column = new LinearLayout(activity);
        column.setOrientation(LinearLayout.VERTICAL);
        column.setPadding(0, 0, dp(6), 0);

        TextView caption = new TextView(activity);
        caption.setText(label);
        caption.setTextColor(Color.parseColor(UiTheme.C_DIM));
        caption.setTextSize(10f);
        column.addView(caption);

        EditText view = new EditText(activity);
        view.setHint(hint);
        view.setSingleLine(true);
        view.setInputType(InputType.TYPE_CLASS_NUMBER);
        view.setTextSize(12f);
        view.setTextColor(Color.parseColor(UiTheme.C_TEXT));
        view.setHintTextColor(Color.parseColor(UiTheme.C_DIM));
        view.setPadding(dp(8), dp(7), dp(8), dp(7));
        view.setBackground(UiTheme.roundRect(activity,
                UiTheme.C_SURFACE_ALT, UiTheme.C_BORDER, 1, 8));
        column.addView(view);
        parent.addView(column, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        return view;
    }

    private LinearLayout row(LinearLayout parent) {
        LinearLayout row = new LinearLayout(activity);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        params.topMargin = dp(8);
        parent.addView(row, params);
        return row;
    }

    private TextView buttonInRow(LinearLayout row, String text, boolean primary) {
        TextView view = UiTheme.createButton(activity, text,
                primary ? UiTheme.C_TEXT : UiTheme.C_DIM,
                primary ? UiTheme.C_BLUE_BG : UiTheme.C_SURFACE_ALT,
                primary ? UiTheme.C_BLUE : UiTheme.C_BORDER, 8);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                0, dp(38), 1f);
        params.setMargins(dp(2), 0, dp(2), 0);
        row.addView(view, params);
        return view;
    }

    private TextView buttonFull(LinearLayout parent, String text, boolean primary) {
        TextView view = UiTheme.createButton(activity, text,
                primary ? UiTheme.C_TEXT : UiTheme.C_DIM,
                primary ? UiTheme.C_BLUE_BG : UiTheme.C_SURFACE_ALT,
                primary ? UiTheme.C_BLUE : UiTheme.C_BORDER, 8);
        parent.addView(view, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(38)));
        return view;
    }

    private void section(LinearLayout parent, String text) {
        TextView view = new TextView(activity);
        view.setText(text);
        view.setTextColor(Color.parseColor(UiTheme.C_DIM));
        view.setTextSize(10f);
        view.setTypeface(Typeface.DEFAULT_BOLD);
        view.setPadding(0, dp(14), 0, dp(2));
        parent.addView(view);
    }

    private void appendLog(String line) {
        if (line == null || line.isEmpty()) return;
        String text = logView.getText().toString();
        if (text.startsWith("等待检测")) text = "";
        String next = text.isEmpty() ? line : text + "\n" + line;
        if (next.length() > 16000) next = next.substring(next.length() - 12000);
        logView.setText(next);
    }

    private static String normalize(String value) {
        String text = value == null ? "" : value.trim();
        while (text.endsWith("/")) text = text.substring(0, text.length() - 1);
        return text;
    }

    private static int parseLimit(EditText input, int fallback) {
        try {
            int value = Integer.parseInt(input.getText().toString().trim());
            return Math.max(1, Math.min(10_000_000, value));
        } catch (Throwable ignored) {
            return fallback;
        }
    }

    private static String stripAnsi(String value) {
        if (value == null) return "";
        return value.replaceAll("\u001B\\[[0-9;]*m", "").trim();
    }

    private static String message(Throwable failure) {
        if (failure == null) return "未知错误";
        String value = failure.getMessage();
        return value == null || value.isEmpty() ? failure.toString() : value;
    }

    private int dp(int value) {
        return UiTheme.dp(activity, value);
    }

    private void toast(String text) {
        Toast.makeText(activity, text, Toast.LENGTH_SHORT).show();
    }
}
