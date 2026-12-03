package com.appine.ssh.client;

import java.util.UUID;

/** Saved SSH server connection, aligned with TaiXu's RemoteServer model. */
public final class RemoteServer {
    public enum Authentication { PASSWORD, PRIVATE_KEY }

    public final String id;
    public final String name;
    public final String host;
    public final int port;
    public final String username;
    public final Authentication authentication;
    public final String workspace;
    public final String fingerprint;

    public RemoteServer(String id, String name, String host, int port, String username,
                        Authentication authentication, String workspace, String fingerprint) {
        this.id = id;
        this.name = name;
        this.host = host;
        this.port = port;
        this.username = username;
        this.authentication = authentication == null ? Authentication.PASSWORD : authentication;
        this.workspace = workspace;
        this.fingerprint = fingerprint == null ? "" : fingerprint;
    }

    public RemoteServer withFingerprint(String value) {
        return new RemoteServer(id, name, host, port, username, authentication, workspace, value);
    }

    public String distributionId() {
        return "ssh:" + id;
    }

    /** Returns the first validation error, or null. */
    public String validationError() {
        if (id == null || !id.matches("[A-Za-z0-9-]{1,80}")) return "非法服务器标识";
        if (name == null || name.trim().isEmpty() || name.length() > 100) return "请输入服务器名称";
        if (host == null || host.trim().isEmpty() || host.length() > 253
                || host.matches(".*[\\s\\u0000].*")) return "请输入有效主机地址";
        if (port < 1 || port > 65535) return "端口必须为 1–65535";
        if (username == null || username.trim().isEmpty()
                || username.matches(".*[\\s\\u0000].*")) return "请输入有效用户名";
        if (workspace == null || !workspace.startsWith("/") || "/".equals(workspace)
                || workspace.contains("\u0000")) return "工作区必须是服务器上的绝对目录，不能为根目录";
        for (String part : workspace.split("/")) {
            if ("..".equals(part)) return "工作区不允许包含 ..";
        }
        return null;
    }

    public static RemoteServer create(String name, String host, int port, String username,
                                      Authentication authentication, String workspace) {
        return new RemoteServer(UUID.randomUUID().toString(), name, host, port, username,
                authentication, workspace, "");
    }
}
