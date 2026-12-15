package com.appine.skills;

import android.content.Context;
import android.content.res.AssetManager;
import android.util.Log;

import com.appine.rootfs.UbuntuInstaller;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Reads and writes skills in the OpenCode global skills directory:
 * {@code ~/.config/opencode/skills}.
 *
 * <p>OpenCode discovers a nested {@code <id>/SKILL.md} or a root-level
 * {@code <id>.md}. The path-derived id is the skill's real id; the
 * frontmatter {@code name} is only a display label.</p>
 */
public final class SkillStore {
    private static final String TAG = "SkillStore";
    private static final String SKILL_FILE = "SKILL.md";
    private static final int MAX_DEPTH = 6;
    private static final int MAX_SKILL_BYTES = 4 * 1024 * 1024;
    private static final String TEMPLATE_ROOT = "skills";
    private static final SkillTemplate[] TEMPLATES = {
            new SkillTemplate("core-rules", "核心规范",
                    "处理软件工程任务的通用规范：沟通、编码纪律、安全、工具与项目规则。",
                    "核心行为规范 · 适配 OpenCode"),
            new SkillTemplate("project-rules", "项目规则生成",
                    "创建或更新 AGENTS.md / CLAUDE.md，提炼构建、测试、架构和仓库约定。",
                    "项目规则 · AGENTS.md"),
            new SkillTemplate("plan-mode", "只读规划",
                    "先探索代码库、比较方案并给出实施计划，不修改文件。",
                    "规划模式 · 不改文件"),
            new SkillTemplate("goal-loop", "目标自主循环",
                    "围绕一个跨回合目标持续推进，按证据验收，避免缩小目标。",
                    "长期目标 · 完成审计"),
            new SkillTemplate("commit-message", "Git 提交信息",
                    "根据 git diff 生成一行 Conventional Commits 提交信息。",
                    "Git · Conventional Commits"),
            new SkillTemplate("subagent", "子代理协作",
                    "拆分可独立完成的工作、编写子代理指令并整合结果。",
                    "子代理 · 任务拆分"),
            new SkillTemplate("container-layout", "容器目录规范",
                    "决定文件放哪、判断路径能否删除时使用：分区、寿命与禁区。",
                    "路径分区 · 寿命与禁区"),
            new SkillTemplate("agent-hygiene", "收工清理",
                    "会话结束前清理临时文件、停掉进程，只留下成果。",
                    "临时文件 · 收工检查")
    };

    private final Context context;

    public SkillStore(Context context) {
        this.context = context.getApplicationContext();
    }

    /** OpenCode's global skill directory inside the Ubuntu rootfs. */
    public static File skillsDir(Context context) {
        return new File(UbuntuInstaller.rootfsDir(context), "root/.config/opencode/skills");
    }

    /** Bundled templates shown in the skill manager; none are installed automatically. */
    public List<SkillTemplate> listTemplates() {
        List<SkillTemplate> result = new ArrayList<>();
        Collections.addAll(result, TEMPLATES);
        return result;
    }

    public SkillTemplate findTemplate(String id) {
        if (id == null) return null;
        for (SkillTemplate template : TEMPLATES) {
            if (template.id.equals(id)) return template;
        }
        return null;
    }

    public boolean templateInstalled(String id) {
        File root = skillsDir(context);
        File directory = new File(root, id);
        if (findSkillFile(directory) != null) return true;
        return new File(root, id + ".md").isFile();
    }

    /** Copy one bundled template into the global skills directory. */
    public synchronized void installTemplate(String id) throws Exception {
        SkillTemplate template = findTemplate(id);
        if (template == null) throw new IllegalArgumentException("内置模板不存在");
        File root = skillsDir(context);
        if (!root.isDirectory() && !root.mkdirs()) throw new IllegalStateException("无法创建技能目录");
        File target = new File(root, template.id);
        if (target.exists() || templateInstalled(template.id)) {
            throw new IllegalStateException("技能 ID 已存在");
        }
        boolean created = false;
        try {
            copyAssets(TEMPLATE_ROOT + "/" + template.id, target);
            created = true;
            if (findSkillFile(target) == null) {
                throw new IllegalStateException("内置模板缺少 SKILL.md");
            }
        } catch (Throwable failure) {
            if (created || target.exists()) deleteTree(target);
            throw failure;
        }
    }

    public synchronized List<SkillProfile> list() {
        File root = skillsDir(context);
        List<SkillProfile> result = new ArrayList<>();
        if (!root.isDirectory()) return result;
        Set<String> ids = new HashSet<>();
        scan(root, root, 0, result, ids);
        Collections.sort(result, new Comparator<SkillProfile>() {
            @Override
            public int compare(SkillProfile left, SkillProfile right) {
                return left.displayName().compareToIgnoreCase(right.displayName());
            }
        });
        return result;
    }

    public synchronized SkillProfile find(String id) {
        if (id == null || id.isEmpty()) return null;
        for (SkillProfile profile : list()) {
            if (profile.id.equals(id)) return profile;
        }
        return null;
    }

    public synchronized void save(SkillProfile profile, boolean create) throws Exception {
        if (profile == null) throw new IllegalArgumentException("技能为空");
        String id = profile.id == null ? "" : profile.id.trim();
        if (id.isEmpty()) throw new IllegalArgumentException("技能 ID 不能为空");
        if (create && !isValidId(id)) {
            throw new IllegalArgumentException("技能 ID 只能使用小写字母、数字和 -");
        }
        String instructions = profile.instructions == null ? "" : profile.instructions.trim();
        if (instructions.isEmpty()) throw new IllegalArgumentException("指令正文不能为空");
        String description = profile.description == null ? "" : profile.description.trim();
        if (description.isEmpty()) throw new IllegalArgumentException("描述不能为空");

        File root = skillsDir(context);
        if (!root.isDirectory() && !root.mkdirs()) {
            throw new IllegalStateException("无法创建技能目录");
        }

        File file;
        File directory;
        if (create) {
            directory = new File(root, id);
            if (directory.exists()) throw new IllegalStateException("技能 ID 已存在");
            if (!directory.mkdirs()) throw new IllegalStateException("无法创建技能目录");
            file = new File(directory, SKILL_FILE);
        } else {
            file = profile.file;
            directory = profile.directory;
            if (file == null || !file.isFile()) throw new IllegalStateException("技能文件不存在");
            if (!isInside(file, root)) throw new IllegalStateException("技能路径不合法");
        }

        profile.id = id;
        profile.name = profile.name == null || profile.name.trim().isEmpty()
                ? id : profile.name.trim();
        profile.description = description;
        profile.instructions = instructions;
        profile.file = file;
        profile.directory = profile.flatFile ? null : directory;
        writeText(file, serialize(profile));
    }

    public synchronized void setEnabled(String id, boolean enabled) throws Exception {
        SkillProfile profile = find(id);
        if (profile == null) throw new IllegalStateException("技能不存在");
        profile.disabled = !enabled;
        writeText(profile.file, serialize(profile));
    }

    public synchronized void delete(String id) throws Exception {
        SkillProfile profile = find(id);
        if (profile == null) throw new IllegalStateException("技能不存在");
        File root = skillsDir(context);
        if (!isInside(profile.file, root)) throw new IllegalStateException("技能路径不合法");
        if (profile.flatFile) {
            if (!profile.file.delete() && profile.file.exists()) {
                throw new IllegalStateException("删除技能文件失败");
            }
            return;
        }
        File directory = profile.directory;
        if (directory == null || !directory.isDirectory()
                || findSkillFile(directory) == null) {
            throw new IllegalStateException("技能目录不合法");
        }
        if (!deleteTree(directory)) throw new IllegalStateException("删除技能目录失败");
    }

    public static boolean isValidId(String id) {
        if (id == null) return false;
        String value = id.trim();
        if (value.isEmpty() || value.length() > 64) return false;
        return value.matches("[a-z0-9]+(?:-[a-z0-9]+)*");
    }

    public static String template(String id) {
        return "# " + id + "\n\n"
                + "## 适用场景\n\n"
                + "说明什么时候应该使用这个技能。\n\n"
                + "## 做法\n\n"
                + "1. 第一步\n"
                + "2. 第二步\n"
                + "3. 完成后向用户汇报结果\n";
    }

    private void scan(File dir, File root, int depth, List<SkillProfile> result, Set<String> ids) {
        if (depth > MAX_DEPTH || dir == null || !dir.isDirectory()) return;
        File skillFile = dir.equals(root) ? null : findSkillFile(dir);
        if (skillFile != null) {
            addSkill(skillFile, dir.getName(), dir, result, ids);
            return;
        }

        File[] children = dir.listFiles();
        if (children == null) return;
        java.util.Arrays.sort(children, new Comparator<File>() {
            @Override
            public int compare(File left, File right) {
                return left.getName().compareToIgnoreCase(right.getName());
            }
        });
        for (File child : children) {
            if (child.isFile()) {
                if (!dir.equals(root)) continue;
                String name = child.getName();
                if (name.startsWith(".") || !name.toLowerCase().endsWith(".md")) continue;
                if (name.equalsIgnoreCase(SKILL_FILE)) continue;
                addSkill(child, name.substring(0, name.length() - 3), null, result, ids);
            }
        }
        for (File child : children) {
            if (!child.isDirectory()) continue;
            String name = child.getName();
            if (name.startsWith(".") || name.equalsIgnoreCase("node_modules")) continue;
            scan(child, root, depth + 1, result, ids);
        }
    }

    private void addSkill(File file, String id, File directory,
                          List<SkillProfile> result, Set<String> ids) {
        if (id == null || id.isEmpty() || !ids.add(id)) return;
        try {
            SkillProfile profile = read(file, id, directory);
            if (profile != null) result.add(profile);
        } catch (Throwable failure) {
            Log.w(TAG, "Cannot read skill " + file.getAbsolutePath(), failure);
        }
    }

    private SkillProfile read(File file, String id, File directory) throws Exception {
        String text = readText(file);
        Parsed parsed = parse(text);
        SkillProfile profile = new SkillProfile(id);
        profile.name = parsed.name.isEmpty() ? id : parsed.name;
        profile.description = parsed.description;
        profile.instructions = parsed.body;
        profile.disabled = parsed.disabled;
        profile.extraFrontmatter = parsed.extra;
        profile.file = file;
        profile.directory = directory;
        profile.flatFile = directory == null;
        return profile;
    }

    private static File findSkillFile(File directory) {
        File exact = new File(directory, SKILL_FILE);
        if (exact.isFile()) return exact;
        File[] children = directory.listFiles();
        if (children == null) return null;
        for (File child : children) {
            if (child.isFile() && child.getName().equalsIgnoreCase(SKILL_FILE)) return child;
        }
        return null;
    }

    private void copyAssets(String assetPath, File target) throws Exception {
        AssetManager assets = context.getAssets();
        String[] children = assets.list(assetPath);
        if (children == null || children.length == 0) {
            File parent = target.getParentFile();
            if (parent != null && !parent.isDirectory() && !parent.mkdirs()) {
                throw new IllegalStateException("无法创建技能目录");
            }
            try (InputStream input = assets.open(assetPath);
                 FileOutputStream output = new FileOutputStream(target)) {
                byte[] buffer = new byte[8192];
                int read;
                while ((read = input.read(buffer)) > 0) {
                    output.write(buffer, 0, read);
                }
                output.getFD().sync();
            }
            return;
        }
        if (!target.isDirectory() && !target.mkdirs()) {
            throw new IllegalStateException("无法创建技能目录");
        }
        for (String child : children) {
            copyAssets(assetPath + "/" + child, new File(target, child));
        }
    }

    private static String readText(File file) throws Exception {
        long length = Math.min(file.length(), MAX_SKILL_BYTES);
        byte[] bytes = new byte[(int) Math.max(1, length)];
        int read;
        try (FileInputStream input = new FileInputStream(file)) {
            read = input.read(bytes);
        }
        return new String(bytes, 0, Math.max(0, read), StandardCharsets.UTF_8);
    }

    private static void writeText(File file, String text) throws Exception {
        File parent = file.getParentFile();
        if (parent != null && !parent.isDirectory() && !parent.mkdirs()) {
            throw new IllegalStateException("无法创建技能目录");
        }
        try (FileOutputStream output = new FileOutputStream(file)) {
            output.write(text.getBytes(StandardCharsets.UTF_8));
            output.getFD().sync();
        }
    }

    private static String serialize(SkillProfile profile) {
        StringBuilder out = new StringBuilder();
        out.append("---\n");
        out.append("name: ").append(quote(profile.displayName())).append('\n');
        out.append("description: ").append(quote(profile.description)).append('\n');
        if (profile.disabled) out.append("disable-model-invocation: true\n");
        String extra = profile.extraFrontmatter == null ? "" : profile.extraFrontmatter.trim();
        if (!extra.isEmpty()) out.append(extra).append('\n');
        out.append("---\n");
        out.append(profile.instructions == null ? "" : profile.instructions.trim());
        out.append('\n');
        return out.toString();
    }

    private static String quote(String value) {
        String text = value == null ? "" : value;
        StringBuilder out = new StringBuilder(text.length() + 8);
        out.append('"');
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c == '\\' || c == '"') out.append('\\').append(c);
            else if (c == '\r') {
                // ignore CR, normalized below
            } else if (c == '\n') out.append(' ');
            else out.append(c);
        }
        out.append('"');
        return out.toString();
    }

    private static Parsed parse(String text) {
        Parsed parsed = new Parsed();
        String normalized = text == null ? "" : text.replace("\r\n", "\n").replace('\r', '\n');
        if (!normalized.startsWith("---\n")) {
            parsed.body = normalized.trim();
            return parsed;
        }
        int end = normalized.indexOf("\n---", 3);
        if (end < 3) {
            parsed.body = normalized.trim();
            return parsed;
        }
        String front = end <= 4 ? "" : normalized.substring(4, end);
        String body = normalized.substring(end + 4);
        if (body.startsWith("\n")) body = body.substring(1);
        parsed.body = body.trim();

        List<String> extras = new ArrayList<>();
        List<String> metadata = new ArrayList<>();
        boolean inMetadata = false;
        String[] lines = front.split("\n", -1);
        for (String line : lines) {
            String trimmed = line.trim();
            boolean topLevel = line.isEmpty() || !Character.isWhitespace(line.charAt(0));
            if (topLevel) {
                if (inMetadata) {
                    flushMetadata(extras, metadata);
                    metadata.clear();
                    inMetadata = false;
                }
                if (trimmed.isEmpty() || trimmed.startsWith("#")) {
                    extras.add(line);
                } else if (trimmed.startsWith("name:")) {
                    parsed.name = unquote(trimmed.substring(5).trim());
                } else if (trimmed.startsWith("description:")) {
                    parsed.description = unquote(trimmed.substring(12).trim());
                } else if (trimmed.startsWith("disable-model-invocation:")) {
                    parsed.disabled = isTrue(trimmed.substring(trimmed.indexOf(':') + 1).trim());
                } else if (trimmed.equals("metadata:")) {
                    inMetadata = true;
                } else {
                    extras.add(line);
                }
            } else if (inMetadata) {
                if (trimmed.startsWith("opencode/autoinvoke:")) {
                    boolean autoinvoke = !isFalse(trimmed.substring(20).trim());
                    if (!autoinvoke) parsed.disabled = true;
                } else {
                    metadata.add(line);
                }
            } else {
                extras.add(line);
            }
        }
        if (inMetadata) flushMetadata(extras, metadata);
        parsed.extra = join(extras).trim();
        return parsed;
    }

    private static void flushMetadata(List<String> extras, List<String> metadata) {
        if (metadata.isEmpty()) return;
        extras.add("metadata:");
        extras.addAll(metadata);
    }

    private static String join(List<String> lines) {
        StringBuilder out = new StringBuilder();
        for (String line : lines) {
            if (out.length() > 0) out.append('\n');
            out.append(line);
        }
        return out.toString();
    }

    private static boolean isTrue(String value) {
        return "true".equalsIgnoreCase(value) || "yes".equalsIgnoreCase(value)
                || "on".equalsIgnoreCase(value) || "1".equals(value);
    }

    private static boolean isFalse(String value) {
        return "false".equalsIgnoreCase(value) || "no".equalsIgnoreCase(value)
                || "off".equalsIgnoreCase(value) || "0".equals(value);
    }

    private static String unquote(String value) {
        String text = value == null ? "" : value.trim();
        if (text.length() >= 2) {
            char first = text.charAt(0);
            char last = text.charAt(text.length() - 1);
            if ((first == '"' && last == '"') || (first == '\'' && last == '\'')) {
                text = text.substring(1, text.length() - 1);
                if (first == '"') {
                    text = text.replace("\\\"", "\"").replace("\\\\", "\\");
                }
            }
        }
        return text;
    }

    private static boolean isInside(File file, File root) {
        try {
            String parent = root.getCanonicalPath();
            String child = file.getCanonicalPath();
            return child.startsWith(parent + File.separator) && !child.equals(parent);
        } catch (Throwable failure) {
            return false;
        }
    }

    private static boolean deleteTree(File file) {
        if (file == null || !file.exists()) return true;
        if (file.isDirectory()) {
            File[] children = file.listFiles();
            if (children != null) {
                for (File child : children) {
                    if (!deleteTree(child)) return false;
                }
            }
        }
        return file.delete() || !file.exists();
    }

    private static final class Parsed {
        String name = "";
        String description = "";
        String body = "";
        String extra = "";
        boolean disabled;
    }
}
