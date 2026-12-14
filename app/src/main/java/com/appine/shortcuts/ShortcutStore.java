package com.appine.shortcuts;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/** User-defined terminal shortcuts, stored as JSON in app-private preferences. */
public final class ShortcutStore {
    private static final String PREFS = "appine_shortcuts";
    private static final String KEY_ITEMS = "items";
    private static final int MAX_NAME = 40;
    private static final int MAX_COMMAND = 4000;

    public static final class Shortcut {
        public final String id;
        public final String name;
        public final String command;
        public final boolean autoEnter;

        public Shortcut(String id, String name, String command, boolean autoEnter) {
            this.id = id;
            this.name = name;
            this.command = command;
            this.autoEnter = autoEnter;
        }
    }

    private final SharedPreferences prefs;

    public ShortcutStore(Context context) {
        prefs = context.getApplicationContext()
                .getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    public synchronized List<Shortcut> list() {
        List<Shortcut> result = new ArrayList<>();
        String raw = prefs.getString(KEY_ITEMS, "");
        if (raw == null || raw.trim().isEmpty()) return result;
        try {
            JSONArray array = new JSONArray(raw);
            for (int i = 0; i < array.length(); i++) {
                JSONObject item = array.optJSONObject(i);
                if (item == null) continue;
                String id = item.optString("id", "").trim();
                String name = item.optString("name", "").trim();
                String command = item.optString("command", "").trim();
                if (id.isEmpty() || command.isEmpty()) continue;
                result.add(new Shortcut(id, name.isEmpty() ? command : name,
                        command, item.optBoolean("enter", true)));
            }
        } catch (Throwable ignored) {
        }
        return result;
    }

    public synchronized void add(String name, String command, boolean autoEnter) {
        List<Shortcut> items = list();
        items.add(new Shortcut(UUID.randomUUID().toString(), cleanName(name, command),
                cleanCommand(command), autoEnter));
        save(items);
    }

    public synchronized void update(String id, String name, String command, boolean autoEnter) {
        List<Shortcut> items = list();
        List<Shortcut> updated = new ArrayList<>();
        for (Shortcut item : items) {
            if (item.id.equals(id)) {
                updated.add(new Shortcut(id, cleanName(name, command),
                        cleanCommand(command), autoEnter));
            } else {
                updated.add(item);
            }
        }
        save(updated);
    }

    public synchronized void delete(String id) {
        List<Shortcut> items = list();
        List<Shortcut> updated = new ArrayList<>();
        for (Shortcut item : items) {
            if (!item.id.equals(id)) updated.add(item);
        }
        save(updated);
    }

    private void save(List<Shortcut> items) {
        JSONArray array = new JSONArray();
        for (Shortcut item : items) {
            JSONObject object = new JSONObject();
            try {
                object.put("id", item.id);
                object.put("name", item.name);
                object.put("command", item.command);
                object.put("enter", item.autoEnter);
                array.put(object);
            } catch (Throwable ignored) {
            }
        }
        prefs.edit().putString(KEY_ITEMS, array.toString()).apply();
    }

    private static String cleanName(String name, String command) {
        String value = name == null ? "" : name.trim();
        if (value.isEmpty()) {
            value = command == null ? "" : command.trim();
            if (value.length() > 16) value = value.substring(0, 16) + "…";
        }
        return value.length() > MAX_NAME ? value.substring(0, MAX_NAME) : value;
    }

    private static String cleanCommand(String command) {
        String value = command == null ? "" : command.trim();
        return value.length() > MAX_COMMAND ? value.substring(0, MAX_COMMAND) : value;
    }
}
