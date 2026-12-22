package com.asdk.media.pouchstream;

import android.content.Context;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.RandomAccessFile;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Downloads HTTP/HTTPS URLs using parallel byte-range chunks when supported,
 * then exports the completed file into the user's shared SAF folder.
 */
final class HttpParallelDownloader {

    interface Listener {
        void onUpdated(DownloadItem item);
    }

    private static final int CONNECT_TIMEOUT_MS = 15_000;
    private static final int READ_TIMEOUT_MS = 20_000;
    private static final long MIN_PARALLEL_BYTES = 512L * 1024L;
    private static final int BUFFER_SIZE = 32 * 1024;

    private final Context context;
    private final Listener listener;

    HttpParallelDownloader(Context context, Listener listener) {
        this.context = context.getApplicationContext();
        this.listener = listener;
    }

    void run(DownloadItem item, AtomicBoolean paused, AtomicBoolean cancelled) {
        File stagingDir = new File(context.getCacheDir(), "dl_staging");
        if (!stagingDir.exists()) {
            stagingDir.mkdirs();
        }
        File partFile = new File(stagingDir, item.id + ".part");

        try {
            StorageHelper helper = SafExportHelper.openHelper(context);
            if (helper == null) {
                throw new IOException(context.getString(R.string.download_error_no_folder));
            }

            item.status = DownloadItem.STATUS_FETCHING_META;
            listener.onUpdated(item);

            ProbeInfo probe = probeUrl(item.url);
            if (probe.suggestedName != null && !probe.suggestedName.isEmpty()
                    && (item.name == null || item.name.equals("download.bin"))) {
                item.name = probe.suggestedName;
            }
            item.totalBytes = probe.contentLength;
            item.status = DownloadItem.STATUS_DOWNLOADING;
            listener.onUpdated(item);

            if (probe.acceptRanges && probe.contentLength >= MIN_PARALLEL_BYTES
                    && item.threads > 1) {
                downloadParallel(item, probe, partFile, paused, cancelled);
            } else {
                downloadSingle(item, probe.finalUrl, partFile, paused, cancelled);
            }

            if (cancelled.get()) {
                partFile.delete();
                item.status = DownloadItem.STATUS_CANCELLED;
                item.speedBytesPerSec = 0L;
                listener.onUpdated(item);
                return;
            }
            if (paused.get()) {
                item.status = DownloadItem.STATUS_PAUSED;
                item.speedBytesPerSec = 0L;
                listener.onUpdated(item);
                return;
            }

            item.status = DownloadItem.STATUS_EXPORTING;
            item.speedBytesPerSec = 0L;
            listener.onUpdated(item);

            SafExportHelper.exportSingleFile(helper, partFile, item.name);
            partFile.delete();

            item.downloadedBytes = partFile.length() > 0 ? partFile.length() : item.downloadedBytes;
            item.status = DownloadItem.STATUS_COMPLETED;
            listener.onUpdated(item);
        } catch (Exception e) {
            if (cancelled.get()) {
                partFile.delete();
                item.status = DownloadItem.STATUS_CANCELLED;
            } else if (paused.get()) {
                item.status = DownloadItem.STATUS_PAUSED;
            } else {
                item.status = DownloadItem.STATUS_FAILED;
                item.errorMessage = e.getMessage();
            }
            item.speedBytesPerSec = 0L;
            listener.onUpdated(item);
        }
    }

    private void downloadParallel(DownloadItem item, ProbeInfo probe, File partFile,
            AtomicBoolean paused, AtomicBoolean cancelled) throws Exception {
        int threads = Math.min(item.threads, 8);
        long total = probe.contentLength;
        AtomicLong downloaded = new AtomicLong(0L);
        ExecutorService pool = Executors.newFixedThreadPool(threads);

        try (RandomAccessFile raf = new RandomAccessFile(partFile, "rw");
             FileChannel channel = raf.getChannel()) {
            raf.setLength(total);

            long chunkSize = total / threads;
            List<Future<Void>> futures = new ArrayList<>(threads);
            for (int i = 0; i < threads; i++) {
                long start = i * chunkSize;
                long end = (i == threads - 1) ? (total - 1) : ((i + 1) * chunkSize - 1);
                futures.add(pool.submit(chunkTask(
                        probe.finalUrl, start, end, channel, downloaded, paused, cancelled)));
            }

            monitorFutures(item, futures, downloaded, paused, cancelled);
        } finally {
            pool.shutdownNow();
        }
    }

    private Callable<Void> chunkTask(String urlStr, long start, long end, FileChannel channel,
            AtomicLong downloaded, AtomicBoolean paused, AtomicBoolean cancelled) {
        return () -> {
            HttpURLConnection conn = openConnection(urlStr, "GET");
            conn.setRequestProperty("Range", "bytes=" + start + "-" + end);
            try {
                int code = conn.getResponseCode();
                if (code != HttpURLConnection.HTTP_PARTIAL
                        && code != HttpURLConnection.HTTP_OK) {
                    throw new IOException("HTTP " + code);
                }
                long writePos = start;
                byte[] buf = new byte[BUFFER_SIZE];
                try (InputStream in = conn.getInputStream()) {
                    int read;
                    while (!paused.get() && !cancelled.get() && (read = in.read(buf)) != -1) {
                        ByteBuffer bb = ByteBuffer.wrap(buf, 0, read);
                        while (bb.hasRemaining()) {
                            writePos += channel.write(bb, writePos);
                        }
                        downloaded.addAndGet(read);
                    }
                }
            } finally {
                conn.disconnect();
            }
            return null;
        };
    }

    private void monitorFutures(DownloadItem item, List<Future<Void>> futures,
            AtomicLong downloaded, AtomicBoolean paused, AtomicBoolean cancelled)
            throws Exception {
        long lastBytes = 0L;
        long lastTime = System.currentTimeMillis();
        while (true) {
            boolean allDone = true;
            for (Future<Void> f : futures) {
                if (!f.isDone()) {
                    allDone = false;
                    break;
                }
            }
            long now = System.currentTimeMillis();
            long curBytes = downloaded.get();
            long dt = Math.max(1L, now - lastTime);
            if (dt >= 400L || allDone) {
                item.downloadedBytes = curBytes;
                item.speedBytesPerSec = ((curBytes - lastBytes) * 1000L) / dt;
                lastBytes = curBytes;
                lastTime = now;
                listener.onUpdated(item);
            }
            if (allDone || paused.get() || cancelled.get()) {
                break;
            }
            Thread.sleep(250L);
        }
        if (!paused.get() && !cancelled.get()) {
            for (Future<Void> f : futures) {
                f.get();
            }
        }
    }

    private void downloadSingle(DownloadItem item, String urlStr, File partFile,
            AtomicBoolean paused, AtomicBoolean cancelled) throws Exception {
        HttpURLConnection conn = openConnection(urlStr, "GET");
        try {
            int code = conn.getResponseCode();
            if (code < 200 || code >= 300) {
                throw new IOException("HTTP " + code);
            }
            long len = conn.getContentLengthLong();
            if (len > 0L) {
                item.totalBytes = len;
            }
            byte[] buf = new byte[BUFFER_SIZE];
            long totalRead = 0L;
            long lastBytes = 0L;
            long lastTime = System.currentTimeMillis();
            try (InputStream in = conn.getInputStream();
                 RandomAccessFile raf = new RandomAccessFile(partFile, "rw")) {
                raf.setLength(0L);
                int read;
                while (!paused.get() && !cancelled.get() && (read = in.read(buf)) != -1) {
                    raf.write(buf, 0, read);
                    totalRead += read;
                    long now = System.currentTimeMillis();
                    long dt = now - lastTime;
                    if (dt >= 400L) {
                        item.downloadedBytes = totalRead;
                        item.speedBytesPerSec = ((totalRead - lastBytes) * 1000L) / dt;
                        lastBytes = totalRead;
                        lastTime = now;
                        listener.onUpdated(item);
                    }
                }
            }
            item.downloadedBytes = totalRead;
            listener.onUpdated(item);
        } finally {
            conn.disconnect();
        }
    }

    private ProbeInfo probeUrl(String rawUrl) throws IOException {
        ProbeInfo info = new ProbeInfo();
        info.finalUrl = rawUrl;
        HttpURLConnection conn = openConnection(rawUrl, "HEAD");
        try {
            int code = conn.getResponseCode();
            if (code >= 200 && code < 400) {
                info.finalUrl = conn.getURL().toString();
                info.contentLength = conn.getContentLengthLong();
                String accept = conn.getHeaderField("Accept-Ranges");
                info.acceptRanges = "bytes".equalsIgnoreCase(accept) && info.contentLength > 0L;
                info.suggestedName = parseFileName(conn.getHeaderField("Content-Disposition"));
                return info;
            }
        } finally {
            conn.disconnect();
        }
        return info;
    }

    private static HttpURLConnection openConnection(String urlStr, String method)
            throws IOException {
        HttpURLConnection conn = (HttpURLConnection) new URL(urlStr).openConnection();
        conn.setRequestMethod(method);
        conn.setInstanceFollowRedirects(true);
        conn.setConnectTimeout(CONNECT_TIMEOUT_MS);
        conn.setReadTimeout(READ_TIMEOUT_MS);
        conn.setRequestProperty("User-Agent", "PouchStream/1.0");
        return conn;
    }

    private static String parseFileName(String disposition) {
        if (disposition == null) {
            return null;
        }
        int idx = disposition.indexOf("filename=");
        if (idx < 0) {
            return null;
        }
        String sub = disposition.substring(idx + 9).trim();
        if (sub.startsWith("\"")) {
            int end = sub.indexOf('"', 1);
            if (end > 1) {
                return sub.substring(1, end);
            }
        }
        int semi = sub.indexOf(';');
        return semi > 0 ? sub.substring(0, semi).trim() : sub;
    }

    private static class ProbeInfo {
        String finalUrl;
        long contentLength = -1L;
        boolean acceptRanges;
        String suggestedName;
    }
}
