package com.asdk.media.pouchstream;

import android.content.Context;
import android.content.SharedPreferences;

/**
 * Small preference store for the media library: opening tab, default sort,
 * the import action default and the listing/file options edited in
 * {@link MediaSettingsActivity}.
 */
public final class MediaLibraryPrefs {

    public static final int IMPORT_ASK = 0;
    public static final int IMPORT_COPY = 1;
    public static final int IMPORT_MOVE = 2;

    public static final int RESUME_ASK = 0;
    public static final int RESUME_ALWAYS = 1;
    public static final int RESUME_START_OVER = 2;

    public static final int LIST_ORDER_FOLDERS_FIRST = 0;
    public static final int LIST_ORDER_MIXED = 1;

    private static final String PREFS = "media_library_prefs";
    private static final String KEY_SORT = "default_sort";
    private static final String KEY_TAB = "default_tab";
    private static final String KEY_IMPORT = "import_action";
    private static final String KEY_RESUME_MODE = "resume_mode";
    private static final String KEY_SHOW_HIDDEN = "show_hidden";
    private static final String KEY_CONFIRM_DELETE = "confirm_delete";
    private static final String KEY_REMEMBER_LAST_FOLDER = "remember_last_folder";
    private static final String KEY_SHOW_THUMBNAILS = "show_thumbnails";
    private static final String KEY_LIST_ORDER = "list_order";
    private static final String KEY_LAST_FOLDER = "last_folder";
    private static final String KEY_AUDIO_SHOW_NOTIFICATION = "audio_show_notification";

    private MediaLibraryPrefs() {
    }

    private static SharedPreferences prefs(Context context) {
        return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    public static int getSort(Context context) {
        int value = prefs(context).getInt(KEY_SORT, 0);
        return value == 1 ? 1 : 0;
    }

    public static void setSort(Context context, int value) {
        prefs(context).edit().putInt(KEY_SORT, value).apply();
    }

    public static int getTab(Context context) {
        int value = prefs(context).getInt(KEY_TAB, 0);
        return value >= 0 && value <= 2 ? value : 0;
    }

    public static void setTab(Context context, int value) {
        prefs(context).edit().putInt(KEY_TAB, value).apply();
    }

    public static int getImportAction(Context context) {
        int value = prefs(context).getInt(KEY_IMPORT, IMPORT_ASK);
        return value == IMPORT_COPY || value == IMPORT_MOVE ? value : IMPORT_ASK;
    }

    public static void setImportAction(Context context, int value) {
        prefs(context).edit().putInt(KEY_IMPORT, value).apply();
    }

    public static int getResumeMode(Context context) {
        int value = prefs(context).getInt(KEY_RESUME_MODE, RESUME_ASK);
        return value == RESUME_ALWAYS || value == RESUME_START_OVER ? value : RESUME_ASK;
    }

    public static void setResumeMode(Context context, int value) {
        int normalized = value == RESUME_ALWAYS || value == RESUME_START_OVER
                ? value : RESUME_ASK;
        prefs(context).edit().putInt(KEY_RESUME_MODE, normalized).apply();
    }

    public static boolean isShowHidden(Context context) {
        return prefs(context).getBoolean(KEY_SHOW_HIDDEN, false);
    }

    public static void setShowHidden(Context context, boolean enabled) {
        prefs(context).edit().putBoolean(KEY_SHOW_HIDDEN, enabled).apply();
    }

    public static boolean isConfirmDelete(Context context) {
        return prefs(context).getBoolean(KEY_CONFIRM_DELETE, true);
    }

    public static void setConfirmDelete(Context context, boolean enabled) {
        prefs(context).edit().putBoolean(KEY_CONFIRM_DELETE, enabled).apply();
    }

    public static boolean isRememberLastFolder(Context context) {
        return prefs(context).getBoolean(KEY_REMEMBER_LAST_FOLDER, false);
    }

    public static void setRememberLastFolder(Context context, boolean enabled) {
        prefs(context).edit().putBoolean(KEY_REMEMBER_LAST_FOLDER, enabled).apply();
    }

    public static boolean isShowThumbnails(Context context) {
        return prefs(context).getBoolean(KEY_SHOW_THUMBNAILS, true);
    }

    public static void setShowThumbnails(Context context, boolean enabled) {
        prefs(context).edit().putBoolean(KEY_SHOW_THUMBNAILS, enabled).apply();
    }

    public static int getListOrder(Context context) {
        int value = prefs(context).getInt(KEY_LIST_ORDER, LIST_ORDER_FOLDERS_FIRST);
        return value == LIST_ORDER_MIXED ? LIST_ORDER_MIXED : LIST_ORDER_FOLDERS_FIRST;
    }

    public static void setListOrder(Context context, int value) {
        prefs(context).edit().putInt(KEY_LIST_ORDER,
                value == LIST_ORDER_MIXED ? LIST_ORDER_MIXED : LIST_ORDER_FOLDERS_FIRST).apply();
    }

    /** Relative path of the last visited folder; empty when none is remembered. */
    public static String getLastFolder(Context context) {
        String value = prefs(context).getString(KEY_LAST_FOLDER, "");
        return value == null ? "" : value;
    }

    public static void setLastFolder(Context context, String relativePath) {
        prefs(context).edit().putString(KEY_LAST_FOLDER,
                relativePath == null ? "" : relativePath).apply();
    }

    public static boolean isAudioShowNotification(Context context) {
        return prefs(context).getBoolean(KEY_AUDIO_SHOW_NOTIFICATION, true);
    }

    public static void setAudioShowNotification(Context context, boolean enabled) {
        prefs(context).edit().putBoolean(KEY_AUDIO_SHOW_NOTIFICATION, enabled).apply();
    }
}
