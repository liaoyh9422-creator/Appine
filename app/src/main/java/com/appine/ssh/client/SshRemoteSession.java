package com.appine.ssh.client;

import com.jcraft.jsch.ChannelExec;
import com.jcraft.jsch.Session;

import java.io.InputStream;
import java.io.OutputStream;
import java.io.SequenceInputStream;

/** Interactive remote PTY over JSch, matching TaiXu's SshLinuxSession. */
public final class SshRemoteSession {
    private final Session session;
    private final ChannelExec channel;
    private final InputStream output;
    private final OutputStream input;
    private volatile boolean closed;

    private SshRemoteSession(Session session, ChannelExec channel) throws Exception {
        this.session = session;
        this.channel = channel;
        this.output = new SequenceInputStream(channel.getInputStream(), channel.getErrStream());
        this.input = channel.getOutputStream();
    }

    public static SshRemoteSession open(RemoteServer server, SshCredentials credentials,
                                        int columns, int rows) throws Exception {
        SshClient client = new SshClient();
        Session session = null;
        ChannelExec channel = null;
        try {
            session = client.connect(server, credentials);
            channel = (ChannelExec) session.openChannel("exec");
            channel.setPty(true);
            channel.setPtyType("xterm-256color");
            channel.setPtySize(Math.max(20, columns), Math.max(5, rows), 0, 0);
            channel.setCommand("cd -- " + quote(server.workspace) + " && /bin/bash -i");
            channel.connect(15_000);
            return new SshRemoteSession(session, channel);
        } catch (Throwable failure) {
            if (channel != null) {
                try { channel.disconnect(); } catch (Throwable ignored) {}
            }
            if (session != null) {
                try { session.disconnect(); } catch (Throwable ignored) {}
            }
            throw failure;
        }
    }

    public boolean isAlive() {
        return !closed && channel.isConnected() && !channel.isClosed();
    }

    public int read(byte[] buffer, int offset, int length) throws Exception {
        return output.read(buffer, offset, length);
    }

    public void write(byte[] buffer, int offset, int length) throws Exception {
        synchronized (input) {
            input.write(buffer, offset, length);
            input.flush();
        }
    }

    public void resize(int columns, int rows) {
        try {
            channel.setPtySize(Math.max(20, columns), Math.max(5, rows), 0, 0);
        } catch (Throwable ignored) {}
    }

    public int exitCode() {
        try { return channel.getExitStatus(); } catch (Throwable ignored) { return -1; }
    }

    public void interrupt() {
        try { channel.sendSignal("INT"); } catch (Throwable ignored) {}
    }

    public synchronized void close() {
        if (closed) return;
        boolean alive = channel.isConnected() && !channel.isClosed();
        closed = true;
        try { if (alive) channel.sendSignal("TERM"); } catch (Throwable ignored) {}
        try { channel.disconnect(); } catch (Throwable ignored) {}
        try { session.disconnect(); } catch (Throwable ignored) {}
    }

    private static String quote(String value) {
        if (value == null) return "''";
        return "'" + value.replace("'", "'\\''") + "'";
    }
}
