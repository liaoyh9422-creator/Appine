package com.appine.sidebar.dsl;

import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** One node of the UI tree parsed from a DSL document. */
public final class UiNode {
    public final String type;
    public final String id;
    public final JSONObject props;
    public final List<UiNode> children;

    UiNode(String type, String id, JSONObject props, List<UiNode> children) {
        this.type = type;
        this.id = id == null ? "" : id;
        this.props = props == null ? new JSONObject() : props;
        this.children = children == null ? Collections.emptyList() : children;
    }

    public String text(String key, String fallback) {
        String value = props.optString(key, fallback);
        return value == null ? fallback : value;
    }

    public int integer(String key, int fallback) {
        return props.optInt(key, fallback);
    }

    public boolean bool(String key, boolean fallback) {
        return props.optBoolean(key, fallback);
    }
}
