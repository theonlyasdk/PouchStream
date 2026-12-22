package com.asdk.media.pouchstream;

import android.content.ContentResolver;
import android.content.Context;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.media.MediaMetadataRetriever;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.provider.DocumentsContract;
import android.util.LruCache;
import android.webkit.MimeTypeMap;

import androidx.documentfile.provider.DocumentFile;

import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Data layer for the built-in media player.
 *
 * Reads media out of the shared SAF folder already picked in the main screen
 * (same {@link ServerService#KEY_FOLDER_URI} preference the server serves) —
 * no extra permissions, no MediaStore scan. Folder navigation is tree descent;
 * "browse" mode walks the whole tree once and caches the flat list.
 *
 * Thumbnails + duration/resolution probes are cached on disk
 * ({@code cacheDir/media_thumbs}, keyed by path + lastModified + size) so
 * rescans do not re-open every file; only the newest video frame is decoded.
 */
public class MediaPlayerRepository {

    private static final String MEDIA_THUMB_DIR = "media_thumbs";
    private static final long MAX_DISK_CACHE_BYTES = 40L * 1024 * 1024;
    private static final int THUMB_CAP_PX = 480;

    // MIME maps miss a few common containers; fall back to extensions.
    private static final String[] VIDEO_EXTS = {
            "mp4", "m4v", "mkv", "webm", "avi", "mov", "mpg", "mpeg", "ts",
            "3gp", "3g2", "wmv", "flv", "m2ts", "vob", "ogv", "divx"
    };
    private static final String[] AUDIO_EXTS = {
            "mp3", "flac", "wav", "ogg", "oga", "opus", "m4a", "aac", "wma",
            "mka", "amr", "mid", "midi", "aiff", "ape"
    };

    /** Callback executed on the main thread. */
    public interface MediaCallback<T> {
        void onReady(T result);
    }

    /** One row of the library list. Folders are entries too. */
    public static class MediaEntry {
        public String name;
        public String relativePath;
        public DocumentFile document;
        public boolean isFolder;
        public boolean isVideo;
        public boolean isAudio;
        public long durationMs;
        public int videoWidth;
        public int videoHeight;
        public long size;
        public long lastModified;

        /** Display title: embedded metadata title once probed, else cleaned file name. */
        public String displayTitle;
    }

    public static class FolderListing {
        public final List<MediaEntry> folders = new ArrayList<>();
        public final List<MediaEntry> files = new ArrayList<>();
        public boolean failed;
    }

    /** Result of the per-row thumbnail/metadata probe. */
    public static class ProbeResult {
        public Bitmap thumb;   // null for audio files or when every frame fails
        public long durationMs;
        public int videoWidth;
        public int videoHeight;
        public String title;   // embedded metadata title, "" when absent
    }

    /**
     * Technical metadata read from the container when the details sheet opens:
     * codecs, bitrates, frame rate, audio layout, HDR flag and track counts.
     */
    public static class TechDetails {
        public long durationMs;
        public int width;
        public int height;
        public String videoMime;
        public String audioMime;
        public String language;
        public float frameRate;
        public int videoBitrate;
        public int audioBitrate;
        public int sampleRate;
        public int channels;
        public int subtitleTracks;
        public boolean hdr;
        public boolean dolbyVision;
    }

    /**
     * Cross-instance in-memory cache of probes: rows show their thumbnail and
     * duration instantly when the library is reopened or the adapter is rebuilt
     * instead of decoding the disk cache again (and shimmering until it lands).
     */
    private static final LruCache<String, ProbeResult> MEMORY_CACHE =
            new LruCache<String, ProbeResult>(12 * 1024 * 1024) {
                @Override
                protected int sizeOf(String key, ProbeResult value) {
                    int bytes = value.thumb == null ? 0 : value.thumb.getAllocationByteCount();
                    return Math.max(2048, bytes + 2048);
                }
            };

    private final Context context;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService io = Executors.newSingleThreadExecutor();
    private final ExecutorService thumbs = Executors.newFixedThreadPool(3);

    private Uri rootUri;
    private DocumentFile root;
    private boolean valid;

    private List<MediaEntry> cachedFlatVideos;
    private List<MediaEntry> cachedFlatAudio;
    /** Session-lifetime folder listings; cleared on root change or any mutation. */
    private final Map<String, FolderListing> cachedFolders = new HashMap<>();
    /** Recursive folder list used by the copy/move destination picker. */
    private List<MediaEntry> cachedAllFolders;

    public MediaPlayerRepository(Context context) {
        this.context = context.getApplicationContext();
        reloadRoot();
    }

    /** Re-reads the picked-folder preference so resume picks up folder changes. @return true when the root changed. */
    public boolean reloadRoot() {
        SharedPreferences prefs = this.context.getSharedPreferences(ServerService.PREFS_NAME, Context.MODE_PRIVATE);
        String uri = prefs.getString(ServerService.KEY_FOLDER_URI, null);
        Uri newUri = uri == null ? null : Uri.parse(uri);
        if (newUri == null && rootUri == null) {
            return false;
        }
        if (newUri != null && newUri.equals(rootUri)) {
            return false;
        }

        rootUri = newUri;
        root = rootUri == null ? null : DocumentFile.fromTreeUri(this.context, rootUri);
        valid = root != null && root.exists();
        cachedFlatVideos = null;
        cachedFlatAudio = null;
        cachedFolders.clear();
        cachedAllFolders = null;
        return true;
    }

    public boolean isValid() {
        return valid;
    }

    public DocumentFile getRoot() {
        return root;
    }

    public Uri getRootUri() {
        return rootUri;
    }

    /** Lets the library run a long copy/move on the repository IO thread. */
    public void runOnIo(Runnable task) {
        io.execute(task);
    }

    /** Case-sensitive descent from the shared root (mirrors StorageHelper.findByRelativePath rules). @return null when missing. */
    public DocumentFile resolve(String relativePath) {
        if (!valid || root == null) {
            return null;
        }
        if (relativePath == null) {
            return root;
        }
        String clean = relativePath.replace('\\', '/').trim();
        while (clean.length() > 0 && clean.endsWith("/")) {
            clean = clean.substring(0, clean.length() - 1);
        }
        while (clean.startsWith("/")) {
            clean = clean.substring(1);
        }
        if (clean.isEmpty() || clean.equals(".")) {
            return root;
        }

        DocumentFile current = root;
        for (String segment : clean.split("/")) {
            if (segment.isEmpty() || segment.equals(".")) {
                continue;
            }
            if (segment.equals("..")) {
                return null; // never escape the shared folder
            }
            DocumentFile next = current.findFile(segment);
            if (next == null) {
                return null;
            }
            current = next;
        }
        return current;
    }

    /** Async list of subfolders + media files of {@code folderPath}. Runs on the IO executor. */
    public void listFolder(String folderPath, boolean wantVideo, boolean wantAudio, MediaCallback<FolderListing> callback) {
        final String pathKey = folderPath == null ? "" : folderPath;
        final String cacheKey = pathKey + "|" + wantVideo + "|" + wantAudio;
        FolderListing cached = cachedFolders.get(cacheKey);
        if (cached != null) {
            main.post(() -> callback.onReady(copyListing(cached)));
            return;
        }
        io.execute(() -> {
            FolderListing listing = new FolderListing();
            try {
                DocumentFile dir = resolve(pathKey);
                if (dir == null || !dir.exists()) {
                    listing.failed = !isValid();
                } else {
                    for (MediaEntry entry : listChildrenFast(dir, pathKey)) {
                        if (entry.isFolder) {
                            listing.folders.add(entry);
                        } else if ((entry.isVideo && wantVideo) || (entry.isAudio && wantAudio)) {
                            listing.files.add(entry);
                        }
                    }
                }
                if (!listing.failed) {
                    cachedFolders.put(cacheKey, copyListing(listing));
                }
            } catch (Exception e) {
                AppLogger.log("MediaPlayerRepository", "listFolder failed for " + pathKey, e);
                listing.failed = true;
            }
            FolderListing result = listing;
            main.post(() -> callback.onReady(result));
        });
    }

    private static FolderListing copyListing(FolderListing source) {
        FolderListing copy = new FolderListing();
        copy.folders.addAll(source.folders);
        copy.files.addAll(source.files);
        copy.failed = source.failed;
        return copy;
    }

    /** Async walk of the whole shared tree for {@code wantVideo}/{@code wantAudio} files (browse + search). */
    public void collectFlat(boolean wantVideo, boolean wantAudio, boolean forceRefresh, MediaCallback<List<MediaEntry>> callback) {
        List<MediaEntry> cached = wantVideo && !wantAudio ? cachedFlatVideos
                : (!wantVideo && wantAudio ? cachedFlatAudio : null);
        if (cached != null && !forceRefresh) {
            main.post(() -> callback.onReady(new ArrayList<>(cached)));
            return;
        }
        io.execute(() -> {
            List<MediaEntry> out = new ArrayList<>();
            try {
                if (valid && root != null) {
                    walk(root, "", wantVideo, wantAudio, out);
                }
                sortEntries(out);
            } catch (Exception e) {
                AppLogger.log("MediaPlayerRepository", "collectFlat failed", e);
            }
            if (wantVideo && !wantAudio) {
                cachedFlatVideos = out;
            }
            if (!wantVideo && wantAudio) {
                cachedFlatAudio = out;
            }
            main.post(() -> callback.onReady(out));
        });
    }

    /** Recursive folder list for the copy/move destination picker. */
    public void listAllFolders(MediaCallback<List<MediaEntry>> callback) {
        if (cachedAllFolders != null) {
            List<MediaEntry> copy = new ArrayList<>(cachedAllFolders);
            main.post(() -> callback.onReady(copy));
            return;
        }
        io.execute(() -> {
            List<MediaEntry> out = new ArrayList<>();
            try {
                if (valid && root != null) {
                    collectFolders(root, "", out);
                }
            } catch (Exception e) {
                AppLogger.log("MediaPlayerRepository", "listAllFolders failed", e);
            }
            Collections.sort(out, (a, b) ->
                    CASE_INSENSITIVE.compare(a.relativePath, b.relativePath));
            cachedAllFolders = out;
            List<MediaEntry> result = new ArrayList<>(out);
            main.post(() -> callback.onReady(result));
        });
    }

    private void collectFolders(DocumentFile dir, String prefix, List<MediaEntry> out) {
        for (DocumentFile child : dir.listFiles()) {
            String name = child.getName();
            if (name == null || !child.isDirectory()) {
                continue;
            }
            if (!showHiddenFiles() && name.startsWith(".")) {
                continue;
            }
            String relPath = joinPath(prefix, name);
            MediaEntry entry = toEntry(child, relPath);
            if (entry == null) {
                continue;
            }
            out.add(entry);
            collectFolders(child, relPath, out);
        }
    }

    /** Clears the session discovery caches (folder listings + flat walks). */
    public void clearDiscoveryCache() {
        cachedFlatVideos = null;
        cachedFlatAudio = null;
        cachedFolders.clear();
        cachedAllFolders = null;
    }

    /** @deprecated use {@link #clearDiscoveryCache()} so folder listings clear too. */
    @Deprecated
    public void clearFlatCache() {
        clearDiscoveryCache();
    }

    /** Callback executed on the main thread after a delete attempt. */
    public interface DeleteCallback {
        void onDelete(boolean ok);
    }

    /**
     * Deletes a media file through SAF on the IO executor. The caller pairs
     * this with {@link WatchStateStore#deleteEntry} to keep watch state in
     * sync with the folder.
     */
    public void deleteEntry(MediaEntry entry, DeleteCallback callback) {
        io.execute(() -> {
            boolean ok = false;
            try {
                ok = entry.document != null && entry.document.delete();
            } catch (Exception e) {
                AppLogger.log("MediaPlayerRepository", "delete failed for " + entry.relativePath, e);
            }
            final boolean result = ok;
            main.post(() -> callback.onDelete(result));
        });
    }

    /**
     * Finds sibling subtitle files (.srt/.ass/.vtt/.sbv) that share the media
     * file's base name, in the same folder. Callback on the main thread with
     * an (possibly empty) list.
     */
    public void findSubtitleSiblings(String mediaRelativePath, MediaCallback<List<DocumentFile>> callback) {
        io.execute(() -> {
            List<DocumentFile> subs = new ArrayList<>();
            try {
                String clean = mediaRelativePath == null
                        ? "" : mediaRelativePath.replace('\\', '/').trim();
                int slash = clean.lastIndexOf('/');
                String parentPath = slash > 0 ? clean.substring(0, slash) : "";
                String fileName = clean.substring(slash + 1);
                String base = baseNameOf(fileName).toLowerCase(Locale.US);

                DocumentFile parent = resolve(parentPath);
                if (base.isEmpty()) {
                    // nameless file — no sensible sibling prefix
                } else if (parent != null && parent.exists()) {
                    for (DocumentFile child : parent.listFiles()) {
                        String childName = child.getName();
                        if (childName == null || child.isDirectory()) {
                            continue;
                        }
                        if (!showHiddenFiles() && childName.startsWith(".")) {
                            continue;
                        }
                        String lower = childName.toLowerCase(Locale.US);
                        if (!SUBTITLE_EXTS.contains(extensionOf(lower))) {
                            continue;
                        }
                        if (!lower.startsWith(base)) {
                            continue;
                        }
                        // "movie" must not match "movie2.srt"
                        if (lower.length() > base.length()) {
                            char next = lower.charAt(base.length());
                            if (next != '.' && next != ' ' && next != '-' && next != '_') {
                                continue;
                            }
                        }
                        subs.add(child);
                    }
                }
            } catch (Exception e) {
                AppLogger.log("MediaPlayerRepository", "subtitle scan failed for " + mediaRelativePath, e);
            }
            final List<DocumentFile> result = subs;
            main.post(() -> callback.onReady(result));
        });
    }

    private static String baseNameOf(String name) {
        int dot = name.lastIndexOf('.');
        return dot > 0 ? name.substring(0, dot) : name;
    }

    private static final java.util.HashSet<String> SUBTITLE_EXTS = new java.util.HashSet<>(
            java.util.Arrays.asList("srt", "ass", "ssa", "vtt", "sbv"));

    private void walk(DocumentFile dir, String prefix, boolean wantVideo, boolean wantAudio, List<MediaEntry> out) {
        for (MediaEntry entry : listChildrenFast(dir, prefix)) {
            if (entry.isFolder) {
                if (entry.document != null) {
                    walk(entry.document, entry.relativePath, wantVideo, wantAudio, out);
                }
            } else if ((entry.isVideo && wantVideo) || (entry.isAudio && wantAudio)) {
                out.add(entry);
            }
        }
    }

    /**
     * Queries all children of a SAF directory in a single ContentProvider IPC
     * instead of calling DocumentFile.listFiles() + per-child getName/isDirectory/getType.
     */
    private List<MediaEntry> listChildrenFast(DocumentFile dir, String prefix) {
        List<MediaEntry> result = new ArrayList<>();
        if (dir == null) {
            return result;
        }
        boolean includeHidden = showHiddenFiles();
        if (rootUri != null && DocumentsContract.isTreeUri(rootUri)) {
            String docId = DocumentsContract.getDocumentId(dir.getUri());
            Uri childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(rootUri, docId);
            String[] projection = {
                    DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                    DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                    DocumentsContract.Document.COLUMN_MIME_TYPE,
                    DocumentsContract.Document.COLUMN_LAST_MODIFIED,
                    DocumentsContract.Document.COLUMN_SIZE
            };
            ContentResolver resolver = context.getContentResolver();
            try (Cursor cursor = resolver.query(childrenUri, projection, null, null, null)) {
                if (cursor != null) {
                    int idCol = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DOCUMENT_ID);
                    int nameCol = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DISPLAY_NAME);
                    int mimeCol = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_MIME_TYPE);
                    int modCol = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_LAST_MODIFIED);
                    int sizeCol = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_SIZE);
                    while (cursor.moveToNext()) {
                        String childId = idCol >= 0 ? cursor.getString(idCol) : null;
                        String name = nameCol >= 0 ? cursor.getString(nameCol) : null;
                        if (childId == null || name == null || (!includeHidden && name.startsWith("."))) {
                            continue;
                        }
                        String mime = mimeCol >= 0 ? cursor.getString(mimeCol) : null;
                        MediaEntry entry = new MediaEntry();
                        entry.name = name;
                        entry.relativePath = joinPath(prefix, name);
                        entry.isFolder = DocumentsContract.Document.MIME_TYPE_DIR.equals(mime);
                        entry.lastModified = modCol >= 0 && !cursor.isNull(modCol) ? cursor.getLong(modCol) : 0L;
                        entry.size = sizeCol >= 0 && !cursor.isNull(sizeCol) ? cursor.getLong(sizeCol) : 0L;
                        Uri childUri = DocumentsContract.buildDocumentUriUsingTree(rootUri, childId);
                        entry.document = DocumentFile.fromTreeUri(context, childUri);
                        if (!entry.isFolder) {
                            entry.isVideo = isVideo(name, mime);
                            entry.isAudio = isAudio(name, mime);
                        }
                        result.add(entry);
                    }
                    return result;
                }
            } catch (Exception e) {
                AppLogger.log("MediaPlayerRepository", "Fast SAF query failed for " + prefix, e);
            }
        }
        for (DocumentFile child : dir.listFiles()) {
            String name = child.getName();
            if (name == null || (!includeHidden && name.startsWith("."))) {
                continue;
            }
            MediaEntry entry = toEntry(child, joinPath(prefix, name));
            if (entry != null) {
                result.add(entry);
            }
        }
        return result;
    }

    /** Dotfiles are hidden unless Media settings opts into them (applies next session). */
    private boolean showHiddenFiles() {
        return MediaLibraryPrefs.isShowHidden(context);
    }

    private MediaEntry toEntry(DocumentFile document, String relativePath) {
        if (document == null || relativePath == null) {
            return null;
        }
        try {
            String name = document.getName();
            if (name == null) {
                return null;
            }
            MediaEntry entry = new MediaEntry();
            entry.name = name;
            entry.relativePath = relativePath;
            entry.document = document;
            entry.isFolder = document.isDirectory();
            if (!entry.isFolder) {
                String mime = document.getType();
                entry.isVideo = isVideo(name, mime);
                entry.isAudio = isAudio(name, mime);
            }
            return entry;
        } catch (Exception e) {
            AppLogger.log("MediaPlayerRepository", "toEntry failed for " + relativePath, e);
            return null;
        }
    }

    private static String joinPath(String prefix, String name) {
        if (name == null) {
            return prefix;
        }
        if (prefix == null || prefix.isEmpty()) {
            return name;
        }
        return prefix + "/" + name;
    }

    private static void sortFolders(List<MediaEntry> list) {
        Collections.sort(list, (a, b) -> CASE_INSENSITIVE.compare(a.name, b.name));
    }

    private static void sortEntries(List<MediaEntry> list) {
        // Browse order for “next up” prompts: alphabetical, folders-heavy not needed here.
        Collections.sort(list, (a, b) -> CASE_INSENSITIVE.compare(a.name, b.name));
    }

    private static final Comparator<String> CASE_INSENSITIVE = String.CASE_INSENSITIVE_ORDER;

    private static boolean isVideo(String name, String mime) {
        if (mime != null && mime.startsWith("video/")) {
            return true;
        }
        String ext = extensionOf(name);
        if (ext == null) {
            return false;
        }
        for (String candidate : VIDEO_EXTS) {
            if (candidate.equals(ext)) {
                return true;
            }
        }
        String mapped = MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext);
        return mapped != null && mapped.startsWith("video/");
    }

    private static boolean isAudio(String name, String mime) {
        if (mime != null && mime.startsWith("audio/")) {
            return true;
        }
        String ext = extensionOf(name);
        if (ext == null) {
            return false;
        }
        for (String candidate : AUDIO_EXTS) {
            if (candidate.equals(ext)) {
                return true;
            }
        }
        String mapped = MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext);
        return mapped != null && mapped.startsWith("audio/");
    }

    private static String extensionOf(String name) {
        int dot = name.lastIndexOf('.');
        if (dot < 0 || dot == name.length() - 1) {
            return null;
        }
        return name.substring(dot + 1).toLowerCase(Locale.US);
    }

    // ------------------------------------------------------------------ thumbs

    /** Async thumbnail + duration/resolution probe, memory- and disk-cached. Callback on the main thread (thumb may be null). */
    public void requestProbe(MediaEntry entry, int maxWidth, MediaCallback<ProbeResult> callback) {
        final int maxWidthFinal = maxWidth <= 0 ? THUMB_CAP_PX : maxWidth;
        final String key = probeKey(entry, maxWidthFinal);
        ProbeResult memoryHit = MEMORY_CACHE.get(key);
        if (memoryHit != null) {
            main.post(() -> callback.onReady(memoryHit));
            return;
        }
        thumbs.execute(() -> {
            ProbeResult result = new ProbeResult();
            File[] files = probeFiles(entry, maxWidthFinal);
            if (files != null && files[0].isFile() && files[1].isFile()) {
                JSONObject cached = probeJson(files[1]);
                result.thumb = BitmapFactory.decodeFile(files[0].getAbsolutePath());
                result.durationMs = cached.optLong("duration", 0L);
                result.videoWidth = cached.optInt("width", 0);
                result.videoHeight = cached.optInt("height", 0);
                result.title = cached.optString("title", "");
            } else {
                try {
                    MediaMetadataRetriever retriever = new MediaMetadataRetriever();
                    try {
                        retriever.setDataSource(this.context, entry.document.getUri());
                        result.title = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE);
                        result.durationMs = parseOrZero(retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION));
                        if (entry.isVideo) {
                            String w = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH);
                            String h = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT);
                            result.videoWidth = parseOrZero(w);
                            result.videoHeight = parseOrZero(h);
                            result.thumb = pickFrame(retriever, result.durationMs, maxWidthFinal);
                        }
                    } finally {
                        retriever.release();
                    }
                    if (files != null) {
                        writeCache(result, files);
                    }
                } catch (Exception e) {
                    AppLogger.log("MediaPlayerRepository", "probe failed for " + entry.relativePath, e);
                }
            }
            if (result.thumb != null || result.durationMs > 0 || result.videoWidth > 0) {
                MEMORY_CACHE.put(key, result);
            }
            final ProbeResult finalResult = result;
            main.post(() -> callback.onReady(finalResult));
        });
    }

    /**
     * Technical metadata for the details sheet: container tracks, codecs, bit
     * rates, frame rate, audio layout and subtitle count. Runs off the main
     * thread; callback fires on the main thread (never null, may be empty).
     */
    public void requestTechDetails(MediaEntry entry, MediaCallback<TechDetails> callback) {
        if (entry == null || entry.document == null) {
            main.post(() -> callback.onReady(new TechDetails()));
            return;
        }
        thumbs.execute(() -> {
            TechDetails details = new TechDetails();
            MediaExtractor extractor = new MediaExtractor();
            try {
                extractor.setDataSource(this.context, entry.document.getUri(), null);
                boolean haveVideo = false;
                boolean haveAudio = false;
                int tracks = extractor.getTrackCount();
                for (int i = 0; i < tracks; i++) {
                    MediaFormat format = extractor.getTrackFormat(i);
                    String mime = format.containsKey(MediaFormat.KEY_MIME)
                            ? format.getString(MediaFormat.KEY_MIME) : null;
                    if (mime == null) {
                        continue;
                    }
                    if (!haveVideo && mime.startsWith("video/")) {
                        haveVideo = true;
                        details.videoMime = mime;
                        details.dolbyVision = mime.contains("dolby-vision");
                        if (format.containsKey(MediaFormat.KEY_WIDTH)) {
                            details.width = format.getInteger(MediaFormat.KEY_WIDTH);
                        }
                        if (format.containsKey(MediaFormat.KEY_HEIGHT)) {
                            details.height = format.getInteger(MediaFormat.KEY_HEIGHT);
                        }
                        if (format.containsKey(MediaFormat.KEY_BIT_RATE)) {
                            details.videoBitrate = format.getInteger(MediaFormat.KEY_BIT_RATE);
                        }
                        details.frameRate = readFrameRate(format);
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N
                                && format.containsKey(MediaFormat.KEY_COLOR_TRANSFER)) {
                            int transfer = format.getInteger(MediaFormat.KEY_COLOR_TRANSFER);
                            details.hdr = transfer == MediaFormat.COLOR_TRANSFER_ST2084
                                    || transfer == MediaFormat.COLOR_TRANSFER_HLG;
                        }
                    } else if (!haveAudio && mime.startsWith("audio/")) {
                        haveAudio = true;
                        details.audioMime = mime;
                        if (format.containsKey(MediaFormat.KEY_SAMPLE_RATE)) {
                            details.sampleRate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE);
                        }
                        if (format.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
                            details.channels = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT);
                        }
                        if (format.containsKey(MediaFormat.KEY_BIT_RATE)) {
                            details.audioBitrate = format.getInteger(MediaFormat.KEY_BIT_RATE);
                        }
                        String lang = format.containsKey(MediaFormat.KEY_LANGUAGE)
                                ? format.getString(MediaFormat.KEY_LANGUAGE) : null;
                        if (lang != null && !lang.isEmpty() && !"und".equals(lang)) {
                            details.language = lang;
                        }
                    } else if (mime.startsWith("text/") || mime.contains("subrip")
                            || mime.contains("ssa") || mime.contains("vtt")
                            || mime.contains("ttml") || mime.contains("cea")
                            || mime.contains("pgs") || mime.contains("dvd")) {
                        details.subtitleTracks++;
                    }
                }
            } catch (Exception e) {
                AppLogger.log("MediaPlayerRepository", "tech probe failed for " + entry.relativePath, e);
            } finally {
                extractor.release();
            }

            MediaMetadataRetriever retriever = new MediaMetadataRetriever();
            try {
                retriever.setDataSource(this.context, entry.document.getUri());
                details.durationMs = parseOrZero(retriever.extractMetadata(
                        MediaMetadataRetriever.METADATA_KEY_DURATION));
                if (details.width <= 0) {
                    details.width = parseOrZero(retriever.extractMetadata(
                            MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH));
                }
                if (details.height <= 0) {
                    details.height = parseOrZero(retriever.extractMetadata(
                            MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT));
                }
            } catch (Exception e) {
                AppLogger.log("MediaPlayerRepository", "tech duration failed for " + entry.relativePath, e);
            } finally {
                try {
                    retriever.release();
                } catch (Exception ignored) {
                    // release is best-effort on newer platforms
                }
            }

            final TechDetails result = details;
            main.post(() -> callback.onReady(result));
        });
    }

    /** Frame rate from a track format, tolerating integer-typed values. */
    private static float readFrameRate(MediaFormat format) {
        if (!format.containsKey(MediaFormat.KEY_FRAME_RATE)) {
            return 0f;
        }
        try {
            return format.getFloat(MediaFormat.KEY_FRAME_RATE);
        } catch (Exception ignored) {
            try {
                return format.getInteger(MediaFormat.KEY_FRAME_RATE);
            } catch (Exception ignoredToo) {
                return 0f;
            }
        }
    }

    /**
     * Representative frame: ~30% of the runtime first (clears censor cards /
     * lead-in black), then 20% / 45% / 60% when a candidate is nearly black.
     * Falls back to the t=0 keyframe only if every offset fails; returns null
     * when nothing decodes (row keeps its flat placeholder).
     */
    static Bitmap pickFrame(MediaMetadataRetriever retriever, long durationMs, int maxWidth) {
        Bitmap chosen = null;
        long durationUs = durationMs * 1000L;
        if (durationUs > 0L) {
            float[] offsets = {0.30f, 0.20f, 0.45f, 0.60f};
            for (float offset : offsets) {
                Bitmap frame = null;
                try {
                    frame = retriever.getFrameAtTime(
                            (long) (durationUs * offset), MediaMetadataRetriever.OPTION_CLOSEST_SYNC);
                } catch (Exception ignored) {
                    // decode hiccup -> treat like a missed frame, try next offset
                }
                if (frame == null) {
                    continue;
                }
                if (!isMostlyBlack(frame)) {
                    chosen = frame;
                    break;
                }
                frame.recycle();
            }
        }
        if (chosen == null) {
            try {
                chosen = retriever.getFrameAtTime(0, MediaMetadataRetriever.OPTION_CLOSEST_SYNC);
            } catch (Exception ignored) {
                // fall through with no thumbnail
            }
            if (chosen != null && isMostlyBlack(chosen)) {
                chosen.recycle();
                chosen = null;
            }
        }
        if (chosen == null) {
            return null;
        }
        Bitmap out = downscale(chosen, maxWidth);
        if (out != chosen) {
            chosen.recycle();
        }
        return out;
    }

    /** Average-luminance "almost entirely black" check for candidate frames. */
    private static boolean isMostlyBlack(Bitmap bitmap) {
        if (bitmap == null) {
            return true;
        }
        int width = bitmap.getWidth();
        int height = bitmap.getHeight();
        if (width <= 0 || height <= 0) {
            return true;
        }
        Bitmap sample = width <= 32 ? bitmap
                : Bitmap.createScaledBitmap(bitmap, 32, Math.max(1, Math.round(height * 32f / width)), true);
        try {
            int w = sample.getWidth();
            int h = sample.getHeight();
            int[] pixels = new int[w * h];
            sample.getPixels(pixels, 0, w, 0, 0, w, h);
            if (pixels.length == 0) {
                return true;
            }
            long total = 0L;
            for (int pixel : pixels) {
                int red = (pixel >> 16) & 0xFF;
                int green = (pixel >> 8) & 0xFF;
                int blue = pixel & 0xFF;
                total += (red * 299 + green * 587 + blue * 114) / 1000;
            }
            return (total / pixels.length) < 12;
        } finally {
            if (sample != bitmap) {
                sample.recycle();
            }
        }
    }

    private File[] probeFiles(MediaEntry entry, int maxWidth) {
        try {
            File dir = new File(this.context.getCacheDir(), MEDIA_THUMB_DIR);
            //noinspection ResultOfMethodCallIgnored
            dir.mkdirs();
            // v2: frame-selection scheme changed (30%-offset probe) so old
            // first-frame-black caches are ignored instead of re-served.
            String hash = probeKey(entry, maxWidth);
            File image = new File(dir, hash + ".jpg");
            File meta = new File(dir, hash + ".json");
            return new File[]{image, meta};
        } catch (Exception e) {
            return null;
        }
    }

    /** Stable identity for a probe: same key for the disk and memory caches. */
    private String probeKey(MediaEntry entry, int maxWidth) {
        long lastModified = entry.lastModified;
        long size = entry.size;
        if (lastModified <= 0L && size <= 0L && entry.document != null) {
            try {
                lastModified = entry.document.lastModified();
                size = entry.document.length();
            } catch (Exception ignored) {
                // unbacked by metadata probes anyway
            }
        }
        return md5("v2|" + entry.relativePath + "|" + lastModified + "|" + size + "|" + maxWidth);
    }

    private JSONObject probeJson(File file) {
        try {
            byte[] data = new byte[(int) Math.min(file.length(), 8192)];
            try (FileInputStream in = new FileInputStream(file)) {
                int read = in.read(data);
                String text = read > 0 ? new String(data, 0, read, StandardCharsets.UTF_8) : "";
                return new JSONObject(text);
            }
        } catch (Exception e) {
            return new JSONObject();
        }
    }

    private void writeCache(ProbeResult result, File[] files) {
        if (result.thumb == null && result.durationMs <= 0) {
            return;
        }
        JSONObject meta = new JSONObject();
        try {
            meta.put("duration", result.durationMs);
            meta.put("width", result.videoWidth);
            meta.put("height", result.videoHeight);
            meta.put("title", result.title == null ? "" : result.title);
        } catch (Exception ignored) {
        }
        try (OutputStream out = new FileOutputStream(files[1])) {
            out.write(meta.toString().getBytes(StandardCharsets.UTF_8));
            out.flush();
        } catch (Exception ignored) {
        }
        if (result.thumb != null) {
            try (FileOutputStream out = new FileOutputStream(files[0])) {
                result.thumb.compress(Bitmap.CompressFormat.JPEG, 80, out);
                out.flush();
            } catch (Exception ignored) {
            }
            trimDiskCache(new File(files[0].getParentFile().getAbsolutePath()), MAX_DISK_CACHE_BYTES);
        }
    }

    private static void trimDiskCache(File dir, long maxBytes) {
        File[] entries = dir.listFiles();
        if (entries == null || entries.length < 2) {
            return;
        }
        long total = 0L;
        for (File file : entries) {
            total += file.length();
        }
        if (total <= maxBytes) {
            return;
        }
        Arrays.sort(entries, (a, b) -> Long.compare(a.lastModified(), b.lastModified()));
        for (File file : Arrays.copyOfRange(entries, 0, entries.length / 2)) {
            //noinspection ResultOfMethodCallIgnored
            file.delete();
        }
    }

    private static Bitmap downscale(Bitmap source, int maxWidth) {
        if (source.getWidth() <= maxWidth) {
            return source;
        }
        int targetHeight = Math.max(1, Math.round(source.getHeight() * (maxWidth / (float) source.getWidth())));
        Bitmap scaled = Bitmap.createScaledBitmap(source, maxWidth, targetHeight, true);
        return scaled;
    }

    private static String md5(String text) {
        try {
            MessageDigest digest = MessageDigest.getInstance("MD5");
            byte[] hash = digest.digest(text.getBytes(StandardCharsets.UTF_8));
            StringBuilder builder = new StringBuilder();
            for (byte b : hash) {
                builder.append(String.format("%02x", b));
            }
            return builder.toString();
        } catch (Exception e) {
            return Integer.toHexString(text.hashCode());
        }
    }

    private static int parseOrZero(String value) {
        if (value == null || value.isEmpty()) {
            return 0;
        }
        try {
            return Integer.parseInt(value);
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    public void shutdown() {
        io.shutdownNow();
        thumbs.shutdownNow();
    }

    // ------------------------------------------------------------------ helpers

    /** Display name for lists/player: embedded metadata title wins over the cleaned filename. */
    public static String displayName(String fileName, String embeddedTitle) {
        if (embeddedTitle != null && !embeddedTitle.trim().isEmpty()) {
            return embeddedTitle.trim();
        }
        return cleanMediaName(fileName);
    }

    /**
     * Cleans a raw "Some.Name.2011.720p.BluRay" filename into list-friendly
     * text: extension dropped, "." and "_" become spaces, padded " - "
     * separators removed, standalone resolution tokens (720p/1080p/4K...)
     * dropped. Deliberately simple, per spec.
     */
    public static String cleanMediaName(String name) {
        if (name == null || name.trim().isEmpty()) {
            return name;
        }
        int dot = name.lastIndexOf('.');
        String base = dot > 0 ? name.substring(0, dot) : name;
        base = base.replace('_', ' ').replace('.', ' ');
        base = RESOLUTION_TOKENS.matcher(base).replaceAll(" ");
        base = base.replace(" - ", " ");
        base = base.replaceAll("\\s+", " ").trim();
        return base.isEmpty() ? name : base;
    }

    private static final java.util.regex.Pattern RESOLUTION_TOKENS =
            java.util.regex.Pattern.compile("(?i)\\b(?:\\d{3,4}p|[48]k)\\b");

    /** "1:23:45" / "12:34" durations for metadata rows; "--:--" when unknown. */
    public static String formatDuration(long ms) {
        if (ms <= 0) {
            return "--:--";
        }
        long totalSeconds = (ms + 500) / 1000;
        long hours = totalSeconds / 3600;
        long minutes = (totalSeconds % 3600) / 60;
        long seconds = totalSeconds % 60;
        if (hours > 0) {
            return String.format(Locale.US, "%d:%02d:%02d", hours, minutes, seconds);
        }
        return String.format(Locale.US, "%d:%02d", minutes, seconds);
    }

    public static String formatSize(long bytes) {
        if (bytes <= 0) {
            return "0 B";
        }
        String[] units = {"B", "KB", "MB", "GB", "TB"};
        int unit = 0;
        double value = bytes;
        while (value >= 1024.0 && unit < units.length - 1) {
            value /= 1024.0;
            unit++;
        }
        if (unit == 0) {
            return String.format(Locale.US, "%.0f %s", value, units[unit]);
        }
        return String.format(Locale.US, "%.1f %s", value, units[unit]);
    }
}
