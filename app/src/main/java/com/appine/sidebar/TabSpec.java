package com.appine.sidebar;

import org.json.JSONObject;

/** One parsed tabN.json entry: label + which panel + its parameters. */
public final class TabSpec {
    public final String label;
    public final String panel;
    public final JSONObject params;
    public final String paramsKey;

    public TabSpec(String label, String panel, JSONObject params) {
        this.label = label;
        this.panel = panel;
        this.params = params == null ? new JSONObject() : params;
        this.paramsKey = this.params.toString();
    }

    public String text(String key, String fallback) {
        String value = params.optString(key, fallback);
        return value == null ? fallback : value;
    }

    public boolean samePanel(TabSpec other) {
        return other != null && panel.equals(other.panel) && paramsKey.equals(other.paramsKey);
    }
}
