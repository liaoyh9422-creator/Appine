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

import com.appine.sidebar.Host;
import com.appine.sidebar.RightSidebar;
import com.appine.skills.SkillProfile;
import com.appine.skills.SkillStore;
import com.appine.skills.SkillTemplate;
import com.appine.ui.UiTheme;

import java.util.ArrayList;
import java.util.List;

/** Lists and edits OpenCode skills stored under ~/.config/opencode/skills. */
public final class SkillsPanel implements RightSidebar.Panel {

    private final Activity activity;
    private final Context context;
    private final SkillStore store;
    private final Handler main = new Handler(Looper.getMainLooper());

    private LinearLayout list;
    private LinearLayout builtinList;
    private TextView builtinTitle;
    private TextView builtinHint;
    private TextView empty;
    private TextView refreshButton;
    private TextView addButton;
    private boolean busy;
    private boolean visible;

    public SkillsPanel(Activity activity, Host host) {
        this.activity = activity;
        this.context = activity.getApplicationContext();
        this.store = new SkillStore(context);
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
        title.setText("技能管理");
        title.setTextColor(Color.parseColor(UiTheme.C_TEXT));
        title.setTextSize(17f);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        root.addView(title);

        TextView hint = new TextView(activity);
        hint.setText("OpenCode 全局技能 · ~/.config/opencode/skills\n"
                + "新建或修改后，新会话即可发现");
        hint.setTextColor(Color.parseColor(UiTheme.C_DIM));
        hint.setTextSize(10.5f);
        hint.setPadding(0, dp(2), 0, dp(4));
        root.addView(hint);

        LinearLayout buttons = new LinearLayout(activity);
        buttons.setOrientation(LinearLayout.HORIZONTAL);
        buttons.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams buttonParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        buttonParams.topMargin = dp(7);
        root.addView(buttons, buttonParams);

        addButton = UiTheme.createButton(context, "新建技能",
                UiTheme.C_TEXT, UiTheme.C_BLUE_BG, UiTheme.C_BLUE, 8);
        addButton.setOnClickListener(v -> showEditor(null));
        buttons.addView(addButton, new LinearLayout.LayoutParams(0, dp(38), 1.35f));

        LinearLayout.LayoutParams gap = new LinearLayout.LayoutParams(dp(8),
                ViewGroup.LayoutParams.WRAP_CONTENT);
        buttons.addView(new View(activity), gap);

        refreshButton = UiTheme.createButton(context, "刷新",
                UiTheme.C_TEXT, UiTheme.C_SURFACE_ALT, UiTheme.C_BORDER, 8);
        refreshButton.setOnClickListener(v -> refresh());
        buttons.addView(refreshButton, new LinearLayout.LayoutParams(0, dp(38), 0.65f));

        empty = new TextView(activity);
        empty.setText("还没有技能，点“新建技能”创建一个");
        empty.setTextColor(Color.parseColor(UiTheme.C_DIM));
        empty.setTextSize(11f);
        empty.setPadding(0, dp(12), 0, 0);
        root.addView(empty);

        list = new LinearLayout(activity);
        list.setOrientation(LinearLayout.VERTICAL);
        root.addView(list, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        builtinTitle = sectionTitle("内置模板");
        root.addView(builtinTitle);
        builtinHint = new TextView(activity);
        builtinHint.setText("来自 AiCode 提示词的精简版；点“安装”后才写入技能目录");
        builtinHint.setTextColor(Color.parseColor(UiTheme.C_DIM));
        builtinHint.setTextSize(10f);
        builtinHint.setPadding(0, dp(2), 0, 0);
        root.addView(builtinHint);
        builtinList = new LinearLayout(activity);
        builtinList.setOrientation(LinearLayout.VERTICAL);
        root.addView(builtinList, new LinearLayout.LayoutParams(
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
        setButtonsEnabled(false);
        new Thread(() -> {
            List<SkillProfile> skills;
            List<SkillTemplate> templates;
            String error = "";
            try {
                skills = store.list();
                templates = store.listTemplates();
            } catch (Throwable failure) {
                skills = new ArrayList<>();
                templates = new ArrayList<>();
                error = message(failure);
            }
            final List<SkillProfile> items = skills;
            final List<SkillTemplate> bundled = templates;
            final String problem = error;
            main.post(() -> {
                busy = false;
                setButtonsEnabled(true);
                if (!visible) return;
                render(items, bundled, problem);
            });
        }, "opencode-skills").start();
    }

    private void setButtonsEnabled(boolean enabled) {
        addButton.setEnabled(enabled);
        refreshButton.setEnabled(enabled);
        addButton.setAlpha(enabled ? 1f : 0.5f);
        refreshButton.setAlpha(enabled ? 1f : 0.5f);
    }

    private void render(List<SkillProfile> skills, List<SkillTemplate> templates, String error) {
        list.removeAllViews();
        if (!error.isEmpty()) {
            empty.setText("读取技能失败：" + error);
            empty.setVisibility(View.VISIBLE);
        } else {
            if (skills.isEmpty()) empty.setText("还没有技能，点“新建技能”创建一个");
            empty.setVisibility(skills.isEmpty() ? View.VISIBLE : View.GONE);
            for (SkillProfile skill : skills) {
                list.addView(card(skill));
            }
        }
        renderBuiltin(templates);
    }

    private void renderBuiltin(List<SkillTemplate> templates) {
        builtinList.removeAllViews();
        if (templates.isEmpty()) {
            builtinTitle.setVisibility(View.GONE);
            builtinHint.setVisibility(View.GONE);
            builtinList.setVisibility(View.GONE);
            return;
        }
        builtinTitle.setVisibility(View.VISIBLE);
        builtinHint.setVisibility(View.VISIBLE);
        builtinList.setVisibility(View.VISIBLE);
        for (SkillTemplate template : templates) {
            builtinList.addView(templateCard(template));
        }
    }

    private View templateCard(SkillTemplate template) {
        LinearLayout card = new LinearLayout(activity);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(12), dp(10), dp(12), dp(10));
        card.setBackground(UiTheme.roundRect(context,
                UiTheme.C_SURFACE, UiTheme.C_BORDER, 1, 10));
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        params.topMargin = dp(8);
        card.setLayoutParams(params);

        LinearLayout head = new LinearLayout(activity);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        TextView name = new TextView(activity);
        name.setText(template.name);
        name.setTextColor(Color.parseColor(UiTheme.C_TEXT));
        name.setTextSize(12.5f);
        name.setTypeface(Typeface.DEFAULT_BOLD);
        head.addView(name, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView badge = new TextView(activity);
        badge.setText("内置");
        badge.setTextColor(Color.parseColor(UiTheme.C_PURPLE));
        badge.setTextSize(9.5f);
        badge.setPadding(dp(6), dp(1), dp(6), dp(1));
        badge.setBackground(UiTheme.roundRect(context,
                UiTheme.C_SURFACE_ALT, UiTheme.C_BORDER, 1, 6));
        head.addView(badge);
        card.addView(head);

        TextView id = new TextView(activity);
        id.setText(template.id);
        id.setTextColor(Color.parseColor(UiTheme.C_DIM));
        id.setTextSize(10f);
        id.setTypeface(Typeface.MONOSPACE);
        id.setPadding(0, dp(3), 0, 0);
        card.addView(id);

        TextView description = new TextView(activity);
        description.setText(template.description);
        description.setTextColor(Color.parseColor(UiTheme.C_DIM));
        description.setTextSize(10.5f);
        description.setMaxLines(3);
        description.setPadding(0, dp(3), 0, 0);
        card.addView(description);

        TextView detail = new TextView(activity);
        detail.setText(template.detail);
        detail.setTextColor(Color.parseColor(UiTheme.C_DIM));
        detail.setTextSize(9.5f);
        detail.setPadding(0, dp(3), 0, 0);
        card.addView(detail);

        boolean installed = store.templateInstalled(template.id);
        TextView install = UiTheme.createButton(context, installed ? "已安装" : "安装",
                installed ? UiTheme.C_DIM : UiTheme.C_TEXT,
                installed ? UiTheme.C_SURFACE_ALT : UiTheme.C_BLUE_BG,
                installed ? UiTheme.C_BORDER : UiTheme.C_BLUE, 7);
        install.setTextSize(10.5f);
        install.setEnabled(!installed);
        install.setAlpha(installed ? 0.55f : 1f);
        install.setOnClickListener(v -> installTemplate(template));
        LinearLayout.LayoutParams installParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(34));
        installParams.topMargin = dp(8);
        card.addView(install, installParams);
        return card;
    }

    private void installTemplate(SkillTemplate template) {
        if (busy) return;
        busy = true;
        setButtonsEnabled(false);
        new Thread(() -> {
            String error = "";
            try {
                store.installTemplate(template.id);
            } catch (Throwable failure) {
                error = message(failure);
            }
            final String problem = error;
            main.post(() -> {
                busy = false;
                setButtonsEnabled(true);
                if (!visible) return;
                if (!problem.isEmpty()) {
                    toast("安装失败：" + problem);
                    return;
                }
                toast("已安装：" + template.name);
                refresh();
            });
        }, "opencode-skill-template").start();
    }

    private TextView sectionTitle(String text) {
        TextView view = new TextView(activity);
        view.setText(text);
        view.setTextColor(Color.parseColor(UiTheme.C_DIM));
        view.setTextSize(10f);
        view.setTypeface(Typeface.DEFAULT_BOLD);
        view.setPadding(0, dp(16), 0, 0);
        return view;
    }

    private View card(SkillProfile skill) {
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
        name.setText(skill.displayName());
        name.setTextColor(Color.parseColor(UiTheme.C_TEXT));
        name.setTextSize(13f);
        name.setTypeface(Typeface.DEFAULT_BOLD);
        head.addView(name, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView status = new TextView(activity);
        status.setText(skill.disabled ? "已停用" : "已启用");
        status.setTextColor(Color.parseColor(skill.disabled ? UiTheme.C_RED : UiTheme.C_GREEN));
        status.setTextSize(9.5f);
        status.setPadding(dp(6), dp(1), dp(6), dp(1));
        status.setBackground(UiTheme.roundRect(context,
                UiTheme.C_SURFACE, UiTheme.C_BORDER, 1, 6));
        head.addView(status);
        card.addView(head);

        TextView id = new TextView(activity);
        id.setText(skill.id);
        id.setTextColor(Color.parseColor(UiTheme.C_DIM));
        id.setTextSize(10f);
        id.setTypeface(Typeface.MONOSPACE);
        id.setPadding(0, dp(3), 0, 0);
        card.addView(id);

        TextView description = new TextView(activity);
        description.setText(skill.description == null || skill.description.trim().isEmpty()
                ? "（无描述）" : skill.description.trim());
        description.setTextColor(Color.parseColor(UiTheme.C_DIM));
        description.setTextSize(10.5f);
        description.setMaxLines(3);
        description.setPadding(0, dp(3), 0, 0);
        card.addView(description);

        TextView meta = new TextView(activity);
        int length = skill.instructions == null ? 0 : skill.instructions.length();
        meta.setText((skill.flatFile ? "skills/" + skill.id + ".md"
                : "skills/" + skill.id + "/SKILL.md") + " · " + length + " 字");
        meta.setTextColor(Color.parseColor(UiTheme.C_DIM));
        meta.setTextSize(9.5f);
        meta.setTypeface(Typeface.MONOSPACE);
        meta.setPadding(0, dp(3), 0, 0);
        card.addView(meta);

        LinearLayout actions = new LinearLayout(activity);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        actions.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams actionParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        actionParams.topMargin = dp(8);
        card.addView(actions, actionParams);

        addAction(actions, "编辑", UiTheme.C_TEXT, 1.1f, v -> showEditor(skill));
        addAction(actions, skill.disabled ? "启用" : "停用",
                skill.disabled ? UiTheme.C_GREEN : UiTheme.C_YELLOW, 1f,
                v -> toggle(skill));
        addAction(actions, "删除", UiTheme.C_RED, 0.9f, v -> confirmDelete(skill));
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

    private void toggle(SkillProfile skill) {
        try {
            store.setEnabled(skill.id, skill.disabled);
            refresh();
        } catch (Throwable failure) {
            toast("操作失败：" + message(failure));
        }
    }

    private void confirmDelete(SkillProfile skill) {
        new AlertDialog.Builder(activity)
                .setTitle("删除技能")
                .setMessage(skill.displayName() + "\n" + skill.id
                        + "\n\n会删除该技能目录，不可恢复。")
                .setPositiveButton("删除", (dialog, which) -> {
                    try {
                        store.delete(skill.id);
                        refresh();
                    } catch (Throwable failure) {
                        toast("删除失败：" + message(failure));
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void showEditor(SkillProfile existing) {
        boolean creating = existing == null;

        ScrollView scroll = new ScrollView(activity);
        LinearLayout content = new LinearLayout(activity);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(dp(16), dp(2), dp(16), dp(4));
        scroll.addView(content, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        EditText idInput = null;
        if (creating) {
            idInput = dialogInput("技能 ID，例如 pdf-report",
                    "", InputType.TYPE_CLASS_TEXT);
            content.addView(idInput);
        } else {
            TextView idLabel = label("技能 ID（不可修改）");
            idLabel.setText("技能 ID（不可修改）\n" + existing.id);
            idLabel.setTextColor(Color.parseColor(UiTheme.C_TEXT));
            idLabel.setTypeface(Typeface.MONOSPACE);
            content.addView(idLabel);
        }

        EditText name = dialogInput("显示名称", creating ? "" : existing.displayName(),
                InputType.TYPE_CLASS_TEXT);
        content.addView(name);

        EditText description = dialogInput("描述（AI 据此判断何时加载）",
                creating ? "" : existing.description, InputType.TYPE_CLASS_TEXT);
        content.addView(description);

        TextView instructionsLabel = label("指令正文（支持 Markdown）");
        content.addView(instructionsLabel);
        EditText instructions = new EditText(activity);
        instructions.setText(creating ? "" : existing.instructions);
        instructions.setHint("说明标准流程、命令和注意事项");
        instructions.setInputType(InputType.TYPE_CLASS_TEXT
                | InputType.TYPE_TEXT_FLAG_MULTI_LINE
                | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        instructions.setTextSize(11.5f);
        instructions.setTextColor(Color.parseColor(UiTheme.C_TEXT));
        instructions.setHintTextColor(Color.parseColor(UiTheme.C_DIM));
        instructions.setGravity(Gravity.TOP | Gravity.START);
        instructions.setMinLines(8);
        instructions.setMaxLines(20);
        instructions.setTypeface(Typeface.MONOSPACE);
        instructions.setPadding(dp(10), dp(8), dp(10), dp(8));
        instructions.setBackground(UiTheme.roundRect(context,
                UiTheme.C_SURFACE_ALT, UiTheme.C_BORDER, 1, 8));
        content.addView(instructions, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        final EditText skillId = idInput;
        if (creating) {
            TextView template = UiTheme.createButton(context, "填入示例模板",
                    UiTheme.C_BLUE, UiTheme.C_SURFACE, UiTheme.C_BORDER, 7);
            template.setTextSize(10.5f);
            template.setOnClickListener(v -> {
                String typed = skillId.getText().toString().trim();
                final String templateId = typed.isEmpty() ? "my-skill" : typed;
                if (instructions.getText().toString().trim().isEmpty()) {
                    instructions.setText(SkillStore.template(templateId));
                } else {
                    new AlertDialog.Builder(activity)
                            .setTitle("覆盖指令正文？")
                            .setMessage("当前正文会被示例模板替换。")
                            .setPositiveButton("替换", (d, w) ->
                                    instructions.setText(SkillStore.template(templateId)))
                            .setNegativeButton("取消", null)
                            .show();
                }
            });
            content.addView(template, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, dp(34)));
        }

        AlertDialog dialog = new AlertDialog.Builder(activity)
                .setTitle(creating ? "新建技能" : "编辑技能")
                .setView(scroll)
                .setPositiveButton("保存", null)
                .setNegativeButton("取消", null)
                .create();
        dialog.setOnShowListener(d -> dialog.getButton(AlertDialog.BUTTON_POSITIVE)
                .setOnClickListener(v -> {
                    String id = creating ? skillId.getText().toString().trim()
                            : existing.id;
                    String nameText = name.getText().toString().trim();
                    String descriptionText = description.getText().toString().trim();
                    String instructionsText = instructions.getText().toString().trim();
                    if (creating) {
                        if (!SkillStore.isValidId(id)) {
                            toast("技能 ID 只能使用小写字母、数字和 -");
                            return;
                        }
                        for (SkillProfile profile : store.list()) {
                            if (profile.id.equals(id)) {
                                toast("技能 ID 已存在");
                                return;
                            }
                        }
                    }
                    if (descriptionText.isEmpty()) {
                        toast("填写描述");
                        return;
                    }
                    if (instructionsText.isEmpty()) {
                        toast("填写指令正文");
                        return;
                    }
                    SkillProfile updated = new SkillProfile(id);
                    updated.name = nameText.isEmpty() ? id : nameText;
                    updated.description = descriptionText;
                    updated.instructions = instructionsText;
                    if (!creating) {
                        updated.disabled = existing.disabled;
                        updated.extraFrontmatter = existing.extraFrontmatter;
                        updated.file = existing.file;
                        updated.directory = existing.directory;
                        updated.flatFile = existing.flatFile;
                    }
                    try {
                        store.save(updated, creating);
                        dialog.dismiss();
                        refresh();
                        toast(creating ? "技能已创建" : "技能已保存");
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
