package com.asdk.media.pouchstream;

import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;

/**
 * Aborts an in-flight response as soon as its client IP gets kicked.
 * Without this, an open video stream would keep copying bytes even though
 * the administrator asked for the client to be disconnected.
 */
public class KickAwareInputStream extends FilterInputStream {

    /** Kicks are checked at most this often so large transfers stay cheap. */
    private static final long CHECK_INTERVAL_MS = 500L;

    private final String clientIp;
    private long lastCheckMs;

    public KickAwareInputStream(InputStream in, String clientIp) {
        super(in);
        this.clientIp = clientIp;
        this.lastCheckMs = System.currentTimeMillis();
    }

    @Override
    public int read() throws IOException {
        checkKicked();
        return super.read();
    }

    @Override
    public int read(byte[] b, int off, int len) throws IOException {
        checkKicked();
        return super.read(b, off, len);
    }

    private void checkKicked() throws IOException {
        long now = System.currentTimeMillis();
        if (now - lastCheckMs < CHECK_INTERVAL_MS) {
            return;
        }
        lastCheckMs = now;
        if (ServerStatsManager.isIpKicked(clientIp)) {
            throw new IOException("Client disconnected by server administrator");
        }
    }
}
