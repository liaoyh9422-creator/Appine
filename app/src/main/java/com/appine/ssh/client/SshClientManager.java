package com.appine.ssh.client;

import android.content.Context;

/** Static facade used by the settings page and TerminalService. */
public final class SshClientManager {
    private SshClientManager() {
    }

    public static RemoteServerStore store(Context context) {
        return RemoteServerStore.get(context);
    }

    public static String save(Context context, RemoteServer server, SshCredentials credentials) {
        return store(context).save(server, credentials);
    }

    public static String remove(Context context, String id) {
        return store(context).remove(id);
    }

    public static SshRemoteSession openSession(Context context, String id, int columns, int rows)
            throws Exception {
        RemoteServer server = store(context).server(id);
        SshCredentials credentials = store(context).credentials(id);
        if (server == null || credentials == null) throw new IllegalStateException("SSH 连接档案已移除");
        return SshRemoteSession.open(server, credentials, columns, rows);
    }
}
