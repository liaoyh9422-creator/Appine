package com.appine.sidebar.dsl;

import org.json.JSONArray;
import org.json.JSONObject;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/** Parses and validates a UI DSL document; never executes anything. */
public final class UiParser {
    public static final int VERSION = 1;
    public static final int MAX_NODES = 200;
    public static final int MAX_DEPTH = 12;
    public static final int MAX_FILE = 256 * 1024;

    private UiParser() {
    }

    public static UiSpec parse(String text) throws Exception {
        if (text == null) throw new IllegalArgumentException("空文档");
        if (text.getBytes(StandardCharsets.UTF_8).length > MAX_FILE) {
            throw new IllegalArgumentException("文件超过 256KB");
        }
        JSONObject document = new JSONObject(text);
        int version = document.optInt("version", 1);
        if (version != VERSION) {
            throw new IllegalArgumentException("不支持的 UI DSL 版本: " + version);
        }
        int refresh = document.optInt("refresh", 1000);
        refresh = Math.max(500, Math.min(60000, refresh));
        JSONObject vars = document.optJSONObject("vars");
        JSONObject rootJson = document.optJSONObject("root");
        if (rootJson == null) throw new IllegalArgumentException("缺少 root");

        Counter counter = new Counter();
        UiNode root = parseNode(rootJson, 0, counter);
        if (root == null) throw new IllegalArgumentException("root 无效");
        return new UiSpec(version, refresh, vars, root);
    }

    private static UiNode parseNode(JSONObject object, int depth, Counter counter) {
        if (depth > MAX_DEPTH) return null;
        if (counter.nodes >= MAX_NODES) return null;
        String type = object.optString("type", "").trim();
        if (type.isEmpty()) return null;
        counter.nodes++;

        List<UiNode> children = new ArrayList<>();
        JSONArray array = object.optJSONArray("children");
        if (array != null) {
            for (int i = 0; i < array.length(); i++) {
                JSONObject child = array.optJSONObject(i);
                if (child == null) continue;
                UiNode node = parseNode(child, depth + 1, counter);
                if (node != null) children.add(node);
            }
        }
        return new UiNode(type, object.optString("id", ""), object, children);
    }

    private static final class Counter {
        int nodes;
    }
}
