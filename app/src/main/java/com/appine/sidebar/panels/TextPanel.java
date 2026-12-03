package com.appine.sidebar.panels;

import android.content.Context;
import android.graphics.Color;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ScrollView;
import android.widget.TextView;

import com.appine.sidebar.RightSidebar;
import com.appine.ui.UiTheme;

/** Free-form text panel; content comes from tabN.json params.text. */
public final class TextPanel implements RightSidebar.Panel {

    private final Context context;
    private final String text;

    public TextPanel(Context context, String text) {
        this.context = context.getApplicationContext();
        this.text = text == null ? "" : text;
    }

    @Override
    public View onCreateView(ViewGroup parent) {
        TextView body = new TextView(context);
        body.setText(text);
        body.setTextColor(Color.parseColor(UiTheme.C_TEXT));
        body.setTextSize(12f);
        body.setLineSpacing(UiTheme.dp(context, 3), 1f);
        body.setTextIsSelectable(true);
        body.setPadding(UiTheme.dp(context, 14), UiTheme.dp(context, 14),
                UiTheme.dp(context, 14), UiTheme.dp(context, 14));

        ScrollView scroll = new ScrollView(context);
        scroll.setFillViewport(true);
        scroll.addView(body, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        return scroll;
    }
}
