package com.appine.sidebar.dsl;

import org.json.JSONObject;

/** Parsed UI DSL document. */
public final class UiSpec {
    public final int version;
    public final int refreshMs;
    public final JSONObject initialVars;
    public final UiNode root;

    UiSpec(int version, int refreshMs, JSONObject initialVars, UiNode root) {
        this.version = version;
        this.refreshMs = refreshMs;
        this.initialVars = initialVars == null ? new JSONObject() : initialVars;
        this.root = root;
    }
}
