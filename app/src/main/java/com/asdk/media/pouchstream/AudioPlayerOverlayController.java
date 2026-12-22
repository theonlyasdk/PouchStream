package com.asdk.media.pouchstream;

import android.app.Activity;
import android.content.ComponentName;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.ProgressBar;
import android.widget.SeekBar;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.widget.TooltipCompat;
import androidx.core.content.ContextCompat;
import androidx.media3.common.MediaItem;
import androidx.media3.common.MediaMetadata;
import androidx.media3.common.Player;
import androidx.media3.session.MediaController;
import androidx.media3.session.SessionCommand;
import androidx.media3.session.SessionToken;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.google.common.util.concurrent.ListenableFuture;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Coordinates the integrated mini-player bar, YouTube Music-style player overlay,
 * dynamic artwork ambient background, and live queue inside {@link MediaLibraryActivity}.
 */
final class AudioPlayerOverlayController implements AudioPlayerGestures.Host {

    private static final long TICK_MS = 250L;
    private static final float[] SPEED_STEPS = {0.75f, 1.0f, 1.25f, 1.5f, 2.0f};
    private static final String[] SPEED_LABELS = {"0.75", "1.0", "1.25", "1.5", "2.0"};
    private static final int[] SLEEP_MINUTES = {0, 15, 30, 45, 60};

    private final Activity activity;
    private final AudioPlayerGestures gestures;
    private final AudioQueueAdapter queueAdapter;

    private final View overlayRoot;
    private final View miniPlayer;
    private final ProgressBar miniProgress;
    private final ImageView miniArtView;
    private final ImageView miniArtIcon;
    private final TextView miniTitle;
    private final TextView miniArtist;
    private final ImageButton miniPlayPause;

    private final ImageView artworkView;
    private final ImageView artworkFallback;
    private final TextView queueCount;
    private final TextView queueHandleCount;
    private final TextView titleView;
    private final TextView subtitleView;
    private final TextView speedChip;
    private final TextView timerChip;
    private final TextView miniHeaderTitle;
    private final TextView miniHeaderArtist;
    private final ImageButton miniHeaderPlayPause;
    private final TextView elapsedView;
    private final TextView durationView;
    private final SeekBar seekBar;
    private final ImageButton btnShuffle;
    private final ImageButton btnPlayPause;
    private final ImageButton btnRepeat;
    private final View dotShuffle;
    private final View dotRepeat;

    private ListenableFuture<MediaController> controllerFuture;
    private MediaController controller;
    private boolean userSeeking;
    private boolean pendingPlayback;
    private boolean pendingTogglePlayPause;
    private int lastArtHash;
    private int lastQueueSignature;
    private int sleepMinutesSelected;

    private final Handler main = new Handler(Looper.getMainLooper());
    private final Runnable clearPending = () -> pendingPlayback = false;
    private final Runnable sleepPauseRunnable = () -> {
        sleepMinutesSelected = 0;
        updateTimerChipLabel();
        if (controller != null && controller.isConnected()) {
            controller.pause();
        }
    };
    private final Runnable ticker = new Runnable() {
        @Override
        public void run() {
            updateProgress();
            if (controller != null && controller.isConnected() && controller.isPlaying()) {
                main.postDelayed(this, TICK_MS);
            }
        }
    };

    private final Player.Listener listener = new Player.Listener() {
        @Override
        public void onEvents(@NonNull Player player, @NonNull Player.Events events) {
            sync();
        }
    };

    AudioPlayerOverlayController(Activity activity, View root) {
        this.activity = activity;
        this.gestures = new AudioPlayerGestures(activity, root, this);
        this.queueAdapter = new AudioQueueAdapter(activity, this::playQueueIndex);

        this.overlayRoot = root.findViewById(R.id.audio_player_overlay);
        this.miniPlayer = root.findViewById(R.id.audio_mini_player);
        this.miniProgress = root.findViewById(R.id.audio_mini_progress);
        this.miniArtView = root.findViewById(R.id.audio_mini_art);
        this.miniArtIcon = root.findViewById(R.id.audio_mini_art_icon);
        this.miniTitle = root.findViewById(R.id.audio_mini_title);
        this.miniArtist = root.findViewById(R.id.audio_mini_artist);
        this.miniPlayPause = root.findViewById(R.id.btn_mini_play_pause);

        this.artworkView = root.findViewById(R.id.audio_artwork);
        this.artworkFallback = root.findViewById(R.id.audio_artwork_fallback);
        this.queueCount = root.findViewById(R.id.audio_queue_count);
        this.queueHandleCount = root.findViewById(R.id.audio_queue_handle_count);
        this.titleView = root.findViewById(R.id.audio_title);
        this.subtitleView = root.findViewById(R.id.audio_subtitle);
        this.speedChip = root.findViewById(R.id.chip_audio_speed);
        this.timerChip = root.findViewById(R.id.chip_audio_timer);
        this.miniHeaderTitle = root.findViewById(R.id.audio_queue_mini_title);
        this.miniHeaderArtist = root.findViewById(R.id.audio_queue_mini_artist);
        this.miniHeaderPlayPause = root.findViewById(R.id.btn_audio_queue_play_pause);
        this.elapsedView = root.findViewById(R.id.audio_elapsed);
        this.durationView = root.findViewById(R.id.audio_duration);
        this.seekBar = root.findViewById(R.id.audio_seek);
        this.btnShuffle = root.findViewById(R.id.btn_audio_shuffle);
        this.btnPlayPause = root.findViewById(R.id.btn_audio_play_pause);
        this.btnRepeat = root.findViewById(R.id.btn_audio_repeat);
        this.dotShuffle = root.findViewById(R.id.dot_audio_shuffle);
        this.dotRepeat = root.findViewById(R.id.dot_audio_repeat);

        RecyclerView queueList = root.findViewById(R.id.audio_queue_list);
        queueList.setLayoutManager(new LinearLayoutManager(activity));
        queueList.setAdapter(queueAdapter);

        wireButtons(root);
        wireSeekBar();
        applyAmbientColor(AlbumArtColorSampler.DEFAULT_DARK);
        updateTimerChipLabel();
    }

    private void wireButtons(View root) {
        ImageButton miniStop = root.findViewById(R.id.btn_mini_stop);
        ImageButton collapse = root.findViewById(R.id.btn_audio_collapse);
        ImageButton more = root.findViewById(R.id.btn_audio_more);
        ImageButton prev = root.findViewById(R.id.btn_audio_prev);
        ImageButton next = root.findViewById(R.id.btn_audio_next);
        ImageButton queuePrev = root.findViewById(R.id.btn_audio_queue_prev);
        ImageButton queueNext = root.findViewById(R.id.btn_audio_queue_next);
        TextView infoChip = root.findViewById(R.id.chip_audio_info);

        miniPlayPause.setOnClickListener(v -> togglePlayPause());
        miniStop.setOnClickListener(v -> stopPlayback());

        collapse.setOnClickListener(v -> collapse());
        more.setOnClickListener(v -> showMoreMenu());
        btnPlayPause.setOnClickListener(v -> togglePlayPause());
        miniHeaderPlayPause.setOnClickListener(v -> togglePlayPause());
        prev.setOnClickListener(v -> onSkipPrevious());
        next.setOnClickListener(v -> onSkipNext());
        queuePrev.setOnClickListener(v -> onSkipPrevious());
        queueNext.setOnClickListener(v -> onSkipNext());
        btnShuffle.setOnClickListener(v -> toggleShuffle());
        btnRepeat.setOnClickListener(v -> cycleRepeat());

        speedChip.setOnClickListener(v -> showSpeedPicker());
        timerChip.setOnClickListener(v -> showSleepTimerPicker());
        infoChip.setOnClickListener(v -> showTrackInfoDialog());

        TooltipCompat.setTooltipText(collapse, activity.getString(R.string.audio_minimize));
        TooltipCompat.setTooltipText(btnShuffle, activity.getString(R.string.audio_shuffle));
        TooltipCompat.setTooltipText(btnRepeat, activity.getString(R.string.audio_repeat));
    }

    private void wireSeekBar() {
        seekBar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar bar, int progress, boolean fromUser) {
                if (fromUser && controller != null && controller.isConnected()) {
                    long duration = Math.max(0L, controller.getDuration());
                    elapsedView.setText(MediaPlayerRepository.formatDuration(
                            (duration * progress) / 1000L));
                }
            }

            @Override
            public void onStartTrackingTouch(SeekBar bar) {
                userSeeking = true;
            }

            @Override
            public void onStopTrackingTouch(SeekBar bar) {
                userSeeking = false;
                if (controller != null && controller.isConnected()) {
                    long duration = Math.max(0L, controller.getDuration());
                    controller.seekTo((duration * bar.getProgress()) / 1000L);
                }
            }
        });
    }

    void onStart() {
        ensureControllerConnected();
    }

    private void ensureControllerConnected() {
        if (controller != null && controller.isConnected()) {
            return;
        }
        releaseController();
        SessionToken token = new SessionToken(
                activity, new ComponentName(activity, AudioPlaybackService.class));
        controllerFuture = new MediaController.Builder(activity, token).buildAsync();
        controllerFuture.addListener(this::onConnected, ContextCompat.getMainExecutor(activity));
    }

    void onStop() {
        main.removeCallbacks(ticker);
        releaseController();
    }

    private void releaseController() {
        if (controller != null) {
            controller.removeListener(listener);
            controller = null;
        }
        if (controllerFuture != null) {
            MediaController.releaseFuture(controllerFuture);
            controllerFuture = null;
        }
    }

    void startPlayback(String initialTitle) {
        pendingPlayback = true;
        main.removeCallbacks(clearPending);
        main.postDelayed(clearPending, 4000L);
        if (initialTitle != null && !initialTitle.isEmpty()) {
            titleView.setText(initialTitle);
            miniTitle.setText(initialTitle);
            miniHeaderTitle.setText(initialTitle);
        }
        showFallbackArt();
        ensureControllerConnected();
        expand();
    }

    void expand() {
        ensureControllerConnected();
        gestures.animateQueue(false);
        gestures.animateExpand(true);
    }

    void collapse() {
        gestures.animateQueue(false);
        gestures.animateExpand(false);
    }

    boolean handleBackPressed() {
        if (gestures.getQueueProgress() > 0.2f) {
            gestures.animateQueue(false);
            return true;
        }
        if (gestures.getExpandProgress() > 0.2f) {
            gestures.animateExpand(false);
            return true;
        }
        return false;
    }

    private void onConnected() {
        if (controllerFuture == null) {
            return;
        }
        try {
            controller = controllerFuture.get();
        } catch (Exception ignored) {
            return;
        }
        if (controller == null) {
            return;
        }
        controller.addListener(listener);
        if (pendingTogglePlayPause) {
            pendingTogglePlayPause = false;
            togglePlayPause();
        }
        sync();
    }

    private void sync() {
        main.removeCallbacks(ticker);
        if (controller == null || !controller.isConnected()
                || controller.getMediaItemCount() <= 0
                || controller.getPlaybackState() == Player.STATE_IDLE) {
            if (pendingPlayback) {
                return;
            }
            miniPlayer.setVisibility(View.GONE);
            gestures.snapCollapsedImmediate();
            return;
        }
        pendingPlayback = false;
        main.removeCallbacks(clearPending);

        if (gestures.getExpandProgress() < 0.05f) {
            miniPlayer.setVisibility(View.VISIBLE);
        }

        MediaItem item = controller.getCurrentMediaItem();
        if (item == null) {
            return;
        }
        updateMetadata(item);
        updateQueueList();
        updateControls();
        updateProgress();
        if (controller.isPlaying()) {
            main.postDelayed(ticker, TICK_MS);
        }
    }

    private void updateMetadata(MediaItem item) {
        MediaMetadata meta = item.mediaMetadata;
        CharSequence title = meta.title != null ? meta.title : item.mediaId;
        CharSequence artist = meta.artist != null
                ? meta.artist : activity.getString(R.string.audio_unknown_artist);

        miniTitle.setText(title);
        miniArtist.setText(artist);
        titleView.setText(title);
        subtitleView.setText(formatSubtitle(meta, artist));
        miniHeaderTitle.setText(title);
        miniHeaderArtist.setText(artist);

        int count = controller.getMediaItemCount();
        int idx = controller.getCurrentMediaItemIndex();
        String counter = (count > 0 && idx >= 0)
                ? activity.getString(R.string.audio_track_of_format, idx + 1, count) : "";
        queueCount.setText(counter);
        queueHandleCount.setText(counter);

        updateArtwork(meta.artworkData);
    }

    private CharSequence formatSubtitle(MediaMetadata meta, CharSequence artist) {
        if (meta.albumTitle != null && meta.albumTitle.length() > 0) {
            return artist + " \u2022 " + meta.albumTitle;
        }
        return artist;
    }

    private void updateArtwork(@Nullable byte[] bytes) {
        if (bytes == null || bytes.length == 0) {
            showFallbackArt();
            return;
        }
        int hash = Arrays.hashCode(bytes);
        if (hash == lastArtHash && artworkView.getVisibility() == View.VISIBLE) {
            return;
        }
        Bitmap bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.length);
        if (bitmap == null) {
            showFallbackArt();
            return;
        }
        lastArtHash = hash;
        artworkView.setImageBitmap(bitmap);
        artworkView.setVisibility(View.VISIBLE);
        artworkFallback.setVisibility(View.GONE);
        miniArtView.setImageBitmap(bitmap);
        miniArtView.setVisibility(View.VISIBLE);
        miniArtIcon.setVisibility(View.GONE);
        applyAmbientColor(AlbumArtColorSampler.sampleDarkBackground(bitmap));
    }

    private void showFallbackArt() {
        lastArtHash = 0;
        artworkView.setImageDrawable(null);
        artworkView.setVisibility(View.GONE);
        artworkFallback.setVisibility(View.VISIBLE);
        miniArtView.setImageDrawable(null);
        miniArtView.setVisibility(View.GONE);
        miniArtIcon.setVisibility(View.VISIBLE);
        applyAmbientColor(AlbumArtColorSampler.DEFAULT_DARK);
    }

    private void applyAmbientColor(int topColor) {
        GradientDrawable gradient = new GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{topColor, 0xFF0A0A0A});
        overlayRoot.setBackground(gradient);
    }

    private void updateQueueList() {
        int count = controller.getMediaItemCount();
        int active = controller.getCurrentMediaItemIndex();
        int sig = count * 31 + (count > 0 ? controller.getMediaItemAt(0).mediaId.hashCode() : 0);
        if (sig != lastQueueSignature) {
            lastQueueSignature = sig;
            List<MediaItem> list = new ArrayList<>(count);
            for (int i = 0; i < count; i++) {
                list.add(controller.getMediaItemAt(i));
            }
            queueAdapter.update(list, active);
        } else {
            queueAdapter.setActiveIndex(active);
        }
    }

    private void updateControls() {
        boolean activePlaying = controller.isPlaying() || controller.getPlayWhenReady();
        int playRes = activePlaying ? R.drawable.ic_media_pause : R.drawable.ic_media_play;
        String desc = activity.getString(activePlaying ? R.string.player_pause : R.string.player_play);
        miniPlayPause.setImageResource(playRes);
        miniPlayPause.setContentDescription(desc);
        btnPlayPause.setImageResource(playRes);
        btnPlayPause.setContentDescription(desc);
        miniHeaderPlayPause.setImageResource(playRes);
        miniHeaderPlayPause.setContentDescription(desc);

        int white = ContextCompat.getColor(activity, R.color.player_text_primary);
        int muted = ContextCompat.getColor(activity, R.color.player_text_secondary);
        boolean shuffleOn = controller.getShuffleModeEnabled();
        btnShuffle.setColorFilter(shuffleOn ? white : muted);
        dotShuffle.setVisibility(shuffleOn ? View.VISIBLE : View.GONE);

        int repeat = controller.getRepeatMode();
        boolean repeatOn = repeat != Player.REPEAT_MODE_OFF;
        btnRepeat.setImageResource(repeat == Player.REPEAT_MODE_ONE
                ? R.drawable.ic_audio_repeat_one : R.drawable.ic_audio_repeat);
        btnRepeat.setColorFilter(repeatOn ? white : muted);
        dotRepeat.setVisibility(repeatOn ? View.VISIBLE : View.GONE);

        float speed = controller.getPlaybackParameters().speed;
        speedChip.setText(activity.getString(R.string.audio_chip_speed, formatSpeed(speed)));
    }

    private void updateProgress() {
        if (controller == null || !controller.isConnected()) {
            return;
        }
        long duration = Math.max(0L, controller.getDuration());
        long position = Math.max(0L, controller.getCurrentPosition());
        int progress = duration > 0L ? (int) ((position * 1000L) / duration) : 0;
        int clamped = Math.max(0, Math.min(1000, progress));
        miniProgress.setProgress(clamped);
        durationView.setText(MediaPlayerRepository.formatDuration(duration));
        if (!userSeeking) {
            elapsedView.setText(MediaPlayerRepository.formatDuration(position));
            seekBar.setProgress(clamped);
        }
    }

    private void playQueueIndex(int index) {
        if (controller == null || !controller.isConnected()) {
            ensureControllerConnected();
            return;
        }
        if (index < 0 || index >= controller.getMediaItemCount()) {
            return;
        }
        controller.seekTo(index, 0L);
        if (controller.getPlaybackState() == Player.STATE_IDLE) {
            controller.prepare();
        }
        controller.play();
        queueAdapter.setActiveIndex(index);
    }

    private void togglePlayPause() {
        if (controller == null || !controller.isConnected()) {
            pendingTogglePlayPause = true;
            ensureControllerConnected();
            return;
        }
        if (controller.getPlayWhenReady()) {
            controller.pause();
        } else {
            if (controller.getPlaybackState() == Player.STATE_IDLE) {
                controller.prepare();
            }
            controller.play();
        }
        updateControls();
    }

    private void toggleShuffle() {
        if (controller != null && controller.isConnected()) {
            controller.setShuffleModeEnabled(!controller.getShuffleModeEnabled());
        }
    }

    private void cycleRepeat() {
        if (controller == null || !controller.isConnected()) {
            return;
        }
        int cur = controller.getRepeatMode();
        int next = cur == Player.REPEAT_MODE_OFF ? Player.REPEAT_MODE_ALL
                : (cur == Player.REPEAT_MODE_ALL ? Player.REPEAT_MODE_ONE : Player.REPEAT_MODE_OFF);
        controller.setRepeatMode(next);
    }

    private void showMoreMenu() {
        float speed = controller != null && controller.isConnected()
                ? controller.getPlaybackParameters().speed : 1.0f;
        ArrayList<ActionSheet.Action> actions = new ArrayList<>();
        actions.add(new ActionSheet.Action(R.drawable.ic_action_speed,
                activity.getString(R.string.audio_speed_label, formatSpeed(speed)),
                this::showSpeedPicker));
        actions.add(new ActionSheet.Action(R.drawable.ic_action_timer,
                activity.getString(R.string.audio_chip_timer), this::showSleepTimerPicker));
        actions.add(new ActionSheet.Action(R.drawable.ic_media_info,
                activity.getString(R.string.audio_chip_info), this::showTrackInfoDialog));
        actions.add(new ActionSheet.Action(R.drawable.ic_audio_stop,
                activity.getString(R.string.audio_stop), this::stopPlayback));
        ActionSheet.show(activity, actions);
    }

    private void showSpeedPicker() {
        if (controller == null || !controller.isConnected()) {
            return;
        }
        float current = controller.getPlaybackParameters().speed;
        int checked = 1;
        String[] labels = new String[SPEED_STEPS.length];
        for (int i = 0; i < SPEED_STEPS.length; i++) {
            labels[i] = SPEED_LABELS[i] + "x";
            if (Math.abs(SPEED_STEPS[i] - current) < 0.05f) {
                checked = i;
            }
        }
        ChoiceDialog.show(activity, R.string.audio_speed_title, labels, checked,
                which -> controller.setPlaybackSpeed(SPEED_STEPS[which]));
    }

    private void showSleepTimerPicker() {
        int checked = 0;
        String[] labels = new String[SLEEP_MINUTES.length];
        for (int i = 0; i < SLEEP_MINUTES.length; i++) {
            labels[i] = SLEEP_MINUTES[i] == 0
                    ? activity.getString(R.string.player_track_off)
                    : SLEEP_MINUTES[i] + " min";
            if (SLEEP_MINUTES[i] == sleepMinutesSelected) {
                checked = i;
            }
        }
        ChoiceDialog.show(activity, R.string.audio_chip_timer, labels, checked, which -> {
            sleepMinutesSelected = SLEEP_MINUTES[which];
            main.removeCallbacks(sleepPauseRunnable);
            if (sleepMinutesSelected > 0) {
                main.postDelayed(sleepPauseRunnable, sleepMinutesSelected * 60_000L);
            }
            updateTimerChipLabel();
        });
    }

    private void updateTimerChipLabel() {
        timerChip.setText(sleepMinutesSelected > 0
                ? sleepMinutesSelected + "m"
                : activity.getString(R.string.audio_chip_timer));
    }

    private void showTrackInfoDialog() {
        if (controller == null || !controller.isConnected()) {
            return;
        }
        MediaItem item = controller.getCurrentMediaItem();
        if (item == null) {
            return;
        }
        MediaMetadata meta = item.mediaMetadata;
        CharSequence title = meta.title != null ? meta.title : item.mediaId;
        String details = activity.getString(R.string.audio_unknown_artist);
        if (meta.artist != null) {
            details = meta.artist.toString();
        }
        if (meta.albumTitle != null && meta.albumTitle.length() > 0) {
            details += "\n" + meta.albumTitle;
        }
        long dur = Math.max(0L, controller.getDuration());
        if (dur > 0L) {
            details += "\n" + MediaPlayerRepository.formatDuration(dur);
        }
        new AlertDialog.Builder(activity)
                .setTitle(title)
                .setMessage(details)
                .setPositiveButton(R.string.ok, null)
                .show();
    }

    private void stopPlayback() {
        pendingPlayback = false;
        main.removeCallbacks(clearPending);
        main.removeCallbacks(sleepPauseRunnable);
        sleepMinutesSelected = 0;
        updateTimerChipLabel();
        if (controller != null && controller.isConnected()) {
            controller.sendCustomCommand(
                    new SessionCommand(MediaIntents.COMMAND_STOP_AUDIO, Bundle.EMPTY),
                    Bundle.EMPTY);
        }
        Intent stopIntent = new Intent(activity, AudioPlaybackService.class);
        stopIntent.setAction(MediaIntents.ACTION_STOP_AUDIO);
        activity.startService(stopIntent);
        miniPlayer.setVisibility(View.GONE);
        gestures.snapCollapsedImmediate();
    }

    private static String formatSpeed(float speed) {
        for (int i = 0; i < SPEED_STEPS.length; i++) {
            if (Math.abs(SPEED_STEPS[i] - speed) < 0.05f) {
                return SPEED_LABELS[i];
            }
        }
        return String.valueOf(speed);
    }

    @Override
    public void onSkipNext() {
        if (controller != null && controller.isConnected()) {
            controller.seekToNext();
        }
    }

    @Override
    public void onSkipPrevious() {
        if (controller != null && controller.isConnected()) {
            controller.seekToPrevious();
        }
    }

    @Override
    public void onExpandChanged(float expandProgress) {
        if (controller != null && controller.isConnected()
                && controller.getMediaItemCount() > 0
                && controller.getPlaybackState() != Player.STATE_IDLE) {
            miniPlayer.setVisibility(expandProgress < 0.98f ? View.VISIBLE : View.GONE);
        }
    }

    @Override
    public void onQueueChanged(float queueProgress) {
        // Handled by AudioPlayerGestures morphing.
    }
}
