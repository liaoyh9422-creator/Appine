package com.appine.ssh.client;

import com.termux.terminal.TerminalSessionBackend;

/** Bridges a remote SSH PTY into Termux's terminal renderer. */
public final class SshTerminalBackend implements TerminalSessionBackend {
    private final SshRemoteSession remote;
    private volatile boolean closed;

    public SshTerminalBackend(SshRemoteSession remote) {
        this.remote = remote;
    }

    @Override
    public int start(int rows, int columns) {
        remote.resize(columns, rows);
        return 1;
    }

    @Override
    public int read(byte[] buffer, int offset, int length) throws java.io.IOException {
        try {
            return remote.read(buffer, offset, length);
        } catch (java.io.IOException failure) {
            throw failure;
        } catch (Throwable failure) {
            throw new java.io.IOException(failure.getMessage(), failure);
        }
    }

    @Override
    public void write(byte[] buffer, int offset, int length) throws java.io.IOException {
        try {
            remote.write(buffer, offset, length);
        } catch (Throwable failure) {
            throw new java.io.IOException(failure.getMessage(), failure);
        }
    }

    @Override
    public void setSize(int rows, int columns) {
        remote.resize(columns, rows);
    }

    @Override
    public int waitForExit() {
        while (remote.isAlive()) {
            try { Thread.sleep(50); } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                break;
            }
        }
        return remote.exitCode();
    }

    @Override
    public void kill() {
        remote.close();
    }

    @Override
    public void close() {
        if (closed) return;
        closed = true;
        remote.close();
    }
}
