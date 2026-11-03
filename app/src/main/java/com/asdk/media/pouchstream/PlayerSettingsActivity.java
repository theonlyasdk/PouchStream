package com.asdk.media.pouchstream;

import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.os.Bundle;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.EdgeToEdge;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;

import com.google.android.material.appbar.MaterialToolbar;
import com.google.android.material.switchmaterial.SwitchMaterial;

/**
 * Player preferences reached from the video player's overflow menu: appearance,
 * playback behaviour, gestures, subtitle size and a way to wipe the shared watch
 * state. Fine-tuning lives behind {@link PlayerAdvancedSettingsActivity}.
 *
 * Values live in {@link PlayerSettingsStore} so the web portal's
 * /api/player-settings view stays in sync with what is shown here.
 */
public class PlayerSettingsActivity extends AppCompatActivity {

    private TextView themeSummary;
    private TextView speedSummary;
    private TextView subtitleSummary;

    private SwitchMaterial resumeSwitch;
    private SwitchMaterial autoplaySwitch;
    private SwitchMaterial autoLandscapeSwitch;
    private SwitchMaterial gestureSeekSwitch;
    private SwitchMaterial gestureBrightnessSwitch;
    private SwitchMaterial gestureVolumeSwitch;

    private interface BoolSetter {
        void set(boolean value);
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        ThemeHelper.applyFromPrefs(this);
        super.onCreate(savedInstanceState);
        // Opened from the player, often in landscape: keep that orientation
        // instead of letting the sensor flip the screen back to portrait.
        setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_LOCKED);
        EdgeToEdge.enable(this);
        setContentView(R.layout.activity_player_settings);

        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.player_settings_root), (v, insets) -> {
            Insets bars = insets.getInsets(WindowInsetsCompat.Type.systemBars());
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom);
            return insets;
        });

        MaterialToolbar toolbar = findViewById(R.id.toolbar);
        setSupportActionBar(toolbar);
        toolbar.setNavigationOnClickListener(v -> finish());

        themeSummary = findViewById(R.id.tv_player_theme_summary);
        speedSummary = findViewById(R.id.tv_player_speed_summary);
        subtitleSummary = findViewById(R.id.tv_player_subtitle_summary);

        resumeSwitch = findViewById(R.id.switch_player_resume);
        autoplaySwitch = findViewById(R.id.switch_player_autoplay);
        autoLandscapeSwitch = findViewById(R.id.switch_player_auto_landscape);
        gestureSeekSwitch = findViewById(R.id.switch_player_gesture_seek);
        gestureBrightnessSwitch = findViewById(R.id.switch_player_gesture_brightness);
        gestureVolumeSwitch = findViewById(R.id.switch_player_gesture_volume);

        findViewById(R.id.pref_player_theme).setOnClickListener(v ->
                PlayerSettingsDialogs.showTheme(this, this::refreshSummaries));
        findViewById(R.id.pref_player_speed).setOnClickListener(v ->
                PlayerSettingsDialogs.showPlaybackSpeed(this, this::refreshSummaries));
        findViewById(R.id.pref_player_subtitle_size).setOnClickListener(v ->
                PlayerSettingsDialogs.showSubtitleSize(this, this::refreshSummaries));
        findViewById(R.id.pref_player_clear_history).setOnClickListener(v -> confirmClearHistory());
        findViewById(R.id.pref_player_advanced).setOnClickListener(v ->
                startActivity(new Intent(this, PlayerAdvancedSettingsActivity.class)));

        wireSwitch(R.id.pref_player_resume, resumeSwitch,
                checked -> PlayerSettingsStore.setResumePlayback(this, checked));
        wireSwitch(R.id.pref_player_autoplay, autoplaySwitch,
                checked -> PlayerSettingsStore.setAutoplayNext(this, checked));
        wireSwitch(R.id.pref_player_auto_landscape, autoLandscapeSwitch,
                checked -> PlayerSettingsStore.setAutoLandscape(this, checked));
        wireSwitch(R.id.pref_player_gesture_seek, gestureSeekSwitch,
                checked -> PlayerSettingsStore.setGestureSeekSwipe(this, checked));
        wireSwitch(R.id.pref_player_gesture_brightness, gestureBrightnessSwitch,
                checked -> PlayerSettingsStore.setGestureBrightness(this, checked));
        wireSwitch(R.id.pref_player_gesture_volume, gestureVolumeSwitch,
                checked -> PlayerSettingsStore.setGestureVolume(this, checked));
    }

    @Override
    protected void onResume() {
        super.onResume();
        refreshSummaries();
    }

    private void wireSwitch(int rowId, SwitchMaterial toggle, BoolSetter setter) {
        findViewById(rowId).setOnClickListener(v -> toggle.setChecked(!toggle.isChecked()));
        toggle.setOnCheckedChangeListener((button, checked) -> setter.set(checked));
    }

    private void refreshSummaries() {
        themeSummary.setText(ThemeHelper.getThemeLabel(this,
                PlayerSettingsStore.getAppearance(this)));
        speedSummary.setText(PlayerSettingsDialogs.formatSpeed(
                this, PlayerSettingsStore.getPlaybackSpeed(this)));
        subtitleSummary.setText(PlayerSettingsDialogs.subtitleLabel(
                this, PlayerSettingsStore.getSubtitleScale(this)));

        resumeSwitch.setChecked(PlayerSettingsStore.isResumePlayback(this));
        autoplaySwitch.setChecked(PlayerSettingsStore.isAutoplayNext(this));
        autoLandscapeSwitch.setChecked(PlayerSettingsStore.isAutoLandscape(this));
        gestureSeekSwitch.setChecked(PlayerSettingsStore.isGestureSeekSwipe(this));
        gestureBrightnessSwitch.setChecked(PlayerSettingsStore.isGestureBrightness(this));
        gestureVolumeSwitch.setChecked(PlayerSettingsStore.isGestureVolume(this));
    }

    private void confirmClearHistory() {
        new AlertDialog.Builder(this)
                .setTitle(R.string.player_settings_clear_history_confirm_title)
                .setMessage(R.string.player_settings_clear_history_confirm_message)
                .setPositiveButton(R.string.player_settings_clear_history, (dialog, which) -> {
                    WatchStateStore.clearAll(this);
                    Toast.makeText(this, R.string.player_settings_clear_history_done,
                            Toast.LENGTH_SHORT).show();
                })
                .setNegativeButton(getString(R.string.cancel), null)
                .show();
    }
}
