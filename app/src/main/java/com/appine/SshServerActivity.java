package com.appine;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.Typeface;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.os.Bundle;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import com.appine.ssh.server.SshServerManager;
import com.appine.ui.UiTheme;

/** Phone as an SSH server, matching TaiXu's SSH remote access page. */
public class SshServerActivity extends Activity {
    private SshServerManager manager;
    private SshServerManager.Listener listener;
    private ConnectivityManager.NetworkCallback vpnCallback;
    private boolean updatingSwitches;

    private TextView stateTitle;
    private TextView stateDetail;
    private TextView stateError;
    private ProgressBar stateProgress;
    private Switch enableSwitch;
    private TextView passwordStatus;
    private TextView passwordButton;
    private TextView passwordAuthHint;
    private Switch passwordAuthSwitch;
    private TextView command;
    private TextView vpnWarning;
    private EditText portField;
    private EditText keysField;
    private TextView logsView;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        UiTheme.setupImmersiveStatusBar(this);
        setContentView(R.layout.activity_ssh_server);
        // Keep the runtime foreground service alive while the SSH page is open.
        try { startService(new Intent(this, TerminalService.class)); } catch (Throwable ignored) {}

        manager = SshServerManager.get(this);
        findViewById(R.id.btn_ssh_back).setOnClickListener(v -> finish());
        stateTitle = findViewById(R.id.tv_ssh_state);
        stateDetail = findViewById(R.id.tv_ssh_state_detail);
        stateError = findViewById(R.id.tv_ssh_error);
        stateProgress = findViewById(R.id.pb_ssh_state);
        enableSwitch = findViewById(R.id.switch_ssh_enabled);
        passwordStatus = findViewById(R.id.tv_ssh_password_status);
        passwordButton = findViewById(R.id.btn_ssh_password);
        passwordAuthHint = findViewById(R.id.tv_ssh_password_auth_hint);
        passwordAuthSwitch = findViewById(R.id.switch_ssh_password_auth);
        command = findViewById(R.id.tv_ssh_command);
        vpnWarning = findViewById(R.id.tv_ssh_vpn_warning);
        portField = findViewById(R.id.et_ssh_port);
        keysField = findViewById(R.id.et_ssh_keys);
        logsView = findViewById(R.id.tv_ssh_logs);

        TextView copy = findViewById(R.id.btn_ssh_copy);
        TextView savePort = findViewById(R.id.btn_ssh_save_port);
        TextView saveKeys = findViewById(R.id.btn_ssh_save_keys);
        styleButton(copy);
        styleButton(savePort);
        styleButton(saveKeys);
        styleButton(passwordButton);
        styleEdit(portField);
        styleEdit(keysField);

        portField.setText(String.valueOf(manager.port()));
        keysField.setText(manager.authorizedKeys());
        keysField.setInputType(InputType.TYPE_CLASS_TEXT
                | InputType.TYPE_TEXT_FLAG_MULTI_LINE
                | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);

        enableSwitch.setOnCheckedChangeListener((buttonView, checked) -> {
            if (updatingSwitches) return;
            if (checked && !hasAuth()) {
                updatingSwitches = true;
                enableSwitch.setChecked(false);
                updatingSwitches = false;
                toast("请先设置 SSH 登录密码，或添加至少一个公钥");
                return;
            }
            manager.setEnabled(checked);
        });
        passwordAuthSwitch.setOnCheckedChangeListener((buttonView, checked) -> {
            if (updatingSwitches) return;
            if (checked && !manager.passwordConfigured()) {
                updatingSwitches = true;
                passwordAuthSwitch.setChecked(false);
                updatingSwitches = false;
                showPasswordDialog();
                return;
            }
            String error = manager.setPasswordAuthEnabled(checked);
            if (error != null) {
                toast(error);
                render(manager.getState());
            }
        });
        passwordButton.setOnClickListener(v -> showPasswordDialog());
        copy.setOnClickListener(v -> copy(command.getText().toString()));
        savePort.setOnClickListener(v -> {
            String text = portField.getText().toString().trim();
            int port;
            try { port = Integer.parseInt(text); } catch (Throwable ignored) {
                toast("请输入有效的 SSH 端口");
                return;
            }
            String error = manager.savePort(port);
            if (error != null) toast(error);
            else {
                toast("SSH 端口已保存");
                render(manager.getState());
            }
        });
        saveKeys.setOnClickListener(v -> {
            String error = manager.saveAuthorizedKeys(keysField.getText().toString());
            if (error != null) toast(error);
            else {
                keysField.setText(manager.authorizedKeys());
                toast("SSH 授权公钥已保存");
                render(manager.getState());
            }
        });

        listener = this::render;
        manager.refresh();
        render(manager.getState());
    }

    @Override
    protected void onStart() {
        super.onStart();
        manager.addListener(listener);
        registerVpnObserver();
        render(manager.getState());
    }

    @Override
    protected void onStop() {
        manager.removeListener(listener);
        unregisterVpnObserver();
        super.onStop();
    }

    @Override
    protected void onResume() {
        super.onResume();
        render(manager.getState());
    }

    private void render(SshServerManager.State state) {
        String title;
        String detail;
        switch (state.kind) {
            case INSTALLING:
                title = "正在安装 OpenSSH";
                detail = "首次启用需要安装 openssh-server";
                break;
            case STARTING:
                title = "正在启动";
                detail = "等待 127.0.0.1:" + state.port;
                break;
            case RUNNING:
                title = "运行中";
                detail = "root@" + (state.host == null ? "设备局域网 IP" : state.host) + ":" + state.port;
                break;
            case FAILED:
                title = "启动失败";
                detail = state.message == null ? "SSH 服务未启动" : state.message;
                break;
            case STOPPED:
            default:
                title = "已停止";
                detail = manager.enabled() ? "已启用，等待 Ubuntu 就绪" : "未启用";
                break;
        }
        stateTitle.setText(title);
        stateDetail.setText(detail);
        stateProgress.setVisibility(state.busy() ? View.VISIBLE : View.GONE);
        boolean errorVisible = state.kind == SshServerManager.Kind.FAILED
                || (state.message != null && state.kind != SshServerManager.Kind.RUNNING);
        if (errorVisible) {
            stateError.setText(state.message == null ? "SSH 服务未启动" : state.message);
            stateError.setVisibility(View.VISIBLE);
        } else {
            stateError.setVisibility(View.GONE);
        }

        updatingSwitches = true;
        enableSwitch.setChecked(manager.enabled());
        enableSwitch.setEnabled(!state.busy());
        passwordAuthSwitch.setChecked(manager.passwordAuthEnabled());
        passwordAuthSwitch.setEnabled(!state.busy());
        updatingSwitches = false;

        boolean configured = manager.passwordConfigured();
        passwordStatus.setText(configured
                ? "已设置（Android Keystore 加密保存）"
                : "尚未设置，使用密码登录前必须配置");
        passwordButton.setText(configured ? "修改密码" : "设置密码");
        passwordAuthHint.setText(manager.passwordAuthEnabled()
                ? "连接时输入 root 密码" : "密码认证已关闭");

        String host = state.kind == SshServerManager.Kind.RUNNING && state.host != null
                ? state.host : SshServerManager.localIpv4Address();
        if (host == null) host = "<设备局域网IP>";
        command.setText("ssh -p " + manager.port() + " root@" + host);

        if (!portField.isFocused()) portField.setText(String.valueOf(manager.port()));
        if (!keysField.isFocused() && !keysField.getText().toString().equals(manager.authorizedKeys())) {
            keysField.setText(manager.authorizedKeys());
        }

        StringBuilder log = new StringBuilder();
        for (String line : last(manager.getLogs(), 12)) {
            if (log.length() > 0) log.append('\n');
            log.append(line);
        }
        logsView.setText(log.length() == 0 ? "暂无日志" : log.toString());
    }

    private boolean hasAuth() {
        if (!manager.authorizedKeys().isEmpty()) return true;
        return manager.passwordAuthEnabled() && manager.passwordConfigured();
    }

    private void showPasswordDialog() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(UiTheme.dp(this, 20), UiTheme.dp(this, 8),
                UiTheme.dp(this, 20), UiTheme.dp(this, 4));

        TextView hint = new TextView(this);
        hint.setText("密码将通过 Android Keystore 加密保存，并应用到当前 Ubuntu 的 root 账户。");
        hint.setTextColor(Color.parseColor(UiTheme.C_DIM));
        hint.setTextSize(12f);
        root.addView(hint);

        EditText password = passwordField(root, "新密码");
        EditText confirmation = passwordField(root, "再次输入密码");
        TextView error = new TextView(this);
        error.setTextColor(Color.parseColor(UiTheme.C_RED));
        error.setTextSize(11.5f);
        error.setVisibility(View.GONE);
        root.addView(error);

        ScrollView scroll = new ScrollView(this);
        scroll.addView(root);

        final AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle(manager.passwordConfigured() ? "修改 SSH 登录密码" : "设置 SSH 登录密码")
                .setView(scroll)
                .setPositiveButton("保存并启用", null)
                .setNegativeButton("取消", null)
                .create();
        if (manager.passwordConfigured()) {
            dialog.setButton(AlertDialog.BUTTON_NEUTRAL, "清除密码", (d, which) -> {
                manager.clearPassword();
                dialog.dismiss();
                render(manager.getState());
                toast("SSH 登录密码已清除");
            });
        }

        TextWatcher watcher = new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {}
            @Override public void afterTextChanged(Editable s) { updatePasswordSave(dialog, password, confirmation); }
        };
        password.addTextChangedListener(watcher);
        confirmation.addTextChangedListener(watcher);
        dialog.setOnShowListener(d -> {
            updatePasswordSave(dialog, password, confirmation);
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
                String value = password.getText().toString();
                String check = confirmation.getText().toString();
                String validation = validatePassword(value, check);
                if (validation != null) {
                    error.setText(validation);
                    error.setVisibility(View.VISIBLE);
                    return;
                }
                String result = manager.savePassword(value);
                if (result != null) {
                    error.setText(result);
                    error.setVisibility(View.VISIBLE);
                    return;
                }
                dialog.dismiss();
                render(manager.getState());
                toast("SSH 登录密码已保存");
            });
        });
        dialog.show();
    }

    private EditText passwordField(LinearLayout root, String hint) {
        TextView label = new TextView(this);
        label.setText(hint);
        label.setTextColor(Color.parseColor(UiTheme.C_DIM));
        label.setTextSize(11.5f);
        label.setPadding(0, UiTheme.dp(this, 8), 0, UiTheme.dp(this, 4));
        root.addView(label);
        EditText edit = new EditText(this);
        edit.setSingleLine(true);
        edit.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        edit.setTextColor(Color.parseColor(UiTheme.C_TEXT));
        edit.setHintTextColor(Color.parseColor(UiTheme.C_DIM));
        edit.setTextSize(13f);
        edit.setBackground(UiTheme.roundRect(this, UiTheme.C_SURFACE, UiTheme.C_BORDER, 1, 8));
        edit.setPadding(UiTheme.dp(this, 10), 0, UiTheme.dp(this, 10), 0);
        root.addView(edit, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, UiTheme.dp(this, 44)));
        return edit;
    }

    private void updatePasswordSave(AlertDialog dialog, EditText password, EditText confirmation) {
        if (!dialog.isShowing()) return;
        boolean enabled = password.getText().length() >= 8
                && password.getText().toString().equals(confirmation.getText().toString())
                && !password.getText().toString().contains(":");
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setEnabled(enabled);
    }

    private String validatePassword(String password, String confirmation) {
        if (password.length() < 8 || password.length() > 128) return "密码长度必须在 8..128 个字符之间";
        if (!password.equals(confirmation)) return "两次输入的密码不一致";
        for (int i = 0; i < password.length(); i++) {
            char c = password.charAt(i);
            if (Character.isISOControl(c) || c == ':') return "密码不能包含控制字符或冒号";
        }
        return null;
    }

    private void registerVpnObserver() {
        try {
            ConnectivityManager cm = (ConnectivityManager) getSystemService(Context.CONNECTIVITY_SERVICE);
            if (cm == null) return;
            vpnCallback = new ConnectivityManager.NetworkCallback() {
                @Override public void onAvailable(Network network) { updateVpn(); }
                @Override public void onCapabilitiesChanged(Network network, NetworkCapabilities caps) { updateVpn(); }
                @Override public void onLost(Network network) { updateVpn(); }
            };
            cm.registerDefaultNetworkCallback(vpnCallback);
            updateVpn();
        } catch (Throwable ignored) {}
    }

    private void unregisterVpnObserver() {
        if (vpnCallback == null) return;
        try {
            ConnectivityManager cm = (ConnectivityManager) getSystemService(Context.CONNECTIVITY_SERVICE);
            if (cm != null) cm.unregisterNetworkCallback(vpnCallback);
        } catch (Throwable ignored) {}
        vpnCallback = null;
    }

    private void updateVpn() {
        boolean active = false;
        try {
            ConnectivityManager cm = (ConnectivityManager) getSystemService(Context.CONNECTIVITY_SERVICE);
            if (cm != null) {
                Network network = cm.getActiveNetwork();
                NetworkCapabilities caps = network == null ? null : cm.getNetworkCapabilities(network);
                active = caps != null && caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN);
            }
        } catch (Throwable ignored) {}
        final boolean value = active;
        runOnUiThread(() -> vpnWarning.setVisibility(value ? View.VISIBLE : View.GONE));
    }

    private void copy(String text) {
        ClipboardManager clipboard = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
        if (clipboard != null) {
            clipboard.setPrimaryClip(ClipData.newPlainText("SSH command", text));
            toast("SSH 命令已复制");
        }
    }

    private void styleButton(TextView view) {
        view.setTextColor(Color.parseColor(UiTheme.C_TEXT));
        view.setGravity(Gravity.CENTER);
        view.setClickable(true);
        view.setFocusable(true);
    }

    private void styleEdit(EditText view) {
        view.setTextColor(Color.parseColor(UiTheme.C_TEXT));
        view.setHintTextColor(Color.parseColor(UiTheme.C_DIM));
        view.setTextSize(13f);
    }

    private static java.util.List<String> last(java.util.List<String> values, int count) {
        if (values == null || values.isEmpty()) return java.util.Collections.emptyList();
        int start = Math.max(0, values.size() - count);
        return values.subList(start, values.size());
    }

    private void toast(String text) {
        Toast.makeText(this, text, Toast.LENGTH_SHORT).show();
    }
}
