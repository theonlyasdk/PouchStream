package com.asdk.media.pouchstream;

import android.content.Context;

import org.libtorrent4j.SessionManager;
import org.libtorrent4j.TorrentHandle;
import org.libtorrent4j.TorrentInfo;
import org.libtorrent4j.TorrentStatus;

import java.io.File;
import java.io.IOException;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Downloads BitTorrent magnet links via libtorrent4j and exports completed files to SAF.
 */
final class TorrentMagnetEngine {

    interface Listener {
        void onUpdated(DownloadItem item);
    }

    private static final int MAGNET_TIMEOUT_SEC = 45;
    private static final long POLL_INTERVAL_MS = 500L;

    private final Context context;
    private final Listener listener;
    private SessionManager session;

    TorrentMagnetEngine(Context context, Listener listener) {
        this.context = context.getApplicationContext();
        this.listener = listener;
    }

    private synchronized SessionManager ensureSession() {
        if (session == null) {
            session = new SessionManager();
            session.start();
        }
        return session;
    }

    synchronized void shutdown() {
        if (session != null) {
            try {
                session.stop();
            } catch (Exception ignored) {
            }
            session = null;
        }
    }

    void run(DownloadItem item, AtomicBoolean paused, AtomicBoolean cancelled) {
        File stagingDir = new File(context.getCacheDir(), "torrent_staging/" + item.id);
        if (!stagingDir.exists()) {
            stagingDir.mkdirs();
        }
        TorrentHandle handle = null;
        SessionManager mgr = ensureSession();

        try {
            StorageHelper helper = SafExportHelper.openHelper(context);
            if (helper == null) {
                throw new IOException(context.getString(R.string.download_error_no_folder));
            }

            item.status = DownloadItem.STATUS_FETCHING_META;
            listener.onUpdated(item);

            byte[] metadata = mgr.fetchMagnet(item.url, MAGNET_TIMEOUT_SEC, stagingDir);
            if (cancelled.get()) {
                cleanupCancelled(item, null, stagingDir, mgr);
                return;
            }
            if (metadata == null || metadata.length == 0) {
                throw new IOException(context.getString(R.string.download_error_magnet_timeout));
            }

            TorrentInfo info = TorrentInfo.bdecode(metadata);
            item.name = info.name();
            item.totalBytes = info.totalSize();
            item.status = DownloadItem.STATUS_DOWNLOADING;
            listener.onUpdated(item);

            mgr.download(info, stagingDir);
            handle = mgr.find(info.infoHash());
            if (handle == null) {
                throw new IOException(context.getString(R.string.download_error_magnet_start));
            }

            pollUntilDone(item, handle, paused, cancelled);

            if (cancelled.get()) {
                cleanupCancelled(item, handle, stagingDir, mgr);
                return;
            }
            if (paused.get()) {
                handle.pause();
                item.status = DownloadItem.STATUS_PAUSED;
                item.speedBytesPerSec = 0L;
                item.peers = 0;
                listener.onUpdated(item);
                return;
            }

            mgr.remove(handle);
            handle = null;

            item.status = DownloadItem.STATUS_EXPORTING;
            item.speedBytesPerSec = 0L;
            item.peers = 0;
            listener.onUpdated(item);

            SafExportHelper.exportDirectory(helper, stagingDir, "");
            SafExportHelper.deleteRecursive(stagingDir);

            item.downloadedBytes = item.totalBytes;
            item.status = DownloadItem.STATUS_COMPLETED;
            listener.onUpdated(item);
        } catch (Exception e) {
            if (handle != null) {
                try {
                    mgr.remove(handle);
                } catch (Exception ignored) {
                }
            }
            if (cancelled.get()) {
                SafExportHelper.deleteRecursive(stagingDir);
                item.status = DownloadItem.STATUS_CANCELLED;
            } else if (paused.get()) {
                item.status = DownloadItem.STATUS_PAUSED;
            } else {
                SafExportHelper.deleteRecursive(stagingDir);
                item.status = DownloadItem.STATUS_FAILED;
                item.errorMessage = e.getMessage();
            }
            item.speedBytesPerSec = 0L;
            item.peers = 0;
            listener.onUpdated(item);
        }
    }

    private void pollUntilDone(DownloadItem item, TorrentHandle handle,
            AtomicBoolean paused, AtomicBoolean cancelled) throws InterruptedException {
        while (!paused.get() && !cancelled.get()) {
            TorrentStatus status = handle.status();
            item.downloadedBytes = status.totalDone();
            item.speedBytesPerSec = status.downloadRate();
            item.peers = status.numPeers();
            listener.onUpdated(item);

            if (status.isFinished() || status.isSeeding()) {
                break;
            }
            Thread.sleep(POLL_INTERVAL_MS);
        }
    }

    private void cleanupCancelled(DownloadItem item, TorrentHandle handle,
            File stagingDir, SessionManager mgr) {
        if (handle != null) {
            try {
                mgr.remove(handle);
            } catch (Exception ignored) {
            }
        }
        SafExportHelper.deleteRecursive(stagingDir);
        item.status = DownloadItem.STATUS_CANCELLED;
        item.speedBytesPerSec = 0L;
        item.peers = 0;
        listener.onUpdated(item);
    }
}
