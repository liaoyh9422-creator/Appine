package com.appine.skills;

/** A read-only skill template bundled in the APK and installed on demand. */
public final class SkillTemplate {
    public final String id;
    public final String name;
    public final String description;
    public final String detail;

    public SkillTemplate(String id, String name, String description, String detail) {
        this.id = id;
        this.name = name;
        this.description = description;
        this.detail = detail;
    }
}
