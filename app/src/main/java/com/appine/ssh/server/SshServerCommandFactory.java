package com.appine.ssh.server;

import android.util.Base64;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

/** Commands and validation for the OpenSSH server inside the Ubuntu rootfs. */
public final class SshServerCommandFactory {
    public static final int DEFAULT_PORT = 8022;
    public static final int MIN_PASSWORD = 8;
    public static final int MAX_PASSWORD = 128;
    public static final int MAX_KEYS = 20;
    public static final int MAX_KEYS_BYTES = 16 * 1024;

    private static final Pattern KEY = Pattern.compile(
            "^(ssh-ed25519|ssh-rsa|ecdsa-sha2-nistp(?:256|384|521)|"
                    + "sk-ssh-ed25519@openssh\\.com|sk-ecdsa-sha2-nistp256@openssh\\.com) "
                    + "[A-Za-z0-9+/]+={0,3}(?: [^\\r\\n]*)?$");

    private SshServerCommandFactory() {
    }

    public static String installCommand() {
        return "set -eu\n"
                + "if command -v sshd >/dev/null 2>&1 && ! ldd \"$(command -v sshd)\" 2>&1 | grep -q 'not found'; then exit 0; fi\n"
                + "export DEBIAN_FRONTEND=noninteractive\n"
                + "apt-get update -y\n"
                + "apt-get install -y --no-install-recommends openssh-server\n"
                + "command -v sshd >/dev/null 2>&1";
    }

    public static String normalizeAuthorizedKeys(String value) {
        String raw = value == null ? "" : value;
        if (raw.getBytes(StandardCharsets.UTF_8).length > MAX_KEYS_BYTES) {
            return "SSH 公钥内容过长";
        }
        Set<String> lines = new LinkedHashSet<>();
        for (String line : raw.split("\n")) {
            String trimmed = line.trim();
            if (trimmed.isEmpty()) continue;
            if (!KEY.matcher(trimmed).matches()) {
                return "SSH 公钥格式无效：" + take(trimmed, 32);
            }
            lines.add(trimmed);
        }
        if (lines.size() > MAX_KEYS) return "最多允许 " + MAX_KEYS + " 个 SSH 公钥";
        return String.join("\n", lines);
    }

    public static String normalizePassword(String value) {
        if (value == null || value.length() < MIN_PASSWORD || value.length() > MAX_PASSWORD) {
            return "SSH 密码长度必须在 " + MIN_PASSWORD + ".." + MAX_PASSWORD + " 个字符之间";
        }
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (Character.isISOControl(c) || c == ':') {
                return "SSH 密码不能包含控制字符或冒号";
            }
        }
        return value;
    }

    public static String configureCommand(int port, String authorizedKeys, String password,
                                          String listenAddress) {
        String keys = normalizeAuthorizedKeys(authorizedKeys);
        if (keys.startsWith("SSH 公钥")) throw new IllegalArgumentException(keys);
        boolean passwordAuth = password != null;
        String permitRootLogin = passwordAuth ? "yes" : "prohibit-password";
        String sshdConfig =
                "Port " + port + "\n"
                        + "ListenAddress " + (listenAddress == null ? "0.0.0.0" : listenAddress) + "\n"
                        + "Protocol 2\n"
                        + "HostKey /etc/ssh/ssh_host_ed25519_key\n"
                        + "HostKey /etc/ssh/ssh_host_rsa_key\n"
                        + "PermitRootLogin " + permitRootLogin + "\n"
                        + "PubkeyAuthentication yes\n"
                        + "AuthorizedKeysFile .ssh/authorized_keys\n"
                        + "PasswordAuthentication " + (passwordAuth ? "yes" : "no") + "\n"
                        + "KbdInteractiveAuthentication no\n"
                        + "ChallengeResponseAuthentication no\n"
                        + "PermitEmptyPasswords no\n"
                        + "UsePAM no\n"
                        + "X11Forwarding no\n"
                        + "AllowAgentForwarding no\n"
                        + "AllowTcpForwarding yes\n"
                        + "GatewayPorts no\n"
                        + "PermitUserEnvironment no\n"
                        + "UseDNS no\n"
                        + "TCPKeepAlive yes\n"
                        + "PidFile /tmp/appine-sshd.pid\n"
                        + "Subsystem sftp internal-sftp\n"
                        + "ClientAliveInterval 60\n"
                        + "ClientAliveCountMax 3\n"
                        + "LoginGraceTime 30\n"
                        + "MaxAuthTries 5\n"
                        + "LogLevel VERBOSE\n";
        String keysBase64 = base64((keys + "\n").getBytes(StandardCharsets.UTF_8));
        String configBase64 = base64(sshdConfig.getBytes(StandardCharsets.UTF_8));
        String passwordCommand = "";
        if (password != null) {
            String credential = base64(("root:" + password + "\n").getBytes(StandardCharsets.UTF_8));
            passwordCommand = "printf '%s' '" + credential + "' | base64 -d | chpasswd\n";
        }
        return "set -eu\n"
                + "umask 077\n"
                + "grep -q '^sshd:' /etc/group || groupadd --system sshd\n"
                + "grep -q '^sshd:' /etc/passwd || useradd --system --gid sshd --home-dir /run/sshd --no-create-home --shell /usr/sbin/nologin sshd\n"
                + "mkdir -p /root/.ssh /run/sshd /etc/ssh\n"
                + "printf '%s' '" + keysBase64 + "' | base64 -d > /root/.ssh/authorized_keys\n"
                + "printf '%s' '" + configBase64 + "' | base64 -d > /etc/ssh/appine_sshd_config\n"
                + "chmod 700 /root/.ssh\n"
                + "chmod 600 /root/.ssh/authorized_keys /etc/ssh/appine_sshd_config\n"
                + passwordCommand
                + "ssh-keygen -A\n"
                + "SSHD=$(command -v sshd)\n"
                + "\"$SSHD\" -t -f /etc/ssh/appine_sshd_config\n";
    }

    public static String startCommand() {
        return "SSHD=$(command -v sshd); exec \"$SSHD\" -D -e -f /etc/ssh/appine_sshd_config";
    }

    public static String cleanupCommand() {
        return "if command -v pkill >/dev/null 2>&1; then\n"
                + "  pkill -f 'ssh[d] .*appine_sshd_config' 2>/dev/null || true\n"
                + "fi\n"
                + "if test -f /tmp/appine-sshd.pid; then\n"
                + "  kill \"$(cat /tmp/appine-sshd.pid 2>/dev/null)\" 2>/dev/null || true\n"
                + "fi\n"
                + "sleep 0.2\n"
                + "if command -v pkill >/dev/null 2>&1; then\n"
                + "  pkill -9 -f 'ssh[d] .*appine_sshd_config' 2>/dev/null || true\n"
                + "fi";
    }

    private static String base64(byte[] bytes) {
        return Base64.encodeToString(bytes, Base64.NO_WRAP);
    }

    private static String take(String value, int max) {
        return value.length() <= max ? value : value.substring(0, max);
    }
}
