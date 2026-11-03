package com.asdk.media.pouchstream;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Intent;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.annotation.RequiresApi;
import androidx.core.app.NotificationCompat;
import androidx.core.app.ServiceCompat;
import androidx.media3.common.AudioAttributes;
import androidx.media3.common.C;
import androidx.media3.common.MediaItem;
import androidx.media3.common.MediaMetadata;
import androidx.media3.common.PlaybackException;
import androidx.media3.common.Player;
import androidx.media3.exoplayer.ExoPlayer;
import androidx.media3.session.DefaultMediaNotificationProvider;
import androidx.media3.session.MediaSession;
import androidx.media3.session.MediaSessionService;

import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Background audio playback for the library's AUDIO tab. The notification
 * (play/pause/seek, "Now playing") is produced by media3's
 * {@link DefaultMediaNotificationProvider} against our channel
 * {@code media_playback}. Tapping it opens the media library, and playback
 * position feeds {@link WatchStateStore} like the video player does.
 */
public class AudioPlaybackService extends MediaSessionService {

    static final String NOTIFICATION_CHANNEL_ID = "media_playback";
    private static final long PROGRESS_INTERVAL_MS = 5000L;

    private MediaSession session;
    private ExoPlayer player;
    private MediaPlayerRepository repository;
    private final ExecutorService io = Executors.newSingleThreadExecutor();
    private final Handler main = new Handler(Looper.getMainLooper());
    private final List<String> queuePaths = new ArrayList<>();
    private boolean startedFallbackForeground;
    private long lastKnownDurationMs;

    private final Runnable progressTicker = new Runnable() {
        @Override
        public void run() {
            saveProgress();
            if (player != null && player.isPlaying()) {
                main.postDelayed(this, PROGRESS_INTERVAL_MS);
            }
        }
    };

    @Override
    public void onCreate() {
        super.onCreate();
        repository = new MediaPlayerRepository(this);
        // NotificationChannel requires API 26; silently skip below that.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            createChannel();
        }

        AudioAttributes audioAttributes = new AudioAttributes.Builder()
                .setUsage(C.USAGE_MEDIA)
                .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
                .build();
        player = new ExoPlayer.Builder(this)
                .setAudioAttributes(audioAttributes, true)
                .build();

        session = new MediaSession.Builder(this, player)
                .setSessionActivity(startSessionActivityIntent())
                .build();

        DefaultMediaNotificationProvider provider =
                new DefaultMediaNotificationProvider.Builder(this)
                        .setChannelId(NOTIFICATION_CHANNEL_ID)
                        .setChannelName(R.string.notif_channel_playback)
                        .build();
        setMediaNotificationProvider(provider);

        player.addListener(new Player.Listener() {
            @Override
            public void onPlaybackStateChanged(int state) {
                if (state == Player.STATE_ENDED) {
                    recordCompleted();
                    main.removeCallbacks(progressTicker);
                } else if (state == Player.STATE_IDLE) {
                    main.removeCallbacks(progressTicker);
                    if (startedFallbackForeground) {
                        ServiceCompat.stopForeground(AudioPlaybackService.this,
                                ServiceCompat.STOP_FOREGROUND_REMOVE);
                        startedFallbackForeground = false;
                    }
                }
            }

            @Override
            public void onIsPlayingChanged(boolean isPlaying) {
                main.removeCallbacks(progressTicker);
                if (isPlaying) {
                    main.postDelayed(progressTicker, PROGRESS_INTERVAL_MS);
                } else {
                    saveProgress();
                }
            }

            @Override
            public void onMediaItemTransition(@Nullable MediaItem mediaItem, int reason) {
                // Auto-advance: the previous track finished, so mark it watched.
                if (reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO && player != null) {
                    int finished = player.getCurrentMediaItemIndex() - 1;
                    if (finished >= 0 && finished < queuePaths.size()) {
                        WatchStateStore.recordCompleted(AudioPlaybackService.this,
                                queuePaths.get(finished), lastKnownDurationMs,
                                WatchStateStore.SOURCE_PHONE);
                    }
                    lastKnownDurationMs = 0L;
                }
            }

            @Override
            public void onPlayerError(@NonNull PlaybackException error) {
                // keep the session alive; provider notification still shows the queue
            }
        });
    }

    private void saveProgress() {
        if (player == null) {
            return;
        }
        int index = player.getCurrentMediaItemIndex();
        if (index < 0 || index >= queuePaths.size()) {
            return;
        }
        long position = Math.max(0L, player.getCurrentPosition());
        long duration = Math.max(0L, player.getDuration());
        if (duration > 0L) {
            lastKnownDurationMs = duration;
        }
        if (duration > 0L && position >= duration) {
            return;
        }
        WatchStateStore.recordProgress(this, queuePaths.get(index), position, duration,
                WatchStateStore.SOURCE_PHONE);
    }

    private void recordCompleted() {
        if (player == null) {
            return;
        }
        int index = player.getCurrentMediaItemIndex();
        if (index < 0 || index >= queuePaths.size()) {
            return;
        }
        WatchStateStore.recordCompleted(this, queuePaths.get(index),
                Math.max(0L, player.getDuration()), WatchStateStore.SOURCE_PHONE);
    }

    private PendingIntent startSessionActivityIntent() {
        Intent intent = new Intent(this, MediaLibraryActivity.class);
        intent.addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP);
        return PendingIntent.getActivity(this, 0, intent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }

    @Nullable
    @Override
    public MediaSession onGetSession(@NonNull MediaSession.ControllerInfo controllerInfo) {
        return session;
    }

    @Override
    public int onStartCommand(@Nullable Intent intent, int flags, int startId) {
        String action = intent == null ? null : intent.getAction();
        if (MediaIntents.ACTION_PLAY_AUDIO.equals(action)) {
            ensureFallbackForeground();
            ArrayList<String> queue = intent.getStringArrayListExtra(MediaIntents.EXTRA_QUEUE);
            int index = intent.getIntExtra(MediaIntents.EXTRA_QUEUE_INDEX, 0);
            if (queue != null && !queue.isEmpty()) {
                playQueue(queue, index);
            }
        }
        return super.onStartCommand(intent, flags, startId);
    }

    /** Resolves relative paths through SAF off-thread, then loads the queue. */
    private void playQueue(final ArrayList<String> queue, final int startIndex) {
        io.execute(() -> {
            repository.reloadRoot();
            List<MediaItem> items = new ArrayList<>();
            List<String> paths = new ArrayList<>();
            for (String relativePath : queue) {
                androidx.documentfile.provider.DocumentFile file = repository.resolve(relativePath);
                if (file == null || !file.exists()) {
                    continue;
                }
                String title = file.getName() != null ? file.getName() : relativePath;
                MediaMetadata metadata = new MediaMetadata.Builder()
                        .setTitle(MediaPlayerRepository.displayName(title, null))
                        .setArtist(getString(R.string.notification_playing))
                        .build();
                items.add(new MediaItem.Builder()
                        .setUri(file.getUri())
                        .setMimeType(file.getType())
                        .setMediaMetadata(metadata)
                        .build());
                paths.add(relativePath);
            }
            final int safeStart = Math.max(0, Math.min(startIndex, Math.max(0, items.size() - 1)));
            long resumeMs = 0L;
            if (!paths.isEmpty()) {
                JSONObject record = WatchStateStore.getEntry(this, paths.get(safeStart));
                if (record != null && !record.optBoolean("watched", false)) {
                    long stored = record.optLong("position", 0L);
                    if (stored > 3000L) {
                        resumeMs = stored;
                    }
                }
            }
            final long startMs = resumeMs;
            main.post(() -> {
                if (player != null && !items.isEmpty()) {
                    queuePaths.clear();
                    queuePaths.addAll(paths);
                    player.setMediaItems(items, safeStart, startMs);
                    player.prepare();
                    player.setPlayWhenReady(true);
                }
            });
        });
    }

    /**
     * Android 12+ requires startForeground quickly after
     * startForegroundService(...). Post a minimal placeholder; media3's
     * provider replaces it with the media notification once playback runs.
     */
    private void ensureFallbackForeground() {
        if (startedFallbackForeground) {
            return;
        }
        Notification notification = new NotificationCompat.Builder(this, NOTIFICATION_CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_media_music_note)
                .setContentTitle(getString(R.string.notification_playing))
                .setSilent(true)
                .build();
        try {
            startForeground(2342, notification);
            startedFallbackForeground = true;
        } catch (Exception ignored) {
        }
    }

    @RequiresApi(api = Build.VERSION_CODES.O)
    private void createChannel() {
        NotificationManager manager = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (manager == null) {
            return;
        }
        NotificationChannel channel = new NotificationChannel(
                NOTIFICATION_CHANNEL_ID,
                getString(R.string.notif_channel_playback),
                NotificationManager.IMPORTANCE_LOW);
        channel.setDescription(getString(R.string.notif_channel_playback_desc));
        manager.createNotificationChannel(channel);
    }

    @Override
    public void onTaskRemoved(@Nullable Intent rootIntent) {
        // Default behaviour keeps playback when the app task is swiped away.
        super.onTaskRemoved(rootIntent);
    }

    @Override
    public void onDestroy() {
        main.removeCallbacks(progressTicker);
        saveProgress();
        io.shutdownNow();
        if (session != null) {
            session.release();
            session = null;
        }
        if (player != null) {
            player.release();
            player = null;
        }
        super.onDestroy();
    }
}
