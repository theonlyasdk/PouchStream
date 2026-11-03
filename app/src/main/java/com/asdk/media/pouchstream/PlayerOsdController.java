package com.asdk.media.pouchstream;

import android.content.Context;
import android.graphics.drawable.Drawable;
import android.os.Handler;
import android.view.View;
import android.view.animation.DecelerateInterpolator;
import android.widget.FrameLayout;
import android.widget.TextView;

import androidx.core.content.ContextCompat;

/**
 * Owns the on-screen display chips: the double-tap seek ripple, the gesture
 * seek/brightness/volume previews, the play-button pulse and the sleep-timer
 * countdown. Activities wire the views in and delegate show/hide; the chips,
 * their fade animations, their auto-hide timers and the shared fade primitives
 * live here. Pause and toast actions for the sleep timer stay in the Activity,
 * which owns playback.
 */
final class PlayerOsdController {

    private static final float OSD_ICON_DP = 40f;
    private static final float PLAY_RIPPLE_START_SCALE = 0.5f;
    private static final float PLAY_RIPPLE_END_SCALE = 4f;
    private static final long PLAY_RIPPLE_DURATION_MS = 380L;

    private final Context context;
    private final Handler handler;
    private TextView rippleText;
    private TextView rubberText;
    private TextView sleepChip;
    private View playRipple;
    private View playButton;
    private View playRippleBar;
    private int rubberIconRes;
    private long sleepEndsAt;

    private final Runnable hideRipple = () -> fadeOut(rippleText);
    private final Runnable hideRubber = () -> fadeOut(rubberText);
    private final Runnable sleepTicker = new Runnable() {
        @Override
        public void run() {
            long remain = sleepEndsAt - System.currentTimeMillis();
            if (remain <= 0L) {
                fadeOut(sleepChip);
                return;
            }
            sleepChip.setText(context.getString(R.string.sleep_ends_at,
                    MediaPlayerRepository.formatDuration(remain)));
            handler.postDelayed(this, 1000L);
        }
    };

    PlayerOsdController(Context context, Handler handler) {
        this.context = context;
        this.handler = handler;
    }

    void attach(TextView ripple, TextView rubber, TextView chip) {
        rippleText = ripple;
        rubberText = rubber;
        sleepChip = chip;
        setChipIcon(sleepChip, R.drawable.ic_action_timer);
    }

    /** Ripple circle, the button it pulses from and the bar that clips it. */
    void attachPlayRipple(View ripple, View button, View bar) {
        playRipple = ripple;
        playButton = button;
        playRippleBar = bar;
    }

    // ------------------------------------------------------------------ animations

    /** Fade an OSD chip/bar in without a hard visibility pop. */
    void fadeIn(View view) {
        view.animate().cancel();
        view.setVisibility(View.VISIBLE);
        view.setAlpha(0f);
        view.animate().alpha(1f).setDuration(150)
                .setInterpolator(new DecelerateInterpolator()).start();
    }

    /** Fade out, then hide — the end action only fires if nothing re-showed it. */
    void fadeOut(View view) {
        if (view.getVisibility() != View.VISIBLE) {
            return;
        }
        view.animate().cancel();
        view.animate().alpha(0f).setDuration(150).withEndAction(() -> {
            if (view.getAlpha() == 0f) {
                view.setVisibility(View.GONE);
                view.setAlpha(1f);
            }
        }).start();
    }

    /** Next-up prompt: fade in with a small upward slide. */
    void fadeInSlideUp(View view) {
        view.animate().cancel();
        view.setVisibility(View.VISIBLE);
        view.setAlpha(0f);
        view.setTranslationY(dp(12f));
        view.animate().alpha(1f).translationY(0f).setDuration(180)
                .setInterpolator(new DecelerateInterpolator()).start();
    }

    /**
     * OSD chip during continuous gestures: appear instantly, then keep it fully
     * visible. fadeIn() resets alpha to 0 every call, which made the seek
     * preview look missing while the finger kept moving.
     */
    private void showChip(View view) {
        view.animate().cancel();
        view.setAlpha(1f);
        view.setVisibility(View.VISIBLE);
    }

    // ---------------------------------------------------------- feedback chips

    void showDoubleTapSeek(boolean forward, long seekStepMs) {
        rippleText.setText(context.getString(
                forward ? R.string.seek_forward_seconds : R.string.seek_backward_seconds,
                seekStepMs / 1000L));
        setChipIcon(rippleText,
                forward ? R.drawable.ic_player_fast_forward : R.drawable.ic_player_fast_rewind);
        fadeIn(rippleText);
        handler.removeCallbacks(hideRipple);
        handler.postDelayed(hideRipple, 500L);
    }

    /** Continuous gesture preview: set the text and icon, show with no auto-hide. */
    void preview(String text, int iconRes) {
        rubberText.setText(text);
        setRubberIcon(iconRes);
        showChip(rubberText);
    }

    /** Flash a preview, then auto-hide after {@code ms} (e.g. after an aspect change). */
    void flash(String text, long ms, int iconRes) {
        rubberText.setText(text);
        setRubberIcon(iconRes);
        showChip(rubberText);
        handler.removeCallbacks(hideRubber);
        handler.postDelayed(hideRubber, ms);
    }

    /** End a drag without auto-hide; used when a gesture finishes. */
    void hidePreview() {
        fadeOut(rubberText);
    }

    /**
     * The preview chip is redrawn on every touch move, so only swap its icon
     * when the gesture actually changed.
     */
    private void setRubberIcon(int iconRes) {
        if (iconRes == rubberIconRes) {
            return;
        }
        rubberIconRes = iconRes;
        setChipIcon(rubberText, iconRes);
    }

    /** Large icon above the chip text, the same size on every OSD chip. */
    private void setChipIcon(TextView chip, int iconRes) {
        Drawable icon = ContextCompat.getDrawable(context, iconRes);
        int size = Math.round(dp(OSD_ICON_DP));
        icon.setBounds(0, 0, size, size);
        chip.setCompoundDrawablesRelative(null, icon, null, null);
    }

    // -------------------------------------------------------- play-button pulse

    /**
     * Material-style pulse: a circle grows out of the play/pause button centre
     * and fades away. It lives inside the bottom bar, which clips it so the
     * ripple never covers the video.
     */
    void showPlayRipple() {
        playRipple.animate().cancel();
        positionPlayRipple();
        playRipple.setScaleX(PLAY_RIPPLE_START_SCALE);
        playRipple.setScaleY(PLAY_RIPPLE_START_SCALE);
        playRipple.setAlpha(1f);
        playRipple.setVisibility(View.VISIBLE);
        playRipple.animate().scaleX(PLAY_RIPPLE_END_SCALE).scaleY(PLAY_RIPPLE_END_SCALE).alpha(0f)
                .setDuration(PLAY_RIPPLE_DURATION_MS)
                .setInterpolator(new DecelerateInterpolator())
                .withEndAction(() -> playRipple.setVisibility(View.INVISIBLE))
                .start();
    }

    /** Centre the circle on the button, in bottom-bar coordinates. */
    private void positionPlayRipple() {
        int[] barLocation = new int[2];
        int[] buttonLocation = new int[2];
        playRippleBar.getLocationInWindow(barLocation);
        playButton.getLocationInWindow(buttonLocation);
        float centerX = buttonLocation[0] - barLocation[0] + playButton.getWidth() / 2f;
        float centerY = buttonLocation[1] - barLocation[1] + playButton.getHeight() / 2f;
        playRipple.setX(centerX - playRipple.getWidth() / 2f);
        playRipple.setY(centerY - playRipple.getHeight() / 2f);
    }

    // ---------------------------------------------------------- sleep-timer chip

    /** Show the chip and tick the remaining time every second. */
    void startSleepCountdown(long deadlineMs) {
        handler.removeCallbacks(sleepTicker);
        sleepEndsAt = deadlineMs;
        fadeIn(sleepChip);
        handler.postDelayed(sleepTicker, 1000L);
    }

    /** Stop ticking and hide the chip (user cancelled the timer; playback pauses separately). */
    void cancelSleepCountdown() {
        handler.removeCallbacks(sleepTicker);
        sleepEndsAt = 0L;
        fadeOut(sleepChip);
    }

    void hideSleepChip() {
        fadeOut(sleepChip);
    }

    /** Keep the sleep chip clear of the status bar and display cutouts. */
    void applySleepChipInsets(int topMarginPx) {
        FrameLayout.LayoutParams params = (FrameLayout.LayoutParams) sleepChip.getLayoutParams();
        params.topMargin = topMarginPx;
        sleepChip.setLayoutParams(params);
    }

    private float dp(float value) {
        return value * context.getResources().getDisplayMetrics().density;
    }
}
