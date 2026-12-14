package com.appine.sidebar.panels;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.graphics.Color;
import android.graphics.Typeface;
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

import com.appine.opencode.OpenCodeProfile;
import com.appine.opencode.OpenCodeStore;
import com.appine.sidebar.Host;
import com.appine.sidebar.RightSidebar;
import com.appine.ui.UiTheme;

import java.util.ArrayList;
import java.util.List;

/** Lists generated OpenCode provider configs and supports edit, enable/disable, activate and delete. */
public final class OpenCodeConfigsPanel implements RightSidebar.Panel {

    private final Activity activity;
    private final Context context;
    private final OpenCodeStore store;
    private final Handler main = new Handler(Looper.getMainLooper());

    private LinearLayout list;
    private TextView empty;
    private TextView refreshButton;
    private boolean busy;
    private boolean visible;

    public OpenCodeConfigsPanel(Activity activity, Host host) {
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
        title.setText("配置管理");
        title.setTextColor(Color.parseColor(UiTheme.C_TEXT));
        title.setTextSize(17f);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        root.addView(title);

        TextView hint = new TextView(activity);
        hint.setText("编辑、启用/停用、设为生效或删除已生成的配置");
        hint.setTextColor(Color.parseColor(UiTheme.C_DIM));
        hint.setTextSize(11f);
        hint.setPadding(0, dp(2), 0, dp(4));
        root.addView(hint);

        refreshButton = UiTheme.createButton(context, "刷新",
                UiTheme.C_TEXT, UiTheme.C_SURFACE_ALT, UiTheme.C_BORDER, 8);
        refreshButton.setOnClickListener(v -> refresh());
        LinearLayout.LayoutParams refreshParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(36));
        refreshParams.topMargin = dp(6);
        root.addView(refreshButton, refreshParams);

        empty = new TextView(activity);
        empty.setText("还没有已生成的配置");
        empty.setTextColor(Color.parseColor(UiTheme.C_DIM));
        empty.setTextSize(11f);
        empty.setPadding(0, dp(12), 0, 0);
        root.addView(empty);

        list = new LinearLayout(activity);
        list.setOrientation(LinearLayout.VERTICAL);
        root.addView(list, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        return scroll;
    }

    @Override
    public void onShow() {
        visible = true;
        refresh();
    }

    @Override
    public void onHide() {
        visible = false;
    }

    private void refresh() {
        if (busy) return;
        busy = true;
        refreshButton.setEnabled(false);
        refreshButton.setAlpha(0.5f);
        new Thread(() -> {
            List<OpenCodeProfile> profiles;
            String error = "";
            try {
                profiles = store.listProfiles();
            } catch (Throwable failure) {
                profiles = new ArrayList<>();
                error = failure.getMessage() == null ? failure.toString() : failure.getMessage();
            }
            final List<OpenCodeProfile> items = profiles;
            final String problem = error;
            main.post(() -> {
                busy = false;
                refreshButton.setEnabled(true);
                refreshButton.setAlpha(1f);
                if (!visible) return;
                render(items, problem);
            });
        }, "opencode-configs").start();
    }

    private void render(List<OpenCodeProfile> profiles, String error) {
        list.removeAllViews();
        if (!error.isEmpty()) {
            empty.setText("读取配置失败：" + error);
            empty.setVisibility(View.VISIBLE);
            return;
        }
        if (profiles.isEmpty()) empty.setText("还没有已生成的配置");
        empty.setVisibility(profiles.isEmpty() ? View.VISIBLE : View.GONE);
        for (OpenCodeProfile profile : profiles) {
            list.addView(card(profile));
        }
    }

    private View card(OpenCodeProfile profile) {
        LinearLayout card = new LinearLayout(activity);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(12), dp(10), dp(12), dp(10));
        card.setBackground(UiTheme.roundRect(context,
                UiTheme.C_SURFACE_ALT, UiTheme.C_BORDER, 1, 10));
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        params.topMargin = dp(8);
        card.setLayoutParams(params);

        LinearLayout head = new LinearLayout(activity);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        TextView name = new TextView(activity);
        name.setText(profile.name);
        name.setTextColor(Color.parseColor(UiTheme.C_TEXT));
        name.setTextSize(13f);
        name.setTypeface(Typeface.DEFAULT_BOLD);
        head.addView(name, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView status = new TextView(activity);
        status.setText(profile.active ? "生效中" : (profile.enabled ? "已启用" : "已停用"));
        status.setTextColor(Color.parseColor(profile.active ? UiTheme.C_GREEN
                : (profile.enabled ? UiTheme.C_BLUE : UiTheme.C_RED)));
        status.setTextSize(9.5f);
        status.setPadding(dp(6), dp(1), dp(6), dp(1));
        status.setBackground(UiTheme.roundRect(context,
                UiTheme.C_SURFACE, UiTheme.C_BORDER, 1, 6));
        head.addView(status);
        card.addView(head);

        TextView id = new TextView(activity);
        id.setText(profile.id);
        id.setTextColor(Color.parseColor(UiTheme.C_DIM));
        id.setTextSize(10f);
        id.setTypeface(Typeface.MONOSPACE);
        id.setPadding(0, dp(3), 0, 0);
        card.addView(id);

        TextView url = new TextView(activity);
        url.setText(profile.baseUrl);
        url.setTextColor(Color.parseColor(UiTheme.C_DIM));
        url.setTextSize(10.5f);
        url.setTypeface(Typeface.MONOSPACE);
        url.setMaxLines(1);
        card.addView(url);

        TextView models = new TextView(activity);
        models.setText("模型：" + android.text.TextUtils.join(", ", profile.models));
        models.setTextColor(Color.parseColor(UiTheme.C_DIM));
        models.setTextSize(10.5f);
        models.setPadding(0, dp(2), 0, 0);
        card.addView(models);

        TextView thinking = new TextView(activity);
        thinking.setText("思考等级：" + profile.reasoningEffort);
        thinking.setTextColor(Color.parseColor(UiTheme.C_DIM));
        thinking.setTextSize(10.5f);
        card.addView(thinking);

        if (!profile.keyPresent) {
            TextView key = new TextView(activity);
            key.setText("Key：未保存");
            key.setTextColor(Color.parseColor(UiTheme.C_YELLOW));
            key.setTextSize(10f);
            card.addView(key);
        }

        LinearLayout actions = new LinearLayout(activity);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        actions.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams actionParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        actionParams.topMargin = dp(8);
        card.addView(actions, actionParams);

        addAction(actions, "编辑", UiTheme.C_TEXT, 1.2f, v -> edit(profile));
        addAction(actions, profile.enabled ? "停用" : "启用",
                profile.enabled ? UiTheme.C_YELLOW : UiTheme.C_GREEN, 1f,
                v -> toggle(profile));
        if (!profile.active) {
            addAction(actions, "设为生效", UiTheme.C_BLUE, 1.2f, v -> activate(profile));
        }
        addAction(actions, "删除", UiTheme.C_RED, 0.9f, v -> confirmDelete(profile));
        return card;
    }

    private void addAction(LinearLayout row, String text, String color, float weight,
                           View.OnClickListener listener) {
        TextView button = UiTheme.createButton(context, text, color,
                UiTheme.C_SURFACE, UiTheme.C_BORDER, 7);
        button.setTextSize(10.5f);
        button.setOnClickListener(listener);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(0, dp(34), weight);
        params.setMargins(dp(2), 0, dp(2), 0);
        row.addView(button, params);
    }

    private void toggle(OpenCodeProfile profile) {
        try {
            store.setEnabled(profile.id, !profile.enabled);
            refresh();
        } catch (Throwable failure) {
            toast("操作失败：" + message(failure));
        }
    }

    private void activate(OpenCodeProfile profile) {
        if (profile.models.isEmpty()) {
            toast("该配置没有模型");
            return;
        }
        if (profile.models.size() == 1) {
            setActive(profile.id, profile.models.get(0));
            return;
        }
        String[] items = profile.models.toArray(new String[0]);
        new AlertDialog.Builder(activity)
                .setTitle("选择生效模型")
                .setItems(items, (dialog, which) -> setActive(profile.id, items[which]))
                .setNegativeButton("取消", null)
                .show();
    }

    private void setActive(String id, String model) {
        try {
            store.setActive(id, model);
            refresh();
        } catch (Throwable failure) {
            toast("设置失败：" + message(failure));
        }
    }

    private void confirmDelete(OpenCodeProfile profile) {
        new AlertDialog.Builder(activity)
                .setTitle("删除配置")
                .setMessage(profile.name + "\n" + profile.id
                        + "\n\n会同时删除对应的 Key 文件。")
                .setPositiveButton("删除", (dialog, which) -> {
                    try {
                        store.deleteProfile(profile.id);
                        refresh();
                    } catch (Throwable failure) {
                        toast("删除失败：" + message(failure));
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void edit(OpenCodeProfile profile) {
        LinearLayout content = new LinearLayout(activity);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(dp(16), dp(4), dp(16), 0);

        EditText name = dialogInput("配置名称", profile.name, InputType.TYPE_CLASS_TEXT);
        content.addView(name);
        EditText url = dialogInput("Base URL", profile.baseUrl,
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        content.addView(url);
        EditText key = dialogInput(profile.keyPresent ? "留空保持原 API Key" : "API Key",
                "", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        content.addView(key);

        TextView modelsLabel = label("模型 ID（每行一个）");
        content.addView(modelsLabel);
        EditText models = new EditText(activity);
        models.setText(android.text.TextUtils.join("\n", profile.models));
        models.setTextSize(12f);
        models.setTextColor(Color.parseColor(UiTheme.C_TEXT));
        models.setHintTextColor(Color.parseColor(UiTheme.C_DIM));
        models.setGravity(Gravity.TOP | Gravity.START);
        models.setMinLines(2);
        models.setMaxLines(5);
        models.setPadding(dp(10), dp(8), dp(10), dp(8));
        models.setBackground(UiTheme.roundRect(context,
                UiTheme.C_SURFACE_ALT, UiTheme.C_BORDER, 1, 8));
        content.addView(models, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        EditText reasoning = dialogInput("思考等级", profile.reasoningEffort,
                InputType.TYPE_CLASS_TEXT);
        content.addView(reasoning);

        LinearLayout limits = new LinearLayout(activity);
        limits.setOrientation(LinearLayout.HORIZONTAL);
        limits.setPadding(0, dp(8), 0, 0);
        EditText contextLimit = dialogInput("上下文", String.valueOf(profile.contextLimit),
                InputType.TYPE_CLASS_NUMBER);
        EditText outputLimit = dialogInput("输出", String.valueOf(profile.outputLimit),
                InputType.TYPE_CLASS_NUMBER);
        limits.addView(contextLimit, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        LinearLayout.LayoutParams gap = new LinearLayout.LayoutParams(dp(8),
                ViewGroup.LayoutParams.WRAP_CONTENT);
        limits.addView(new View(activity), gap);
        limits.addView(outputLimit, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        content.addView(limits);

        AlertDialog dialog = new AlertDialog.Builder(activity)
                .setTitle("编辑 " + profile.name)
                .setView(content)
                .setPositiveButton("保存", null)
                .setNegativeButton("取消", null)
                .create();
        dialog.setOnShowListener(d -> dialog.getButton(AlertDialog.BUTTON_POSITIVE)
                .setOnClickListener(v -> {
                    String nameText = name.getText().toString().trim();
                    String urlText = normalize(url.getText().toString());
                    String keyText = key.getText().toString().trim();
                    String reasoningText = reasoning.getText().toString().trim();
                    if (reasoningText.isEmpty()) reasoningText = "high";
                    List<String> modelList = splitModels(models.getText().toString());
                    if (nameText.isEmpty()) {
                        toast("配置名称不能为空");
                        return;
                    }
                    if (urlText.isEmpty() || (!urlText.startsWith("http://")
                            && !urlText.startsWith("https://"))) {
                        toast("Base URL 需要 http:// 或 https://");
                        return;
                    }
                    if (modelList.isEmpty()) {
                        toast("至少填写一个模型 ID");
                        return;
                    }
                    if (!profile.keyPresent && keyText.isEmpty()) {
                        toast("该配置还没有 Key，请填写");
                        return;
                    }
                    OpenCodeProfile updated = new OpenCodeProfile(profile.id);
                    updated.name = nameText;
                    updated.baseUrl = urlText;
                    updated.models.addAll(modelList);
                    for (String model : modelList) {
                        Boolean enabled = profile.modelEnabled.get(model);
                        updated.modelEnabled.put(model, enabled == null || enabled);
                    }
                    updated.active = profile.active;
                    updated.activeModel = profile.activeModel;
                    if (updated.activeModel == null || !modelList.contains(updated.activeModel)) {
                        updated.activeModel = modelList.get(0);
                    }
                    updated.reasoningEffort = reasoningText;
                    updated.contextLimit = limit(contextLimit, profile.contextLimit);
                    updated.outputLimit = limit(outputLimit, profile.outputLimit);
                    try {
                        store.saveProfile(updated, keyText, !keyText.isEmpty());
                        refresh();
                        dialog.dismiss();
                    } catch (Throwable failure) {
                        toast("保存失败：" + message(failure));
                    }
                }));
        dialog.show();
    }

    private TextView label(String text) {
        TextView view = new TextView(activity);
        view.setText(text);
        view.setTextColor(Color.parseColor(UiTheme.C_DIM));
        view.setTextSize(10f);
        view.setPadding(0, dp(8), 0, dp(3));
        return view;
    }

    private EditText dialogInput(String hint, String value, int inputType) {
        EditText view = new EditText(activity);
        view.setHint(hint);
        view.setText(value == null ? "" : value);
        view.setInputType(inputType);
        view.setSingleLine(true);
        view.setTextSize(12f);
        view.setTextColor(Color.parseColor(UiTheme.C_TEXT));
        view.setHintTextColor(Color.parseColor(UiTheme.C_DIM));
        view.setPadding(dp(10), dp(8), dp(10), dp(8));
        view.setBackground(UiTheme.roundRect(context,
                UiTheme.C_SURFACE_ALT, UiTheme.C_BORDER, 1, 8));
        view.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        return view;
    }

    private static List<String> splitModels(String value) {
        List<String> result = new ArrayList<>();
        if (value == null) return result;
        for (String line : value.split("\\r?\\n")) {
            String model = line.trim();
            if (!model.isEmpty() && !result.contains(model)) result.add(model);
        }
        return result;
    }

    private static int limit(EditText input, int fallback) {
        try {
            int value = Integer.parseInt(input.getText().toString().trim());
            return Math.max(1, Math.min(10_000_000, value));
        } catch (Throwable ignored) {
            return fallback;
        }
    }

    private static String normalize(String value) {
        String text = value == null ? "" : value.trim();
        while (text.endsWith("/")) text = text.substring(0, text.length() - 1);
        return text;
    }

    private void toast(String text) {
        Toast.makeText(activity, text, Toast.LENGTH_SHORT).show();
    }

    private static String message(Throwable failure) {
        if (failure == null) return "未知错误";
        String value = failure.getMessage();
        return value == null || value.isEmpty() ? failure.toString() : value;
    }

    private int dp(int value) {
        return UiTheme.dp(context, value);
    }
}
