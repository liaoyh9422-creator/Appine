package com.appine;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.provider.Settings;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import com.appine.storage.StorageMountBinding;
import com.appine.storage.StorageMountStore;
import com.appine.ui.UiTheme;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Storage mounts & shared storage, matching TaiXu: system presets (Download, Documents,
 * full /sdcard) and custom PRoot bindings. Mounts are injected when a session starts.
 */
public class StorageMountActivity extends Activity {
    private StorageMountStore store;

    private Switch mountDownload;
    private Switch mountDocuments;
    private Switch mountShared;
    private TextView sharedHint;
    private TextView permissionStatus;
    private TextView permissionButton;
    private LinearLayout customList;
    private TextView customEmpty;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        UiTheme.setupImmersiveStatusBar(this);
        setContentView(R.layout.activity_storage_mount);
        store = StorageMountStore.get(this);

        findViewById(R.id.btn_storage_back).setOnClickListener(v -> finish());
        mountDownload = findViewById(R.id.switch_mount_download);
        mountDocuments = findViewById(R.id.switch_mount_documents);
        mountShared = findViewById(R.id.switch_mount_shared);
        sharedHint = findViewById(R.id.tv_shared_hint);
        permissionStatus = findViewById(R.id.tv_storage_permission);
        permissionButton = findViewById(R.id.btn_storage_permission);
        customList = findViewById(R.id.ll_custom_mounts);
        customEmpty = findViewById(R.id.tv_custom_empty);

        styleButton(permissionButton);
        TextView add = findViewById(R.id.btn_add_mount);
        styleButton(add);
        add.setOnClickListener(v -> showAddDialog());

        mountDownload.setOnCheckedChangeListener((buttonView, checked) -> {
            store.setDownloadEnabled(checked);
            saved();
        });
        mountDocuments.setOnCheckedChangeListener((buttonView, checked) -> {
            store.setDocumentsEnabled(checked);
            saved();
        });
        mountShared.setOnCheckedChangeListener((buttonView, checked) -> {
            store.setSharedStorageEnabled(checked);
            saved();
        });
        permissionButton.setOnClickListener(v -> requestAllFilesAccess());
        render();
    }

    @Override
    protected void onResume() {
        super.onResume();
        render();
    }

    private void render() {
        mountDownload.setOnCheckedChangeListener(null);
        mountDownload.setChecked(store.isDownloadEnabled());
        mountDocuments.setOnCheckedChangeListener(null);
        mountDocuments.setChecked(store.isDocumentsEnabled());
        mountShared.setOnCheckedChangeListener(null);
        mountShared.setChecked(store.isSharedStorageEnabled());
        attachSwitchListeners();

        sharedHint.setVisibility(store.isSharedStorageEnabled() ? View.VISIBLE : View.GONE);
        renderPermission();
        renderCustom();
    }

    private void attachSwitchListeners() {
        mountDownload.setOnCheckedChangeListener((buttonView, checked) -> {
            store.setDownloadEnabled(checked);
            saved();
        });
        mountDocuments.setOnCheckedChangeListener((buttonView, checked) -> {
            store.setDocumentsEnabled(checked);
            saved();
        });
        mountShared.setOnCheckedChangeListener((buttonView, checked) -> {
            store.setSharedStorageEnabled(checked);
            saved();
            sharedHint.setVisibility(checked ? View.VISIBLE : View.GONE);
        });
    }

    private void renderPermission() {
        boolean granted;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            granted = Environment.isExternalStorageManager();
        } else {
            granted = checkSelfPermission(Manifest.permission.READ_EXTERNAL_STORAGE)
                    == PackageManager.PERMISSION_GRANTED;
        }
        if (granted) {
            permissionStatus.setText("已授予，Linux 里可以读写共享存储。");
            permissionStatus.setTextColor(Color.parseColor(UiTheme.C_GREEN));
            permissionButton.setVisibility(View.GONE);
        } else {
            permissionStatus.setText("未授予。没有它，部分目录可能只能看到文件名，不能读写。");
            permissionStatus.setTextColor(Color.parseColor(UiTheme.C_YELLOW));
            permissionButton.setVisibility(View.VISIBLE);
        }
    }

    private void renderCustom() {
        List<StorageMountBinding> bindings = store.customBindings();
        customList.removeAllViews();
        if (bindings.isEmpty()) {
            customEmpty.setVisibility(View.VISIBLE);
            return;
        }
        customEmpty.setVisibility(View.GONE);
        for (StorageMountBinding binding : bindings) {
            customList.addView(customRow(binding));
        }
    }

    private View customRow(StorageMountBinding binding) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.HORIZONTAL);
        card.setGravity(Gravity.CENTER_VERTICAL);
        card.setBackground(UiTheme.roundRect(this, UiTheme.C_SURFACE, UiTheme.C_BORDER, 1, 14));
        card.setPadding(UiTheme.dp(this, 16), UiTheme.dp(this, 14),
                UiTheme.dp(this, 16), UiTheme.dp(this, 14));

        LinearLayout texts = new LinearLayout(this);
        texts.setOrientation(LinearLayout.VERTICAL);
        TextView name = new TextView(this);
        name.setText(binding.name);
        name.setTextColor(Color.parseColor(UiTheme.C_TEXT));
        name.setTextSize(13.5f);
        name.setTypeface(Typeface.DEFAULT_BOLD);
        texts.addView(name);

        TextView path = new TextView(this);
        path.setText(binding.hostPath + "\n→ " + binding.guestPath);
        path.setTextColor(Color.parseColor(UiTheme.C_BLUE));
        path.setTextSize(11f);
        path.setTypeface(Typeface.MONOSPACE);
        path.setPadding(0, UiTheme.dp(this, 3), 0, 0);
        texts.addView(path);

        String error = StorageMountBinding.validationError(binding);
        if (error != null) {
            TextView errorView = new TextView(this);
            errorView.setText("无效挂载：" + error + "（删除后重新添加）");
            errorView.setTextColor(Color.parseColor(UiTheme.C_RED));
            errorView.setTextSize(11f);
            errorView.setPadding(0, UiTheme.dp(this, 3), 0, 0);
            texts.addView(errorView);
        }

        LinearLayout.LayoutParams textParams = new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        card.addView(texts, textParams);

        Switch toggle = new Switch(this);
        toggle.setChecked(binding.enabled);
        toggle.setOnCheckedChangeListener((buttonView, checked) -> {
            store.setCustomEnabled(binding.id, checked);
            saved();
        });
        card.addView(toggle);

        ImageView delete = new ImageView(this);
        delete.setImageResource(R.drawable.ic_delete);
        delete.setColorFilter(Color.parseColor(UiTheme.C_RED));
        delete.setPadding(UiTheme.dp(this, 10), UiTheme.dp(this, 8),
                UiTheme.dp(this, 0), UiTheme.dp(this, 8));
        delete.setClickable(true);
        delete.setOnClickListener(v -> confirmDelete(binding));
        card.addView(delete, new LinearLayout.LayoutParams(
                UiTheme.dp(this, 40), UiTheme.dp(this, 40)));

        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        params.bottomMargin = UiTheme.dp(this, 6);
        card.setLayoutParams(params);
        return card;
    }

    private void confirmDelete(StorageMountBinding binding) {
        new AlertDialog.Builder(this)
                .setTitle("删除挂载点")
                .setMessage("确定要删除挂载点「" + binding.name + "」吗？删除后新建的终端 / 构建任务将不再映射该目录。")
                .setPositiveButton("确认删除", (dialog, which) -> {
                    store.removeCustom(binding.id);
                    renderCustom();
                    saved();
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void showAddDialog() {
        final Set<String> existingGuests = new HashSet<>();
        for (StorageMountBinding binding : store.customBindings()) {
            existingGuests.add(binding.guestPath);
        }

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(UiTheme.dp(this, 20), UiTheme.dp(this, 8),
                UiTheme.dp(this, 20), UiTheme.dp(this, 4));

        EditText name = addField(root, "挂载点名称", "例如：相册照片、项目源码", "");
        TextView nameError = addError(root);
        EditText host = addField(root, "宿主路径 (Android)", "/storage/emulated/0/...",
                "/storage/emulated/0/");
        TextView hostError = addError(root);
        EditText guest = addField(root, "容器挂载路径 (Linux)", "/mnt/my_folder", "/mnt/");
        TextView guestError = addError(root);

        ScrollView scroll = new ScrollView(this);
        scroll.addView(root);
        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle("新增存储挂载点")
                .setView(scroll)
                .setPositiveButton("添加挂载", null)
                .setNegativeButton("取消", null)
                .create();

        final Runnable validate = () -> {
            String nameValue = name.getText().toString().trim();
            String hostValue = host.getText().toString().trim();
            String guestValue = guest.getText().toString().trim();
            String guestWithSlash = guestValue.startsWith("/") ? guestValue : "/" + guestValue;

            String nameMsg = nameValue.isEmpty() ? "请输入挂载点名称" : null;
            String hostMsg = null;
            if (hostValue.indexOf(':') >= 0) hostMsg = "宿主路径不能包含冒号等非法字符";
            else if (!StorageMountBinding.isHostPathAllowed(hostValue)) {
                hostMsg = "宿主路径必须位于 " + StorageMountBinding.SHARED_STORAGE_ROOT + " 内";
            }
            String guestMsg = null;
            if (!guestValue.startsWith("/")) guestMsg = "路径必须以 / 开头";
            else if (StorageMountBinding.normalizeGuestPath(guestValue) == null) {
                guestMsg = "容器路径不允许包含 ..";
            } else if (guestValue.indexOf(':') >= 0) {
                guestMsg = "容器路径不能包含冒号等非法字符";
            } else if (!StorageMountBinding.isGuestPathAllowed(guestValue)) {
                guestMsg = "容器路径必须位于 /mnt 或 /sdcard 内";
            } else if (existingGuests.contains(guestWithSlash)) {
                guestMsg = "该容器路径已被其他挂载点使用";
            }

            setNameError(nameError, nameMsg);
            setNameError(hostError, hostMsg);
            setNameError(guestError, guestMsg);
            if (dialog.isShowing()) {
                dialog.getButton(AlertDialog.BUTTON_POSITIVE).setEnabled(
                        nameMsg == null && hostMsg == null && guestMsg == null);
            }
        };

        TextWatcher watcher = new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {}
            @Override public void afterTextChanged(Editable s) { validate.run(); }
        };
        name.addTextChangedListener(watcher);
        host.addTextChangedListener(watcher);
        guest.addTextChangedListener(watcher);

        dialog.setOnShowListener(d -> {
            validate.run();
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
                String error = store.addCustom(name.getText().toString(),
                        host.getText().toString(), guest.getText().toString());
                if (error != null) {
                    setNameError(guestError, error);
                    return;
                }
                dialog.dismiss();
                renderCustom();
                saved();
            });
        });
        dialog.show();
    }

    private EditText addField(LinearLayout root, String label, String hint, String value) {
        TextView labelView = new TextView(this);
        labelView.setText(label);
        labelView.setTextColor(Color.parseColor(UiTheme.C_DIM));
        labelView.setTextSize(11.5f);
        labelView.setPadding(0, UiTheme.dp(this, 8), 0, UiTheme.dp(this, 4));
        root.addView(labelView);

        EditText edit = new EditText(this);
        edit.setHint(hint);
        edit.setText(value);
        edit.setSingleLine(true);
        edit.setTextColor(Color.parseColor(UiTheme.C_TEXT));
        edit.setHintTextColor(Color.parseColor(UiTheme.C_DIM));
        edit.setTextSize(13f);
        edit.setBackground(UiTheme.roundRect(this, UiTheme.C_SURFACE,
                UiTheme.C_BORDER, 1, 8));
        edit.setPadding(UiTheme.dp(this, 10), 0, UiTheme.dp(this, 10), 0);
        root.addView(edit, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, UiTheme.dp(this, 44)));
        return edit;
    }

    private TextView addError(LinearLayout root) {
        TextView error = new TextView(this);
        error.setTextColor(Color.parseColor(UiTheme.C_RED));
        error.setTextSize(11f);
        error.setVisibility(View.GONE);
        error.setPadding(0, UiTheme.dp(this, 2), 0, 0);
        root.addView(error);
        return error;
    }

    private void setNameError(TextView view, String message) {
        if (message == null) {
            view.setVisibility(View.GONE);
        } else {
            view.setText(message);
            view.setVisibility(View.VISIBLE);
        }
    }

    private void requestAllFilesAccess() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            Intent intent = new Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                    Uri.parse("package:" + getPackageName()));
            try {
                startActivity(intent);
                return;
            } catch (Throwable ignored) {
                try {
                    startActivity(new Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION));
                    return;
                } catch (Throwable ignored2) {
                }
            }
        }
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
            requestPermissions(new String[]{
                    Manifest.permission.READ_EXTERNAL_STORAGE,
                    Manifest.permission.WRITE_EXTERNAL_STORAGE}, 100);
        }
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        renderPermission();
    }

    private void saved() {
        toast("已保存，新建终端后生效");
    }

    private void styleButton(TextView view) {
        view.setTextColor(Color.parseColor(UiTheme.C_TEXT));
        view.setGravity(Gravity.CENTER);
        view.setClickable(true);
        view.setFocusable(true);
    }

    private void toast(String text) {
        Toast.makeText(this, text, Toast.LENGTH_SHORT).show();
    }
}
