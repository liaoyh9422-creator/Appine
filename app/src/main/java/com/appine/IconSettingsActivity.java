package com.appine;

import android.app.Activity;
import android.graphics.Color;
import android.graphics.Typeface;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import com.appine.icon.IconSwitcher;
import com.appine.icon.IconVariants;
import com.appine.ui.UiTheme;

/**
 * Launcher icon picker. Enables one of six activity-aliases; no data changes.
 */
public class IconSettingsActivity extends Activity {

    private static final int MATCH = ViewGroup.LayoutParams.MATCH_PARENT;
    private static final int WRAP = ViewGroup.LayoutParams.WRAP_CONTENT;

    private LinearLayout list;
    private String selected;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        UiTheme.setupImmersiveStatusBar(this);
        selected = IconSwitcher.selectedId(this);
        setContentView(buildRoot());
    }

    private int dp(int v) {
        return UiTheme.dp(this, v);
    }

    private View buildRoot() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Color.parseColor(UiTheme.C_BG));
        root.setFitsSystemWindows(true);

        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setPadding(dp(12), dp(10), dp(12), dp(10));

        TextView back = new TextView(this);
        back.setText("←");
        back.setTextColor(Color.parseColor(UiTheme.C_TEXT));
        back.setTextSize(20f);
        back.setGravity(Gravity.CENTER);
        back.setClickable(true);
        back.setOnClickListener(v -> finish());
        header.addView(back, new LinearLayout.LayoutParams(dp(36), dp(36)));

        TextView title = new TextView(this);
        title.setText("图标设置");
        title.setTextColor(Color.parseColor(UiTheme.C_TEXT));
        title.setTextSize(20f);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        LinearLayout.LayoutParams titleLp = new LinearLayout.LayoutParams(0, WRAP, 1f);
        titleLp.leftMargin = dp(8);
        header.addView(title, titleLp);
        root.addView(header);

        TextView hint = new TextView(this);
        hint.setText("选择桌面图标，名称保持 Appine");
        hint.setTextColor(Color.parseColor(UiTheme.C_DIM));
        hint.setTextSize(12f);
        hint.setGravity(Gravity.CENTER);
        hint.setPadding(dp(12), 0, dp(12), dp(2));
        root.addView(hint);

        ScrollView scroll = new ScrollView(this);
        scroll.setLayoutParams(new LinearLayout.LayoutParams(MATCH, 0, 1f));
        list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        list.setPadding(dp(12), dp(4), dp(12), dp(8));
        scroll.addView(list, new ScrollView.LayoutParams(MATCH, WRAP));
        root.addView(scroll);

        TextView foot = new TextView(this);
        foot.setText("同一时间只显示一个桌面图标");
        foot.setTextColor(Color.parseColor(UiTheme.C_DIM));
        foot.setTextSize(11f);
        foot.setGravity(Gravity.CENTER);
        foot.setPadding(dp(12), dp(6), dp(12), dp(14));
        root.addView(foot);

        renderRows();
        return root;
    }

    private void renderRows() {
        list.removeAllViews();
        for (IconVariants.Variant v : IconVariants.ALL) {
            list.addView(buildRow(v));
        }
    }

    private View buildRow(final IconVariants.Variant v) {
        final boolean active = v.id.equals(selected);

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(14), dp(10), dp(14), dp(10));
        row.setBackground(UiTheme.roundRect(this,
                active ? UiTheme.C_SURFACE_ALT : UiTheme.C_SURFACE,
                active ? UiTheme.C_GREEN : UiTheme.C_BORDER, 1, 10));
        LinearLayout.LayoutParams rowLp = new LinearLayout.LayoutParams(MATCH, WRAP);
        rowLp.topMargin = dp(8);
        row.setLayoutParams(rowLp);
        row.setClickable(true);
        row.setFocusable(true);

        ImageView icon = new ImageView(this);
        icon.setImageResource(v.iconRes);
        row.addView(icon, new LinearLayout.LayoutParams(dp(44), dp(44)));

        LinearLayout texts = new LinearLayout(this);
        texts.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams textsLp = new LinearLayout.LayoutParams(0, WRAP, 1f);
        textsLp.leftMargin = dp(14);
        row.addView(texts, textsLp);

        TextView name = new TextView(this);
        name.setText(v.label);
        name.setTextColor(Color.parseColor(UiTheme.C_TEXT));
        name.setTextSize(14f);
        texts.addView(name);

        TextView sub = new TextView(this);
        sub.setText(active ? "当前使用" : "点击切换");
        sub.setTextColor(Color.parseColor(active ? UiTheme.C_GREEN : UiTheme.C_DIM));
        sub.setTextSize(11f);
        texts.addView(sub);

        TextView check = new TextView(this);
        check.setText(active ? "✓" : "");
        check.setTextColor(Color.parseColor(UiTheme.C_GREEN));
        check.setTextSize(18f);
        check.setGravity(Gravity.CENTER);
        row.addView(check, new LinearLayout.LayoutParams(dp(28), dp(28)));

        row.setOnClickListener(view -> {
            if (v.id.equals(selected)) return;
            if (IconSwitcher.apply(this, v.id)) {
                selected = v.id;
                renderRows();
                Toast.makeText(this, "已切换，桌面图标刷新可能有延迟", Toast.LENGTH_SHORT).show();
            } else {
                Toast.makeText(this, "切换失败，请重试", Toast.LENGTH_SHORT).show();
            }
        });
        return row;
    }
}
