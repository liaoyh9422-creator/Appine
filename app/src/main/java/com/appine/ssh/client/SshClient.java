package com.appine.ssh.client;

import android.util.Base64;

import com.jcraft.jsch.ChannelSftp;
import com.jcraft.jsch.HostKey;
import com.jcraft.jsch.HostKeyRepository;
import com.jcraft.jsch.JSch;
import com.jcraft.jsch.Session;
import com.jcraft.jsch.UserInfo;

import java.security.MessageDigest;
import java.util.Arrays;

/** JSch connection, host-key pinning and connection test. */
public final class SshClient {
    public static final class HostKeyConfirmationRequired extends Exception {
        public final String fingerprint;

        public HostKeyConfirmationRequired(String fingerprint) {
            super("请核对服务器主机指纹");
            this.fingerprint = fingerprint;
        }
    }

    public static final class SshConnectionException extends Exception {
        public SshConnectionException(String message) {
            super(message);
        }
    }

    private static final int CONNECT_TIMEOUT_MS = 15_000;

    public Session connect(RemoteServer server, SshCredentials credentials) throws Exception {
        String validation = server.validationError();
        if (validation != null) throw new IllegalArgumentException(validation);
        if (credentials == null || credentials.secret.trim().isEmpty()) {
            throw new IllegalArgumentException("请输入密码或私钥");
        }
        JSch client = new JSch();
        final String[] observed = new String[1];
        client.setHostKeyRepository(new HostKeyRepository() {
            @Override
            public int check(String host, byte[] key) {
                observed[0] = fingerprint(key);
                return server.fingerprint.equals(observed[0])
                        ? HostKeyRepository.OK : HostKeyRepository.CHANGED;
            }

            @Override
            public void add(HostKey key, UserInfo ui) {
            }

            @Override
            public void remove(String host, String type) {
            }

            @Override
            public void remove(String host, String type, byte[] key) {
            }

            @Override
            public String getKnownHostsRepositoryID() {
                return "appine-pinned-host";
            }

            @Override
            public HostKey[] getHostKey() {
                return new HostKey[0];
            }

            @Override
            public HostKey[] getHostKey(String host, String type) {
                return new HostKey[0];
            }
        });
        byte[] secret = credentials.secret.getBytes("UTF-8");
        byte[] phrase = credentials.passphrase.getBytes("UTF-8");
        try {
            if (server.authentication == RemoteServer.Authentication.PRIVATE_KEY) {
                client.addIdentity(server.id, secret, null, phrase.length == 0 ? null : phrase);
            }
            Session session = client.getSession(server.username, server.host, server.port);
            session.setConfig("StrictHostKeyChecking", "yes");
            session.setConfig("PreferredAuthentications",
                    server.authentication == RemoteServer.Authentication.PASSWORD
                            ? "password" : "publickey");
            if (server.authentication == RemoteServer.Authentication.PASSWORD) {
                session.setPassword(credentials.secret);
            }
            session.setTimeout(30_000);
            session.setServerAliveInterval(15_000);
            try {
                session.connect(CONNECT_TIMEOUT_MS);
                return session;
            } catch (Throwable failure) {
                try { session.disconnect(); } catch (Throwable ignored) {}
                if (observed[0] != null && server.fingerprint.isEmpty()) {
                    throw new HostKeyConfirmationRequired(observed[0]);
                }
                if (observed[0] != null && !server.fingerprint.equals(observed[0])) {
                    throw new SshConnectionException("服务器主机指纹已变化，拒绝连接");
                }
                throw new SshConnectionException(failureMessage(failure));
            }
        } finally {
            Arrays.fill(secret, (byte) 0);
            Arrays.fill(phrase, (byte) 0);
            client.removeAllIdentity();
        }
    }

    public void test(RemoteServer server, SshCredentials credentials) throws Exception {
        Session session = null;
        ChannelSftp channel = null;
        try {
            session = connect(server, credentials);
            channel = (ChannelSftp) session.openChannel("sftp");
            channel.connect(CONNECT_TIMEOUT_MS);
            if (!channel.stat(server.workspace).isDir()) {
                throw new SshConnectionException("远程工作目录不存在或不是目录");
            }
        } catch (HostKeyConfirmationRequired | SshConnectionException failure) {
            throw failure;
        } catch (Throwable failure) {
            throw new SshConnectionException(failureMessage(failure));
        } finally {
            if (channel != null) {
                try { channel.disconnect(); } catch (Throwable ignored) {}
            }
            if (session != null) {
                try { session.disconnect(); } catch (Throwable ignored) {}
            }
        }
    }

    public static String fingerprint(byte[] key) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(key);
            return "SHA256:" + Base64.encodeToString(digest, Base64.NO_WRAP | Base64.NO_PADDING);
        } catch (Throwable failure) {
            return "";
        }
    }

    private static String failureMessage(Throwable failure) {
        String text = failure == null ? "" : String.valueOf(failure.getMessage());
        String name = failure == null ? "" : failure.getClass().getSimpleName();
        String lower = text.toLowerCase();
        if (text.contains("指纹") || text.contains("HostKey")) {
            return "服务器主机指纹已变化，拒绝连接";
        }
        if (name.contains("SocketTimeout") || lower.contains("timeout") || lower.contains("timed out")) {
            return "TCP 连接超时：未能在时限内连上 SSH 端口。若开启了 VPN 或分应用代理，局域网流量可能被送进隧道";
        }
        if (name.contains("ConnectException") || lower.contains("connection refused")) {
            return "TCP 连接被拒绝：目标端口没有接受连接";
        }
        if (name.contains("NoRouteToHost") || lower.contains("no route to host")
                || lower.contains("network is unreachable")) {
            return "TCP 无法到达目标主机：请确认与服务器处于同一网络";
        }
        if (lower.contains("auth fail") || lower.contains("userauth")
                || lower.contains("invalid privatekey")) {
            return "认证失败：请检查用户名、密码或私钥";
        }
        if (lower.contains("sftp") || lower.contains("远程工作目录")) {
            return "SFTP 或远程工作目录不可用：请确认 SFTP 子系统已开启，且工作目录存在并是目录";
        }
        return "连接失败：请检查网络、认证信息、主机指纹和远程目录";
    }
}
