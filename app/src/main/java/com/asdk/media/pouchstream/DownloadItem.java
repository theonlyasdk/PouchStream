package com.asdk.media.pouchstream;

import org.json.JSONException;
import org.json.JSONObject;

import java.util.UUID;

/**
 * Represents a single URL or magnet download task and its live transfer metrics.
 */
public class DownloadItem {

    public static final int STATUS_QUEUED = 0;
    public static final int STATUS_FETCHING_META = 1;
    public static final int STATUS_DOWNLOADING = 2;
    public static final int STATUS_PAUSED = 3;
    public static final int STATUS_EXPORTING = 4;
    public static final int STATUS_COMPLETED = 5;
    public static final int STATUS_FAILED = 6;
    public static final int STATUS_CANCELLED = 7;

    public final String id;
    public final String url;
    public final boolean isMagnet;
    public final long createdAtMs;
    public int threads;

    public String name;
    public int status;
    public long totalBytes;
    public long downloadedBytes;
    public long speedBytesPerSec;
    public int peers;
    public String errorMessage;

    public DownloadItem(String url, String customName, int threads) {
        this.id = UUID.randomUUID().toString();
        this.url = url;
        this.isMagnet = url != null && url.trim().toLowerCase().startsWith("magnet:");
        this.createdAtMs = System.currentTimeMillis();
        this.threads = Math.max(1, Math.min(8, threads));
        this.name = (customName != null && !customName.trim().isEmpty())
                ? customName.trim()
                : inferInitialName(url, this.isMagnet);
        this.status = STATUS_QUEUED;
    }

    private DownloadItem(String id, String url, boolean isMagnet, long createdAtMs) {
        this.id = id;
        this.url = url;
        this.isMagnet = isMagnet;
        this.createdAtMs = createdAtMs;
    }

    public int getProgressPercent() {
        if (totalBytes <= 0L) {
            return 0;
        }
        int pct = (int) ((downloadedBytes * 100L) / totalBytes);
        return Math.max(0, Math.min(100, pct));
    }

    public boolean isTerminal() {
        return status == STATUS_COMPLETED
                || status == STATUS_FAILED
                || status == STATUS_CANCELLED;
    }

    public boolean isActive() {
        return status == STATUS_QUEUED
                || status == STATUS_FETCHING_META
                || status == STATUS_DOWNLOADING
                || status == STATUS_EXPORTING;
    }

    public JSONObject toJson() {
        JSONObject obj = new JSONObject();
        try {
            obj.put("id", id);
            obj.put("url", url);
            obj.put("isMagnet", isMagnet);
            obj.put("createdAtMs", createdAtMs);
            obj.put("threads", threads);
            obj.put("name", name);
            obj.put("status", status);
            obj.put("totalBytes", totalBytes);
            obj.put("downloadedBytes", downloadedBytes);
            obj.put("errorMessage", errorMessage);
        } catch (JSONException ignored) {
        }
        return obj;
    }

    public static DownloadItem fromJson(JSONObject obj) {
        if (obj == null) {
            return null;
        }
        String id = obj.optString("id", "");
        String url = obj.optString("url", "");
        if (id.isEmpty() || url.isEmpty()) {
            return null;
        }
        boolean magnet = obj.optBoolean("isMagnet", false);
        long created = obj.optLong("createdAtMs", System.currentTimeMillis());
        DownloadItem item = new DownloadItem(id, url, magnet, created);
        item.threads = Math.max(1, Math.min(8, obj.optInt("threads", 4)));
        item.name = obj.optString("name", inferInitialName(url, magnet));
        int savedStatus = obj.optInt("status", STATUS_FAILED);
        // Interrupted active tasks become paused/failed on restart.
        if (savedStatus == STATUS_QUEUED || savedStatus == STATUS_FETCHING_META
                || savedStatus == STATUS_DOWNLOADING || savedStatus == STATUS_EXPORTING) {
            item.status = STATUS_PAUSED;
        } else {
            item.status = savedStatus;
        }
        item.totalBytes = obj.optLong("totalBytes", 0L);
        item.downloadedBytes = obj.optLong("downloadedBytes", 0L);
        item.errorMessage = obj.optString("errorMessage", null);
        return item;
    }

    private static String inferInitialName(String url, boolean isMagnet) {
        if (url == null || url.trim().isEmpty()) {
            return "download";
        }
        if (isMagnet) {
            int dnIdx = url.indexOf("dn=");
            if (dnIdx >= 0) {
                int end = url.indexOf('&', dnIdx);
                String raw = end > dnIdx ? url.substring(dnIdx + 3, end) : url.substring(dnIdx + 3);
                try {
                    String decoded = java.net.URLDecoder.decode(raw, "UTF-8").trim();
                    if (!decoded.isEmpty()) {
                        return decoded;
                    }
                } catch (Exception ignored) {
                }
            }
            return "Magnet Torrent";
        }
        String clean = url;
        int q = clean.indexOf('?');
        if (q > 0) {
            clean = clean.substring(0, q);
        }
        int slash = clean.lastIndexOf('/');
        if (slash >= 0 && slash < clean.length() - 1) {
            String segment = clean.substring(slash + 1).trim();
            if (!segment.isEmpty()) {
                return segment;
            }
        }
        return "download.bin";
    }
}
