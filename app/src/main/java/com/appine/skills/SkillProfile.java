package com.appine.skills;

import java.io.File;

/** One directory-based OpenCode skill, backed by a SKILL.md file. */
public final class SkillProfile {
    public String id;
    public String name;
    public String description;
    public String instructions;
    public boolean disabled;
    /** Unknown frontmatter lines kept when the skill is edited. */
    public String extraFrontmatter = "";
    /** Null for a flat skill such as skills/review.md. */
    public File directory;
    public File file;
    public boolean flatFile;

    public SkillProfile(String id) {
        this.id = id == null ? "" : id;
    }

    public String displayName() {
        return name == null || name.trim().isEmpty() ? id : name;
    }
}
