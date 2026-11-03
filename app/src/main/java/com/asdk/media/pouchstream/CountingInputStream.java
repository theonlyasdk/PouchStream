package com.asdk.media.pouchstream;

import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;

/**
 * InputStream wrapper that monitors bytes read in real-time and fires close callback.
 */
public class CountingInputStream extends FilterInputStream {

    public interface ByteListener {
        void onBytes(int count);
        void onClose(long totalBytes);
    }

    private final ByteListener listener;
    private long totalRead = 0;
    private boolean closed = false;

    public CountingInputStream(InputStream in, ByteListener listener) {
        super(in);
        this.listener = listener;
    }

    @Override
    public int read() throws IOException {
        int b = super.read();
        if (b != -1) {
            totalRead++;
            if (listener != null) {
                listener.onBytes(1);
            }
        }
        return b;
    }

    @Override
    public int read(byte[] b, int off, int len) throws IOException {
        int count = super.read(b, off, len);
        if (count > 0) {
            totalRead += count;
            if (listener != null) {
                listener.onBytes(count);
            }
        }
        return count;
    }


    @Override
    public void close() throws IOException {
        try {
            super.close();
        } finally {
            if (!closed) {
                closed = true;
                if (listener != null) {
                    listener.onClose(totalRead);
                }
            }
        }
    }
}
