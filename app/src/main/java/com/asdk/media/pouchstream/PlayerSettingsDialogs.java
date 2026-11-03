package com.asdk.media.pouchstream;

import android.content.Context;

import java.util.Locale;

/**
 * The choice dialogs and value labels shared by Player settings and the
 * Advanced settings screen behind it. Kept out of the activities so both
 * screens offer exactly the same options and wording.
 */
final class PlayerSettingsDialogs {

    private static final float[] SPEED_VALUES = {0.5f, 0.75f, 1.0f, 1.25f, 1.5f, 1.75f, 2.0f};
    private static final int[] SEEK_VALUES = {5, 10, 20, 30};
    private static final int[] HIDE_VALUES = {3, 5, 10};
    private static final float[] SUBTITLE_VALUES = {0.8f, 1.0f, 1.25f, 1.5f};

    private PlayerSettingsDialogs() {
    }

    static void showTheme(Context context, Runnable onApplied) {
        String[] values = {ThemeHelper.THEME_SYSTEM, ThemeHelper.THEME_LIGHT, ThemeHelper.THEME_DARK};
        String[] labels = new String[values.length];
        String current = PlayerSettingsStore.getAppearance(context);
        int checked = 0;
        for (int i = 0; i < values.length; i++) {
            labels[i] = ThemeHelper.getThemeLabel(context, values[i]);
            if (values[i].equals(current)) {
                checked = i;
            }
        }
        ChoiceDialog.show(context, R.string.player_settings_theme, labels, checked, which -> {
            context.getSharedPreferences(ServerService.PREFS_NAME, Context.MODE_PRIVATE)
                    .edit()
                    .putString(ThemeHelper.KEY_THEME, values[which])
                    .apply();
            ThemeHelper.applyTheme(values[which]);
            onApplied.run();
        });
    }

    static void showPlaybackSpeed(Context context, Runnable onApplied) {
        String[] labels = new String[SPEED_VALUES.length];
        float current = PlayerSettingsStore.getPlaybackSpeed(context);
        int checked = indexOf(SPEED_VALUES, current, 2);
        for (int i = 0; i < SPEED_VALUES.length; i++) {
            labels[i] = formatSpeed(context, SPEED_VALUES[i]);
        }
        ChoiceDialog.show(context, R.string.player_settings_speed, labels, checked, which -> {
            PlayerSettingsStore.setPlaybackSpeed(context, SPEED_VALUES[which]);
            onApplied.run();
        });
    }

    static void showSeekStep(Context context, Runnable onApplied) {
        String[] labels = new String[SEEK_VALUES.length];
        int checked = indexOf(SEEK_VALUES,
                PlayerSettingsStore.getDoubleTapSeekSeconds(context), 1);
        for (int i = 0; i < SEEK_VALUES.length; i++) {
            labels[i] = context.getString(R.string.player_settings_seek_step_summary, SEEK_VALUES[i]);
        }
        ChoiceDialog.show(context, R.string.player_settings_seek_step, labels, checked, which -> {
            PlayerSettingsStore.setDoubleTapSeekSeconds(context, SEEK_VALUES[which]);
            onApplied.run();
        });
    }

    static void showHideControls(Context context, Runnable onApplied) {
        String[] labels = new String[HIDE_VALUES.length];
        int checked = indexOf(HIDE_VALUES,
                PlayerSettingsStore.getControlsHideSeconds(context), -1);
        for (int i = 0; i < HIDE_VALUES.length; i++) {
            labels[i] = context.getString(R.string.player_settings_seconds, HIDE_VALUES[i]);
        }
        ChoiceDialog.show(context, R.string.player_settings_hide_controls, labels, checked, which -> {
            PlayerSettingsStore.setControlsHideSeconds(context, HIDE_VALUES[which]);
            onApplied.run();
        });
    }

    static void showAspect(Context context, Runnable onApplied) {
        String[] labels = {
                context.getString(R.string.aspect_fit),
                context.getString(R.string.aspect_stretch),
                context.getString(R.string.aspect_crop)
        };
        ChoiceDialog.show(context, R.string.player_settings_default_aspect, labels,
                PlayerSettingsStore.getDefaultAspectMode(context), which -> {
                    PlayerSettingsStore.setDefaultAspectMode(context, which);
                    onApplied.run();
                });
    }

    static void showSubtitleSize(Context context, Runnable onApplied) {
        String[] labels = new String[SUBTITLE_VALUES.length];
        float current = PlayerSettingsStore.getSubtitleScale(context);
        int checked = indexOf(SUBTITLE_VALUES, current, -1);
        for (int i = 0; i < SUBTITLE_VALUES.length; i++) {
            labels[i] = subtitleLabel(context, SUBTITLE_VALUES[i]);
        }
        ChoiceDialog.show(context, R.string.player_settings_subtitle_size, labels, checked, which -> {
            PlayerSettingsStore.setSubtitleScale(context, SUBTITLE_VALUES[which]);
            onApplied.run();
        });
    }

    static String aspectLabel(Context context, int mode) {
        if (mode == 1) {
            return context.getString(R.string.aspect_stretch);
        }
        if (mode == 2) {
            return context.getString(R.string.aspect_crop);
        }
        return context.getString(R.string.aspect_fit);
    }

    static String subtitleLabel(Context context, float scale) {
        if (scale < 0.9f) {
            return context.getString(R.string.player_settings_subtitle_small);
        }
        if (scale > 1.4f) {
            return context.getString(R.string.player_settings_subtitle_xlarge);
        }
        if (scale > 1.1f) {
            return context.getString(R.string.player_settings_subtitle_large);
        }
        return context.getString(R.string.player_settings_subtitle_normal);
    }

    static String formatSpeed(Context context, float speed) {
        if (Math.abs(speed - 1.0f) < 0.01f) {
            return context.getString(R.string.speed_normal);
        }
        String text = String.format(Locale.US, "%.2f", speed);
        if (text.endsWith("0")) {
            text = text.substring(0, text.length() - 1);
        }
        return text + "×";
    }

    /** Position of {@code value} in {@code options}, or {@code fallback} when absent. */
    private static int indexOf(float[] options, float value, int fallback) {
        for (int i = 0; i < options.length; i++) {
            if (Math.abs(options[i] - value) < 0.01f) {
                return i;
            }
        }
        return fallback;
    }

    private static int indexOf(int[] options, int value, int fallback) {
        for (int i = 0; i < options.length; i++) {
            if (options[i] == value) {
                return i;
            }
        }
        return fallback;
    }
}
