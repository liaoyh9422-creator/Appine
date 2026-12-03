package com.appine.plugin;

import java.io.File;

public final class InstalledPlugin {
    public final PluginManifest manifest;
    public final boolean installed;
    public final String error;
    public final long installedAt;
    public final File versionDir;
    public final File dataDir;
    public final File stateFile;
    public final File logFile;

    InstalledPlugin(PluginManifest manifest, boolean installed, String error, long installedAt,
                    File versionDir, File dataDir, File stateFile, File logFile) {
        this.manifest = manifest;
        this.installed = installed;
        this.error = error;
        this.installedAt = installedAt;
        this.versionDir = versionDir;
        this.dataDir = dataDir;
        this.stateFile = stateFile;
        this.logFile = logFile;
    }
}
