package com.appine.terminal;

import android.content.Context;
import android.os.Process;
import android.util.Log;

import com.appine.rootfs.UbuntuInstaller;
import com.appine.ubuntu.SandboxTimeZone;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.Set;

/**
 * Guest-side shell profile for local terminals.
 *
 * <p>Two problems this fixes:
 * <ul>
 *   <li>Ubuntu's {@code /etc/bash.bashrc} sets its own PS1 after the environment PS1 we pass
 *       in, so we drop {@code /etc/appine-prompt.sh} and source it from {@code ~/.bashrc},
 *       which bash reads last.</li>
 *   <li>PRoot forwards the Android supplementary groups untouched, but Ubuntu's
 *       {@code /etc/group} has no names for them, so the {@code groups} call inside
 *       {@code bash.bashrc}'s sudo hint prints "cannot find name" warnings. We append a
 *       regenerated block naming those gids.</li>
 * </ul>
 */
public final class TerminalProfile {
    private static final String TAG = "TerminalProfile";

    private static final String PROMPT_REL = "etc/appine-prompt.sh";
    private static final String BASHRC_REL = "root/.bashrc";
    private static final String GROUP_REL = "etc/group";

    private static final String PROMPT_BEGIN = "# >>> appine prompt >>>";
    private static final String PROMPT_END = "# <<< appine prompt <<<";
    private static final String GROUP_BEGIN = "# >>> appine android groups >>>";
    private static final String GROUP_END = "# <<< appine android groups <<<";

    /** ~ in cyan, $ in pink; \\w renders ~ while inside /root. */
    private static final String PROMPT_LINE =
            "PS1='\\[\\e[38;5;44m\\]\\w\\[\\e[0m\\] \\[\\e[38;5;213m\\]$\\[\\e[0m\\] '\n";

    private TerminalProfile() {
    }

    public static void ensure(Context context) {
        try {
            File rootfs = UbuntuInstaller.rootfsDir(context);
            if (!rootfs.isDirectory()) return;
            SandboxTimeZone.ensure(context);
            writePrompt(rootfs);
            updateGroup(rootfs);
            updateBashrc(rootfs);
        } catch (Throwable failure) {
            Log.w(TAG, "Unable to prepare shell profile", failure);
        }
    }

    private static void writePrompt(File rootfs) throws Exception {
        File etc = new File(rootfs, "etc");
        if (!etc.isDirectory() && !etc.mkdirs()) return;
        StringBuilder content = new StringBuilder();
        content.append("# Managed by Appine. Local terminal prompt.\n");
        content.append(PROMPT_LINE);
        writeText(new File(rootfs, PROMPT_REL), content.toString());
    }

    private static void updateBashrc(File rootfs) throws Exception {
        File bashrc = new File(rootfs, BASHRC_REL);
        String base = stripBlock(readText(bashrc), PROMPT_BEGIN, PROMPT_END).trim();
        StringBuilder content = new StringBuilder();
        if (!base.isEmpty()) {
            content.append(base).append('\n');
        }
        content.append(PROMPT_BEGIN).append('\n');
        content.append("[ -f /etc/appine-prompt.sh ] && . /etc/appine-prompt.sh\n");
        content.append(PROMPT_END).append('\n');
        File parent = bashrc.getParentFile();
        if (parent != null && !parent.isDirectory() && !parent.mkdirs()) return;
        writeText(bashrc, content.toString());
    }

    private static void updateGroup(File rootfs) throws Exception {
        File group = new File(rootfs, GROUP_REL);
        if (!group.isFile()) return;
        String base = stripBlock(readText(group), GROUP_BEGIN, GROUP_END);
        Set<Integer> known = existingGids(base);

        StringBuilder block = new StringBuilder();
        int appId = (Process.myUid() % 100000) - 10000;
        if (appId < 0) appId = 0;
        Set<String> names = new HashSet<>();
        for (int gid : supplementaryGroups()) {
            if (gid <= 0 || gid == Process.myUid() || known.contains(gid)) continue;
            String name = groupName(gid, appId);
            if (!names.add(name)) name = name + "_" + gid;
            block.append(name).append(":x:").append(gid).append(":\n");
        }
        if (block.length() == 0) {
            // Nothing to add; keep the file untouched apart from a stale block we removed.
            if (!base.equals(readText(group))) writeText(group, base);
            return;
        }
        StringBuilder content = new StringBuilder(base);
        if (!base.isEmpty() && !base.endsWith("\n")) content.append('\n');
        content.append(GROUP_BEGIN).append('\n')
                .append(block)
                .append(GROUP_END).append('\n');
        writeText(group, content.toString());
    }

    private static int[] supplementaryGroups() {
        try {
            for (String line : readText(new File("/proc/self/status")).split("\n")) {
                if (!line.startsWith("Groups:")) continue;
                String[] parts = line.substring("Groups:".length()).trim().split("\\s+");
                int[] gids = new int[parts.length];
                int count = 0;
                for (String part : parts) {
                    if (part.isEmpty()) continue;
                    try {
                        gids[count++] = Integer.parseInt(part);
                    } catch (NumberFormatException ignored) {
                    }
                }
                if (count == parts.length) return gids;
                int[] trimmed = new int[count];
                System.arraycopy(gids, 0, trimmed, 0, count);
                return trimmed;
            }
        } catch (Throwable ignored) {
        }
        return new int[0];
    }

    private static String groupName(int gid, int appId) {
        switch (gid) {
            case 1015:
                return "sdcard_rw";
            case 1023:
                return "media_rw";
            case 1077:
                return "external_storage";
            case 1078:
                return "ext_data_rw";
            case 1079:
                return "ext_obb_rw";
            case 3003:
                return "inet";
            case 9997:
                return "everybody";
            default:
                if (appId > 0 && gid == 20000 + appId) return "u0_a" + appId + "_cache";
                if (appId > 0 && gid == 50000 + appId) return "all_a" + appId;
                return "android_" + gid;
        }
    }

    private static Set<Integer> existingGids(String text) {
        Set<Integer> gids = new HashSet<>();
        if (text == null || text.isEmpty()) return gids;
        for (String line : text.split("\n")) {
            String[] parts = line.split(":");
            if (parts.length < 3) continue;
            try {
                gids.add(Integer.parseInt(parts[2].trim()));
            } catch (NumberFormatException ignored) {
            }
        }
        return gids;
    }

    private static String stripBlock(String text, String begin, String end) {
        if (text == null) return "";
        int start = text.indexOf(begin);
        if (start < 0) return text;
        int stop = text.indexOf(end, start);
        if (stop < 0) return text;
        stop += end.length();
        while (stop < text.length() && (text.charAt(stop) == '\n' || text.charAt(stop) == '\r')) {
            stop++;
        }
        return text.substring(0, start) + text.substring(stop);
    }

    private static String readText(File file) {
        if (!file.isFile()) return "";
        try (FileInputStream input = new FileInputStream(file)) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buffer = new byte[8192];
            int read;
            while ((read = input.read(buffer)) != -1) {
                out.write(buffer, 0, read);
            }
            return out.toString("UTF-8");
        } catch (Throwable ignored) {
            return "";
        }
    }

    private static void writeText(File target, String text) throws Exception {
        File parent = target.getParentFile();
        if (parent != null && !parent.isDirectory() && !parent.mkdirs()) return;
        File temp = new File(parent, "." + target.getName() + ".appine.tmp");
        try (FileOutputStream output = new FileOutputStream(temp)) {
            output.write(text.getBytes(StandardCharsets.UTF_8));
            output.getFD().sync();
        }
        temp.setReadable(true, false);
        temp.setWritable(true, false);
        if (target.exists() && !target.delete()) return;
        if (!temp.renameTo(target)) return;
        target.setReadable(true, false);
        target.setWritable(true, false);
    }
}
