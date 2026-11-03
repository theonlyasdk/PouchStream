package com.asdk.media.pouchstream;

import android.content.Context;
import android.graphics.Bitmap;
import android.media.MediaMetadataRetriever;

import androidx.documentfile.provider.DocumentFile;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Locale;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Semaphore;

/**
 * Server-side thumbnail cache for the web portal's video list. Frames are
 * extracted on the phone and served as JPEGs, so the browser never downloads
 * the video just to draw a poster. Each thumbnail is keyed by relative path,
 * modification time, size and target width; old variants become unreachable
 * after the source file changes.
 */
final class WebThumbnailCache {

    private static final int DEFAULT_WIDTH_PX = 320;
    private static final int MAX_WIDTH_PX = 1920;
    private static final int JPEG_QUALITY = 80;
    /** Keep heavy MediaMetadataRetriever work from starving the server. */
    private static final int MAX_PARALLEL_DECODES = 2;
    private static final String CACHE_DIR_NAME = "web_thumbs";

    private final Context context;
    private final File cacheDir;
    private final Semaphore decodeSlots = new Semaphore(MAX_PARALLEL_DECODES, true);
    /** One lock per cache key so simultaneous requests do not decode the same video twice. */
    private final ConcurrentHashMap<String, Object> keyLocks = new ConcurrentHashMap<>();

    WebThumbnailCache(Context context) {
        this.context = context.getApplicationContext();
        this.cacheDir = new File(this.context.getCacheDir(), CACHE_DIR_NAME);
    }

    /**
     * Returns a cached JPEG, generating it on first use. Null means the file
     * could not be decoded (or the cache is not writable); the caller should
     * answer 404 and the browser can keep its icon fallback.
     */
    File getThumbnail(DocumentFile doc, String relativePath) {
        return getThumbnail(doc, relativePath, DEFAULT_WIDTH_PX);
    }

    /**
     * Returns a cached JPEG at the requested width, generating it on first use.
     * Widths are clamped so a query parameter cannot force an unbounded decode.
     */
    File getThumbnail(DocumentFile doc, String relativePath, int requestedWidth) {
        if (doc == null || !doc.isFile()) {
            return null;
        }
        int width = Math.max(64, Math.min(requestedWidth, MAX_WIDTH_PX));
        String key = cacheKey(doc, relativePath, width);
        File cached = new File(cacheDir, key + ".jpg");
        if (isUsable(cached)) {
            return cached;
        }

        Object freshLock = new Object();
        Object existing = keyLocks.putIfAbsent(key, freshLock);
        Object lock = existing != null ? existing : freshLock;
        synchronized (lock) {
            if (isUsable(cached)) {
                return cached;
            }
            if (!ensureCacheDir()) {
                return null;
            }
            boolean acquired = false;
            try {
                decodeSlots.acquire();
                acquired = true;
                return generate(doc, key, cached, width);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return null;
            } catch (Exception e) {
                AppLogger.log("WebThumbnailCache", "thumbnail failed for " + relativePath, e);
                return null;
            } finally {
                if (acquired) {
                    decodeSlots.release();
                }
            }
        }
    }

    /** Parses the optional `w` query parameter, falling back to card size. */
    static int normalizeWidth(String raw) {
        if (raw == null || raw.trim().isEmpty()) {
            return DEFAULT_WIDTH_PX;
        }
        try {
            int requested = Integer.parseInt(raw.trim());
            return Math.max(64, Math.min(requested, MAX_WIDTH_PX));
        } catch (NumberFormatException e) {
            return DEFAULT_WIDTH_PX;
        }
    }

    private File generate(DocumentFile doc, String key, File cached, int width) {
        MediaMetadataRetriever retriever = new MediaMetadataRetriever();
        try {
            retriever.setDataSource(context, doc.getUri());
            long durationMs = parseLong(retriever.extractMetadata(
                    MediaMetadataRetriever.METADATA_KEY_DURATION));
            Bitmap frame = MediaPlayerRepository.pickFrame(retriever, durationMs, width);
            if (frame == null) {
                return null;
            }
            File tmp = new File(cacheDir, key + "." + System.nanoTime() + ".tmp");
            try {
                try (FileOutputStream out = new FileOutputStream(tmp)) {
                    if (!frame.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, out)) {
                        tmp.delete();
                        return null;
                    }
                }
            } finally {
                frame.recycle();
            }
            if (cached.isFile() && cached.length() > 0L) {
                tmp.delete();
                return cached;
            }
            if (!tmp.renameTo(cached)) {
                tmp.delete();
                return null;
            }
            return cached;
        } catch (Exception e) {
            AppLogger.log("WebThumbnailCache", "frame extraction failed", e);
            return null;
        } finally {
            try {
                retriever.release();
            } catch (Exception ignored) {
            }
        }
    }

    private boolean ensureCacheDir() {
        return cacheDir.isDirectory() || cacheDir.mkdirs() || cacheDir.isDirectory();
    }

    private static boolean isUsable(File file) {
        return file.isFile() && file.length() > 0L;
    }

    private static String cacheKey(DocumentFile doc, String relativePath, int width) {
        String material = (relativePath == null ? "" : relativePath)
                + "|" + doc.lastModified()
                + "|" + doc.length()
                + "|" + width;
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-1");
            byte[] bytes = digest.digest(material.getBytes(StandardCharsets.UTF_8));
            StringBuilder out = new StringBuilder(bytes.length * 2);
            for (byte value : bytes) {
                out.append(String.format(Locale.US, "%02x", value & 0xff));
            }
            return out.toString();
        } catch (Exception e) {
            return Integer.toHexString(material.hashCode());
        }
    }

    private static long parseLong(String value) {
        if (value == null) {
            return 0L;
        }
        try {
            return Long.parseLong(value);
        } catch (NumberFormatException e) {
            return 0L;
        }
    }
}
