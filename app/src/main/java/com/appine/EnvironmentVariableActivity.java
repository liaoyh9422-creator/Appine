package com.appine;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.graphics.Color;
import android.graphics.Typeface;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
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

import com.appine.environment.EnvironmentVariable;
import com.appine.environment.EnvironmentVariableStore;
import com.appine.ui.UiTheme;
import com.appine.ubuntu.UbuntuShell;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

/** User environment variables, stored in Ubuntu's /etc/profile.d like TaiXu. */
public class EnvironmentVariableActivity extends Activity {
    private static final Pattern KEY = Pattern.compile("^[A-Za-z_][A-Za-z0-9_]*$");

    private EnvironmentVariableStore store;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final java.util.concurrent.ExecutorService worker =
            java.util.concurrent.Executors.newSingleThreadExecutor();

    private TextView info;
    private TextView error;
    private TextView count;
    private TextView empty;
    private LinearLayout variables;
    private TextView effectiveCount;
    private TextView effectiveLoading;
    private LinearLayout effective;

    private boolean loading;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        UiTheme.setupImmersiveStatusBar(this);
        setContentView(R.layout.activity_environment_variables);
        store = EnvironmentVariableStore.get(this);

        findViewById(R.id.btn_env_back).setOnClickListener(v -> finish());
        ImageView refresh = findViewById(R.id.btn_env_refresh);
        ImageView add = findViewById(R.id.btn_env_add);
        refresh.setColorFilter(Color.parseColor(UiTheme.C_TEXT));
        add.setColorFilter(Color.parseColor(UiTheme.C_TEXT));
        refresh.setOnClickListener(v -> loadAll());
        add.setOnClickListener(v -> edit(null));

        info = findViewById(R.id.tv_env_info);
        error = findViewById(R.id.tv_env_error);
        count = findViewById(R.id.tv_env_count);
        empty = findViewById(R.id.tv_env_empty);
        variables = findViewById(R.id.ll_env_vars);
        effectiveCount = findViewById(R.id.tv_effective_count);
        effectiveLoading = findViewById(R.id.tv_effective_loading);
        effective = findViewById(R.id.ll_env_effective);
        info.setText("用户变量保存在 Ubuntu 的 /etc/profile.d/zz-appine-user-env.sh，"
                + "并在下一次命令或终端会话启动时生效。值以受限文件权限保存。");

        loadAll();
    }

    private void loadAll() {
        if (loading) return;
        loading = true;
        error.setVisibility(View.GONE);
        effectiveLoading.setVisibility(View.VISIBLE);
        effective.removeAllViews();
        worker.execute(() -> {
            final List<EnvironmentVariable> entries;
            final List<Map.Entry<String, String>> envValues;
            final String problem;
            if (!store.hasRootfs()) {
                entries = new ArrayList<>();
                envValues = new ArrayList<>();
                problem = "Ubuntu 还没有安装，无法读写环境变量。";
            } else {
                entries = store.list();
                problem = null;
                UbuntuShell.Result result = UbuntuShell.exec(
                        EnvironmentVariableActivity.this, "env", 30, false, null);
                envValues = result.exitCode == 0
                        ? parseEnv(result.output) : new ArrayList<>();
            }
            main.post(() -> {
                loading = false;
                effectiveLoading.setVisibility(View.GONE);
                count.setText(String.valueOf(entries.size()));
                effectiveCount.setText(String.valueOf(envValues.size()));
                if (problem != null) {
                    error.setText(problem);
                    error.setVisibility(View.VISIBLE);
                }
                renderVariables(entries);
                renderEffective(envValues);
            });
        });
    }

    private void renderVariables(List<EnvironmentVariable> entries) {
        variables.removeAllViews();
        empty.setVisibility(entries.isEmpty() ? View.VISIBLE : View.GONE);
        for (EnvironmentVariable variable : entries) {
            variables.addView(variableRow(variable));
        }
    }

    private View variableRow(EnvironmentVariable variable) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.HORIZONTAL);
        card.setGravity(Gravity.CENTER_VERTICAL);
        card.setBackground(UiTheme.roundRect(this, UiTheme.C_SURFACE, UiTheme.C_BORDER, 1, 14));
        card.setPadding(UiTheme.dp(this, 16), UiTheme.dp(this, 14),
                UiTheme.dp(this, 14), UiTheme.dp(this, 14));
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        params.bottomMargin = UiTheme.dp(this, 6);
        card.setLayoutParams(params);

        LinearLayout texts = new LinearLayout(this);
        texts.setOrientation(LinearLayout.VERTICAL);
        TextView key = new TextView(this);
        key.setText(variable.key);
        key.setTextColor(Color.parseColor(UiTheme.C_TEXT));
        key.setTextSize(13.5f);
        key.setTypeface(Typeface.MONOSPACE);
        texts.addView(key);

        if (variable.note != null && !variable.note.isEmpty()) {
            TextView note = new TextView(this);
            note.setText(variable.note);
            note.setTextColor(Color.parseColor(UiTheme.C_DIM));
            note.setTextSize(11.5f);
            note.setPadding(0, UiTheme.dp(this, 2), 0, 0);
            texts.addView(note);
        }

        TextView value = new TextView(this);
        value.setText(variable.value.isEmpty() ? "（空值）" : variable.value);
        value.setTextColor(Color.parseColor(UiTheme.C_DIM));
        value.setTextSize(11.5f);
        value.setTypeface(Typeface.MONOSPACE);
        value.setMaxLines(2);
        value.setPadding(0, UiTheme.dp(this, 3), 0, 0);
        texts.addView(value);

        card.addView(texts, new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        ImageView edit = new ImageView(this);
        edit.setImageResource(R.drawable.ic_edit);
        edit.setColorFilter(Color.parseColor(UiTheme.C_TEXT));
        edit.setPadding(UiTheme.dp(this, 8), UiTheme.dp(this, 8),
                UiTheme.dp(this, 8), UiTheme.dp(this, 8));
        edit.setClickable(true);
        edit.setOnClickListener(v -> edit(variable));
        card.addView(edit, new LinearLayout.LayoutParams(
                UiTheme.dp(this, 36), UiTheme.dp(this, 36)));

        ImageView delete = new ImageView(this);
        delete.setImageResource(R.drawable.ic_delete);
        delete.setColorFilter(Color.parseColor(UiTheme.C_RED));
        delete.setPadding(UiTheme.dp(this, 8), UiTheme.dp(this, 8),
                UiTheme.dp(this, 0), UiTheme.dp(this, 8));
        delete.setClickable(true);
        delete.setOnClickListener(v -> confirmDelete(variable));
        card.addView(delete, new LinearLayout.LayoutParams(
                UiTheme.dp(this, 36), UiTheme.dp(this, 36)));
        return card;
    }

    private void renderEffective(List<Map.Entry<String, String>> values) {
        effective.removeAllViews();
        if (values.isEmpty()) {
            TextView emptyView = new TextView(this);
            emptyView.setText("暂无可读取的运行时环境");
            emptyView.setTextColor(Color.parseColor(UiTheme.C_DIM));
            emptyView.setTextSize(12f);
            emptyView.setBackground(UiTheme.roundRect(this, UiTheme.C_SURFACE,
                    UiTheme.C_BORDER, 1, 14));
            emptyView.setPadding(UiTheme.dp(this, 16), UiTheme.dp(this, 16),
                    UiTheme.dp(this, 16), UiTheme.dp(this, 16));
            effective.addView(emptyView);
            return;
        }
        for (Map.Entry<String, String> entry : values) {
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.VERTICAL);
            row.setBackground(UiTheme.roundRect(this, UiTheme.C_SURFACE,
                    UiTheme.C_BORDER, 1, 14));
            row.setPadding(UiTheme.dp(this, 16), UiTheme.dp(this, 12),
                    UiTheme.dp(this, 16), UiTheme.dp(this, 12));
            LinearLayout.LayoutParams rowParams = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            rowParams.bottomMargin = UiTheme.dp(this, 6);
            row.setLayoutParams(rowParams);

            TextView key = new TextView(this);
            key.setText(entry.getKey());
            key.setTextColor(Color.parseColor(UiTheme.C_TEXT));
            key.setTextSize(12.5f);
            key.setTypeface(Typeface.MONOSPACE);
            row.addView(key);

            TextView value = new TextView(this);
            value.setText(entry.getValue().isEmpty() ? "（空值）" : entry.getValue());
            value.setTextColor(Color.parseColor(UiTheme.C_DIM));
            value.setTextSize(11.5f);
            value.setTypeface(Typeface.MONOSPACE);
            value.setMaxLines(2);
            value.setPadding(0, UiTheme.dp(this, 2), 0, 0);
            row.addView(value);
            effective.addView(row);
        }
    }

    private void edit(final EnvironmentVariable existing) {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(UiTheme.dp(this, 20), UiTheme.dp(this, 8),
                UiTheme.dp(this, 20), UiTheme.dp(this, 4));

        final EditText key = dialogField(root, "名称", "例如：JAVA_HOME",
                existing == null ? "" : existing.key);
        key.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS);
        final EditText value = dialogField(root, "值", "",
                existing == null ? "" : existing.value);
        final EditText note = dialogField(root, "备注（可选）", "",
                existing == null ? "" : existing.note);
        final TextView errorView = new TextView(this);
        errorView.setTextColor(Color.parseColor(UiTheme.C_RED));
        errorView.setTextSize(11.5f);
        errorView.setVisibility(View.GONE);
        root.addView(errorView);

        ScrollView scroll = new ScrollView(this);
        scroll.addView(root);
        final AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle(existing == null ? "添加环境变量" : "编辑环境变量")
                .setView(scroll)
                .setPositiveButton("保存", null)
                .setNegativeButton("取消", null)
                .create();

        key.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {}

            @Override
            public void afterTextChanged(Editable s) {
                String upper = s.toString().toUpperCase(Locale.ROOT);
                if (!upper.equals(s.toString())) {
                    key.setText(upper);
                    key.setSelection(key.getText().length());
                }
                updateSave(dialog, key, value, existing);
            }
        });
        value.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {}
            @Override public void afterTextChanged(Editable s) { updateSave(dialog, key, value, existing); }
        });

        dialog.setOnShowListener(d -> {
            updateSave(dialog, key, value, existing);
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
                String keyValue = key.getText().toString();
                String valueValue = value.getText().toString();
                String noteValue = note.getText().toString();
                worker.execute(() -> {
                    String result = existing == null
                            ? store.add(keyValue, valueValue, noteValue)
                            : store.update(existing.id, keyValue, valueValue, noteValue);
                    main.post(() -> {
                        if (result != null) {
                            errorView.setText(result);
                            errorView.setVisibility(View.VISIBLE);
                        } else {
                            dialog.dismiss();
                            toast("已保存，新建命令或终端后生效");
                            loadAll();
                        }
                    });
                });
            });
        });
        dialog.show();
    }

    private EditText dialogField(LinearLayout root, String label, String hint, String value) {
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

    private void updateSave(AlertDialog dialog, EditText key, EditText value,
                            EnvironmentVariable existing) {
        if (!dialog.isShowing()) return;
        boolean enabled = !key.getText().toString().trim().isEmpty()
                && (existing != null || !value.getText().toString().isEmpty());
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setEnabled(enabled);
    }

    private void confirmDelete(final EnvironmentVariable variable) {
        new AlertDialog.Builder(this)
                .setTitle("删除环境变量")
                .setMessage("确定删除 " + variable.key + "？")
                .setPositiveButton("删除", (dialog, which) -> worker.execute(() -> {
                    String result = store.delete(variable.id);
                    main.post(() -> {
                        if (result != null) {
                            toast(result);
                        } else {
                            toast("已删除，新建命令或终端后生效");
                            loadAll();
                        }
                    });
                }))
                .setNegativeButton("取消", null)
                .show();
    }

    private static List<Map.Entry<String, String>> parseEnv(String output) {
        Map<String, String> map = new LinkedHashMap<>();
        for (String line : output.split("\n")) {
            int separator = line.indexOf('=');
            if (separator <= 0) continue;
            String key = line.substring(0, separator);
            if (!KEY.matcher(key).matches()) continue;
            map.put(key, line.substring(separator + 1));
        }
        List<Map.Entry<String, String>> values = new ArrayList<>(map.entrySet());
        Collections.sort(values, new Comparator<Map.Entry<String, String>>() {
            @Override
            public int compare(Map.Entry<String, String> a, Map.Entry<String, String> b) {
                return a.getKey().compareTo(b.getKey());
            }
        });
        return values;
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
