package com.asdk.media.pouchstream;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/**
 * Persists download tasks and history in SharedPreferences.
 */
final class DownloadStore {

    private static final String PREFS = "pouchstream_downloads";
    private static final String KEY_ITEMS = "items";

    private DownloadStore() {
    }

    static synchronized List<DownloadItem> loadAll(Context context) {
        List<DownloadItem> out = new ArrayList<>();
        SharedPreferences prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        String raw = prefs.getString(KEY_ITEMS, "[]");
        try {
            JSONArray array = new JSONArray(raw);
            for (int i = 0; i < array.length(); i++) {
                JSONObject obj = array.optJSONObject(i);
                DownloadItem item = DownloadItem.fromJson(obj);
                if (item != null) {
                    out.add(item);
                }
            }
        } catch (Exception ignored) {
        }
        return out;
    }

    static synchronized void saveAll(Context context, List<DownloadItem> items) {
        JSONArray array = new JSONArray();
        if (items != null) {
            for (DownloadItem item : items) {
                array.put(item.toJson());
            }
        }
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit()
                .putString(KEY_ITEMS, array.toString())
                .apply();
    }
}
