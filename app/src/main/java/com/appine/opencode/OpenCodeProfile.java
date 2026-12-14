package com.appine.opencode;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** One generated provider entry in opencode.json, plus UI state derived from the file. */
public final class OpenCodeProfile {
    public final String id;
    public String name;
    public String baseUrl;
    public final List<String> models = new ArrayList<>();
    public final Map<String, Boolean> modelEnabled = new LinkedHashMap<>();
    public String activeModel = "";
    public boolean active;
    public boolean enabled = true;
    public int contextLimit = 128000;
    public int outputLimit = 8192;
    public String reasoningEffort = "high";
    public boolean keyPresent;

    public OpenCodeProfile(String id) {
        this.id = id;
    }

    public boolean isModelEnabled(String model) {
        Boolean value = modelEnabled.get(model);
        return value == null || value;
    }
}
