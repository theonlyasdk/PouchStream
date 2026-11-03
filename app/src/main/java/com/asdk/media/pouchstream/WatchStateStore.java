package com.asdk.media.pouchstream;

import android.content.Context;
import android.content.SharedPreferences;
import android.text.TextUtils;

import org.json.JSONException;
import org.json.JSONObject;

/**
 * Shared watch state for the built-in media player.
 *
 * Single source of truth for playback progress, shared by the native player
 * AND by the web portal (through PouchServer's /api/watch-state endpoints).
 * Both clients use the same key: the file's path relative to the shared
 * folder root (e.g. "movies/sub/trailer.mp4").
 *
 * Merge rule (decided in the feature plan): FURTHEST POSITION WINS. Whoever
 * watched furthest into the file holds the resume point, which protects
 * against a stale device rewinding another device's position. Writes from any
 * thread go through one synchronized block against an atomically committed
 * JSON document.
 */
public class WatchStateStore {

    private static final String PREFS_NAME = "watch_state";
    private static final String KEY_DOCUMENT = "watch_state_json";

    public static final String SOURCE_PHONE = "phone";
    public static final String SOURCE_WEB = "web";

    // Watched once the user has seen this fraction of the duration (or is near the end).
    private static final double WATCHED_FRACTION = 0.95;
    private static final long WATCHED_TAIL_MS = 90_000;

    /**
     * Two positions for the same file count as a sync conflict once they are
     * this far apart. Shorter gaps are normal drift between the two players.
     */
    public static final long CONFLICT_THRESHOLD_MS = 30_000L;
    /** Ignore conflicts for barely-started files; there is nothing to pick. */
    private static final long CONFLICT_MIN_POSITION_MS = 5_000L;

    private WatchStateStore() {
    }

    /**
     * Android's org.json declares a checked JSONException on every write, so
     * all writes in this class go through this wrapper. Every value written
     * here is a Long/Boolean/String/JSONObject and every name is a non-null
     * constant, so the exception is unreachable in practice.
     */
    private static void put(JSONObject target, String name, Object value) {
        try {
            target.put(name, value);
        } catch (JSONException e) {
            throw new IllegalStateException("Unreachable JSON write failed", e);
        }
    }

    /** @return stored entry as {"path", position, duration, watched, lastPlayed, updatedAt, source} or null. */
    public static JSONObject getEntry(Context context, String path) {
        return loadDocument(context).optJSONObject(keyFor(path));
    }

    /** Convenience: stored resume position in ms, or 0 when none. */
    public static long getPosition(Context context, String path) {
        JSONObject entry = getEntry(context, path);
        return entry == null ? 0L : entry.optLong("position", 0L);
    }

    /** Convenience: true when stored watched flag is set. */
    public static boolean isWatched(Context context, String path) {
        JSONObject entry = getEntry(context, path);
        return entry != null && entry.optBoolean("watched", false);
    }

    /** Most recently played entry (any file) — used by the play-last FAB. @return null when none. */
    public static JSONObject getMostRecentEntry(Context context) {
        JSONObject document = loadDocument(context);
        JSONObject best = null;
        long bestAt = Long.MIN_VALUE;
        java.util.Iterator<String> it = document.keys();
        while (it.hasNext()) {
            String key = it.next();
            JSONObject entry = document.optJSONObject(key);
            if (entry == null) {
                continue;
            }
            long at = entry.optLong("lastPlayed", Long.MIN_VALUE);
            if (at > bestAt) {
                bestAt = at;
                best = entry;
            }
        }
        return best;
    }

    /**
     * Records playback progress with the furthest-position-wins rule.
     * Called by the native player and (via PouchServer) by the web portal.
     */
    public static synchronized JSONObject recordProgress(Context context, String path, long positionMs,
                                                         long durationMs, String source) {
        String key = keyFor(path);
        if (key == null) {
            return null;
        }
        if (positionMs < 0L) {
            positionMs = 0L;
        }
        if (durationMs < 0L) {
            durationMs = 0L;
        }

        JSONObject document = loadDocument(context);
        JSONObject existing = document.optJSONObject(key);
        if (existing != null) {
            long existingPosition = existing.optLong("position", 0L);
            if (positionMs <= existingPosition) {
                // Stale/furthest-already record: still refresh duration & recency, keep position.
                put(existing, "duration", durationMs > 0 ? durationMs : existing.optLong("duration", 0L));
                put(existing, "lastPlayed", System.currentTimeMillis());
                put(existing, "updatedAt", System.currentTimeMillis());
            } else {
                put(existing, "position", positionMs);
                if (durationMs > 0) {
                    put(existing, "duration", durationMs);
                }
                applyWatched(existing, positionMs, durationMs);
                put(existing, "lastPlayed", System.currentTimeMillis());
                put(existing, "updatedAt", System.currentTimeMillis());
                if (!TextUtils.isEmpty(source)) {
                    put(existing, "source", source);
                }
            }
            markSource(existing, source, positionMs, System.currentTimeMillis());
            put(document, key, existing);
            saveDocument(context, document);
            return existing;
        }

        JSONObject entry = new JSONObject();
        put(entry, "path", path);
        put(entry, "position", positionMs);
        put(entry, "duration", durationMs);
        put(entry, "watched", false);
        put(entry, "lastPlayed", System.currentTimeMillis());
        put(entry, "updatedAt", System.currentTimeMillis());
        applyWatched(entry, positionMs, durationMs);
        if (!TextUtils.isEmpty(source)) {
            put(entry, "source", source);
        }
        markSource(entry, source, positionMs, System.currentTimeMillis());
        put(document, key, entry);
        saveDocument(context, document);
        return entry;
    }

    /** Marks a file fully watched (used when playback runs to the end). */
    public static synchronized void recordCompleted(Context context, String path, long durationMs, String source) {
        String key = keyFor(path);
        if (key == null) {
            return;
        }
        JSONObject document = loadDocument(context);
        JSONObject entry = document.optJSONObject(key);
        if (entry == null) {
            entry = new JSONObject();
            put(entry, "path", path);
            put(entry, "position", 0L);
            put(entry, "duration", durationMs);
        }
        if (durationMs > 0) {
            put(entry, "duration", durationMs);
        }
        put(entry, "position", entry.optLong("duration", 0L));
        put(entry, "watched", true);
        put(entry, "lastPlayed", System.currentTimeMillis());
        put(entry, "updatedAt", System.currentTimeMillis());
        if (!TextUtils.isEmpty(source)) {
            put(entry, "source", source);
        }
        markSource(entry, source, entry.optLong("position", 0L), System.currentTimeMillis());
        put(document, key, entry);
        saveDocument(context, document);
    }

    /** Deletes the entry — called when the underlying file is deleted. */
    public static synchronized boolean deleteEntry(Context context, String path) {
        String key = keyFor(path);
        if (key == null) {
            return false;
        }
        JSONObject document = loadDocument(context);
        if (!document.has(key)) {
            return false;
        }
        document.remove(key);
        saveDocument(context, document);
        return true;
    }

    /**
     * Re-keys a record after its file was moved, so resume position and the
     * "continue last" FAB keep following the media.
     */
    public static synchronized boolean moveEntry(Context context, String fromPath, String toPath) {
        String fromKey = keyFor(fromPath);
        String toKey = keyFor(toPath);
        if (fromKey == null || toKey == null || fromKey.equals(toKey)) {
            return false;
        }
        JSONObject document = loadDocument(context);
        JSONObject entry = document.optJSONObject(fromKey);
        if (entry == null) {
            return false;
        }
        document.remove(fromKey);
        put(entry, "path", toPath.replace('\\', '/').trim());
        put(entry, "updatedAt", System.currentTimeMillis());
        put(document, toKey, entry);
        saveDocument(context, document);
        return true;
    }

    /** Wipes every saved position/watched mark (player settings → clear history). */
    public static synchronized void clearAll(Context context) {
        saveDocument(context, new JSONObject());
    }

    /** Full map keyed by relative path (index key excluded). */
    public static synchronized JSONObject getAllEntries(Context context) {
        JSONObject document = loadDocument(context);
        JSONObject out = new JSONObject();
        java.util.Iterator<String> it = document.keys();
        while (it.hasNext()) {
            String key = it.next();
            JSONObject entry = document.optJSONObject(key);
            if (entry != null) {
                put(out, key, entry);
            }
        }
        return out;
    }

    /**
     * Merges an incoming batch (portal sync writes, restore flows) using the
     * same furthest-position-wins rule. @return number of entries merged.
     */
    public static synchronized int mergeEntries(Context context, Iterable<JSONObject> incoming) {
        JSONObject document = loadDocument(context);
        int merged = 0;
        for (JSONObject incomingEntry : incoming) {
            String path = incomingEntry.optString("path");
            String key = keyFor(path);
            if (key == null) {
                continue;
            }
            String source = incomingEntry.optString("source");
            JSONObject existing = document.optJSONObject(key);
            if (existing == null) {
                JSONObject normalized = new JSONObject();
                put(normalized, "path", path);
                put(normalized, "position", Math.max(0L, incomingEntry.optLong("position", 0L)));
                put(normalized, "duration", incomingEntry.optLong("duration", 0L));
                put(normalized, "watched", incomingEntry.optBoolean("watched", false));
                put(normalized, "lastPlayed", incomingEntry.optLong("lastPlayed", System.currentTimeMillis()));
                put(normalized, "updatedAt", System.currentTimeMillis());
                if (!TextUtils.isEmpty(source)) {
                    put(normalized, "source", source);
                }
                markSource(normalized, source, normalized.optLong("position", 0L), System.currentTimeMillis());
                put(document, key, normalized);
            } else {
                long incomingPosition = Math.max(0L, incomingEntry.optLong("position", 0L));
                long position = Math.max(existing.optLong("position", 0L), incomingPosition);
                put(existing, "position", position);
                long incomingDuration = incomingEntry.optLong("duration", 0L);
                if (incomingDuration > 0) {
                    put(existing, "duration", incomingDuration);
                }
                put(existing, "watched",
                        existing.optBoolean("watched", false) || incomingEntry.optBoolean("watched", false) || isFarEnough(position, incomingDuration));
                put(existing, "lastPlayed", Math.max(existing.optLong("lastPlayed", 0L), incomingEntry.optLong("lastPlayed", 0L)));
                put(existing, "updatedAt", System.currentTimeMillis());
                markSource(existing, source, incomingPosition, System.currentTimeMillis());
                put(document, key, existing);
            }
            merged++;
        }
        if (merged > 0) {
            saveDocument(context, document);
        }
        return merged;
    }

    /** Full entry count (diagnostics). */
    public static synchronized int size(Context context) {
        return loadDocument(context).length();
    }

    /**
     * @return {path, phone, web, duration} when the phone and the portal hold
     * meaningfully different positions for this file, else null. Conflicts are
     * only reported while the file is still in progress and both sides were
     * written after the previous resolution.
     */
    public static JSONObject getConflict(Context context, String path) {
        return conflictOf(getEntry(context, path));
    }

    /**
     * Every unresolved conflict keyed by relative path. Served with the
     * watch-state document so the portal can prompt before it resumes.
     */
    public static synchronized JSONObject getConflicts(Context context) {
        JSONObject document = loadDocument(context);
        JSONObject out = new JSONObject();
        java.util.Iterator<String> it = document.keys();
        while (it.hasNext()) {
            String key = it.next();
            JSONObject conflict = conflictOf(document.optJSONObject(key));
            if (conflict != null) {
                put(out, key, conflict);
            }
        }
        return out;
    }

    /**
     * Applies the user's choice from the sync-conflict dialog: both source
     * positions collapse onto the chosen one, so the prompt disappears and
     * furthest-position-wins no longer drags the position back.
     * @return the resolved entry, or null when the file has no entry.
     */
    public static synchronized JSONObject resolveConflict(Context context, String path, String source) {
        String key = keyFor(path);
        if (key == null) {
            return null;
        }
        JSONObject document = loadDocument(context);
        JSONObject entry = document.optJSONObject(key);
        if (entry == null) {
            return null;
        }
        long chosen = SOURCE_PHONE.equals(source)
                ? entry.optLong("phonePosition", 0L)
                : entry.optLong("webPosition", 0L);
        if (chosen <= 0L) {
            return entry;
        }
        long now = System.currentTimeMillis();
        put(entry, "position", chosen);
        put(entry, "phonePosition", chosen);
        put(entry, "webPosition", chosen);
        put(entry, "phoneAt", now);
        put(entry, "webAt", now);
        put(entry, "resolvedAt", now);
        applyWatched(entry, chosen, entry.optLong("duration", 0L));
        put(entry, "source", SOURCE_PHONE.equals(source) ? SOURCE_PHONE : SOURCE_WEB);
        put(entry, "lastPlayed", now);
        put(entry, "updatedAt", now);
        put(document, key, entry);
        saveDocument(context, document);
        return entry;
    }

    private static void markSource(JSONObject entry, String source, long positionMs, long now) {
        if (SOURCE_PHONE.equals(source)) {
            put(entry, "phonePosition", Math.max(0L, positionMs));
            put(entry, "phoneAt", now);
        } else if (SOURCE_WEB.equals(source)) {
            put(entry, "webPosition", Math.max(0L, positionMs));
            put(entry, "webAt", now);
        }
    }

    private static JSONObject conflictOf(JSONObject entry) {
        if (entry == null || entry.optBoolean("watched", false)) {
            return null;
        }
        long phone = entry.optLong("phonePosition", 0L);
        long web = entry.optLong("webPosition", 0L);
        if (phone < CONFLICT_MIN_POSITION_MS || web < CONFLICT_MIN_POSITION_MS) {
            return null;
        }
        long resolvedAt = entry.optLong("resolvedAt", 0L);
        if (entry.optLong("phoneAt", 0L) <= resolvedAt) {
            return null;
        }
        if (entry.optLong("webAt", 0L) <= resolvedAt) {
            return null;
        }
        if (Math.abs(phone - web) <= CONFLICT_THRESHOLD_MS) {
            return null;
        }
        long duration = entry.optLong("duration", 0L);
        if (duration > 0 && (isFarEnough(phone, duration) || isFarEnough(web, duration))) {
            return null;
        }
        JSONObject conflict = new JSONObject();
        put(conflict, "path", entry.optString("path"));
        put(conflict, "phone", phone);
        put(conflict, "web", web);
        put(conflict, "duration", duration);
        return conflict;
    }

    private static String keyFor(String path) {
        if (TextUtils.isEmpty(path)) {
            return null;
        }
        String key = path.replace('\\', '/').trim();
        while (key.startsWith("/")) {
            key = key.substring(1);
        }
        if (key.isEmpty()) {
            return null;
        }
        return key;
    }

    private static void applyWatched(JSONObject entry, long positionMs, long durationMs) {
        put(entry, "watched", isFarEnough(positionMs, durationMs) || entry.optBoolean("watched", false));
    }

    private static boolean isFarEnough(long positionMs, long durationMs) {
        if (durationMs <= 0) {
            return false;
        }
        return positionMs >= durationMs * WATCHED_FRACTION || positionMs >= durationMs - WATCHED_TAIL_MS;
    }

    /** Document shape: {"<relative path>": {path, position, duration, watched, lastPlayed, updatedAt, source}, ...} */
    private static JSONObject loadDocument(Context context) {
        try {
            SharedPreferences prefs = prefs(context);
            String json = prefs.getString(KEY_DOCUMENT, null);
            if (json != null && !json.trim().isEmpty()) {
                return new JSONObject(json);
            }
            return new JSONObject();
        } catch (Exception e) {
            AppLogger.log("WatchStateStore", "Corrupt watch-state document, starting fresh", e);
            return new JSONObject();
        }
    }

    private static void saveDocument(Context context, JSONObject document) {
        prefs(context).edit().putString(KEY_DOCUMENT, document.toString()).commit();
    }

    private static SharedPreferences prefs(Context context) {
        return context.getApplicationContext().getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
    }
}
