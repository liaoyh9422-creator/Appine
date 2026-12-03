package com.appine;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.OpenableColumns;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import com.appine.ssh.client.RemoteServer;
import com.appine.ssh.client.RemoteServerStore;
import com.appine.ssh.client.SshClient;
import com.appine.ssh.client.SshCredentials;
import com.appine.ui.UiTheme;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/** SSH client connection profiles, host-key pinning and remote terminal entry. */
public class SshClientActivity extends Activity {
    private static final int IMPORT_KEY = 1001;

    private RemoteServerStore store;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final java.util.concurrent.ExecutorService worker =
            java.util.concurrent.Executors.newSingleThreadExecutor();

    private TextView message;
    private TextView count;
    private TextView empty;
    private LinearLayout list;
    private EditText pendingImportTarget;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        UiTheme.setupImmersiveStatusBar(this);
        setContentView(R.layout.activity_ssh_client);
        store = RemoteServerStore.get(this);

        findViewById(R.id.btn_ssh_client_back).setOnClickListener(v -> finish());
        ImageView add = findViewById(R.id.btn_ssh_client_add);
        add.setColorFilter(Color.parseColor(UiTheme.C_TEXT));
        add.setOnClickListener(v -> showEditor(null));

        message = findViewById(R.id.tv_ssh_client_message);
        count = findViewById(R.id.tv_ssh_client_count);
        empty = findViewById(R.id.tv_ssh_client_empty);
        list = findViewById(R.id.ll_ssh_servers);
        render();
    }

    @Override
    protected void onResume() {
        super.onResume();
        render();
    }

    private void render() {
        List<RemoteServer> servers = store.servers();
        count.setText(String.valueOf(servers.size()));
        empty.setVisibility(servers.isEmpty() ? View.VISIBLE : View.GONE);
        list.removeAllViews();
        for (RemoteServer server : servers) list.addView(profileRow(server));
        if (store.error() != null) showMessage(store.error(), true);
    }

    private View profileRow(RemoteServer server) {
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
        name.setText(server.name);
        name.setTextColor(Color.parseColor(UiTheme.C_TEXT));
        name.setTextSize(13.5f);
        name.setTypeface(Typeface.DEFAULT_BOLD);
        title.addView(name, new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        TextView auth = badge(server.authentication == RemoteServer.Authentication.PRIVATE_KEY
                ? "密钥认证" : "密码认证", UiTheme.C_BLUE);
        title.addView(auth);
        card.addView(title);

        TextView host = new TextView(this);
        host.setText(server.username + "@" + server.host + ":" + server.port);
        host.setTextColor(Color.parseColor(UiTheme.C_DIM));
        host.setTextSize(11.5f);
        host.setTypeface(Typeface.MONOSPACE);
        host.setPadding(0, UiTheme.dp(this, 3), 0, 0);
        card.addView(host);

        TextView workspace = new TextView(this);
        workspace.setText(server.workspace);
        workspace.setTextColor(Color.parseColor(UiTheme.C_BLUE));
        workspace.setTextSize(11f);
        workspace.setTypeface(Typeface.MONOSPACE);
        workspace.setPadding(0, UiTheme.dp(this, 2), 0, 0);
        card.addView(workspace);

        LinearLayout actions = new LinearLayout(this);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        actions.setGravity(Gravity.CENTER_VERTICAL);
        actions.setPadding(0, UiTheme.dp(this, 8), 0, 0);
        TextView open = button("打开终端", true);
        open.setOnClickListener(v -> openTerminal(server));
        actions.addView(open, new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        TextView test = button("测试", false);
        test.setOnClickListener(v -> testSaved(server));
        LinearLayout.LayoutParams testParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        testParams.leftMargin = UiTheme.dp(this, 8);
        actions.addView(test, testParams);

        ImageView edit = new ImageView(this);
        edit.setImageResource(R.drawable.ic_edit);
        edit.setColorFilter(Color.parseColor(UiTheme.C_TEXT));
        edit.setPadding(UiTheme.dp(this, 8), UiTheme.dp(this, 8),
                UiTheme.dp(this, 4), UiTheme.dp(this, 8));
        edit.setClickable(true);
        edit.setOnClickListener(v -> showEditor(server));
        LinearLayout.LayoutParams editParams = new LinearLayout.LayoutParams(
                UiTheme.dp(this, 34), UiTheme.dp(this, 34));
        editParams.leftMargin = UiTheme.dp(this, 6);
        actions.addView(edit, editParams);

        ImageView delete = new ImageView(this);
        delete.setImageResource(R.drawable.ic_delete);
        delete.setColorFilter(Color.parseColor(UiTheme.C_RED));
        delete.setPadding(UiTheme.dp(this, 4), UiTheme.dp(this, 8),
                UiTheme.dp(this, 0), UiTheme.dp(this, 8));
        delete.setClickable(true);
        delete.setOnClickListener(v -> confirmDelete(server));
        actions.addView(delete, new LinearLayout.LayoutParams(
                UiTheme.dp(this, 34), UiTheme.dp(this, 34)));
        card.addView(actions);
        return card;
    }

    private void openTerminal(RemoteServer server) {
        try {
            Intent service = new Intent(this, TerminalService.class)
                    .setAction(TerminalService.ACTION_OPEN_REMOTE_SESSION)
                    .putExtra(TerminalService.EXTRA_REMOTE_SERVER_ID, server.id)
                    .putExtra(TerminalService.EXTRA_REMOTE_SESSION_LABEL, server.name);
            startService(service);
            startActivity(new Intent(this, MainActivity.class)
                    .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP));
        } catch (Throwable failure) {
            showMessage("无法打开远程终端：" + message(failure), true);
        }
    }

    private void testSaved(RemoteServer server) {
        SshCredentials credentials = store.credentials(server.id);
        if (credentials == null) {
            showMessage("读取连接凭证失败", true);
            return;
        }
        showMessage("正在测试 " + server.name + "…", false);
        worker.execute(() -> {
            try {
                new SshClient().test(server, credentials);
                main.post(() -> showMessage("连接测试成功，可以打开远程终端", false));
            } catch (SshClient.HostKeyConfirmationRequired confirmation) {
                main.post(() -> showMessage("主机指纹需要重新确认：" + confirmation.fingerprint, true));
            } catch (Throwable failure) {
                main.post(() -> showMessage(message(failure), true));
            }
        });
    }

    private static final class EditorState {
        RemoteServer existing;
        String id;
        String fingerprint;
        boolean keyMode;
        boolean busy;
        EditText name;
        EditText host;
        EditText port;
        EditText username;
        EditText workspace;
        EditText secret;
        EditText passphrase;
        TextView nameMode;
        TextView keyModeButton;
        TextView error;
        TextView testButton;
        TextView saveButton;
        TextView passphraseLabel;
        TextView importKey;
        AlertDialog dialog;

        RemoteServer buildServer() {
            RemoteServer.Authentication auth = keyMode
                    ? RemoteServer.Authentication.PRIVATE_KEY
                    : RemoteServer.Authentication.PASSWORD;
            int portValue;
            try { portValue = Integer.parseInt(port.getText().toString().trim()); }
            catch (Throwable ignored) { portValue = 0; }
            return new RemoteServer(id, name.getText().toString().trim(),
                    host.getText().toString().trim(), portValue,
                    username.getText().toString().trim(), auth,
                    workspace.getText().toString().trim(), fingerprint);
        }

        SshCredentials credentials() {
            return new SshCredentials(secret.getText().toString(),
                    passphrase.getText().toString());
        }
    }

    private void showEditor(RemoteServer existing) {
        EditorState state = new EditorState();
        state.existing = existing;
        state.id = existing == null ? UUID.randomUUID().toString() : existing.id;
        state.fingerprint = existing == null ? "" : existing.fingerprint;
        state.keyMode = existing != null && existing.authentication == RemoteServer.Authentication.PRIVATE_KEY;

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(UiTheme.dp(this, 20), UiTheme.dp(this, 8),
                UiTheme.dp(this, 20), UiTheme.dp(this, 4));

        state.name = field(root, "名称", "", existing == null ? "" : existing.name);
        state.host = field(root, "主机地址", "", existing == null ? "" : existing.host);
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        root.addView(row);
        state.port = field(row, "端口", "22", existing == null ? "22" : String.valueOf(existing.port), 1f);
        state.username = field(row, "用户名", "root", existing == null ? "root" : existing.username, 1f);
        state.workspace = field(root, "工作目录", "/root", existing == null ? "/root" : existing.workspace);

        TextView authLabel = new TextView(this);
        authLabel.setText("认证方式");
        authLabel.setTextColor(Color.parseColor(UiTheme.C_DIM));
        authLabel.setTextSize(11.5f);
        authLabel.setPadding(0, UiTheme.dp(this, 10), 0, UiTheme.dp(this, 4));
        root.addView(authLabel);
        LinearLayout authRow = new LinearLayout(this);
        authRow.setOrientation(LinearLayout.HORIZONTAL);
        state.nameMode = button("密码", true);
        state.keyModeButton = button("SSH 私钥", false);
        state.nameMode.setOnClickListener(v -> setKeyMode(state, false));
        state.keyModeButton.setOnClickListener(v -> setKeyMode(state, true));
        authRow.addView(state.nameMode, new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        LinearLayout.LayoutParams keyParams = new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        keyParams.leftMargin = UiTheme.dp(this, 8);
        authRow.addView(state.keyModeButton, keyParams);
        root.addView(authRow);

        state.secret = field(root, state.keyMode ? "PEM / OpenSSH 私钥" : "密码", "", "");
        state.secret.setSingleLine(!state.keyMode);
        state.secret.setInputType(state.keyMode
                ? InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE
                : InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        TextView importKey = new TextView(this);
        state.importKey = importKey;
        importKey.setText("从文件导入私钥");
        importKey.setTextColor(Color.parseColor(UiTheme.C_BLUE));
        importKey.setTextSize(12f);
        importKey.setPadding(0, UiTheme.dp(this, 4), 0, UiTheme.dp(this, 4));
        importKey.setClickable(true);
        importKey.setOnClickListener(v -> {
            pendingImportTarget = state.secret;
            Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
            intent.addCategory(Intent.CATEGORY_OPENABLE);
            intent.setType("*/*");
            startActivityForResult(intent, IMPORT_KEY);
        });
        root.addView(importKey);

        state.passphraseLabel = new TextView(this);
        state.passphraseLabel.setText("私钥口令（可选）");
        state.passphraseLabel.setTextColor(Color.parseColor(UiTheme.C_DIM));
        state.passphraseLabel.setTextSize(11.5f);
        state.passphraseLabel.setPadding(0, UiTheme.dp(this, 6), 0, UiTheme.dp(this, 4));
        root.addView(state.passphraseLabel);
        state.passphrase = new EditText(this);
        state.passphrase.setSingleLine(true);
        state.passphrase.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        styleEdit(state.passphrase);
        root.addView(state.passphrase, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, UiTheme.dp(this, 44)));

        state.error = new TextView(this);
        state.error.setTextColor(Color.parseColor(UiTheme.C_RED));
        state.error.setTextSize(11.5f);
        state.error.setVisibility(View.GONE);
        state.error.setPadding(0, UiTheme.dp(this, 6), 0, 0);
        root.addView(state.error);

        LinearLayout buttons = new LinearLayout(this);
        buttons.setOrientation(LinearLayout.HORIZONTAL);
        buttons.setPadding(0, UiTheme.dp(this, 10), 0, 0);
        state.testButton = button("测试连接", false);
        state.testButton.setOnClickListener(v -> runEditor(state, false));
        buttons.addView(state.testButton, new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        state.saveButton = button("保存", true);
        state.saveButton.setOnClickListener(v -> runEditor(state, true));
        LinearLayout.LayoutParams saveParams = new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        saveParams.leftMargin = UiTheme.dp(this, 8);
        buttons.addView(state.saveButton, saveParams);
        root.addView(buttons);

        ScrollView scroll = new ScrollView(this);
        scroll.addView(root);
        state.dialog = new AlertDialog.Builder(this)
                .setTitle(existing == null ? "新增 SSH 连接" : "编辑 SSH 连接")
                .setView(scroll)
                .setNegativeButton("取消", null)
                .create();
        setKeyMode(state, state.keyMode);

        if (existing != null) {
            SshCredentials credentials = store.credentials(existing.id);
            if (credentials != null) {
                state.secret.setText(credentials.secret);
                state.passphrase.setText(credentials.passphrase);
            } else {
                state.error.setText("读取连接凭证失败，请重新填写认证信息");
                state.error.setVisibility(View.VISIBLE);
            }
        }

        TextWatcher fingerprintReset = new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {}
            @Override
            public void afterTextChanged(Editable s) {
                if (state.existing != null
                        && (!state.host.getText().toString().trim().equals(state.existing.host)
                        || !state.port.getText().toString().trim().equals(String.valueOf(state.existing.port)))) {
                    state.fingerprint = "";
                }
            }
        };
        state.host.addTextChangedListener(fingerprintReset);
        state.port.addTextChangedListener(fingerprintReset);
        state.dialog.show();
    }

    private void setKeyMode(EditorState state, boolean keyMode) {
        state.keyMode = keyMode;
        state.nameMode.setBackground(UiTheme.roundRect(this,
                keyMode ? UiTheme.C_SURFACE_ALT : UiTheme.C_BLUE_BG,
                keyMode ? UiTheme.C_BORDER : UiTheme.C_BLUE, 1, 8));
        state.nameMode.setTextColor(Color.parseColor(keyMode ? UiTheme.C_TEXT : UiTheme.C_BLUE));
        state.keyModeButton.setBackground(UiTheme.roundRect(this,
                keyMode ? UiTheme.C_BLUE_BG : UiTheme.C_SURFACE_ALT,
                keyMode ? UiTheme.C_BLUE : UiTheme.C_BORDER, 1, 8));
        state.keyModeButton.setTextColor(Color.parseColor(keyMode ? UiTheme.C_BLUE : UiTheme.C_TEXT));
        state.secret.setSingleLine(!keyMode);
        state.secret.setInputType(keyMode
                ? InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE
                : InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        state.passphraseLabel.setVisibility(keyMode ? View.VISIBLE : View.GONE);
        state.passphrase.setVisibility(keyMode ? View.VISIBLE : View.GONE);
        if (state.importKey != null) {
            state.importKey.setVisibility(keyMode ? View.VISIBLE : View.GONE);
        }
    }

    private void runEditor(EditorState state, boolean save) {
        if (state.busy) return;
        RemoteServer server = state.buildServer();
        String validation = server.validationError();
        if (validation == null && server.fingerprint.startsWith("SHA256:") == false
                && state.fingerprint.isEmpty()) {
            validation = null; // test will return the fingerprint
        }
        if (validation != null) {
            state.error.setText(validation);
            state.error.setVisibility(View.VISIBLE);
            return;
        }
        SshCredentials credentials = state.credentials();
        if (credentials.secret.trim().isEmpty()) {
            state.error.setText("请输入密码或私钥");
            state.error.setVisibility(View.VISIBLE);
            return;
        }
        state.busy = true;
        state.testButton.setEnabled(false);
        state.saveButton.setEnabled(false);
        state.error.setText("正在连接 " + server.host + ":" + server.port + "…");
        state.error.setTextColor(Color.parseColor(UiTheme.C_BLUE));
        state.error.setVisibility(View.VISIBLE);
        worker.execute(() -> {
            try {
                new SshClient().test(server, credentials);
                if (save) {
                    String error = store.save(server, credentials);
                    main.post(() -> {
                        state.busy = false;
                        if (error != null) {
                            state.error.setText(error);
                            state.error.setTextColor(Color.parseColor(UiTheme.C_RED));
                            state.testButton.setEnabled(true);
                            state.saveButton.setEnabled(true);
                        } else {
                            state.dialog.dismiss();
                            render();
                            toast("SSH 连接档案已保存");
                        }
                    });
                } else {
                    main.post(() -> {
                        state.busy = false;
                        state.testButton.setEnabled(true);
                        state.saveButton.setEnabled(true);
                        state.error.setText("连接测试成功，尚未保存");
                        state.error.setTextColor(Color.parseColor(UiTheme.C_GREEN));
                    });
                }
            } catch (SshClient.HostKeyConfirmationRequired confirmation) {
                main.post(() -> {
                    state.busy = false;
                    state.testButton.setEnabled(true);
                    state.saveButton.setEnabled(true);
                    showFingerprint(state, confirmation.fingerprint, save);
                });
            } catch (Throwable failure) {
                main.post(() -> {
                    state.busy = false;
                    state.testButton.setEnabled(true);
                    state.saveButton.setEnabled(true);
                    state.error.setText(message(failure));
                    state.error.setTextColor(Color.parseColor(UiTheme.C_RED));
                });
            }
        });
    }

    private void showFingerprint(EditorState state, String fingerprint, boolean save) {
        new AlertDialog.Builder(this)
                .setTitle("确认服务器身份")
                .setMessage("请与服务器管理员提供的 SSH 主机指纹核对。确认后才会发送密码或使用私钥认证。\n\n"
                        + fingerprint)
                .setPositiveButton("指纹一致，连接", (dialog, which) -> {
                    state.fingerprint = fingerprint;
                    runEditor(state, save);
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void confirmDelete(final RemoteServer server) {
        new AlertDialog.Builder(this)
                .setTitle("移除 " + server.name + "？")
                .setMessage("仅移除手机保存的连接与凭证，服务器文件保留。")
                .setPositiveButton("移除", (dialog, which) -> {
                    String error = store.remove(server.id);
                    if (error != null) showMessage(error, true);
                    else {
                        render();
                        toast("已移除连接档案");
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode != IMPORT_KEY || resultCode != RESULT_OK || data == null || data.getData() == null) return;
        Uri uri = data.getData();
        try (InputStream input = getContentResolver().openInputStream(uri)) {
            if (input == null) throw new IllegalStateException("文件不可读");
            ByteArrayOutputStream output = new ByteArrayOutputStream();
            byte[] buffer = new byte[4096];
            int read;
            while ((read = input.read(buffer)) >= 0) {
                if (output.size() + read > 65536) throw new IllegalStateException("私钥最大 64 KiB");
                output.write(buffer, 0, read);
            }
            if (pendingImportTarget != null) pendingImportTarget.setText(output.toString("UTF-8"));
        } catch (Throwable failure) {
            toast("私钥读取失败（最大 64 KiB）");
        }
    }

    private EditText field(LinearLayout root, String label, String hint, String value) {
        return field(root, label, hint, value, 0f);
    }

    private EditText field(LinearLayout root, String label, String hint, String value, float weight) {
        LinearLayout wrapper = new LinearLayout(this);
        wrapper.setOrientation(LinearLayout.VERTICAL);
        if (weight > 0) {
            root.addView(wrapper, new LinearLayout.LayoutParams(0,
                    LinearLayout.LayoutParams.WRAP_CONTENT, weight));
        } else {
            root.addView(wrapper, new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        }
        TextView labelView = new TextView(this);
        labelView.setText(label);
        labelView.setTextColor(Color.parseColor(UiTheme.C_DIM));
        labelView.setTextSize(11.5f);
        labelView.setPadding(0, UiTheme.dp(this, 8), 0, UiTheme.dp(this, 4));
        wrapper.addView(labelView);
        EditText edit = new EditText(this);
        edit.setHint(hint);
        edit.setText(value);
        edit.setSingleLine(true);
        styleEdit(edit);
        edit.setBackground(UiTheme.roundRect(this, UiTheme.C_SURFACE, UiTheme.C_BORDER, 1, 8));
        edit.setPadding(UiTheme.dp(this, 10), 0, UiTheme.dp(this, 10), 0);
        wrapper.addView(edit, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, UiTheme.dp(this, 44)));
        return edit;
    }

    private TextView button(String text, boolean primary) {
        TextView view = new TextView(this);
        view.setText(text);
        view.setTextColor(primary ? Color.WHITE : Color.parseColor(UiTheme.C_TEXT));
        view.setTextSize(12.5f);
        view.setTypeface(Typeface.DEFAULT_BOLD);
        view.setGravity(Gravity.CENTER);
        view.setPadding(UiTheme.dp(this, 10), UiTheme.dp(this, 8),
                UiTheme.dp(this, 10), UiTheme.dp(this, 8));
        view.setBackground(primary
                ? UiTheme.roundRect(this, UiTheme.C_BLUE, null, 0, 8)
                : UiTheme.roundRect(this, UiTheme.C_SURFACE_ALT, UiTheme.C_BORDER, 1, 8));
        view.setClickable(true);
        view.setFocusable(true);
        return view;
    }

    private TextView badge(String text, String color) {
        TextView view = new TextView(this);
        view.setText(text);
        view.setTextColor(Color.parseColor(color));
        view.setTextSize(9.5f);
        view.setTypeface(Typeface.DEFAULT_BOLD);
        view.setBackground(UiTheme.roundRect(this, UiTheme.C_BLUE_BG, null, 0, 5));
        view.setPadding(UiTheme.dp(this, 6), UiTheme.dp(this, 2),
                UiTheme.dp(this, 6), UiTheme.dp(this, 2));
        return view;
    }

    private void styleEdit(EditText edit) {
        edit.setTextColor(Color.parseColor(UiTheme.C_TEXT));
        edit.setHintTextColor(Color.parseColor(UiTheme.C_DIM));
        edit.setTextSize(13f);
    }

    private void showMessage(String text, boolean error) {
        message.setVisibility(View.VISIBLE);
        message.setText(text);
        message.setTextColor(Color.parseColor(error ? UiTheme.C_RED : UiTheme.C_GREEN));
        message.setBackground(UiTheme.roundRect(this,
                error ? UiTheme.C_RED_BG : UiTheme.C_GREEN_BG,
                error ? UiTheme.C_RED : UiTheme.C_GREEN, 1, 8));
    }

    private static String message(Throwable failure) {
        if (failure == null) return "连接失败";
        return failure.getMessage() == null ? failure.toString() : failure.getMessage();
    }

    private void toast(String text) {
        Toast.makeText(this, text, Toast.LENGTH_SHORT).show();
    }

    @Override
    protected void onDestroy() {
        worker.shutdownNow();
        super.onDestroy();
    }
}
