package com.asdk.media.pouchstream;

import android.content.ContentResolver;
import android.database.Cursor;
import android.net.Uri;
import android.provider.DocumentsContract;
import android.provider.OpenableColumns;
import android.text.TextUtils;
import android.webkit.MimeTypeMap;

import androidx.documentfile.provider.DocumentFile;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;

/**
 * Shared helpers for importing outside files and for copying/moving files
 * between folders of the shared media root. Kept free of UI state so both
 * flows can run on a background executor.
 */
final class MediaFileOps {

    /** Video, audio and subtitle containers the library can make use of. */
    private static final Set<String> SUPPORTED_EXTENSIONS = new HashSet<>(Arrays.asList(
            // video
            "mp4", "m4v", "mkv", "webm", "avi", "mov", "mpg", "mpeg", "ts",
            "m2ts", "3gp", "3g2", "wmv", "flv", "vob", "ogv", "divx",
            // audio
            "mp3", "flac", "wav", "ogg", "oga", "opus", "m4a", "aac", "wma",
            "mka", "amr", "mid", "midi", "aiff", "ape",
            // subtitles
            "srt", "ass", "ssa", "vtt", "sbv", "sub"));

    private static final Set<String> SUBTITLE_EXTENSIONS = new HashSet<>(Arrays.asList(
            "srt", "ass", "ssa", "vtt", "sbv"));

    private MediaFileOps() {
    }

    static boolean isSupported(String fileName) {
        return SUPPORTED_EXTENSIONS.contains(extensionOf(fileName));
    }

    static boolean isSubtitle(String fileName) {
        return SUBTITLE_EXTENSIONS.contains(extensionOf(fileName));
    }

    private static String extensionOf(String fileName) {
        if (fileName == null) {
            return "";
        }
        int dot = fileName.lastIndexOf('.');
        if (dot < 0 || dot == fileName.length() - 1) {
            return "";
        }
        return fileName.substring(dot + 1).toLowerCase(Locale.US);
    }

    /**
     * Display name of a picked document, falling back to the URI segment and
     * finally to an extension derived from the MIME type.
     */
    static String importName(ContentResolver resolver, Uri uri) {
        String name = null;
        try (Cursor cursor = resolver.query(uri,
                new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null)) {
            if (cursor != null && cursor.moveToFirst()) {
                name = cursor.getString(0);
            }
        } catch (Exception ignored) {
        }
        if (TextUtils.isEmpty(name)) {
            name = uri.getLastPathSegment();
        }
        name = sanitize(name == null ? "imported" : name);
        if (extensionOf(name).isEmpty()) {
            String mime = null;
            try {
                mime = resolver.getType(uri);
            } catch (Exception ignored) {
            }
            String ext = mime == null ? null
                    : MimeTypeMap.getSingleton().getExtensionFromMimeType(mime);
            if (!TextUtils.isEmpty(ext)) {
                name = name + "." + ext;
            }
        }
        return name;
    }

    /** Keeps SAF display names safe: no path separators and a sane length. */
    private static String sanitize(String raw) {
        String name = raw.replace('/', '_').replace('\\', '_').trim();
        // The library hides dotfiles, so an imported leading dot would make
        // the new file disappear from the list.
        while (name.startsWith(".")) {
            name = name.substring(1);
        }
        if (name.isEmpty()) {
            name = "imported";
        }
        if (name.length() <= 120) {
            return name;
        }
        int dot = name.lastIndexOf('.');
        if (dot > 0 && dot >= name.length() - 12) {
            return name.substring(0, 110) + name.substring(dot);
        }
        return name.substring(0, 120);
    }

    /** A free "name (n).ext" inside {@code parent}, so nothing is overwritten. */
    static String uniqueName(DocumentFile parent, String name) {
        String candidate = sanitize(name);
        if (parent.findFile(candidate) == null) {
            return candidate;
        }
        int dot = candidate.lastIndexOf('.');
        String base = dot > 0 ? candidate.substring(0, dot) : candidate;
        String ext = dot > 0 ? candidate.substring(dot) : "";
        for (int i = 1; i < 1000; i++) {
            String next = base + " (" + i + ")" + ext;
            if (parent.findFile(next) == null) {
                return next;
            }
        }
        return base + " (" + System.currentTimeMillis() + ")" + ext;
    }

    /** Creates a uniquely named child and returns it, or null on failure. */
    static DocumentFile createUniqueFile(DocumentFile parent, String name, String mimeType) {
        if (parent == null || !parent.isDirectory()) {
            return null;
        }
        String unique = uniqueName(parent, name);
        String mime = TextUtils.isEmpty(mimeType) ? "application/octet-stream" : mimeType;
        try {
            return parent.createFile(mime, unique);
        } catch (Exception e) {
            AppLogger.log("MediaFileOps", "create failed for " + unique, e);
            return null;
        }
    }

    /** Streams {@code source} into the already-created {@code destination}. */
    static void copy(ContentResolver resolver, Uri source, Uri destination) throws IOException {
        try (InputStream in = resolver.openInputStream(source);
             OutputStream out = resolver.openOutputStream(destination, "wt")) {
            if (in == null || out == null) {
                throw new IllegalStateException("Cannot open transfer streams");
            }
            byte[] buffer = new byte[64 * 1024];
            int read;
            while ((read = in.read(buffer)) != -1) {
                out.write(buffer, 0, read);
            }
            out.flush();
        }
    }

    /**
     * Deletes a source document after a "move" import. Providers that do not
     * grant write access simply refuse; the copy is kept either way.
     */
    static boolean deleteDocument(ContentResolver resolver, Uri uri) {
        try {
            return DocumentsContract.deleteDocument(resolver, uri);
        } catch (Exception ignored) {
            try {
                return resolver.delete(uri, null, null) > 0;
            } catch (Exception ignoredAgain) {
                return false;
            }
        }
    }

    static String mimeFor(String fileName, String fallback) {
        String mime = StorageHelper.getMimeType(fileName, fallback);
        return TextUtils.isEmpty(mime) ? "application/octet-stream" : mime;
    }
}
