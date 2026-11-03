package com.asdk.media.pouchstream;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;

import org.json.JSONObject;

/**
 * Player + appearance settings shared between the native player and the web
 * portal (synced via PouchServer's /api/player-settings endpoints).
 *
 * Appearance is deliberately kept in the app's existing theme preference
 * ({@link ServerService#PREFS_NAME}, key {@link ThemeHelper#KEY_THEME}) so the
 * portal mirrors exactly what the application itself applies. Player-behavior
 * values live in their own preference file.
 */
public class PlayerSettingsStore {

    private static final String PREFS_NAME = "player_settings";

    // Keys as exposed over the API
    public static final String KEY_PLAYBACK_SPEED = "playbackSpeed";
    public static final String KEY_AUTOPLAY_NEXT = "autoplayNext";
    public static final String KEY_AUTO_LANDSCAPE = "autoLandscape";
    public static final String KEY_RESUME_PLAYBACK = "resumePlayback";
    public static final String KEY_DOUBLE_TAP_SEEK = "doubleTapSeek";
    public static final String KEY_CONTROLS_HIDE_SECONDS = "controlsHideSeconds";
    public static final String KEY_DEFAULT_ASPECT_MODE = "defaultAspectMode";
    public static final String KEY_SUBTITLE_SCALE = "subtitleScale";
    public static final String KEY_SKIP_SILENCE = "skipSilence";
    public static final String KEY_FAST_SEEK = "fastSeek";
    public static final String KEY_GESTURE_SEEK_SWIPE = "gestureSeekSwipe";
    public static final String KEY_GESTURE_BRIGHTNESS = "gestureBrightness";
    public static final String KEY_GESTURE_VOLUME = "gestureVolume";
    public static final String KEY_APPEARANCE = "appearance";
    public static final String KEY_UPDATED_AT = "updatedAt";

    /** Keys the player's settings screens group behind the Advanced entry. */
    public static final String[] ADVANCED_KEYS = {
            KEY_DOUBLE_TAP_SEEK,
            KEY_CONTROLS_HIDE_SECONDS,
            KEY_FAST_SEEK,
            KEY_DEFAULT_ASPECT_MODE,
            KEY_SKIP_SILENCE
    };

    private static final String PREF_PLAYBACK_SPEED = "playback_speed";
    private static final String PREF_AUTOPLAY_NEXT = "autoplay_next";
    private static final String PREF_AUTO_LANDSCAPE = "auto_landscape";
    private static final String PREF_RESUME_PLAYBACK = "resume_playback";
    private static final String PREF_DOUBLE_TAP_SEEK = "double_tap_seek_seconds";
    private static final String PREF_CONTROLS_HIDE_SECONDS = "controls_hide_seconds";
    private static final String PREF_DEFAULT_ASPECT_MODE = "default_aspect_mode";
    private static final String PREF_SUBTITLE_SCALE = "subtitle_scale";
    private static final String PREF_SKIP_SILENCE = "skip_silence";
    private static final String PREF_FAST_SEEK = "fast_seek";
    private static final String PREF_GESTURE_SEEK_SWIPE = "gesture_seek_swipe";
    private static final String PREF_GESTURE_BRIGHTNESS = "gesture_brightness";
    private static final String PREF_GESTURE_VOLUME = "gesture_volume";

    public static final float DEFAULT_PLAYBACK_SPEED = 1.0f;
    public static final int DEFAULT_DOUBLE_TAP_SEEK_SECONDS = 10;
    public static final int DEFAULT_CONTROLS_HIDE_SECONDS = 5;
    public static final int DEFAULT_ASPECT_MODE = 0;
    public static final float DEFAULT_SUBTITLE_SCALE = 1.0f;
    /** Media3's default subtitle fraction; scales are applied relative to it. */
    public static final float BASE_SUBTITLE_FRACTION = 0.0533f;

    private static final int MIN_CONTROLS_HIDE_SECONDS = 2;
    private static final int MAX_CONTROLS_HIDE_SECONDS = 30;
    private static final float MIN_SUBTITLE_SCALE = 0.6f;
    private static final float MAX_SUBTITLE_SCALE = 2.5f;

    private PlayerSettingsStore() {
    }

    public static float getPlaybackSpeed(Context context) {
        return prefs(context).getFloat(PREF_PLAYBACK_SPEED, DEFAULT_PLAYBACK_SPEED);
    }

    public static void setPlaybackSpeed(Context context, float speed) {
        if (speed <= 0f || Float.isNaN(speed) || Float.isInfinite(speed)) {
            speed = DEFAULT_PLAYBACK_SPEED;
        }
        prefs(context).edit().putFloat(PREF_PLAYBACK_SPEED, speed).apply();
    }

    public static boolean isAutoplayNext(Context context) {
        return prefs(context).getBoolean(PREF_AUTOPLAY_NEXT, true);
    }

    public static void setAutoplayNext(Context context, boolean autoplay) {
        prefs(context).edit().putBoolean(PREF_AUTOPLAY_NEXT, autoplay).apply();
    }

    public static boolean isResumePlayback(Context context) {
        return prefs(context).getBoolean(PREF_RESUME_PLAYBACK, true);
    }

    public static void setResumePlayback(Context context, boolean resume) {
        prefs(context).edit().putBoolean(PREF_RESUME_PLAYBACK, resume).apply();
    }

    /** Open landscape-oriented videos straight in landscape fullscreen. */
    public static boolean isAutoLandscape(Context context) {
        return prefs(context).getBoolean(PREF_AUTO_LANDSCAPE, true);
    }

    public static void setAutoLandscape(Context context, boolean enabled) {
        prefs(context).edit().putBoolean(PREF_AUTO_LANDSCAPE, enabled).apply();
    }

    /** Double-tap seek distance in seconds (clamped to a sane 5..60 range). */
    public static int getDoubleTapSeekSeconds(Context context) {
        int seconds = prefs(context).getInt(PREF_DOUBLE_TAP_SEEK, DEFAULT_DOUBLE_TAP_SEEK_SECONDS);
        return Math.max(5, Math.min(60, seconds));
    }

    public static void setDoubleTapSeekSeconds(Context context, int seconds) {
        prefs(context).edit().putInt(PREF_DOUBLE_TAP_SEEK, Math.max(5, Math.min(60, seconds))).apply();
    }

    /** Seconds the chrome stays visible while playing (clamped to 2..30). */
    public static int getControlsHideSeconds(Context context) {
        int seconds = prefs(context).getInt(PREF_CONTROLS_HIDE_SECONDS,
                DEFAULT_CONTROLS_HIDE_SECONDS);
        return Math.max(MIN_CONTROLS_HIDE_SECONDS,
                Math.min(MAX_CONTROLS_HIDE_SECONDS, seconds));
    }

    public static void setControlsHideSeconds(Context context, int seconds) {
        prefs(context).edit().putInt(PREF_CONTROLS_HIDE_SECONDS,
                Math.max(MIN_CONTROLS_HIDE_SECONDS, Math.min(MAX_CONTROLS_HIDE_SECONDS, seconds)))
                .apply();
    }

    /** 0 = fit, 1 = stretch, 2 = crop. Unknown values fall back to fit. */
    public static int getDefaultAspectMode(Context context) {
        int mode = prefs(context).getInt(PREF_DEFAULT_ASPECT_MODE, DEFAULT_ASPECT_MODE);
        return mode >= 0 && mode <= 2 ? mode : DEFAULT_ASPECT_MODE;
    }

    public static void setDefaultAspectMode(Context context, int mode) {
        int clamped = mode >= 0 && mode <= 2 ? mode : DEFAULT_ASPECT_MODE;
        prefs(context).edit().putInt(PREF_DEFAULT_ASPECT_MODE, clamped).apply();
    }

    /** Subtitle text scale relative to Media3's default (clamped to 0.6..2.5). */
    public static float getSubtitleScale(Context context) {
        float scale = prefs(context).getFloat(PREF_SUBTITLE_SCALE, DEFAULT_SUBTITLE_SCALE);
        if (Float.isNaN(scale) || Float.isInfinite(scale)) {
            return DEFAULT_SUBTITLE_SCALE;
        }
        return Math.max(MIN_SUBTITLE_SCALE, Math.min(MAX_SUBTITLE_SCALE, scale));
    }

    public static void setSubtitleScale(Context context, float scale) {
        if (Float.isNaN(scale) || Float.isInfinite(scale)) {
            scale = DEFAULT_SUBTITLE_SCALE;
        }
        prefs(context).edit().putFloat(PREF_SUBTITLE_SCALE,
                Math.max(MIN_SUBTITLE_SCALE, Math.min(MAX_SUBTITLE_SCALE, scale))).apply();
    }

    public static boolean isSkipSilence(Context context) {
        return prefs(context).getBoolean(PREF_SKIP_SILENCE, false);
    }

    public static void setSkipSilence(Context context, boolean enabled) {
        prefs(context).edit().putBoolean(PREF_SKIP_SILENCE, enabled).apply();
    }

    public static boolean isFastSeek(Context context) {
        return prefs(context).getBoolean(PREF_FAST_SEEK, false);
    }

    public static void setFastSeek(Context context, boolean enabled) {
        prefs(context).edit().putBoolean(PREF_FAST_SEEK, enabled).apply();
    }

    public static boolean isGestureSeekSwipe(Context context) {
        return prefs(context).getBoolean(PREF_GESTURE_SEEK_SWIPE, true);
    }

    public static void setGestureSeekSwipe(Context context, boolean enabled) {
        prefs(context).edit().putBoolean(PREF_GESTURE_SEEK_SWIPE, enabled).apply();
    }

    public static boolean isGestureBrightness(Context context) {
        return prefs(context).getBoolean(PREF_GESTURE_BRIGHTNESS, true);
    }

    public static void setGestureBrightness(Context context, boolean enabled) {
        prefs(context).edit().putBoolean(PREF_GESTURE_BRIGHTNESS, enabled).apply();
    }

    public static boolean isGestureVolume(Context context) {
        return prefs(context).getBoolean(PREF_GESTURE_VOLUME, true);
    }

    public static void setGestureVolume(Context context, boolean enabled) {
        prefs(context).edit().putBoolean(PREF_GESTURE_VOLUME, enabled).apply();
    }

    public static String getAppearance(Context context) {
        return prefs(context).getString(ThemeHelper.KEY_THEME, ThemeHelper.THEME_SYSTEM);
    }

    /**
     * Applies a synced appearance preference to the app itself. Safe to call
     * from any thread; the actual night-mode change is posted to the main thread.
     */
    public static void setAppearance(Context context, String appearance) {
        String normalized = normalizeAppearance(appearance);
        context.getSharedPreferences(ServerService.PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putString(ThemeHelper.KEY_THEME, normalized)
                .apply();
        new Handler(Looper.getMainLooper()).post(() -> ThemeHelper.applyTheme(normalized));
    }

    /** GET shape used by both the portal and PlayerActivity. */
    public static JSONObject toJson(Context context) {
        JSONObject json = new JSONObject();
        try {
            json.put(KEY_PLAYBACK_SPEED, (double) getPlaybackSpeed(context));
            json.put(KEY_AUTOPLAY_NEXT, isAutoplayNext(context));
            json.put(KEY_AUTO_LANDSCAPE, isAutoLandscape(context));
            json.put(KEY_RESUME_PLAYBACK, isResumePlayback(context));
            json.put(KEY_DOUBLE_TAP_SEEK, getDoubleTapSeekSeconds(context));
            json.put(KEY_CONTROLS_HIDE_SECONDS, getControlsHideSeconds(context));
            json.put(KEY_DEFAULT_ASPECT_MODE, getDefaultAspectMode(context));
            json.put(KEY_SUBTITLE_SCALE, (double) getSubtitleScale(context));
            json.put(KEY_SKIP_SILENCE, isSkipSilence(context));
            json.put(KEY_FAST_SEEK, isFastSeek(context));
            json.put(KEY_GESTURE_SEEK_SWIPE, isGestureSeekSwipe(context));
            json.put(KEY_GESTURE_BRIGHTNESS, isGestureBrightness(context));
            json.put(KEY_GESTURE_VOLUME, isGestureVolume(context));
            json.put(KEY_APPEARANCE, ThemeHelper.getThemeLabel(getAppearance(context)));
        } catch (Exception ignored) {
            // Fixed keys + known types; never thrown in practice.
        }
        return json;
    }

    /** GET shape with the raw appearance token (portal UI maps it to its own styling). */
    public static JSONObject toApiJson(Context context) {
        JSONObject json = toJson(context);
        try {
            json.put(KEY_APPEARANCE, getAppearance(context));
        } catch (Exception ignored) {
            // Known key + String type; never thrown in practice.
        }
        return json;
    }

    /**
     * Merges only the keys present in {@code patch} (portal PUT semantics).
     * @return the applied number of settings.
     */
    public static int applyPatch(Context context, JSONObject patch) {
        if (patch == null) {
            return 0;
        }
        int applied = 0;
        if (patch.has(KEY_PLAYBACK_SPEED)) {
            float speed = (float) patch.optDouble(KEY_PLAYBACK_SPEED, DEFAULT_PLAYBACK_SPEED);
            setPlaybackSpeed(context, speed);
            applied++;
        }
        if (patch.has(KEY_AUTOPLAY_NEXT)) {
            setAutoplayNext(context, patch.optBoolean(KEY_AUTOPLAY_NEXT, true));
            applied++;
        }
        if (patch.has(KEY_AUTO_LANDSCAPE)) {
            setAutoLandscape(context, patch.optBoolean(KEY_AUTO_LANDSCAPE, true));
            applied++;
        }
        if (patch.has(KEY_RESUME_PLAYBACK)) {
            setResumePlayback(context, patch.optBoolean(KEY_RESUME_PLAYBACK, true));
            applied++;
        }
        if (patch.has(KEY_DOUBLE_TAP_SEEK)) {
            setDoubleTapSeekSeconds(context,
                    patch.optInt(KEY_DOUBLE_TAP_SEEK, DEFAULT_DOUBLE_TAP_SEEK_SECONDS));
            applied++;
        }
        if (patch.has(KEY_CONTROLS_HIDE_SECONDS)) {
            setControlsHideSeconds(context,
                    patch.optInt(KEY_CONTROLS_HIDE_SECONDS, DEFAULT_CONTROLS_HIDE_SECONDS));
            applied++;
        }
        if (patch.has(KEY_DEFAULT_ASPECT_MODE)) {
            setDefaultAspectMode(context,
                    patch.optInt(KEY_DEFAULT_ASPECT_MODE, DEFAULT_ASPECT_MODE));
            applied++;
        }
        if (patch.has(KEY_SUBTITLE_SCALE)) {
            setSubtitleScale(context,
                    (float) patch.optDouble(KEY_SUBTITLE_SCALE, DEFAULT_SUBTITLE_SCALE));
            applied++;
        }
        if (patch.has(KEY_SKIP_SILENCE)) {
            setSkipSilence(context, patch.optBoolean(KEY_SKIP_SILENCE, false));
            applied++;
        }
        if (patch.has(KEY_FAST_SEEK)) {
            setFastSeek(context, patch.optBoolean(KEY_FAST_SEEK, false));
            applied++;
        }
        if (patch.has(KEY_GESTURE_SEEK_SWIPE)) {
            setGestureSeekSwipe(context, patch.optBoolean(KEY_GESTURE_SEEK_SWIPE, true));
            applied++;
        }
        if (patch.has(KEY_GESTURE_BRIGHTNESS)) {
            setGestureBrightness(context, patch.optBoolean(KEY_GESTURE_BRIGHTNESS, true));
            applied++;
        }
        if (patch.has(KEY_GESTURE_VOLUME)) {
            setGestureVolume(context, patch.optBoolean(KEY_GESTURE_VOLUME, true));
            applied++;
        }
        if (patch.has(KEY_APPEARANCE)) {
            String appearance = patch.optString(KEY_APPEARANCE);
            if (isKnownAppearance(appearance.trim())) {
                setAppearance(context, appearance.trim());
                applied++;
            }
        }
        return applied;
    }

    private static boolean isKnownAppearance(String value) {
        return ThemeHelper.THEME_SYSTEM.equals(value)
                || ThemeHelper.THEME_LIGHT.equals(value)
                || ThemeHelper.THEME_DARK.equals(value);
    }

    private static String normalizeAppearance(String appearance) {
        if (appearance == null) {
            return ThemeHelper.THEME_SYSTEM;
        }
        switch (appearance.trim().toLowerCase()) {
            case "light": return ThemeHelper.THEME_LIGHT;
            case "dark": return ThemeHelper.THEME_DARK;
            case "system":
            default: return ThemeHelper.THEME_SYSTEM;
        }
    }

    private static SharedPreferences prefs(Context context) {
        return context.getApplicationContext().getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
    }
}
