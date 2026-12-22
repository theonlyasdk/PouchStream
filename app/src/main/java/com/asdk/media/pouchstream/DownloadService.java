package com.asdk.media.pouchstream;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;

import androidx.annotation.Nullable;
import androidx.core.app.NotificationCompat;
import androidx.core.content.ContextCompat;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Foreground service running concurrent HTTP parallel-chunk and magnet downloads.
 */
public class DownloadService extends Service {

    public interface DownloadListener {
        void onDownloadsChanged(List<DownloadItem> snapshot);
    }

    static final String ACTION_ENQUEUE = "com.asdk.media.pouchstream.dl.ENQUEUE";
    static final String ACTION_PAUSE = "com.asdk.media.pouchstream.dl.PAUSE";
    static final String ACTION_RESUME = "com.asdk.media.pouchstream.dl.RESUME";
    static final String ACTION_CANCEL = "com.asdk.media.pouchstream.dl.CANCEL";
    static final String ACTION_REMOVE = "com.asdk.media.pouchstream.dl.REMOVE";
    static final String ACTION_CLEAR_FINISHED = "com.asdk.media.pouchstream.dl.CLEAR_FINISHED";

    static final String EXTRA_URL = "dl_url";
    static final String EXTRA_NAME = "dl_name";
    static final String EXTRA_THREADS = "dl_threads";
    static final String EXTRA_ID = "dl_id";

    private static final String CHANNEL_ID = "pouchstream_downloads_channel";
    private static final int NOTIF_ID = 2344;

    private static final CopyOnWriteArrayList<DownloadItem> ITEMS = new CopyOnWriteArrayList<>();
    private static volatile boolean loadedFromDisk;
    private static volatile DownloadListener listener;

    private final Map<String, TaskControl> controls = new ConcurrentHashMap<>();
    private ExecutorService executor;
    private final Handler main = new Handler(Looper.getMainLooper());
    private HttpParallelDownloader httpDownloader;
    private TorrentMagnetEngine magnetEngine;
    private long lastPersistMs;
    private long lastNotifMs;

    public static void setListener(DownloadListener l) {
        listener = l;
    }

    public static List<DownloadItem> getSnapshot(Context context) {
        ensureLoaded(context);
        return new ArrayList<>(ITEMS);
    }

    public static void enqueue(Context context, String url, String name, int threads) {
        Intent i = new Intent(context, DownloadService.class);
        i.setAction(ACTION_ENQUEUE);
        i.putExtra(EXTRA_URL, url);
        i.putExtra(EXTRA_NAME, name);
        i.putExtra(EXTRA_THREADS, threads);
        ContextCompat.startForegroundService(context, i);
    }

    public static void sendAction(Context context, String action, String id) {
        Intent i = new Intent(context, DownloadService.class);
        i.setAction(action);
        if (id != null) {
            i.putExtra(EXTRA_ID, id);
        }
        context.startService(i);
    }

    private static synchronized void ensureLoaded(Context context) {
        if (!loadedFromDisk) {
            ITEMS.clear();
            ITEMS.addAll(DownloadStore.loadAll(context.getApplicationContext()));
            loadedFromDisk = true;
        }
    }

    @Override
    public void onCreate() {
        super.onCreate();
        ensureLoaded(this);
        createChannel();
        executor = Executors.newFixedThreadPool(DownloadPrefs.getMaxConcurrent(this));
        httpDownloader = new HttpParallelDownloader(this, this::onItemUpdated);
        magnetEngine = new TorrentMagnetEngine(this, this::onItemUpdated);
    }

    @Override
    public int onStartCommand(@Nullable Intent intent, int flags, int startId) {
        String action = intent == null ? null : intent.getAction();
        if (ACTION_ENQUEUE.equals(action)) {
            startForeground(NOTIF_ID, buildNotification());
            String url = intent.getStringExtra(EXTRA_URL);
            String name = intent.getStringExtra(EXTRA_NAME);
            int threads = intent.getIntExtra(EXTRA_THREADS, 4);
            if (url != null && !url.trim().isEmpty()) {
                DownloadItem item = new DownloadItem(url.trim(), name, threads);
                ITEMS.add(0, item);
                submitTask(item);
                persistAndNotify(true);
            }
        } else if (ACTION_PAUSE.equals(action)) {
            pauseTask(intent.getStringExtra(EXTRA_ID));
        } else if (ACTION_RESUME.equals(action)) {
            resumeTask(intent.getStringExtra(EXTRA_ID));
        } else if (ACTION_CANCEL.equals(action)) {
            cancelTask(intent.getStringExtra(EXTRA_ID));
        } else if (ACTION_REMOVE.equals(action)) {
            removeTask(intent.getStringExtra(EXTRA_ID));
        } else if (ACTION_CLEAR_FINISHED.equals(action)) {
            clearFinished();
        }
        checkStopIfIdle();
        return START_NOT_STICKY;
    }

    private void submitTask(DownloadItem item) {
        TaskControl ctrl = new TaskControl();
        controls.put(item.id, ctrl);
        executor.execute(() -> {
            if (item.isMagnet) {
                magnetEngine.run(item, ctrl.paused, ctrl.cancelled);
            } else {
                httpDownloader.run(item, ctrl.paused, ctrl.cancelled);
            }
            controls.remove(item.id);
            persistAndNotify(true);
            main.post(this::checkStopIfIdle);
        });
    }

    private void pauseTask(String id) {
        TaskControl ctrl = id == null ? null : controls.get(id);
        if (ctrl != null) {
            ctrl.paused.set(true);
        }
    }

    private void resumeTask(String id) {
        DownloadItem item = findItem(id);
        if (item == null || item.isActive()) {
            return;
        }
        startForeground(NOTIF_ID, buildNotification());
        item.status = DownloadItem.STATUS_QUEUED;
        item.errorMessage = null;
        submitTask(item);
        persistAndNotify(true);
    }

    private void cancelTask(String id) {
        TaskControl ctrl = id == null ? null : controls.get(id);
        if (ctrl != null) {
            ctrl.cancelled.set(true);
        } else {
            DownloadItem item = findItem(id);
            if (item != null) {
                item.status = DownloadItem.STATUS_CANCELLED;
                persistAndNotify(true);
            }
        }
    }

    private void removeTask(String id) {
        cancelTask(id);
        DownloadItem item = findItem(id);
        if (item != null) {
            ITEMS.remove(item);
            persistAndNotify(true);
        }
    }

    private void clearFinished() {
        List<DownloadItem> toRemove = new ArrayList<>();
        for (DownloadItem item : ITEMS) {
            if (item.isTerminal()) {
                toRemove.add(item);
            }
        }
        ITEMS.removeAll(toRemove);
        persistAndNotify(true);
    }

    private DownloadItem findItem(String id) {
        if (id == null) {
            return null;
        }
        for (DownloadItem item : ITEMS) {
            if (id.equals(item.id)) {
                return item;
            }
        }
        return null;
    }

    private void onItemUpdated(DownloadItem item) {
        persistAndNotify(item.isTerminal() || item.status == DownloadItem.STATUS_PAUSED);
    }

    private void persistAndNotify(boolean forcePersist) {
        long now = System.currentTimeMillis();
        if (forcePersist || now - lastPersistMs > 2000L) {
            lastPersistMs = now;
            DownloadStore.saveAll(this, ITEMS);
        }
        if (forcePersist || now - lastNotifMs > 800L) {
            lastNotifMs = now;
            updateNotification();
        }
        DownloadListener l = listener;
        if (l != null) {
            List<DownloadItem> snap = new ArrayList<>(ITEMS);
            main.post(() -> {
                DownloadListener current = listener;
                if (current != null) {
                    current.onDownloadsChanged(snap);
                }
            });
        }
    }

    private void checkStopIfIdle() {
        for (DownloadItem item : ITEMS) {
            if (item.isActive()) {
                return;
            }
        }
        stopForeground(STOP_FOREGROUND_REMOVE);
        stopSelf();
    }

    private void updateNotification() {
        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (nm != null) {
            nm.notify(NOTIF_ID, buildNotification());
        }
    }

    private Notification buildNotification() {
        int activeCount = 0;
        long totalSpeed = 0L;
        for (DownloadItem item : ITEMS) {
            if (item.isActive()) {
                activeCount++;
                totalSpeed += item.speedBytesPerSec;
            }
        }
        Intent open = new Intent(this, DownloadsActivity.class);
        PendingIntent pi = PendingIntent.getActivity(this, 0, open,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        String title = getString(R.string.downloads_notif_title, Math.max(1, activeCount));
        String text = totalSpeed > 0L ? formatSpeed(totalSpeed) : getString(R.string.downloads_status_downloading);
        return new NotificationCompat.Builder(this, CHANNEL_ID)
                .setSmallIcon(android.R.drawable.stat_sys_download)
                .setContentTitle(title)
                .setContentText(text)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setContentIntent(pi)
                .build();
    }

    private static String formatSpeed(long bytesPerSec) {
        if (bytesPerSec < 1024L) {
            return bytesPerSec + " B/s";
        }
        if (bytesPerSec < 1024L * 1024L) {
            return String.format(java.util.Locale.US, "%.1f KB/s", bytesPerSec / 1024.0);
        }
        return String.format(java.util.Locale.US, "%.2f MB/s", bytesPerSec / (1024.0 * 1024.0));
    }

    private void createChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            if (nm != null) {
                NotificationChannel ch = new NotificationChannel(
                        CHANNEL_ID,
                        getString(R.string.downloads_notif_channel),
                        NotificationManager.IMPORTANCE_LOW);
                ch.setDescription(getString(R.string.downloads_notif_channel_desc));
                nm.createNotificationChannel(ch);
            }
        }
    }

    @Nullable
    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    @Override
    public void onDestroy() {
        executor.shutdownNow();
        if (magnetEngine != null) {
            magnetEngine.shutdown();
        }
        super.onDestroy();
    }

    private static class TaskControl {
        final AtomicBoolean paused = new AtomicBoolean(false);
        final AtomicBoolean cancelled = new AtomicBoolean(false);
    }
}
