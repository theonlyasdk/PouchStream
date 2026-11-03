package com.asdk.media.pouchstream;

import android.content.Context;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.RadioButton;
import android.widget.ScrollView;
import android.widget.TextView;

import androidx.media3.exoplayer.ExoPlayer;

import java.util.Locale;

/**
 * Full-screen player options: a header with a close button and a scrollable
 * page area. The main page lists every overflow action; each setting opens a
 * choice page of radio rows (aspect, speed, sleep timer, tracks,
 * orientation). Picking a row applies the setting and returns to the
 * main page, the same flow as the list dialogs this replaces. Back or
 * the close button does the same; there is no scrim or swipe-to-dismiss.
 * The subtitles page appends an Import row.
 */
final class PlayerOptionsController {

    /** Host callbacks, implemented by the activity; applied settings persist there. */
    interface Events {
        ExoPlayer getPlayer();
        int getAspectModeOrdinal();
        void onAspectChosen(int which);
        float getPlaybackSpeed();
        void onSpeedChosen(float speed);
        long getSleepDeadline();
        void onSleepChosen(long minutes);
        int getOrientationSelection();
        void onOrientationChosen(int which);
        void openPlayerSettings();
        void onSubtitleImportRequested();
        void setOptionsBackEnabled(boolean enabled);
    }

    private final Context context;
    private final Events events;
    private View overlay;
    private TextView titleView;
    private LinearLayout content;
    private ScrollView scroll;
    private ImageButton close;
    private boolean onChoicePage;

    PlayerOptionsController(Context context, Events events) {
        this.context = context;
        this.events = events;
    }

    void attach(View overlay, TextView title, LinearLayout content, ImageButton close) {
        this.overlay = overlay;
        this.titleView = title;
        this.content = content;
        this.scroll = (ScrollView) content.getParent();
        close.setOnClickListener(v -> handleBack());
        this.close = close;
    }

    void show() {
        showMainPage();
        overlay.setVisibility(View.VISIBLE);
        events.setOptionsBackEnabled(true);
    }

    /** Bottom-bar captions button: jump straight to the subtitles page. */
    void showSubtitlesPage() {
        show();
        showTrackPage(true);
    }

    void hide() {
        overlay.setVisibility(View.GONE);
        events.setOptionsBackEnabled(false);
    }

    /** Back button: pop the choice page, or hide the overlay on the main page. */
    void handleBack() {
        if (onChoicePage) {
            showMainPage();

            return;
        }

        hide();
    }

    // ------------------------------------------------------------------ main page

    private void showMainPage() {
        onChoicePage = false;
        setCloseButtonToBack(false);
        titleView.setText(R.string.menu_more_options);
        content.removeAllViews();

        addMenuRow(R.drawable.ic_media_crop, R.string.menu_aspect, this::showAspectPage);
        addMenuRow(R.drawable.ic_action_speed, R.string.menu_speed, this::showSpeedPage);
        addMenuRow(R.drawable.ic_action_timer, R.string.menu_sleep_timer, this::showSleepPage);
        addMenuRow(R.drawable.ic_media_music_note, R.string.player_audio_track,
                () -> showTrackPage(false));
        addMenuRow(R.drawable.ic_action_subtitles, R.string.player_subtitle_track,
                () -> showTrackPage(true));
        addMenuRow(R.drawable.ic_media_rotate, R.string.menu_orientation,
                this::showOrientationPage);
        addMenuRow(R.drawable.ic_action_settings, R.string.player_settings_title,
                this::openSettings);

        scroll.scrollTo(0, 0);
    }

    private void openSettings() {
        hide();
        events.openPlayerSettings();
    }

    private void addMenuRow(int iconRes, int titleRes, Runnable onPick) {
        View row = LayoutInflater.from(context)
                .inflate(R.layout.item_sheet_action, content, false);
        ((ImageView) row.findViewById(R.id.sheet_action_icon)).setImageResource(iconRes);
        ((TextView) row.findViewById(R.id.sheet_action_title)).setText(titleRes);
        row.findViewById(R.id.sheet_action_check).setVisibility(View.GONE);
        row.setOnClickListener(v -> onPick.run());
        content.addView(row);
    }

    // ------------------------------------------------------------------ choice pages

    private void showAspectPage() {
        String[] options = {
                context.getString(R.string.aspect_fit),
                context.getString(R.string.aspect_stretch),
                context.getString(R.string.aspect_crop)
        };

        showChoicePage(R.string.menu_aspect, options, events.getAspectModeOrdinal(), which -> {
            events.onAspectChosen(which);
            showMainPage();
        });
    }

    private void showSpeedPage() {
        final float[] speeds = {0.25f, 0.5f, 0.75f, 1f, 1.25f, 1.5f, 1.75f, 2f, 3f, 4f};
        String[] labels = new String[speeds.length];
        int checked = 3;
        float current = events.getPlaybackSpeed();

        for (int i = 0; i < speeds.length; i++) {
            labels[i] = speeds[i] == 1f
                    ? context.getString(R.string.speed_normal)
                    : String.format(Locale.US, "%.2fx", speeds[i]);

            if (Math.abs(speeds[i] - current) < 0.01f) {
                checked = i;
            }
        }

        showChoicePage(R.string.menu_speed, labels, checked, which -> {
            events.onSpeedChosen(speeds[which]);
            showMainPage();
        });
    }

    private void showSleepPage() {
        String[] labels = {
                context.getString(R.string.sleep_off),
                context.getString(R.string.sleep_minutes, 15),
                context.getString(R.string.sleep_minutes, 30),
                context.getString(R.string.sleep_minutes, 45),
                context.getString(R.string.sleep_minutes, 60),
                context.getString(R.string.sleep_minutes, 90)
        };
        long[] minutes = {0L, 15L, 30L, 45L, 60L, 90L};
        int checked = sleepCheckedIndex(minutes);

        showChoicePage(R.string.menu_sleep_timer, labels, checked, which -> {
            events.onSleepChosen(minutes[which]);
            showMainPage();
        });
    }

    private int sleepCheckedIndex(long[] minutes) {
        long deadline = events.getSleepDeadline();

        if (deadline <= 0L) {
            return 0;
        }

        long remain = deadline - System.currentTimeMillis();

        if (remain <= 0L) {
            return 0;
        }

        for (int i = 1; i < minutes.length; i++) {
            if (Math.abs(remain - minutes[i] * 60_000L) < 5000L) {
                return i;
            }
        }

        return 0;
    }

    private void showOrientationPage() {
        String[] options = {
                context.getString(R.string.orientation_auto),
                context.getString(R.string.orientation_sensor_landscape),
                context.getString(R.string.orientation_sensor_portrait)
        };

        showChoicePage(R.string.menu_orientation, options, events.getOrientationSelection(),
                which -> {
                    events.onOrientationChosen(which);
                    showMainPage();
                });
    }

    private void showTrackPage(boolean text) {
        ExoPlayer player = events.getPlayer();

        if (player == null) {
            return;
        }

        PlayerTrackChoices.Model model = PlayerTrackChoices.collect(player, context, text);

        if (model.groups.isEmpty() && !text) {
            return;
        }

        int checked = PlayerTrackChoices.checkedIndex(player, text, model);
        int titleRes = text ? R.string.player_subtitle_track : R.string.player_audio_track;
        String[] labels = model.labels.toArray(new String[0]);

        showChoicePage(titleRes, labels, checked, which -> {
            PlayerTrackChoices.apply(player, text, model, which);
            showMainPage();
        });

        if (text) {
            addImportRow();
        }
    }

    private void addImportRow() {
        View row = LayoutInflater.from(context)
                .inflate(R.layout.item_sheet_action, content, false);
        ((ImageView) row.findViewById(R.id.sheet_action_icon))
                .setImageResource(R.drawable.ic_media_import);
        ((TextView) row.findViewById(R.id.sheet_action_title))
                .setText(R.string.player_subtitle_import);
        row.findViewById(R.id.sheet_action_check).setVisibility(View.GONE);
        row.setOnClickListener(v -> {
            hide();
            events.onSubtitleImportRequested();
        });
        content.addView(row);
    }

    private void setCloseButtonToBack(boolean showBack) {
        close.setImageResource(showBack ? R.drawable.ic_media_arrow_back : R.drawable.ic_media_close);
        close.setContentDescription(context.getString(
                showBack ? R.string.media_library_back : R.string.player_options_close));
    }

    /** Shared radio list page: same rows as the Material list dialogs. */
    private void showChoicePage(int titleRes, String[] labels, int checked,
            ChoiceDialog.OnPick pick) {
        onChoicePage = true;
        setCloseButtonToBack(true);
        titleView.setText(titleRes);
        content.removeAllViews();

        LayoutInflater inflater = LayoutInflater.from(context);

        for (int i = 0; i < labels.length; i++) {
            View row = inflater.inflate(R.layout.item_choice_dialog, content, false);
            RadioButton radio = row.findViewById(R.id.choice_radio);
            radio.setChecked(i == checked);
            radio.setText(labels[i]);
            final int which = i;
            row.setOnClickListener(v -> pick.onPick(which));
            content.addView(row);
        }

        scroll.scrollTo(0, 0);
    }

}
