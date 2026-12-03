package com.appine.icon;

import android.content.ComponentName;
import android.content.Context;

import com.appine.R;

/**
 * Launcher icon variants. Each variant maps to an {@code <activity-alias>}
 * declared in AndroidManifest.xml, so switching icons never touches app data.
 */
public final class IconVariants {

    public static final class Variant {
        public final String id;
        public final String label;
        public final String alias;
        public final int iconRes;
        public final int roundIconRes;

        Variant(String id, String label, String alias, int iconRes, int roundIconRes) {
            this.id = id;
            this.label = label;
            this.alias = alias;
            this.iconRes = iconRes;
            this.roundIconRes = roundIconRes;
        }
    }

    public static final String DEFAULT_ID = "aurora";
    public static final String ALIAS_PACKAGE = ".launcher.";

    public static final Variant[] ALL = {
            new Variant("aurora", "Aurora", "Aurora",
                    R.mipmap.ic_launcher_aurora, R.mipmap.ic_launcher_aurora_round),
            new Variant("emerald", "Emerald", "Emerald",
                    R.mipmap.ic_launcher_emerald, R.mipmap.ic_launcher_emerald_round),
            new Variant("blue", "Blue", "Blue",
                    R.mipmap.ic_launcher_blue, R.mipmap.ic_launcher_blue_round),
            new Variant("aurora_magenta", "Aurora Magenta", "AuroraMagenta",
                    R.mipmap.ic_launcher_aurora_magenta, R.mipmap.ic_launcher_aurora_magenta_round),
            new Variant("emerald_cyan", "Emerald Cyan", "EmeraldCyan",
                    R.mipmap.ic_launcher_emerald_cyan, R.mipmap.ic_launcher_emerald_cyan_round),
            new Variant("blue_teal", "Blue Teal", "BlueTeal",
                    R.mipmap.ic_launcher_blue_teal, R.mipmap.ic_launcher_blue_teal_round),
    };

    private IconVariants() {
    }

    public static Variant byId(String id) {
        if (id == null) return null;
        for (Variant v : ALL) {
            if (v.id.equals(id)) return v;
        }
        return null;
    }

    public static ComponentName component(Context ctx, Variant v) {
        return new ComponentName(ctx.getPackageName(), ctx.getPackageName() + ALIAS_PACKAGE + v.alias);
    }
}
