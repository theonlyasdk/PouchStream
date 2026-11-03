package com.asdk.media.pouchstream;

import android.content.pm.ActivityInfo;
import android.os.Bundle;
import android.widget.TextView;

import androidx.activity.EdgeToEdge;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;

import com.google.android.material.appbar.MaterialToolbar;
import com.google.android.material.switchmaterial.SwitchMaterial;

/**
 * Fine-tuning behind the Advanced row of {@link PlayerSettingsActivity}: seeking,
 * control timing, aspect default and silence skipping. Split out so the main
 * screen stays short enough for someone who just wants the video to play.
 */
public class PlayerAdvancedSettingsActivity extends AppCompatActivity {

    private TextView seekSummary;
    private TextView hideSummary;
    private TextView aspectSummary;

    private SwitchMaterial fastSeekSwitch;
    private SwitchMaterial skipSilenceSwitch;

    private interface BoolSetter {
        void set(boolean value);
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        ThemeHelper.applyFromPrefs(this);
        super.onCreate(savedInstanceState);
        // Reached from the player, often in landscape: keep the incoming orientation.
        setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_LOCKED);
        EdgeToEdge.enable(this);
        setContentView(R.layout.activity_player_advanced_settings);

        ViewCompat.setOnApplyWindowInsetsListener(
                findViewById(R.id.player_advanced_settings_root), (v, insets) -> {
                    Insets bars = insets.getInsets(WindowInsetsCompat.Type.systemBars());
                    v.setPadding(bars.left, bars.top, bars.right, bars.bottom);
                    return insets;
                });

        MaterialToolbar toolbar = findViewById(R.id.toolbar);
        setSupportActionBar(toolbar);
        toolbar.setNavigationOnClickListener(v -> finish());

        seekSummary = findViewById(R.id.tv_player_seek_summary);
        hideSummary = findViewById(R.id.tv_player_hide_controls_summary);
        aspectSummary = findViewById(R.id.tv_player_aspect_summary);
        fastSeekSwitch = findViewById(R.id.switch_player_fast_seek);
        skipSilenceSwitch = findViewById(R.id.switch_player_skip_silence);

        findViewById(R.id.pref_player_seek_step).setOnClickListener(v ->
                PlayerSettingsDialogs.showSeekStep(this, this::refreshSummaries));
        findViewById(R.id.pref_player_hide_controls).setOnClickListener(v ->
                PlayerSettingsDialogs.showHideControls(this, this::refreshSummaries));
        findViewById(R.id.pref_player_default_aspect).setOnClickListener(v ->
                PlayerSettingsDialogs.showAspect(this, this::refreshSummaries));

        wireSwitch(R.id.pref_player_fast_seek, fastSeekSwitch,
                checked -> PlayerSettingsStore.setFastSeek(this, checked));
        wireSwitch(R.id.pref_player_skip_silence, skipSilenceSwitch,
                checked -> PlayerSettingsStore.setSkipSilence(this, checked));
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
        seekSummary.setText(getString(R.string.player_settings_seek_step_summary,
                PlayerSettingsStore.getDoubleTapSeekSeconds(this)));
        hideSummary.setText(getString(R.string.player_settings_seconds,
                PlayerSettingsStore.getControlsHideSeconds(this)));
        aspectSummary.setText(PlayerSettingsDialogs.aspectLabel(this,
                PlayerSettingsStore.getDefaultAspectMode(this)));

        fastSeekSwitch.setChecked(PlayerSettingsStore.isFastSeek(this));
        skipSilenceSwitch.setChecked(PlayerSettingsStore.isSkipSilence(this));
    }
}
