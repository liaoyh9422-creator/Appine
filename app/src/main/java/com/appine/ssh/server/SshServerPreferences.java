package com.appine.ssh.server;

import android.content.Context;
import android.content.SharedPreferences;

/** SSH server preferences. Password is stored encrypted through Android Keystore. */
public final class SshServerPreferences {
    private static final String PREFS = "appine_ssh_server";
    private static final String KEY_ENABLED = "ssh_server_enabled";
    private static final String KEY_PORT = "ssh_server_port";
    private static final String KEY_KEYS = "ssh_server_authorized_keys";
    private static final String KEY_PASSWORD_AUTH = "ssh_server_password_auth_enabled";
    private static final String KEY_PASSWORD = "ssh_server_password";

    private final SharedPreferences prefs;
    private final SshServerSecrets secrets = new SshServerSecrets();

    public SshServerPreferences(Context context) {
        prefs = context.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    public boolean enabled() {
        return prefs.getBoolean(KEY_ENABLED, false);
    }

    public void setEnabled(boolean enabled) {
        prefs.edit().putBoolean(KEY_ENABLED, enabled).apply();
    }

    public int port() {
        return Math.max(1024, Math.min(65535, prefs.getInt(KEY_PORT, 8022)));
    }

    public void setPort(int port) {
        prefs.edit().putInt(KEY_PORT, port).apply();
    }

    public String authorizedKeys() {
        return prefs.getString(KEY_KEYS, "");
    }

    public void setAuthorizedKeys(String keys) {
        prefs.edit().putString(KEY_KEYS, keys == null ? "" : keys).apply();
    }

    public boolean passwordAuthEnabled() {
        return prefs.getBoolean(KEY_PASSWORD_AUTH, false);
    }

    public void setPasswordAuthEnabled(boolean enabled) {
        prefs.edit().putBoolean(KEY_PASSWORD_AUTH, enabled).apply();
    }

    public boolean passwordConfigured() {
        String value = prefs.getString(KEY_PASSWORD, "");
        return value != null && !value.isEmpty();
    }

    public String readPassword() {
        String value = prefs.getString(KEY_PASSWORD, "");
        if (value == null || value.isEmpty()) return null;
        return secrets.decrypt(value);
    }

    public void setPassword(String password) {
        if (password == null) {
            prefs.edit().remove(KEY_PASSWORD).apply();
        } else {
            prefs.edit().putString(KEY_PASSWORD, secrets.encrypt(password)).apply();
        }
    }
}
