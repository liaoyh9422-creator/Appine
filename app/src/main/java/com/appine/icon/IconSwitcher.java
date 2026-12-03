package com.appine.icon;

import android.content.ComponentName;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;

/**
 * Switches the visible launcher icon by enabling exactly one activity-alias.
 * All aliases share the same package, task and data.
 */
public final class IconSwitcher {

    private static final String PREFS = "appine_launcher_icon";
    private static final String KEY_SELECTED = "selected";

    private IconSwitcher() {
    }

    private static SharedPreferences prefs(Context ctx) {
        return ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    public static String selectedId(Context ctx) {
        String id = prefs(ctx).getString(KEY_SELECTED, IconVariants.DEFAULT_ID);
        return IconVariants.byId(id) != null ? id : IconVariants.DEFAULT_ID;
    }

    /** Enable the chosen alias and disable the other five. */
    public static boolean apply(Context ctx, String id) {
        IconVariants.Variant target = IconVariants.byId(id);
        if (target == null) return false;
        PackageManager pm = ctx.getPackageManager();
        try {
            pm.setComponentEnabledSetting(IconVariants.component(ctx, target),
                    PackageManager.COMPONENT_ENABLED_STATE_ENABLED,
                    PackageManager.DONT_KILL_APP);
        } catch (Exception e) {
            return false;
        }
        for (IconVariants.Variant v : IconVariants.ALL) {
            if (v == target) continue;
            try {
                pm.setComponentEnabledSetting(IconVariants.component(ctx, v),
                        PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
                        PackageManager.DONT_KILL_APP);
            } catch (Exception ignored) {
            }
        }
        prefs(ctx).edit().putString(KEY_SELECTED, target.id).apply();
        return true;
    }

    /**
     * Make the persisted selection authoritative. Re-enables it if a launcher,
     * restore or clear-data left a different alias enabled.
     */
    public static void sync(Context ctx) {
        IconVariants.Variant target = IconVariants.byId(selectedId(ctx));
        if (target == null) return;
        ComponentName cn = IconVariants.component(ctx, target);
        PackageManager pm = ctx.getPackageManager();
        int state;
        try {
            state = pm.getComponentEnabledSetting(cn);
        } catch (Exception e) {
            return;
        }
        if (state != PackageManager.COMPONENT_ENABLED_STATE_ENABLED) {
            apply(ctx, target.id);
        }
    }
}
