package com.asdk.media.pouchstream;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Intent;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.annotation.OptIn;
import androidx.annotation.RequiresApi;
import androidx.core.app.NotificationCompat;
import androidx.core.app.ServiceCompat;
import androidx.documentfile.provider.DocumentFile;
import androidx.media3.common.AudioAttributes;
import androidx.media3.common.C;
import androidx.media3.common.MediaItem;
import androidx.media3.common.MediaMetadata;
import androidx.media3.common.PlaybackException;
import androidx.media3.common.Player;
import androidx.media3.common.util.UnstableApi;
import androidx.media3.exoplayer.ExoPlayer;
import androidx.media3.session.CommandButton;
import androidx.media3.session.DefaultMediaNotificationProvider;
import androidx.media3.session.MediaSession;
import androidx.media3.session.MediaSessionService;
import androidx.media3.session.SessionCommand;
import androidx.media3.session.SessionResult;

import com.google.common.collect.ImmutableList;
import com.google.common.util.concurrent.Futures;
import com.google.common.util.concurrent.ListenableFuture;

import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Audio playback service backing the custom AudioPlayerActivity, mini-player bar,
 * and optional Media3 playback notification.
 */
@OptIn(markerClass = UnstableApi.class)
public class AudioPlaybackService extends MediaSessionService {

    static final String NOTIFICATION_CHANNEL_ID = "media_playback";
    private static final int PLAYBACK_NOTIF_ID = 2343;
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

        SessionCommand stopCommand = new SessionCommand(
                MediaIntents.COMMAND_STOP_AUDIO, Bundle.EMPTY);
        CommandButton stopButton = new CommandButton.Builder(CommandButton.ICON_STOP)
                .setDisplayName(getString(R.string.audio_stop))
                .setSessionCommand(stopCommand)
                .build();

        session = new MediaSession.Builder(this, player)
                .setSessionActivity(startSessionActivityIntent())
                .setCallback(new SessionCallback(stopCommand))
                .build();
        session.setMediaButtonPreferences(ImmutableList.of(stopButton));

        DefaultMediaNotificationProvider provider =
                new DefaultMediaNotificationProvider.Builder(this)
                        .setNotificationId(PLAYBACK_NOTIF_ID)
                        .setChannelId(NOTIFICATION_CHANNEL_ID)
                        .setChannelName(R.string.notif_channel_playback)
                        .build();
        provider.setSmallIcon(R.drawable.ic_media_music_note);
        setMediaNotificationProvider(provider);

        attachPlayerListener();
    }

    private void attachPlayerListener() {
        player.addListener(new Player.Listener() {
            @Override
            public void onPlaybackStateChanged(int state) {
                if (state == Player.STATE_ENDED) {
                    recordCompleted();
                    main.removeCallbacks(progressTicker);
                } else if (state == Player.STATE_IDLE) {
                    main.removeCallbacks(progressTicker);
                    stopNotificationAndForeground();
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
                // Keep session alive so the player UI can show/skip the track.
            }
        });
    }

    private PendingIntent startSessionActivityIntent() {
        Intent intent = new Intent(this, MediaLibraryActivity.class);
        intent.putExtra(MediaIntents.EXTRA_EXPAND_AUDIO_PLAYER, true);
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
    public void onUpdateNotification(@NonNull MediaSession mediaSession,
                                     boolean startInForegroundRequired) {
        if (!MediaLibraryPrefs.isAudioShowNotification(this)) {
            stopNotificationAndForeground();
            return;
        }
        super.onUpdateNotification(mediaSession, startInForegroundRequired);
    }

    @Override
    public int onStartCommand(@Nullable Intent intent, int flags, int startId) {
        String action = intent == null ? null : intent.getAction();
        if (MediaIntents.ACTION_STOP_AUDIO.equals(action)) {
            stopPlaybackAndService();
            return START_NOT_STICKY;
        }
        if (MediaIntents.ACTION_REFRESH_NOTIFICATION.equals(action)) {
            refreshNotificationState();
            return START_NOT_STICKY;
        }
        if (MediaIntents.ACTION_PLAY_AUDIO.equals(action)) {
            if (MediaLibraryPrefs.isAudioShowNotification(this)) {
                ensureFallbackForeground();
            }
            ArrayList<String> queue = intent.getStringArrayListExtra(MediaIntents.EXTRA_QUEUE);
            int index = intent.getIntExtra(MediaIntents.EXTRA_QUEUE_INDEX, 0);
            if (queue != null && !queue.isEmpty()) {
                playQueue(queue, index);
            }
        }
        return super.onStartCommand(intent, flags, startId);
    }

    private void refreshNotificationState() {
        if (session == null || player == null || player.getMediaItemCount() == 0) {
            stopNotificationAndForeground();
            stopSelf();
            return;
        }
        if (!MediaLibraryPrefs.isAudioShowNotification(this)) {
            stopNotificationAndForeground();
            return;
        }
        boolean playing = player.isPlaying();
        super.onUpdateNotification(session, playing);
    }

    private void stopPlaybackAndService() {
        main.removeCallbacks(progressTicker);
        saveProgress();
        if (player != null) {
            player.stop();
            player.clearMediaItems();
        }
        queuePaths.clear();
        stopNotificationAndForeground();
        stopSelf();
    }

    private void stopNotificationAndForeground() {
        if (startedFallbackForeground) {
            ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE);
            startedFallbackForeground = false;
        } else {
            ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE);
        }
        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (nm != null) {
            nm.cancel(PLAYBACK_NOTIF_ID);
        }
    }

    private void playQueue(final ArrayList<String> queue, final int startIndex) {
        io.execute(() -> {
            repository.reloadRoot();
            List<MediaItem> items = new ArrayList<>();
            List<String> paths = new ArrayList<>();
            int clampedStart = Math.max(0, Math.min(startIndex, queue.size() - 1));
            for (int i = 0; i < queue.size(); i++) {
                String relativePath = queue.get(i);
                DocumentFile file = repository.resolve(relativePath);
                if (file == null || !file.exists()) {
                    continue;
                }
                String name = file.getName() != null ? file.getName() : relativePath;
                boolean extractTags = Math.abs(i - clampedStart) <= 8;
                MediaMetadata metadata = extractTags
                        ? AudioMetadataLoader.load(this, file, name)
                        : fallbackMetadata(name);
                items.add(new MediaItem.Builder()
                        .setMediaId(relativePath)
                        .setUri(file.getUri())
                        .setMimeType(file.getType())
                        .setMediaMetadata(metadata)
                        .build());
                paths.add(relativePath);
            }
            int safeStart = Math.max(0, Math.min(startIndex, Math.max(0, items.size() - 1)));
            long startMs = resolveResumePosition(paths, safeStart);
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

    private MediaMetadata fallbackMetadata(String name) {
        return new MediaMetadata.Builder()
                .setTitle(MediaPlayerRepository.displayName(name, null))
                .setArtist(getString(R.string.audio_unknown_artist))
                .build();
    }

    private long resolveResumePosition(List<String> paths, int index) {
        if (paths.isEmpty() || index < 0 || index >= paths.size()) {
            return 0L;
        }
        JSONObject record = WatchStateStore.getEntry(this, paths.get(index));
        if (record != null && !record.optBoolean("watched", false)) {
            long stored = record.optLong("position", 0L);
            if (stored > 3000L) {
                return stored;
            }
        }
        return 0L;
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
            startForeground(PLAYBACK_NOTIF_ID, notification);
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

    private class SessionCallback implements MediaSession.Callback {
        private final SessionCommand stopCommand;

        SessionCallback(SessionCommand stopCommand) {
            this.stopCommand = stopCommand;
        }

        @NonNull
        @Override
        public MediaSession.ConnectionResult onConnect(
                @NonNull MediaSession mediaSession,
                @NonNull MediaSession.ControllerInfo controller) {
            MediaSession.ConnectionResult base =
                    MediaSession.Callback.super.onConnect(mediaSession, controller);
            return new MediaSession.ConnectionResult.AcceptedResultBuilder(mediaSession)
                    .setAvailableSessionCommands(
                            base.availableSessionCommands.buildUpon().add(stopCommand).build())
                    .setAvailablePlayerCommands(base.availablePlayerCommands)
                    .build();
        }

        @NonNull
        @Override
        public ListenableFuture<SessionResult> onCustomCommand(
                @NonNull MediaSession mediaSession,
                @NonNull MediaSession.ControllerInfo controller,
                @NonNull SessionCommand customCommand,
                @NonNull Bundle args) {
            if (MediaIntents.COMMAND_STOP_AUDIO.equals(customCommand.customAction)) {
                stopPlaybackAndService();
                return Futures.immediateFuture(new SessionResult(SessionResult.RESULT_SUCCESS));
            }
            return MediaSession.Callback.super.onCustomCommand(
                    mediaSession, controller, customCommand, args);
        }
    }
}
