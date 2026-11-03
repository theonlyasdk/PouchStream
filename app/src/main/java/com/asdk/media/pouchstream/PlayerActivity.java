package com.asdk.media.pouchstream;

import android.content.ActivityNotFoundException;
import android.content.ContentResolver;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.content.res.Configuration;
import android.media.AudioManager;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.GestureDetector;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.WindowManager;
import android.view.animation.DecelerateInterpolator;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;


import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.activity.OnBackPressedCallback;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.appcompat.widget.TooltipCompat;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.core.view.WindowInsetsControllerCompat;
import androidx.documentfile.provider.DocumentFile;

import androidx.media3.common.AudioAttributes;
import androidx.media3.common.C;
import androidx.media3.common.MediaItem;
import androidx.media3.common.MediaMetadata;
import androidx.media3.common.PlaybackException;
import androidx.media3.common.PlaybackParameters;
import androidx.media3.common.Player;
import androidx.media3.common.VideoSize;
import androidx.media3.exoplayer.ExoPlayer;
import androidx.media3.exoplayer.SeekParameters;
import androidx.media3.ui.AspectRatioFrameLayout;
import androidx.media3.ui.PlayerView;

import org.json.JSONObject;

import java.io.IOException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;

/// Material 2 video player. Flat dark app bar and control panel over the video,
/// blue seek bar, circular play button and snackbar-style feedback. The whole
/// surface handles gestures: tap toggles the chrome, double-tap seeks,
/// horizontal drag scrubs, edge drags change brightness / volume.
/// Playback state is shared with the server portal through
/// [WatchStateStore]; sibling .srt/.ass/.vtt files load automatically and
/// a Next-Up snackbar offers the following queue item instead of autoplay.
public class PlayerActivity extends AppCompatActivity {

    private static final long PROGRESS_SAVE_INTERVAL_MS = 4000L;
    private static final long NEXT_UP_TIMEOUT_MS = 4000L;
    private static final int AUTOPLAY_COUNTDOWN_SECONDS = 5;
    private static final long DEFAULT_SEEK_STEP_MS = 10_000L;
    private static final float EDGE_FRACTION = 0.28f;
    private static final float SWIPE_FULL_WIDTH = 0.85f;
    private static final long SWIPE_FULL_DURATION_CAP = 120_000L;

    private static final int ORIENTATION_AUTO = 0;
    private static final int ORIENTATION_LANDSCAPE = 1;
    private static final int ORIENTATION_PORTRAIT = 2;

    private enum AspectMode { FIT, STRETCH, CROP }

    private enum TouchAction { NONE, SEEK, BRIGHTNESS, VOLUME }

    // ------------------------------------------------------------------ views
    private PlayerView playerView;
    private View gestureSurface;
    private View topBar;
    private View bottomBar;
    private TextView titleText;
    private TextView timeCurrent;
    private TextView timeTotal;
    private TextView nextUpText;
    private View nextUpPrompt;
    private View errorState;
    private SeekBar seeker;
    private ImageButton playPause;
    private ImageButton fullscreenButton;
    private ImageButton previousButton;
    private ImageButton rewindButton;
    private ImageButton forwardButton;
    private ImageButton nextButton;
    private ProgressBar buffering;

    // ------------------------------------------------------------------ playback state
    private ExoPlayer player;
    private MediaPlayerRepository repository;
    private PlayerOsdController osd;
    private PlayerOptionsController optionsController;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());

    private final ArrayList<String> queue = new ArrayList<>();
    private int queueIndex;
    @Nullable private String currentRawName;
    @Nullable private String currentRelativePath;
    private final List<DocumentFile> currentSubtitles = new ArrayList<>();
    private final ActivityResultLauncher<String[]> subtitleImportLauncher =
            registerForActivityResult(new ActivityResultContracts.OpenDocument(), uri -> {
                if (uri != null) {
                    importSubtitle(uri);
                }
            });
    /** Explicit start position from the caller; -1 means "use saved resume position". */
    private long pendingStartMs = -1L;
    /** True while the sync-conflict dialog re-enters playIndex for the same slot. */
    private boolean skipSaveOnNextPlay;
    /** Double-tap seek distance; user-configurable in Player settings. */
    private long seekStepMs = DEFAULT_SEEK_STEP_MS;

    private boolean userSeeking;
    private boolean showRemainingTime;
    private AspectMode aspectMode = AspectMode.FIT;
    private boolean immersiveMode;
    private boolean autoLandscapeApplied;
    private int orientationSelection = ORIENTATION_AUTO;
    private float currentSpeed = PlayerSettingsStore.DEFAULT_PLAYBACK_SPEED;
    private long nextSleepDeadline;
    private boolean brightnessOverridden;
    private boolean progressTickerRunning;
    private boolean progressSaverRunning;

    // ------------------------------------------------------------------ gesture state
    private GestureDetector gestureDetector;
    private TouchAction touchAction = TouchAction.NONE;
    private float touchStartX;
    private float touchStartY;
    private long touchStartPosMs;
    private long pendingSeekTarget = -1L;
    private float brightnessStart = 0.5f;
    private float volumeStart;
    private int audioMaxVolume = 100;
    private AudioManager volumeManager;
    private int touchSlop;
    /** True while the chrome is shown; animations change this immediately. */
    private boolean controlsShown;

    /** Live gesture gates, refreshed on resume so Player settings apply at once. */
    private boolean gestureSeekEnabled = true;
    private boolean gestureBrightnessEnabled = true;
    private boolean gestureVolumeEnabled = true;

    /** Autoplay countdown state; -1 means no countdown is running. */
    private int autoplayNextIndex = -1;
    private int autoplayRemaining;
    private String autoplayNextLabel = "";

    private final Runnable controlsTimeout = this::hideControls;
    private final Runnable progressTicker = new Runnable() {
        @Override
        public void run() {
            refreshSeekBar();
            if (progressTickerRunning) {
                mainHandler.postDelayed(this, 500L);
            }
        }
    };
    private final Runnable progressSaver = new Runnable() {
        @Override
        public void run() {
            saveProgress();
            if (progressSaverRunning) {
                mainHandler.postDelayed(this, PROGRESS_SAVE_INTERVAL_MS);
            }
        }
    };
    private final Runnable hideNextUp = () -> osd.fadeOut(nextUpPrompt);
    private final Runnable autoplayCountdown = new Runnable() {
        @Override
        public void run() {
            if (autoplayNextIndex < 0 || autoplayRemaining <= 0) {
                return;
            }
            autoplayRemaining--;
            if (autoplayRemaining <= 0) {
                int next = autoplayNextIndex;
                autoplayNextIndex = -1;
                osd.fadeOut(nextUpPrompt);
                if (next < queue.size()) {
                    playIndex(next);
                }
                return;
            }
            nextUpText.setText(getString(R.string.next_up_autoplay,
                    autoplayNextLabel, autoplayRemaining));
            mainHandler.postDelayed(this, 1000L);
        }
    };
    private final Runnable endSleepTimer = new Runnable() {
        @Override
        public void run() {
            nextSleepDeadline = 0L;
            osd.cancelSleepCountdown();
            if (player != null && player.isPlaying()) {
                player.pause();
                Toast.makeText(PlayerActivity.this, R.string.sleep_paused_playback,
                        Toast.LENGTH_LONG).show();
            }
        }
    };

    /** Consumes Back while the options overlay is open (pop page or hide it). */
    private final OnBackPressedCallback optionsBackCallback = new OnBackPressedCallback(false) {
        @Override
        public void handleOnBackPressed() {
            optionsController.handleBack();
        }
    };

    /** Consumes Back while the player is open and asks before exiting. */
    private final OnBackPressedCallback exitBackCallback = new OnBackPressedCallback(true) {
        @Override
        public void handleOnBackPressed() {
            confirmExit();
        }
    };

    // ------------------------------------------------------------------ lifecycle

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_player);
        WindowCompat.setDecorFitsSystemWindows(getWindow(), false);

        repository = new MediaPlayerRepository(this);
        bindViews();
        // Must be registered before the options callback so the overlay wins Back while open.
        getOnBackPressedDispatcher().addCallback(this, exitBackCallback);
        setupOptionsOverlay();
        applyWindowInsets();
        setupSeeker();
        touchSlop = ViewConfiguration.get(this).getScaledTouchSlop();

        readIntent();
        gestureDetector = new GestureDetector(this, new TapGesture());
        gestureSurface.setOnTouchListener((v, e) -> handleSurfaceTouch(e));

        currentSpeed = PlayerSettingsStore.getPlaybackSpeed(this);
        seekStepMs = PlayerSettingsStore.getDoubleTapSeekSeconds(this) * 1000L;
        int storedAspect = PlayerSettingsStore.getDefaultAspectMode(this);
        aspectMode = AspectMode.values()[Math.max(0, Math.min(2, storedAspect))];
        refreshGesturePrefs();
        bindActions();

        playIndex(queueIndex);
    }

    private void bindViews() {
        playerView = findViewById(R.id.player_view);
        gestureSurface = findViewById(R.id.player_gesture);
        topBar = findViewById(R.id.player_top_bar);
        bottomBar = findViewById(R.id.player_bottom_bar);
        titleText = findViewById(R.id.player_title);
        timeCurrent = findViewById(R.id.player_time_current);
        timeTotal = findViewById(R.id.player_time_total);
        TextView ripple = findViewById(R.id.player_ripple);
        TextView rubber = findViewById(R.id.player_rubber);
        TextView sleepChip = findViewById(R.id.player_sleep_chip);
        osd = new PlayerOsdController(this, mainHandler);
        osd.attach(ripple, rubber, sleepChip);
        nextUpPrompt = findViewById(R.id.player_next_up);
        nextUpText = findViewById(R.id.player_next_up_text);
        errorState = findViewById(R.id.player_error_state);
        seeker = findViewById(R.id.player_seeker);
        playPause = findViewById(R.id.btn_player_playpause);
        fullscreenButton = findViewById(R.id.btn_player_fullscreen);
        previousButton = findViewById(R.id.btn_player_previous);
        rewindButton = findViewById(R.id.btn_player_rewind);
        forwardButton = findViewById(R.id.btn_player_forward);
        nextButton = findViewById(R.id.btn_player_next);
        buffering = findViewById(R.id.player_buffering);
        osd.attachPlayRipple(findViewById(R.id.player_play_ripple), playPause, bottomBar);
    }

    /**
     * Full-screen options overlay: creation, view wiring and Back routing. The
     * controller owns its pages; the host methods below only apply the result.
     */
    private void setupOptionsOverlay() {
        optionsController = new PlayerOptionsController(this, new PlayerOptionsController.Events() {
            @Override
            public ExoPlayer getPlayer() {
                return player;
            }

            @Override
            public int getAspectModeOrdinal() {
                return aspectMode.ordinal();
            }

            @Override
            public void onAspectChosen(int which) {
                aspectMode = AspectMode.values()[which];
                applyAspectMode();
            }

            @Override
            public float getPlaybackSpeed() {
                return currentSpeed;
            }

            @Override
            public void onSpeedChosen(float speed) {
                currentSpeed = speed;
                PlayerSettingsStore.setPlaybackSpeed(PlayerActivity.this, speed);
                if (player != null) {
                    player.setPlaybackParameters(new PlaybackParameters(speed));
                }
            }

            @Override
            public long getSleepDeadline() {
                return nextSleepDeadline;
            }

            @Override
            public void onSleepChosen(long minutes) {
                setSleepTimer(minutes);
            }

            @Override
            public int getOrientationSelection() {
                return orientationSelection;
            }

            @Override
            public void onOrientationChosen(int which) {
                orientationSelection = which;
                applyOrientationSelection();
            }

            @Override
            public void openPlayerSettings() {
                PlayerActivity.this.openPlayerSettings();
            }

            @Override
            public void onSubtitleImportRequested() {
                launchSubtitleImport();
            }

            @Override
            public void setOptionsBackEnabled(boolean enabled) {
                optionsBackCallback.setEnabled(enabled);
            }
        });
        View overlay = findViewById(R.id.player_options_overlay);
        TextView title = findViewById(R.id.options_title);
        LinearLayout content = findViewById(R.id.options_content);
        ImageButton close = findViewById(R.id.options_close);
        optionsController.attach(overlay, title, content, close);
        getOnBackPressedDispatcher().addCallback(this, optionsBackCallback);
    }

    /** Asks before leaving the player; the position itself is saved in onPause. */
    private void confirmExit() {
        new AlertDialog.Builder(this)
                .setTitle(R.string.player_exit_confirm_title)
                .setMessage(R.string.player_exit_confirm_message)
                .setPositiveButton(R.string.player_exit_confirm_exit, (dialog, which) -> finish())
                .setNegativeButton(R.string.cancel, null)
                .show();
    }

    private void bindActions() {
        View back = findViewById(R.id.btn_player_back);
        View tracks = findViewById(R.id.btn_player_tracks);
        View orientation = findViewById(R.id.btn_player_orientation);
        View aspect = findViewById(R.id.btn_player_aspect);
        View more = findViewById(R.id.btn_player_more);

        back.setOnClickListener(v -> confirmExit());
        playPause.setOnClickListener(v -> onPlayPauseTapped());
        previousButton.setOnClickListener(v -> playStep(-1));
        rewindButton.setOnClickListener(v -> doubleTapSeek(false));
        forwardButton.setOnClickListener(v -> doubleTapSeek(true));
        nextButton.setOnClickListener(v -> playStep(1));
        tracks.setOnClickListener(v -> openSubtitlesPage());
        orientation.setOnClickListener(v -> showOrientationDialog());
        aspect.setOnClickListener(v -> cycleAspect());
        fullscreenButton.setOnClickListener(v -> toggleFullscreen());
        more.setOnClickListener(v -> openOptionsOverlay());
        timeCurrent.setOnClickListener(v -> toggleTimeMode());
        findViewById(R.id.btn_player_retry).setOnClickListener(v -> playIndex(queueIndex));
        findViewById(R.id.btn_player_close).setOnClickListener(v -> finish());

        // Long-press tooltips for every icon-only button (icon buttons have no visible label).
        TooltipCompat.setTooltipText(back, getString(R.string.media_library_back));
        TooltipCompat.setTooltipText(tracks, getString(R.string.menu_tracks));
        TooltipCompat.setTooltipText(orientation, getString(R.string.menu_orientation));
        TooltipCompat.setTooltipText(aspect, getString(R.string.menu_aspect));
        TooltipCompat.setTooltipText(more, getString(R.string.media_library_menu));
        TooltipCompat.setTooltipText(previousButton, getString(R.string.player_previous_episode));
        TooltipCompat.setTooltipText(rewindButton, getString(R.string.player_fast_backward));
        TooltipCompat.setTooltipText(forwardButton, getString(R.string.player_fast_forward));
        TooltipCompat.setTooltipText(nextButton, getString(R.string.player_next_episode));
        applyFullscreenUi(immersiveMode);
        updateTransportVisibility();
        updateTransportEnabled();
    }

    private void readIntent() {
        ArrayList<String> incoming = getIntent().getStringArrayListExtra(MediaIntents.EXTRA_QUEUE);
        queue.clear();
        if (incoming != null) {
            queue.addAll(incoming);
        }
        if (queue.isEmpty()) {
            String solo = getIntent().getStringExtra(MediaIntents.EXTRA_PATH);
            if (solo != null) {
                queue.add(solo);
            }
        }
        queueIndex = getIntent().getIntExtra(MediaIntents.EXTRA_QUEUE_INDEX, 0);
        if (queueIndex < 0 || queueIndex >= queue.size()) {
            queueIndex = 0;
        }
        pendingStartMs = getIntent().getLongExtra(MediaIntents.EXTRA_POSITION_MS, -1L);
    }

    @Override
    protected void onResume() {
        super.onResume();
        repository.reloadRoot();
        refreshGesturePrefs();
        applySubtitleScale();
        if (immersiveMode) {
            enterImmersive();
        }
        if (nextSleepDeadline > 0L && System.currentTimeMillis() >= nextSleepDeadline) {
            endSleepTimer.run();
        }
        startProgressTicker();
        startProgressSaver();
        if (errorState.getVisibility() != View.VISIBLE) {
            showControls();
        }
    }

    @Override
    protected void onPause() {
        super.onPause();
        // Never keep video audio playing behind a gone window.
        if (player != null && player.isPlaying()) {
            player.pause();
        }
        saveProgress();
        stopProgressTicker();
        stopProgressSaver();
        mainHandler.removeCallbacks(controlsTimeout);
        cancelAutoplayCountdown();
        mainHandler.removeCallbacks(autoplayCountdown);
    }

    @Override
    public boolean dispatchTouchEvent(MotionEvent ev) {
        // Any interaction cancels the autoplay countdown; taps on the prompt
        // itself then behave like the normal manual "play next" action.
        if (ev.getActionMasked() == MotionEvent.ACTION_DOWN) {
            cancelAutoplayCountdown();
        }
        return super.dispatchTouchEvent(ev);
    }

    @Override
    protected void onDestroy() {
        restoreBrightness();
        mainHandler.removeCallbacksAndMessages(null);
        releasePlayer();
        if (repository != null) {
            repository.shutdown();
        }
        super.onDestroy();
    }

    // ------------------------------------------------------------------ playback

    private void playIndex(final int index) {
        if (player != null && !skipSaveOnNextPlay) {
            saveProgress(); // never lose the tail of the previous item
        }
        skipSaveOnNextPlay = false;
        mainHandler.removeCallbacks(autoplayCountdown);
        autoplayNextIndex = -1;
        errorState.setVisibility(View.GONE);
        osd.fadeOut(nextUpPrompt);
        if (queue.isEmpty() || index < 0 || index >= queue.size()) {
            return;
        }
        queueIndex = index;
        updateTransportEnabled();
        final String relativePath = queue.get(index);

        repository.findSubtitleSiblings(relativePath, subtitles -> {
            JSONObject record = WatchStateStore.getEntry(this, relativePath);
            long stored = record == null || !PlayerSettingsStore.isResumePlayback(this)
                    ? 0L : record.optLong("position", 0L);
            boolean watched = record != null && record.optBoolean("watched", false);
            // -1 = caller did not choose; an explicit 0 must stay 0 ("Start over").
            if (pendingStartMs < 0L && !watched && PlayerSettingsStore.isResumePlayback(this)) {
                JSONObject conflict = WatchStateStore.getConflict(this, relativePath);
                if (conflict != null) {
                    promptSyncConflict(relativePath, index, conflict);
                    return;
                }
            }
            long startAt = pendingStartMs >= 0L ? pendingStartMs : (watched ? 0L : stored);
            boolean explicitStartOver = pendingStartMs == 0L && stored > 0L;
            pendingStartMs = -1L;
            if (explicitStartOver) {
                // Furthest-position-wins would otherwise resurrect the old offset
                // after the viewer chose to restart from the beginning.
                WatchStateStore.deleteEntry(this, relativePath);
            }

            DocumentFile file = repository.resolve(relativePath);
            if (file == null || !file.exists()) {
                showError();
                return;
            }
            String rawName = file.getName() != null ? file.getName() : relativePath;
            String name = MediaPlayerRepository.displayName(rawName, null);
            buildPlayer(file.getUri(), file.getType(), name, rawName, subtitles, startAt);
        });
    }

    /**
     * The portal and this phone hold different positions for the same file.
     * Asking here (instead of silently keeping the furthest position) lets the
     * viewer choose whose progress wins; the answer is written back to the
     * shared store, so the portal resumes from the same place.
     */
    private void promptSyncConflict(String relativePath, int index, JSONObject conflict) {
        long phoneMs = conflict.optLong("phone", 0L);
        long webMs = conflict.optLong("web", 0L);
        String name = relativePath;
        int slash = Math.max(relativePath.lastIndexOf('/'), relativePath.lastIndexOf('\\'));
        if (slash >= 0 && slash + 1 < relativePath.length()) {
            name = relativePath.substring(slash + 1);
        }
        String message = getString(R.string.sync_conflict_message, name,
                MediaPlayerRepository.formatDuration(phoneMs),
                MediaPlayerRepository.formatDuration(webMs));
        new AlertDialog.Builder(this)
                .setTitle(R.string.sync_conflict_title)
                .setMessage(message)
                .setCancelable(false)
                .setPositiveButton(R.string.sync_conflict_use_phone,
                        (dialog, which) -> applySyncChoice(relativePath, index, WatchStateStore.SOURCE_PHONE))
                .setNegativeButton(R.string.sync_conflict_use_web,
                        (dialog, which) -> applySyncChoice(relativePath, index, WatchStateStore.SOURCE_WEB))
                .show();
    }

    private void applySyncChoice(String relativePath, int index, String source) {
        JSONObject entry = WatchStateStore.resolveConflict(this, relativePath, source);
        long position = entry != null ? entry.optLong("position", 0L) : 0L;
        pendingStartMs = Math.max(0L, position);
        // queueIndex already points at the new item, so do not let the
        // pre-switch saveProgress() record the old player's clock against it.
        skipSaveOnNextPlay = true;
        playIndex(index);
    }

    private void buildPlayer(Uri uri, String mime, String title, String rawName,
                             List<DocumentFile> subtitles, long startAt) {
        releasePlayer();
        currentRawName = rawName;
        currentRelativePath = queueIndex >= 0 && queueIndex < queue.size()
                ? queue.get(queueIndex) : null;
        currentSubtitles.clear();
        if (subtitles != null) {
            currentSubtitles.addAll(subtitles);
        }
        AudioAttributes audioAttributes = new AudioAttributes.Builder()
                .setUsage(C.USAGE_MEDIA)
                .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
                .build();
        player = new ExoPlayer.Builder(this)
                .setAudioAttributes(audioAttributes, true)
                .setSeekBackIncrementMs(seekStepMs)
                .setSeekForwardIncrementMs(seekStepMs)
                .build();
        // Both are best-effort: Media3 no-ops where the decoder/container lacks support.
        player.setSkipSilenceEnabled(PlayerSettingsStore.isSkipSilence(this));
        player.setSeekParameters(PlayerSettingsStore.isFastSeek(this)
                ? SeekParameters.CLOSEST_SYNC : SeekParameters.DEFAULT);
        playerView.setPlayer(player);
        applySubtitleScale();

        player.addListener(createPlayerListener());

        MediaItem.Builder item = new MediaItem.Builder()
                .setUri(uri)
                .setMimeType(mime)
                .setMediaMetadata(new MediaMetadata.Builder().setTitle(title).build())
                .setSubtitleConfigurations(buildSubtitleConfigs(rawName, subtitles));
        player.setMediaItem(item.build());
        player.prepare();
        // Apply once here: STATE_READY fires again after every buffering stall,
        // and a listener-side seek would throw the viewer back to the resume point.
        if (startAt > 0L) {
            player.seekTo(startAt);
        }
        player.setPlayWhenReady(true);

        titleText.setText(title);
        applyAspectMode();
        applyOrientationSelection();
        autoLandscapeApplied = false;
        showControls();
    }

    private Player.Listener createPlayerListener() {
        return new Player.Listener() {
            @Override
            public void onPlaybackStateChanged(int state) {
                if (state == Player.STATE_READY) {
                    buffering.setVisibility(View.GONE);
                    player.setPlaybackParameters(new PlaybackParameters(currentSpeed));
                    applyAutoLandscape();
                    refreshSeekBar();
                    if (!userSeeking) {
                        showControls();
                    }
                } else if (state == Player.STATE_BUFFERING) {
                    buffering.setVisibility(View.VISIBLE);
                } else if (state == Player.STATE_ENDED) {
                    buffering.setVisibility(View.GONE);
                    onPlaybackEnded();
                } else if (state == Player.STATE_IDLE) {
                    buffering.setVisibility(View.GONE);
                }
            }

            @Override
            public void onIsPlayingChanged(boolean isPlaying) {
                updatePlayPauseIcon();
                keepScreenOn(isPlaying);
                if (isPlaying) {
                    scheduleControlsHide();
                } else if (errorState.getVisibility() != View.VISIBLE) {
                    showControls(); // never leave a paused player without controls
                }
            }

            @Override
            public void onPlayerError(@NonNull PlaybackException error) {
                showError();
            }
        };
    }

    private ArrayList<MediaItem.SubtitleConfiguration> buildSubtitleConfigs(
            String videoName, List<DocumentFile> subtitles) {
        return buildSubtitleConfigs(videoName, subtitles, null);
    }

    private ArrayList<MediaItem.SubtitleConfiguration> buildSubtitleConfigs(
            String videoName, List<DocumentFile> subtitles, @Nullable Uri preferred) {
        ArrayList<MediaItem.SubtitleConfiguration> configs = new ArrayList<>();
        HashSet<Uri> seen = new HashSet<>();
        if (subtitles == null) {
            return configs;
        }
        for (DocumentFile sub : subtitles) {
            Uri uri = sub.getUri();
            if (!seen.add(uri)) {
                continue;
            }
            String subName = sub.getName();
            if (subName == null) {
                continue;
            }
            int selectionFlags = preferred == null || preferred.equals(uri)
                    ? C.SELECTION_FLAG_DEFAULT : 0;
            configs.add(new MediaItem.SubtitleConfiguration.Builder(uri)
                    .setMimeType(subMimeFor(subName))
                    .setLanguage(tokenLanguage(subName, videoName))
                    .setSelectionFlags(selectionFlags)
                    .build());
        }
        return configs;
    }

    private static String subMimeFor(String name) {
        String lower = name.toLowerCase(Locale.US);
        if (lower.endsWith(".vtt")) {
            return MimeTypesHolder.TEXT_VTT;
        }
        if (lower.endsWith(".ass") || lower.endsWith(".ssa")) {
            return MimeTypesHolder.TEXT_ASS;
        }
        // .sbv rides the SubRip parser; it is the closest format media3 ships.
        return MimeTypesHolder.APPLICATION_SUBRIP;
    }

    /** Media3 mime constants, kept in one place so the ASS spelling stays right. */
    private static final class MimeTypesHolder {
        static final String TEXT_VTT = "text/vtt";
        // Must match MimeTypes.APPLICATION_SSA exactly, or ExoPlayer silently
        // drops .ass/.ssa tracks.
        static final String TEXT_ASS = "text/x-ssa";
        static final String APPLICATION_SUBRIP = "application/x-subrip";
    }

    private String tokenLanguage(String subName, String videoName) {
        String base = stripExtension(videoName);
        String candidate = stripExtension(subName);
        if (candidate.length() > base.length()) {
            String extra = candidate.substring(base.length()).replace('.', ' ').trim();
            if (!extra.isEmpty()) {
                return extra.toUpperCase(Locale.US);
            }
        }
        return "und";
    }

    private static String stripExtension(String name) {
        int dot = name.lastIndexOf('.');
        return dot > 0 ? name.substring(0, dot) : name;
    }

    private void onPlaybackEnded() {
        recordPlaybackCompleted();
        if (queueIndex + 1 >= queue.size()) {
            return;
        }
        offerNextInQueue(queueIndex + 1);
    }

    private void recordPlaybackCompleted() {
        if (queueIndex < 0 || queueIndex >= queue.size()) {
            return;
        }
        long duration = player != null ? Math.max(0L, player.getDuration()) : 0L;
        WatchStateStore.recordCompleted(this, queue.get(queueIndex), duration,
                WatchStateStore.SOURCE_PHONE);
    }

    private void offerNextInQueue(final int next) {
        DocumentFile nextFile = repository.resolve(queue.get(next));
        String label = nextFile != null && nextFile.getName() != null
                ? nextFile.getName() : queue.get(next);
        label = MediaPlayerRepository.displayName(label, null);
        nextUpText.setText(getString(R.string.next_up, label));
        nextUpPrompt.setOnClickListener(v -> {
            cancelAutoplayCountdown();
            mainHandler.removeCallbacks(hideNextUp);
            osd.fadeOut(nextUpPrompt);
            playIndex(next);
        });
        osd.fadeInSlideUp(nextUpPrompt);
        mainHandler.removeCallbacks(hideNextUp);
        // Autoplay is suppressed while a sleep timer is pending: the timer
        // is meant to stop playback, not start another item.
        if (PlayerSettingsStore.isAutoplayNext(this) && nextSleepDeadline <= 0L) {
            startAutoplayCountdown(next, label);
        } else {
            mainHandler.postDelayed(hideNextUp, NEXT_UP_TIMEOUT_MS);
        }
        showControls();
    }

    private void startAutoplayCountdown(int next, String label) {
        mainHandler.removeCallbacks(autoplayCountdown);
        autoplayNextIndex = next;
        autoplayNextLabel = label == null ? "" : label;
        autoplayRemaining = AUTOPLAY_COUNTDOWN_SECONDS;
        nextUpText.setText(getString(R.string.next_up_autoplay,
                autoplayNextLabel, autoplayRemaining));
        mainHandler.postDelayed(autoplayCountdown, 1000L);
    }

    /** Cancels a running countdown but leaves the prompt as a manual tap target. */
    private void cancelAutoplayCountdown() {
        if (autoplayNextIndex < 0) {
            mainHandler.removeCallbacks(autoplayCountdown);
            return;
        }
        mainHandler.removeCallbacks(autoplayCountdown);
        autoplayNextIndex = -1;
        autoplayRemaining = 0;
        if (nextUpPrompt.getVisibility() == View.VISIBLE && !queue.isEmpty()
                && queueIndex + 1 < queue.size()) {
            nextUpText.setText(getString(R.string.next_up, autoplayNextLabel));
            mainHandler.removeCallbacks(hideNextUp);
            mainHandler.postDelayed(hideNextUp, NEXT_UP_TIMEOUT_MS);
        }
    }

    private void saveProgress() {
        if (player == null || queue.isEmpty() || queueIndex < 0 || queueIndex >= queue.size()) {
            return;
        }
        if (player.getPlaybackState() == Player.STATE_IDLE) {
            return;
        }
        long position = Math.max(0L, player.getCurrentPosition());
        long duration = Math.max(0L, player.getDuration());
        if (duration > 0L && position >= duration) {
            return; // completion owns watched state
        }
        WatchStateStore.recordProgress(this, queue.get(queueIndex), position, duration,
                WatchStateStore.SOURCE_PHONE);
    }

    private void releasePlayer() {
        if (player != null) {
            player.setPlayWhenReady(false);
            playerView.setPlayer(null);
            player.release();
            player = null;
        }
        keepScreenOn(false);
    }

    private void onPlayPauseTapped() {
        osd.showPlayRipple();
        togglePlayPause();
    }

    private void togglePlayPause() {
        if (player == null) {
            return;
        }
        if (player.isPlaying()) {
            player.pause();
            return;
        }
        if (player.getPlaybackState() == Player.STATE_ENDED) {
            osd.fadeOut(nextUpPrompt);
            player.seekTo(0L); // replay instead of a dead play button
        }
        player.play();
    }

    private void updatePlayPauseIcon() {
        boolean playing = player != null && player.isPlaying();
        playPause.setImageResource(playing ? R.drawable.ic_media_pause : R.drawable.ic_media_play);
        int label = playing ? R.string.player_pause : R.string.player_play;
        playPause.setContentDescription(getString(label));
        TooltipCompat.setTooltipText(playPause, getString(label));
    }

    private void showError() {
        mainHandler.removeCallbacks(controlsTimeout);
        controlsShown = false;
        topBar.animate().cancel();
        bottomBar.animate().cancel();
        bottomBar.setVisibility(View.GONE);
        buffering.setVisibility(View.GONE);
        osd.hideSleepChip();
        osd.fadeOut(nextUpPrompt);
        osd.fadeIn(errorState);
    }

    private void keepScreenOn(boolean on) {
        if (on) {
            getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        }
        else {
            getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        }
    }

    // ------------------------------------------------------------------ controls + seeker

    private void setupSeeker() {
        seeker.setMax(1000);
        seeker.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                if (!fromUser) {
                    return;
                }
                long duration = player != null ? Math.max(0L, player.getDuration()) : 0L;
                updateTimeText(duration * progress / 1000L, duration);
            }

            @Override
            public void onStartTrackingTouch(SeekBar seekBar) {
                userSeeking = true;
            }

            @Override
            public void onStopTrackingTouch(SeekBar seekBar) {
                userSeeking = false;
                if (player != null) {
                    // The bar is a 0..1000 scale, not milliseconds.
                    long duration = Math.max(0L, player.getDuration());
                    if (duration > 0L) {
                        player.seekTo(duration * seekBar.getProgress() / 1000L);
                    }
                }
                showControls();
            }
        });
    }

    private void refreshSeekBar() {
        if (player == null || userSeeking) {
            return;
        }
        long duration = Math.max(0L, player.getDuration());
        long position = Math.max(0L, player.getCurrentPosition());
        updateTimeText(position, duration);
        if (duration == 0L) {
            seeker.setProgress(0);
            timeTotal.setText(MediaPlayerRepository.formatDuration(0L));
            return;
        }
        long progress = position * 1000L / duration;
        seeker.setProgress((int) Math.min(1000L, progress));
        timeTotal.setText(MediaPlayerRepository.formatDuration(duration));
    }

    /** Left timecode: elapsed, or minus the time left when the toggle is on. */
    private void updateTimeText(long positionMs, long durationMs) {
        if (!showRemainingTime || durationMs <= 0L) {
            timeCurrent.setText(MediaPlayerRepository.formatDuration(positionMs));
            return;
        }
        long remaining = Math.max(0L, durationMs - positionMs);
        timeCurrent.setText(getString(R.string.player_time_remaining,
                MediaPlayerRepository.formatDuration(remaining)));
    }

    private void toggleTimeMode() {
        showRemainingTime = !showRemainingTime;
        refreshSeekBar();
        showControls();
    }

    private void showControls() {
        boolean entering = !controlsShown;
        controlsShown = true;
        topBar.animate().cancel();
        bottomBar.animate().cancel();
        topBar.setVisibility(View.VISIBLE);
        bottomBar.setVisibility(View.VISIBLE);
        if (entering) {
            topBar.setAlpha(0f);
            topBar.setTranslationY(-dp(10));
            bottomBar.setAlpha(0f);
            bottomBar.setTranslationY(dp(10));
            topBar.animate().alpha(1f).translationY(0f).setDuration(180)
                    .setInterpolator(new DecelerateInterpolator()).start();
            bottomBar.animate().alpha(1f).translationY(0f).setDuration(180)
                    .setInterpolator(new DecelerateInterpolator()).start();
        } else {
            // Already visible: snap instead of replaying the entry animation,
            // otherwise every READY/tap/play-state callback made it flicker.
            topBar.setAlpha(1f);
            topBar.setTranslationY(0f);
            bottomBar.setAlpha(1f);
            bottomBar.setTranslationY(0f);
        }
        updatePlayPauseIcon();
        refreshSeekBar();
        scheduleControlsHide();
    }

    private void scheduleControlsHide() {
        mainHandler.removeCallbacks(controlsTimeout);
        if (player != null && player.isPlaying() && errorState.getVisibility() != View.VISIBLE) {
            mainHandler.postDelayed(controlsTimeout,
                    PlayerSettingsStore.getControlsHideSeconds(this) * 1000L);
        }
    }

    private void hideControls() {
        mainHandler.removeCallbacks(controlsTimeout);
        controlsShown = false;
        topBar.animate().cancel();
        bottomBar.animate().cancel();
        topBar.animate().alpha(0f).translationY(-dp(10)).setDuration(140)
                .withEndAction(() -> {
                    if (!controlsShown) {
                        topBar.setVisibility(View.GONE);
                        topBar.setAlpha(1f);
                        topBar.setTranslationY(0f);
                    }
                }).start();
        bottomBar.animate().alpha(0f).translationY(dp(10)).setDuration(140)
                .withEndAction(() -> {
                    if (!controlsShown) {
                        bottomBar.setVisibility(View.GONE);
                        bottomBar.setAlpha(1f);
                        bottomBar.setTranslationY(0f);
                    }
                }).start();
    }

    private void toggleControls() {
        if (errorState.getVisibility() == View.VISIBLE) {
            return;
        }
        if (controlsShown) {
            hideControls();
        }
        else {
            showControls();
        }
    }

    // ------------------------------------------------------------------ menus

    private void openOptionsOverlay() {
        optionsController.show();
    }

    private void openSubtitlesPage() {
        optionsController.showSubtitlesPage();
    }

    private void openPlayerSettings() {
        startActivity(new Intent(this, PlayerSettingsActivity.class));
    }

    private void cycleAspect() {
        AspectMode[] modes = AspectMode.values();
        aspectMode = modes[(aspectMode.ordinal() + 1) % modes.length];
        applyAspectMode();
        int label = aspectMode == AspectMode.FIT ? R.string.aspect_fit
                : aspectMode == AspectMode.STRETCH ? R.string.aspect_stretch
                : R.string.aspect_crop;
        osd.flash(getString(label), 900L, R.drawable.ic_media_crop);
    }

    private void applyAspectMode() {
        int mode = aspectMode == AspectMode.FIT ? AspectRatioFrameLayout.RESIZE_MODE_FIT
                : aspectMode == AspectMode.STRETCH ? AspectRatioFrameLayout.RESIZE_MODE_FILL
                : AspectRatioFrameLayout.RESIZE_MODE_ZOOM;
        playerView.setResizeMode(mode);
    }

    /** Resolution-independent caption size relative to Media3's default. */
    private void applySubtitleScale() {
        if (playerView.getSubtitleView() == null) {
            return;
        }
        playerView.getSubtitleView().setFractionalTextSize(
                PlayerSettingsStore.BASE_SUBTITLE_FRACTION
                        * PlayerSettingsStore.getSubtitleScale(this));
    }

    private void refreshGesturePrefs() {
        gestureSeekEnabled = PlayerSettingsStore.isGestureSeekSwipe(this);
        gestureBrightnessEnabled = PlayerSettingsStore.isGestureBrightness(this);
        gestureVolumeEnabled = PlayerSettingsStore.isGestureVolume(this);
    }

    private void applyOrientationSelection() {
        if (orientationSelection == ORIENTATION_LANDSCAPE) {
            setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE);
        } else {
            setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED);
        }
    }

    private void showOrientationDialog() {
        String[] options = {
                getString(R.string.orientation_auto),
                getString(R.string.orientation_sensor_landscape),
                getString(R.string.orientation_sensor_portrait)
        };
        ChoiceDialog.show(this, R.string.menu_orientation, options, orientationSelection, which -> {
            orientationSelection = which;
            applyOrientationSelection();
        });
    }

    private void setSleepTimer(long minutes) {
        mainHandler.removeCallbacks(endSleepTimer);
        if (minutes <= 0L) {
            nextSleepDeadline = 0L;
            osd.cancelSleepCountdown();
            Toast.makeText(this, R.string.sleep_cancelled, Toast.LENGTH_SHORT).show();
            return;
        }
        nextSleepDeadline = System.currentTimeMillis() + minutes * 60_000L;
        cancelAutoplayCountdown();
        mainHandler.postDelayed(endSleepTimer, minutes * 60_000L);
        osd.startSleepCountdown(nextSleepDeadline);
        Toast.makeText(this, getString(R.string.sleep_ends_at,
                MediaPlayerRepository.formatDuration(minutes * 60_000L)), Toast.LENGTH_SHORT).show();
    }

    private void launchSubtitleImport() {
        try {
            subtitleImportLauncher.launch(new String[]{
                    "text/*", "application/x-subrip", "application/x-ssa",
                    "application/octet-stream"
            });
        } catch (ActivityNotFoundException | IllegalStateException | SecurityException e) {
            Toast.makeText(this, R.string.player_subtitle_import_failed,
                    Toast.LENGTH_LONG).show();
        }
    }

    private void importSubtitle(Uri source) {
        if (player == null || currentRawName == null || currentRelativePath == null) {
            return;
        }
        ContentResolver resolver = getContentResolver();
        String pickedName = MediaFileOps.importName(resolver, source);
        if (!MediaFileOps.isSubtitle(pickedName)) {
            Toast.makeText(this, R.string.player_subtitle_import_invalid,
                    Toast.LENGTH_LONG).show();
            return;
        }
        final String targetName = subtitleTargetName(currentRawName, pickedName);
        final String parentPath = parentPathOf(currentRelativePath);
        final long position = Math.max(0L, player.getCurrentPosition());
        final boolean wasPlaying = player.isPlaying();
        repository.runOnIo(() -> {
            DocumentFile created = null;
            try {
                DocumentFile parent = repository.resolve(parentPath);
                if (parent == null || !parent.isDirectory()) {
                    throw new IllegalStateException("Subtitle folder is gone");
                }
                created = MediaFileOps.createUniqueFile(parent, targetName,
                        MediaFileOps.mimeFor(targetName, null));
                if (created == null) {
                    throw new IllegalStateException("Cannot create subtitle");
                }
                MediaFileOps.copy(resolver, source, created.getUri());
                final DocumentFile imported = created;
                mainHandler.post(() -> {
                    if (isFinishing() || isDestroyed()) {
                        return;
                    }
                    attachImportedSubtitle(imported, position, wasPlaying);
                });
            } catch (IOException | IllegalStateException | SecurityException e) {
                AppLogger.log("PlayerActivity", "subtitle import failed", e);
                if (created != null) {
                    try {
                        created.delete();
                    } catch (SecurityException deleteError) {
                        AppLogger.log("PlayerActivity", "subtitle cleanup failed", deleteError);
                    }
                }
                mainHandler.post(() -> {
                    if (isFinishing() || isDestroyed()) {
                        return;
                    }
                    Toast.makeText(this, R.string.player_subtitle_import_failed,
                            Toast.LENGTH_LONG).show();
                });
            }
        });
    }

    private void attachImportedSubtitle(DocumentFile subtitle, long position, boolean wasPlaying) {
        if (player == null || currentRawName == null) {
            return;
        }
        currentSubtitles.add(subtitle);
        ArrayList<MediaItem.SubtitleConfiguration> configs =
                buildSubtitleConfigs(currentRawName, currentSubtitles, subtitle.getUri());
        MediaItem current = player.getCurrentMediaItem();
        if (current == null) {
            return;
        }
        MediaItem updated = current.buildUpon()
                .setSubtitleConfigurations(configs)
                .build();
        player.setMediaItem(updated, position);
        player.setTrackSelectionParameters(player.getTrackSelectionParameters().buildUpon()
                .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
                .clearOverridesOfType(C.TRACK_TYPE_TEXT)
                .build());
        player.prepare();
        player.setPlayWhenReady(wasPlaying);
        String name = subtitle.getName() != null ? subtitle.getName() : "";
        Toast.makeText(this, getString(R.string.player_subtitle_import_done, name),
                Toast.LENGTH_SHORT).show();
    }

    private static String subtitleTargetName(String videoName, String subtitleName) {
        String videoBase = stripExtension(videoName);
        String subBase = stripExtension(subtitleName);
        String videoLower = videoBase.toLowerCase(Locale.US);
        String subLower = subBase.toLowerCase(Locale.US);
        if (subLower.equals(videoLower) || subLower.startsWith(videoLower + ".")) {
            return subtitleName;
        }
        return videoBase + "." + subtitleName;
    }

    private static String parentPathOf(String relativePath) {
        int slash = relativePath.lastIndexOf('/');
        return slash > 0 ? relativePath.substring(0, slash) : "";
    }

    // ------------------------------------------------------------------ insets + immersive

    private void applyWindowInsets() {
        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.player_root), (v, insets) -> {
            Insets bars = insets.getInsets(WindowInsetsCompat.Type.systemBars());
            topBar.setPadding(0, bars.top, 0, 0);
            bottomBar.setPadding(0, 0, 0, bars.bottom);
            osd.applySleepChipInsets(dp(64) + bars.top);
            View optionsOverlay = findViewById(R.id.player_options_overlay);
            if (optionsOverlay != null) {
                optionsOverlay.setPadding(bars.left, bars.top, bars.right, bars.bottom);
            }
            return insets;
        });
    }

    private void enterImmersive() {
        immersiveMode = true;
        WindowInsetsControllerCompat controller =
                WindowCompat.getInsetsController(getWindow(), getWindow().getDecorView());
        controller.setSystemBarsBehavior(
                WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
        controller.setAppearanceLightStatusBars(false);
        controller.setAppearanceLightNavigationBars(false);
        controller.hide(WindowInsetsCompat.Type.systemBars());
    }

    private void exitImmersive() {
        immersiveMode = false;
        WindowInsetsControllerCompat controller =
                WindowCompat.getInsetsController(getWindow(), getWindow().getDecorView());
        controller.show(WindowInsetsCompat.Type.systemBars());
    }

    private void toggleFullscreen() {
        if (immersiveMode) {
            exitFullscreen();
        } else {
            enterFullscreen();
        }
    }

    private void enterFullscreen() {
        enterImmersive();
        // Fullscreen implies landscape, like VLC / YouTube fullscreen.
        setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE);
        applyFullscreenUi(true);
        hideControls();
    }

    private void exitFullscreen() {
        exitImmersive();
        applyOrientationSelection();
        applyFullscreenUi(false);
        showControls();
    }

    /** First READY of a video: landscape videos open fullscreen unless switched off. */
    private void applyAutoLandscape() {
        if (autoLandscapeApplied) {
            return;
        }
        autoLandscapeApplied = true;

        if (immersiveMode || !PlayerSettingsStore.isAutoLandscape(this)) {
            return;
        }
        if (!isLandscapeVideo(player.getVideoSize())) {
            return;
        }
        enterFullscreen();
    }

    /** Whether the video is wider than tall once its stored rotation is applied. */
    private static boolean isLandscapeVideo(VideoSize size) {
        boolean sideways = size.unappliedRotationDegrees == 90
                || size.unappliedRotationDegrees == 270;
        int width = sideways ? size.height : size.width;
        int height = sideways ? size.width : size.height;
        return width > height;
    }

    private void applyFullscreenUi(boolean fullscreen) {
        if (fullscreenButton == null) {
            return;
        }
        fullscreenButton.setImageResource(fullscreen
                ? R.drawable.ic_media_fullscreen_exit
                : R.drawable.ic_media_fullscreen);
        int label = fullscreen ? R.string.menu_fullscreen_exit : R.string.menu_fullscreen;
        fullscreenButton.setContentDescription(getString(label));
        TooltipCompat.setTooltipText(fullscreenButton, getString(label));
    }

    private void restoreBrightness() {
        if (!brightnessOverridden) {
            return;
        }
        brightnessOverridden = false;
        WindowManager.LayoutParams attrs = getWindow().getAttributes();
        attrs.screenBrightness = WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE;
        getWindow().setAttributes(attrs);
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    // ------------------------------------------------------------------ progress timers

    private void startProgressTicker() {
        if (progressTickerRunning) {
            return;
        }
        progressTickerRunning = true;
        mainHandler.postDelayed(progressTicker, 500L);
    }

    private void stopProgressTicker() {
        progressTickerRunning = false;
        mainHandler.removeCallbacks(progressTicker);
    }

    private void startProgressSaver() {
        if (progressSaverRunning) {
            return;
        }
        progressSaverRunning = true;
        mainHandler.postDelayed(progressSaver, PROGRESS_SAVE_INTERVAL_MS);
    }

    private void stopProgressSaver() {
        progressSaverRunning = false;
        mainHandler.removeCallbacks(progressSaver);
    }

    // ------------------------------------------------------------------ gestures

    private class TapGesture extends GestureDetector.SimpleOnGestureListener {
        @Override
        public boolean onSingleTapConfirmed(@NonNull MotionEvent e) {
            toggleControls();
            return true;
        }

        @Override
        public boolean onDoubleTap(@NonNull MotionEvent e) {
            doubleTapSeek(e.getX() > gestureSurface.getWidth() / 2f);
            return true;
        }

        @Override
        public boolean onDown(@NonNull MotionEvent e) {
            return true;
        }
    }

    private void doubleTapSeek(boolean forward) {
        if (player == null || player.getPlaybackState() == Player.STATE_IDLE) {
            return;
        }
        long duration = Math.max(0L, player.getDuration());
        long position = Math.max(0L, player.getCurrentPosition());
        long target = clampSeek(forward ? position + seekStepMs : position - seekStepMs, duration);
        player.seekTo(target);
        osd.showDoubleTapSeek(forward, seekStepMs);
        showControls();
    }

    private long clampSeek(long value, long duration) {
        if (value < 0L) {
            return 0L;
        }
        if (duration > 0L && value > duration) {
            return duration;
        }
        return value;
    }

    // Landscape-only transport buttons: the activity survives rotation (manifest), so toggle here too.
    private void updateTransportVisibility() {
        int visibility = getResources().getConfiguration().orientation
                == Configuration.ORIENTATION_LANDSCAPE
                ? View.VISIBLE : View.GONE;
        previousButton.setVisibility(visibility);
        rewindButton.setVisibility(visibility);
        forwardButton.setVisibility(visibility);
        nextButton.setVisibility(visibility);
    }

    private void updateTransportEnabled() {
        setTransportEnabled(previousButton, queueIndex > 0);
        setTransportEnabled(nextButton, queueIndex >= 0 && queueIndex < queue.size() - 1);
    }

    private void setTransportEnabled(ImageButton button, boolean enabled) {
        button.setEnabled(enabled);
        button.setAlpha(enabled ? 1f : 0.3f);
    }

    private void playStep(int direction) {
        int target = queueIndex + direction;

        if (target < 0 || target >= queue.size()) {
            return;
        }

        playIndex(target);
    }

    @Override
    public void onConfigurationChanged(@NonNull Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        updateTransportVisibility();
    }

    /**
     * One handler for the whole surface:
     *  - tap toggles the chrome (GestureDetector)
     *  - double-tap: left half -10s, right half +10s
     *  - horizontal drag scrubs with a snackbar preview
     *  - left edge vertical drag: brightness; right edge: media volume
     */
    private boolean handleSurfaceTouch(MotionEvent event) {
        gestureDetector.onTouchEvent(event);

        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN: {
                touchStartX = event.getX();
                touchStartY = event.getY();
                touchAction = TouchAction.NONE;
                pendingSeekTarget = -1L;
                if (player != null) {
                    touchStartPosMs = Math.max(0L, player.getCurrentPosition());
                }
                AudioManager manager = audioManager();
                if (manager != null) {
                    audioMaxVolume = Math.max(1, manager.getStreamMaxVolume(AudioManager.STREAM_MUSIC));
                    volumeStart = manager.getStreamVolume(AudioManager.STREAM_MUSIC);
                }
                WindowManager.LayoutParams attrs = getWindow().getAttributes();
                brightnessStart = attrs.screenBrightness < 0f ? 0.6f : attrs.screenBrightness;
                return true;
            }
            case MotionEvent.ACTION_MOVE: {
                float dx = event.getX() - touchStartX;
                float dy = event.getY() - touchStartY;
                if (touchAction == TouchAction.NONE) {
                    touchAction = detectGesture(dx, dy);
                }
                if (touchAction == TouchAction.SEEK) {
                    applySeekGesture(dx);
                } else if (touchAction == TouchAction.BRIGHTNESS) {
                    applyBrightnessGesture(-dy / Math.max(1f, gestureSurface.getHeight() - 200f));
                } else if (touchAction == TouchAction.VOLUME) {
                    applyVolumeGesture(-dy / Math.max(1f, gestureSurface.getHeight() - 200f));
                }
                return true;
            }
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL: {
                boolean wasGesture = touchAction != TouchAction.NONE;
                if (touchAction == TouchAction.SEEK && pendingSeekTarget >= 0L && player != null) {
                    player.seekTo(pendingSeekTarget);
                }
                osd.hidePreview();
                pendingSeekTarget = -1L;
                touchAction = TouchAction.NONE;
                // Plain taps belong to the GestureDetector; only drags re-show
                // the chrome here, otherwise show + toggle would cancel out.
                if (wasGesture) {
                    showControls();
                }
                return true;
            }
            default:
                return true;
        }
    }

    private TouchAction detectGesture(float dx, float dy) {
        if (gestureSeekEnabled
                && Math.abs(dx) > Math.abs(dy) && Math.abs(dx) > touchSlop) {
            return TouchAction.SEEK;
        }
        boolean edgeDrag = Math.abs(dy) >= Math.abs(dx) && Math.abs(dy) > touchSlop
                && touchStartY > 0.12f * gestureSurface.getHeight()
                && touchStartY < 0.88f * gestureSurface.getHeight();
        if (!edgeDrag) {
            return TouchAction.NONE;
        }
        int edge = (int) (gestureSurface.getWidth() * EDGE_FRACTION);
        if (touchStartX <= edge && gestureBrightnessEnabled) {
            return TouchAction.BRIGHTNESS;
        }
        if (touchStartX >= gestureSurface.getWidth() - edge && gestureVolumeEnabled) {
            return TouchAction.VOLUME;
        }
        return TouchAction.NONE;
    }

    private void applySeekGesture(float dx) {
        if (player == null) {
            return;
        }
        long realDuration = Math.max(0L, player.getDuration());
        long duration = realDuration;
        if (duration <= 0L) {
            duration = 120_000L;
        }
        long fullSwipeMs = Math.min(duration, SWIPE_FULL_DURATION_CAP);
        float swipeWidthPx = Math.max(1f, gestureSurface.getWidth() * SWIPE_FULL_WIDTH);
        long target = clampSeek(touchStartPosMs + (long) (dx / swipeWidthPx * fullSwipeMs), duration);
        long delta = target - touchStartPosMs;
        pendingSeekTarget = target;
        String preview = getString(R.string.seek_preview,
                MediaPlayerRepository.formatDuration(target),
                (delta >= 0 ? "+" : "-") + MediaPlayerRepository.formatDuration(Math.abs(delta)));
        osd.preview(preview, delta >= 0
                ? R.drawable.ic_player_fast_forward : R.drawable.ic_player_fast_rewind);
        updateTimeText(target, realDuration);
    }

    private void applyBrightnessGesture(float fraction) {
        float value = Math.max(0.05f, Math.min(1.0f, brightnessStart + fraction));
        WindowManager.LayoutParams attrs = getWindow().getAttributes();
        attrs.screenBrightness = value;
        getWindow().setAttributes(attrs);
        brightnessOverridden = true;
        osd.preview(getString(R.string.gesture_brightness, (int) (value * 100f)),
                R.drawable.ic_media_brightness);
    }

    private void applyVolumeGesture(float fraction) {
        AudioManager manager = audioManager();
        if (manager == null || audioMaxVolume <= 0) {
            return;
        }
        int target = Math.round(Math.max(0f,
                Math.min(audioMaxVolume, volumeStart + fraction * audioMaxVolume)));
        manager.setStreamVolume(AudioManager.STREAM_MUSIC, target, 0);
        osd.preview(getString(R.string.gesture_volume, target * 100 / audioMaxVolume),
                R.drawable.ic_media_volume);
    }

    private AudioManager audioManager() {
        if (volumeManager == null) {
            volumeManager = (AudioManager) getSystemService(Context.AUDIO_SERVICE);
        }
        return volumeManager;
    }

}
