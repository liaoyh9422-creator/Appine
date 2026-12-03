package com.appine.ssh.client;

/** SSH password or private key. Never print the secret. */
public final class SshCredentials {
    public final String secret;
    public final String passphrase;

    public SshCredentials(String secret, String passphrase) {
        this.secret = secret == null ? "" : secret;
        this.passphrase = passphrase == null ? "" : passphrase;
    }

    @Override
    public String toString() {
        return "SshCredentials([redacted])";
    }
}
