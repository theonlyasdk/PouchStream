package com.asdk.media.pouchstream;

import android.content.Context;
import android.content.SharedPreferences;

/**
 * Stores default parallel connection and concurrency preferences for the downloader.
 */
final class DownloadPrefs {

    private static final String PREFS = "pouchstream_download_prefs";
    private static final String KEY_DEFAULT_THREADS = "default_http_threads";
    private static final String KEY_MAX_CONCURRENT = "max_concurrent_downloads";

    private DownloadPrefs() {
    }

    private static SharedPreferences prefs(Context context) {
        return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    static int getDefaultThreads(Context context) {
        int val = prefs(context).getInt(KEY_DEFAULT_THREADS, 4);
        return Math.max(1, Math.min(8, val));
    }

    static void setDefaultThreads(Context context, int threads) {
        int clamped = Math.max(1, Math.min(8, threads));
        prefs(context).edit().putInt(KEY_DEFAULT_THREADS, clamped).apply();
    }

    static int getMaxConcurrent(Context context) {
        int val = prefs(context).getInt(KEY_MAX_CONCURRENT, 3);
        return Math.max(1, Math.min(5, val));
    }

    static void setMaxConcurrent(Context context, int maxConcurrent) {
        int clamped = Math.max(1, Math.min(5, maxConcurrent));
        prefs(context).edit().putInt(KEY_MAX_CONCURRENT, clamped).apply();
    }
}
