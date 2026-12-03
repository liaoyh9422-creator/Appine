package com.appine.core;

import java.util.TimeZone;

/**
 * Device timezone helpers for PRoot launches.
 *
 * <p>Android reports manual zones as {@code GMT+08:00}; glibc's {@code TZ} uses the
 * opposite sign ({@code GMT-8}). IANA names such as {@code Asia/Shanghai} pass through.
 */
public final class TimeZones {
    private TimeZones() {
    }

    /** Raw device timezone id, e.g. Asia/Shanghai or GMT+08:00. */
    public static String deviceId() {
        TimeZone zone = TimeZone.getDefault();
        String id = zone == null ? null : zone.getID();
        if (id == null || id.trim().isEmpty()) return "UTC";
        return id.trim();
    }

    /** Name under /usr/share/zoneinfo, or null when a fixed offset has minutes. */
    public static String zoneName() {
        String id = deviceId();
        if (id.startsWith("GMT")) {
            int offset = gmtOffsetMinutes(id);
            if (offset == Integer.MIN_VALUE || offset % 60 != 0) return null;
            int hours = offset / 60;
            if (hours == 0) return "Etc/GMT";
            return "Etc/GMT" + (hours > 0 ? "-" + hours : "+" + (-hours));
        }
        if ("UTC".equals(id) || "Etc/UTC".equals(id) || "Etc/Unknown".equals(id)) {
            return "Etc/UTC";
        }
        return id;
    }

    /** Value for the TZ environment variable. */
    public static String envId() {
        String id = deviceId();
        if (id.startsWith("GMT")) {
            int offset = gmtOffsetMinutes(id);
            if (offset == 0) return "UTC0";
            if (offset != Integer.MIN_VALUE) {
                StringBuilder out = new StringBuilder("GMT");
                out.append(offset > 0 ? '-' : '+');
                int abs = Math.abs(offset);
                out.append(abs / 60);
                if (abs % 60 != 0) {
                    out.append(':');
                    if (abs % 60 < 10) out.append('0');
                    out.append(abs % 60);
                }
                return out.toString();
            }
        }
        if ("UTC".equals(id) || "Etc/UTC".equals(id) || "Etc/Unknown".equals(id)
                || "GMT".equals(id)) {
            return "UTC0";
        }
        return id;
    }

    /** Minutes east of UTC for a GMT-prefixed id, or Integer.MIN_VALUE if unparseable. */
    private static int gmtOffsetMinutes(String id) {
        if (!id.startsWith("GMT")) return Integer.MIN_VALUE;
        String rest = id.substring(3);
        if (rest.isEmpty()) return 0;
        int sign = 1;
        char first = rest.charAt(0);
        if (first == '+' || first == '-') {
            sign = first == '-' ? -1 : 1;
            rest = rest.substring(1);
        }
        rest = rest.replace(":", "");
        if (rest.isEmpty() || rest.length() > 4) return Integer.MIN_VALUE;
        try {
            int hours;
            int minutes;
            if (rest.length() <= 2) {
                hours = Integer.parseInt(rest);
                minutes = 0;
            } else if (rest.length() == 3) {
                hours = Integer.parseInt(rest.substring(0, 1));
                minutes = Integer.parseInt(rest.substring(1, 3));
            } else {
                hours = Integer.parseInt(rest.substring(0, 2));
                minutes = Integer.parseInt(rest.substring(2, 4));
            }
            if (hours > 14 || minutes > 59) return Integer.MIN_VALUE;
            return sign * (hours * 60 + minutes);
        } catch (Throwable ignored) {
            return Integer.MIN_VALUE;
        }
    }
}
