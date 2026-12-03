package com.appine.environment;

/** One user-managed Linux environment variable. */
public final class EnvironmentVariable {
    public final String id;
    public final String key;
    public final String value;
    public final String note;
    public final long createdAt;

    public EnvironmentVariable(String id, String key, String value, String note, long createdAt) {
        this.id = id;
        this.key = key;
        this.value = value == null ? "" : value;
        this.note = note == null ? "" : note;
        this.createdAt = createdAt;
    }
}
