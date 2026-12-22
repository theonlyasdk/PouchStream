package com.asdk.media.pouchstream;

import android.content.Context;
import android.content.SharedPreferences;
import android.net.Uri;

import androidx.documentfile.provider.DocumentFile;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;

/**
 * Exports staged downloaded files or torrent directories into the user's shared SAF folder.
 */
final class SafExportHelper {

    private static final int BUFFER_SIZE = 64 * 1024;

    private SafExportHelper() {
    }

    static StorageHelper openHelper(Context context) {
        SharedPreferences prefs = context.getSharedPreferences(
                ServerService.PREFS_NAME, Context.MODE_PRIVATE);
        String uriStr = prefs.getString(ServerService.KEY_FOLDER_URI, null);
        if (uriStr == null || uriStr.isEmpty()) {
            return null;
        }
        StorageHelper helper = new StorageHelper(context, Uri.parse(uriStr));
        return helper.isValid() ? helper : null;
    }

    static void exportSingleFile(StorageHelper helper, File source, String targetName)
            throws Exception {
        if (helper == null || !helper.isValid()) {
            throw new IOException("No shared folder selected");
        }
        String safeName = sanitizeName(targetName);
        String mime = StorageHelper.getMimeType(safeName, "application/octet-stream");
        DocumentFile dest = helper.createFile("", safeName, mime);
        if (dest == null) {
            throw new IOException("Could not create destination file: " + safeName);
        }
        copyFileToDocument(helper, source, dest);
    }

    static void exportDirectory(StorageHelper helper, File dir, String relativeParent)
            throws Exception {
        if (helper == null || !helper.isValid()) {
            throw new IOException("No shared folder selected");
        }
        File[] children = dir.listFiles();
        if (children == null) {
            return;
        }
        for (File child : children) {
            String safeName = sanitizeName(child.getName());
            if (child.isDirectory()) {
                String nextRel = relativeParent.isEmpty()
                        ? safeName : relativeParent + "/" + safeName;
                helper.ensureDirectory(nextRel);
                exportDirectory(helper, child, nextRel);
            } else if (child.isFile()) {
                String mime = StorageHelper.getMimeType(safeName, "application/octet-stream");
                DocumentFile dest = helper.createFile(relativeParent, safeName, mime);
                if (dest == null) {
                    throw new IOException("Could not create file: " + safeName);
                }
                copyFileToDocument(helper, child, dest);
            }
        }
    }

    static void deleteRecursive(File target) {
        if (target == null || !target.exists()) {
            return;
        }
        if (target.isDirectory()) {
            File[] children = target.listFiles();
            if (children != null) {
                for (File child : children) {
                    deleteRecursive(child);
                }
            }
        }
        target.delete();
    }

    private static void copyFileToDocument(StorageHelper helper, File source, DocumentFile dest)
            throws Exception {
        byte[] buf = new byte[BUFFER_SIZE];
        try (InputStream in = new FileInputStream(source);
             OutputStream out = helper.openOutputStream(dest)) {
            int read;
            while ((read = in.read(buf)) != -1) {
                out.write(buf, 0, read);
            }
            out.flush();
        }
    }

    private static String sanitizeName(String name) {
        if (name == null || name.trim().isEmpty()) {
            return "download.bin";
        }
        return name.replace('\\', '_').replace('/', '_').trim();
    }
}
