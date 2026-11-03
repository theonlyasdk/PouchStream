package com.asdk.media.pouchstream;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.ParcelFileDescriptor;
import android.text.TextUtils;
import android.util.Base64;

import androidx.documentfile.provider.DocumentFile;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.PipedInputStream;
import java.io.PipedOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.zip.Deflater;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import fi.iki.elonen.NanoHTTPD;

public class PouchServer extends NanoHTTPD {

    /** Hard cap for request bodies buffered in memory by JSON endpoints (5 MiB). */
    static final int MAX_REQUEST_BODY_BYTES = 5 * 1024 * 1024;

    /** Raised when a request body exceeds {@link #MAX_REQUEST_BODY_BYTES}. */
    static class PayloadTooLargeException extends Exception {
        PayloadTooLargeException() {
            super("Request body exceeds " + MAX_REQUEST_BODY_BYTES + " bytes");
        }
    }

    private final Context context;
    private final StorageHelper storageHelper;
    private final WebThumbnailCache thumbnails;
    private final int port;

    public PouchServer(Context context, StorageHelper storageHelper, int port) {
        super(port);
        this.context = context.getApplicationContext();
        this.storageHelper = storageHelper;
        this.thumbnails = new WebThumbnailCache(this.context);
        this.port = port;
    }

    private boolean isAuthorized(IHTTPSession session) {
        SharedPreferences prefs = context.getSharedPreferences(ServerService.PREFS_NAME, Context.MODE_PRIVATE);
        boolean enabled = prefs.getBoolean(ServerService.KEY_AUTH_ENABLED, false);
        if (!enabled) {
            return true;
        }
        String auth = session.getHeaders().get("authorization");
        if (auth == null || !auth.startsWith("Basic ")) {
            return false;
        }
        String b64 = auth.substring(6).trim();
        try {
            String decoded = new String(Base64.decode(b64, Base64.DEFAULT), StandardCharsets.UTF_8);
            int colon = decoded.indexOf(':');
            if (colon <= 0) {
                return false;
            }
            String user = decoded.substring(0, colon);
            String pass = decoded.substring(colon + 1);
            String expUser = prefs.getString(ServerService.KEY_AUTH_USER, "");
            String expPass = prefs.getString(ServerService.KEY_AUTH_PASS, "");
            return user.equals(expUser) && pass.equals(expPass);
        } catch (Exception e) {
            return false;
        }
    }

    private Response unauthorizedResponse() {
        Response r = newFixedLengthResponse(Response.Status.UNAUTHORIZED, "text/plain", "Unauthorized");
        r.addHeader("WWW-Authenticate", "Basic realm=\"PouchStream\"");
        addCorsHeaders(r);
        return r;
    }

    private boolean isReadOnlyEnabled() {
        SharedPreferences prefs = context.getSharedPreferences(ServerService.PREFS_NAME, Context.MODE_PRIVATE);
        return prefs.getBoolean(ServerService.KEY_READ_ONLY, false);
    }

    private Response readOnlyResponse() {
        return errorResponse(Response.Status.FORBIDDEN, "Read-only mode enabled — writes are disabled");
    }

    @Override
    public Response serve(IHTTPSession session) {
        Method method = session.getMethod();
        String uri = session.getUri();
        String clientIp = session.getRemoteIpAddress();
        String userAgent = session.getHeaders().get("user-agent");

        // Session IP block check
        if (ServerStatsManager.isIpBlocked(clientIp)) {
            Response forbidden = errorResponse(Response.Status.FORBIDDEN, "Access blocked by server administrator");
            addCorsHeaders(forbidden);
            return forbidden;
        }

        // Temporary kick: refuse everything during the cooldown so active streams drop.
        long kickRemainingMs = ServerStatsManager.getKickRemainingMs(clientIp);
        if (kickRemainingMs > 0) {
            Response kicked = errorResponse(Response.Status.FORBIDDEN,
                    "Disconnected by the server administrator");
            kicked.addHeader("Retry-After", String.valueOf(Math.max(1L, kickRemainingMs / 1000L)));
            addCorsHeaders(kicked);
            return kicked;
        }

        // Handle CORS preflight
        if (Method.OPTIONS.equals(method)) {
            Response response = newFixedLengthResponse(Response.Status.OK, MIME_PLAINTEXT, "");
            addCorsHeaders(response);
            return response;
        }

        if (!isAuthorized(session)) {
            return unauthorizedResponse();
        }

        ServerStatsManager.recordRequestStart(clientIp, userAgent, method.name(), uri);
        long startTime = System.currentTimeMillis();

        try {
            if (!"/api/poll".equals(uri)) {
                // Sanitized logging: do not include query string or sensitive details to avoid info leakage
                AppLogger.log("HTTP", method + " " + sanitizePath(uri));
            }
            Response response;
            if (uri.startsWith("/api/")) {
                response = handleApi(session, uri);
            } else {
                response = handleStaticAssets(uri);
            }
            wrapResponseWithStats(response, clientIp, userAgent, method.name(), uri, startTime);
            addCorsHeaders(response);
            return response;
        } catch (PayloadTooLargeException e) {
            Response errResponse = errorResponse(Response.Status.PAYLOAD_TOO_LARGE,
                    "Request body too large (max 5 MB)");
            wrapResponseWithStats(errResponse, clientIp, userAgent, method.name(), uri, startTime);
            addCorsHeaders(errResponse);
            return errResponse;
        } catch (Exception e) {
            AppLogger.log("HTTP", "Error processing " + method + " " + sanitizePath(uri), e);
            JSONObject err = new JSONObject();
            try {
                err.put("error", "Internal error");
            } catch (Exception ignored) {}
            Response errResponse = newFixedLengthResponse(Response.Status.INTERNAL_ERROR, "application/json", err.toString());
            wrapResponseWithStats(errResponse, clientIp, userAgent, method.name(), uri, startTime);
            addCorsHeaders(errResponse);
            return errResponse;
        }
    }

    private void wrapResponseWithStats(Response response, String ip, String userAgent,
                                       String method, String path, long startTime) {
        if (response == null) {
            return;
        }
        InputStream origData = response.getData();
        int statusCode = response.getStatus() != null ? response.getStatus().getRequestStatus() : 200;

        if (origData != null) {
            CountingInputStream countingStream = new CountingInputStream(origData, new CountingInputStream.ByteListener() {
                @Override
                public void onBytes(int count) {
                    ServerStatsManager.recordBytesTransferred(ip, count);
                }

                @Override
                public void onClose(long totalBytes) {
                    long duration = Math.max(0, System.currentTimeMillis() - startTime);
                    ServerStatsManager.recordRequestComplete(ip, userAgent, method, path, statusCode, totalBytes, duration);
                }
            });
            response.setData(countingStream);
        } else {
            long duration = Math.max(0, System.currentTimeMillis() - startTime);
            ServerStatsManager.recordRequestComplete(ip, userAgent, method, path, statusCode, 0, duration);
        }
    }

    private Response handleApi(IHTTPSession session, String uri) throws Exception {
        Map<String, String> parms = session.getParms();

        // Reject oversized bodies before NanoHTTPD buffers them. Uploads are
        // exempt because file parts are spooled to disk, not read into memory.
        Method requestMethod = session.getMethod();
        if (!"/api/upload".equals(uri)
                && (Method.POST.equals(requestMethod) || Method.PUT.equals(requestMethod))) {
            String contentLength = session.getHeaders().get("content-length");
            if (contentLength != null) {
                try {
                    if (Long.parseLong(contentLength.trim()) > MAX_REQUEST_BODY_BYTES) {
                        return errorResponse(Response.Status.PAYLOAD_TOO_LARGE,
                                "Request body too large (max 5 MB)");
                    }
                } catch (NumberFormatException ignored) {
                    // Malformed length: let NanoHTTPD reject it or the bounded
                    // read below stop it.
                }
            }
        }

        switch (uri) {
            case "/api/info": {
                JSONObject info = new JSONObject();
                info.put("server", "PouchStream");
                info.put("version", "v2.0.0");
                info.put("folderName", storageHelper.isValid() ? storageHelper.getRootName() : "None");
                info.put("isReady", storageHelper.isValid());
                info.put("port", port);

                // Detect host OS & platform dynamically
                String osName = System.getProperty("os.name", "Unknown OS");
                String osVersion = System.getProperty("os.version", "");
                String arch = System.getProperty("os.arch", "unknown");

                boolean isAndroid = false;
                try {
                    Class.forName("android.os.Build");
                    isAndroid = true;
                } catch (ClassNotFoundException ignored) {}

                if (isAndroid && android.os.Build.VERSION.SDK_INT > 0) {
                    info.put("os", "Android " + android.os.Build.VERSION.RELEASE + " (API " + android.os.Build.VERSION.SDK_INT + ")");
                    info.put("device", android.os.Build.MANUFACTURER + " " + android.os.Build.MODEL);
                    info.put("engine", "Native Embedded NanoHTTPD Daemon");
                } else {
                    info.put("os", osName + (!osVersion.isEmpty() ? " (" + osVersion + ")" : ""));
                    String hostname = System.getenv("COMPUTERNAME");
                    if (hostname == null || hostname.isEmpty()) {
                        hostname = System.getenv("HOSTNAME");
                    }
                    info.put("device", hostname != null ? hostname : "Local Workstation");
                    info.put("engine", "PouchStream Daemon / Java " + System.getProperty("java.version", "11"));
                }
                info.put("arch", arch);
                info.put("storage", storageHelper.getStorageStats());
                return jsonResponse(info);
            }

            case "/api/stats": {
                return jsonResponse(ServerStatsManager.getStatsJson());
            }

            case "/api/block_ip": {
                if (isReadOnlyEnabled()) {
                    return readOnlyResponse();
                }
                String targetIp = parms.get("ip");
                if (TextUtils.isEmpty(targetIp)) {
                    return errorResponse(Response.Status.BAD_REQUEST, "Missing ip parameter");
                }
                ServerStatsManager.blockIp(targetIp);
                JSONObject res = new JSONObject();
                res.put("success", true);
                res.put("blockedIp", targetIp);
                return jsonResponse(res);
            }

            case "/api/unblock_ip": {
                if (isReadOnlyEnabled()) {
                    return readOnlyResponse();
                }
                String targetIp = parms.get("ip");
                if (TextUtils.isEmpty(targetIp)) {
                    return errorResponse(Response.Status.BAD_REQUEST, "Missing ip parameter");
                }
                ServerStatsManager.unblockIp(targetIp);
                JSONObject res = new JSONObject();
                res.put("success", true);
                res.put("unblockedIp", targetIp);
                return jsonResponse(res);
            }

            case "/api/kick_ip": {
                if (isReadOnlyEnabled()) {
                    return readOnlyResponse();
                }
                String targetIp = parms.get("ip");
                if (TextUtils.isEmpty(targetIp)) {
                    return errorResponse(Response.Status.BAD_REQUEST, "Missing ip parameter");
                }
                long cooldownMs = ServerStatsManager.KICK_COOLDOWN_MS;
                String secondsParam = parms.get("seconds");
                if (!TextUtils.isEmpty(secondsParam)) {
                    try {
                        cooldownMs = Math.max(5L, Math.min(300L, Long.parseLong(secondsParam.trim()))) * 1000L;
                    } catch (NumberFormatException ignored) {
                    }
                }
                ServerStatsManager.kickIp(targetIp, cooldownMs);
                JSONObject res = new JSONObject();
                res.put("success", true);
                res.put("kickedIp", targetIp);
                res.put("cooldownSeconds", cooldownMs / 1000L);
                return jsonResponse(res);
            }

            case "/api/files": {
                if (!storageHelper.isValid()) {
                    return errorResponse(Response.Status.BAD_REQUEST, "No folder selected on device.");
                }
                String path = parms.get("path");
                JSONObject listing = storageHelper.listDirectory(path != null ? path : "");
                return jsonResponse(listing);
            }

            case "/api/poll": {
                if (!storageHelper.isValid()) {
                    return errorResponse(Response.Status.BAD_REQUEST, "Storage not ready");
                }
                String path = parms.get("path");
                DocumentFile targetDir = storageHelper.findByRelativePath(path != null ? path : "");
                long sig = storageHelper.getDirectorySignature(targetDir);
                JSONObject pollObj = new JSONObject();
                pollObj.put("signature", sig);
                return jsonResponse(pollObj);
            }

            case "/api/read": {
                String path = parms.get("path");
                if (TextUtils.isEmpty(path)) {
                    return errorResponse(Response.Status.BAD_REQUEST, "Missing path parameter");
                }
                String content;
                try {
                    content = storageHelper.readFileToString(path);
                } catch (StorageHelper.FileTooLargeException e) {
                    return errorResponse(Response.Status.PAYLOAD_TOO_LARGE,
                            "File too large to read (max 5 MB)");
                }
                JSONObject res = new JSONObject();
                res.put("path", path);
                res.put("content", content);
                return jsonResponse(res);
            }

            case "/api/save": {
                if (isReadOnlyEnabled()) {
                    return readOnlyResponse();
                }
                if (!Method.POST.equals(session.getMethod())) {
                    return errorResponse(Response.Status.METHOD_NOT_ALLOWED, "POST required");
                }
                Map<String, String> files = new HashMap<>();
                session.parseBody(files);
                String postData = readJsonBody(session, files);

                String path = null;
                String content = null;

                if (postData != null && !postData.trim().isEmpty()) {
                    try {
                        JSONObject json = new JSONObject(postData);
                        path = json.optString("path");
                        content = json.optString("content");
                    } catch (Exception e) {
                        // fallback to parms
                    }
                }
                if (path == null) {
                    path = session.getParms().get("path");
                }
                if (content == null) {
                    content = session.getParms().get("content");
                }

                if (TextUtils.isEmpty(path) || content == null) {
                    return errorResponse(Response.Status.BAD_REQUEST, "Missing path or content");
                }

                storageHelper.saveStringToFile(path, content);
                JSONObject res = new JSONObject();
                res.put("success", true);
                res.put("message", "File saved successfully");
                res.put("timestamp", System.currentTimeMillis());
                return jsonResponse(res);
            }

            case "/api/stream": {
                return handleStream(session);
            }

            case "/api/thumbnail": {
                return handleThumbnail(session);
            }

            case "/api/upload": {
                if (isReadOnlyEnabled()) {
                    return readOnlyResponse();
                }
                if (!Method.POST.equals(session.getMethod())) {
                    return errorResponse(Response.Status.METHOD_NOT_ALLOWED, "POST required");
                }
                Map<String, String> files = new HashMap<>();
                session.parseBody(files);

                String targetPath = session.getParms().get("path");
                if (targetPath == null) {
                    targetPath = "";
                }
                targetPath = targetPath.replace('\\', '/').trim();
                while (targetPath.startsWith("/")) {
                    targetPath = targetPath.substring(1);
                }
                while (targetPath.endsWith("/")) {
                    targetPath = targetPath.substring(0, targetPath.length() - 1);
                }

                // NanoHTTPD puts uploaded files into temp paths mapped by part name
                int uploadedCount = 0;
                for (Map.Entry<String, String> entry : files.entrySet()) {
                    String partName = entry.getKey();
                    String tempFilePath = entry.getValue();

                    // NanoHTTPD places original filename into parms with part name as key
                    String rawName = session.getParms().get(partName);
                    if (rawName == null || rawName.trim().isEmpty()) {
                        rawName = partName;
                    }
                    rawName = rawName.replace('\\', '/').trim();
                    while (rawName.startsWith("/")) {
                        rawName = rawName.substring(1);
                    }

                    // Separate relative subfolder from leaf filename
                    String fileDir = targetPath;
                    String leafName = rawName;
                    if (rawName.contains("/")) {
                        String subDir = rawName.substring(0, rawName.lastIndexOf('/'));
                        leafName = rawName.substring(rawName.lastIndexOf('/') + 1);
                        if (targetPath.isEmpty()) {
                            fileDir = subDir;
                        } else {
                            fileDir = targetPath + "/" + subDir;
                        }
                    }
                    while (fileDir.startsWith("/")) {
                        fileDir = fileDir.substring(1);
                    }
                    while (fileDir.endsWith("/")) {
                        fileDir = fileDir.substring(0, fileDir.length() - 1);
                    }

                    if (tempFilePath != null) {
                        File tempFile = new File(tempFilePath);
                        try {
                            if (tempFile.exists()) {
                                storageHelper.ensureDirectory(fileDir);
                                if (!leafName.isEmpty()) {
                                    String mime = StorageHelper.getMimeType(leafName, "application/octet-stream");
                                    DocumentFile created = storageHelper.createFile(fileDir, leafName, mime);
                                    if (created != null) {
                                        try (InputStream is = new FileInputStream(tempFile);
                                             OutputStream os = storageHelper.openOutputStream(created)) {
                                            byte[] buf = new byte[16384];
                                            int n;
                                            while ((n = is.read(buf)) != -1) {
                                                os.write(buf, 0, n);
                                            }
                                            os.flush();
                                            uploadedCount++;
                                        }
                                    }
                                }
                            }
                        } finally {
                            if (tempFile.exists()) {
                                //noinspection ResultOfMethodCallIgnored
                                tempFile.delete();
                            }
                        }
                    }
                }

                JSONObject res = new JSONObject();
                res.put("success", true);
                res.put("uploaded", uploadedCount);
                return jsonResponse(res);
            }

            case "/api/create_folder": {
                if (isReadOnlyEnabled()) {
                    return readOnlyResponse();
                }
                Map<String, String> files = new HashMap<>();
                session.parseBody(files);
                String parentPath = session.getParms().get("path");
                String folderName = session.getParms().get("name");
                if (TextUtils.isEmpty(folderName)) {
                    return errorResponse(Response.Status.BAD_REQUEST, "Folder name is required");
                }
                storageHelper.createFolder(parentPath != null ? parentPath : "", folderName.trim());
                JSONObject res = new JSONObject();
                res.put("success", true);
                return jsonResponse(res);
            }

            case "/api/create_file": {
                if (isReadOnlyEnabled()) {
                    return readOnlyResponse();
                }
                Map<String, String> files = new HashMap<>();
                session.parseBody(files);
                String parentPath = session.getParms().get("path");
                String fileName = session.getParms().get("name");
                if (TextUtils.isEmpty(fileName)) {
                    return errorResponse(Response.Status.BAD_REQUEST, "File name is required");
                }
                storageHelper.createFile(parentPath != null ? parentPath : "", fileName.trim(), "text/plain");
                JSONObject res = new JSONObject();
                res.put("success", true);
                return jsonResponse(res);
            }

            case "/api/delete": {
                if (isReadOnlyEnabled()) {
                    return readOnlyResponse();
                }
                Map<String, String> files = new HashMap<>();
                session.parseBody(files);
                String path = session.getParms().get("path");
                if (TextUtils.isEmpty(path)) {
                    return errorResponse(Response.Status.BAD_REQUEST, "Path is required");
                }
                boolean deleted = storageHelper.deleteItem(path);
                JSONObject res = new JSONObject();
                res.put("success", deleted);
                return jsonResponse(res);
            }

            case "/api/rename": {
                if (isReadOnlyEnabled()) {
                    return readOnlyResponse();
                }
                Map<String, String> files = new HashMap<>();
                session.parseBody(files);
                String path = session.getParms().get("path");
                String newName = session.getParms().get("newName");
                if (TextUtils.isEmpty(path) || TextUtils.isEmpty(newName)) {
                    return errorResponse(Response.Status.BAD_REQUEST, "Path and newName are required");
                }
                boolean renamed = storageHelper.renameItem(path, newName.trim());
                JSONObject res = new JSONObject();
                res.put("success", renamed);
                return jsonResponse(res);
            }

            case "/api/watch-state": {
                Method method = session.getMethod();

                // GET: whole document — entries map keyed by relative path.
                if (Method.GET.equals(method) || Method.HEAD.equals(method)) {
                    JSONObject entries = WatchStateStore.getAllEntries(context);
                    long updatedAt = 0L;
                    java.util.Iterator<String> iterator = entries.keys();
                    while (iterator.hasNext()) {
                        String key = iterator.next();
                        JSONObject entry = entries.optJSONObject(key);
                        if (entry != null) {
                            updatedAt = Math.max(updatedAt, entry.optLong("updatedAt", 0L));
                        }
                    }
                    JSONObject res = new JSONObject();
                    res.put("success", true);
                    res.put("entries", entries);
                    res.put("conflicts", WatchStateStore.getConflicts(context));
                    res.put("updatedAt", updatedAt);
                    return jsonResponse(res);
                }

                // POST/PUT: single entry JSON or {"entries":[...]} batch.
                if (Method.POST.equals(method) || Method.PUT.equals(method)) {
                    if (isReadOnlyEnabled()) {
                        return readOnlyResponse();
                    }
                    Map<String, String> files = new HashMap<>();
                    session.parseBody(files);
                    String postData = readJsonBody(session, files);
                    if (TextUtils.isEmpty(postData)) {
                        return errorResponse(Response.Status.BAD_REQUEST, "JSON body required");
                    }
                    JSONObject body;
                    try {
                        body = new JSONObject(postData);
                    } catch (Exception e) {
                        return errorResponse(Response.Status.BAD_REQUEST, "Invalid JSON body");
                    }

                    List<JSONObject> incoming = new ArrayList<>();
                    if (body.has("entries") && body.opt("entries") instanceof JSONArray) {
                        JSONArray list = body.optJSONArray("entries");
                        for (int i = 0; list != null && i < list.length(); i++) {
                            JSONObject entry = list.optJSONObject(i);
                            if (entry != null) {
                                incoming.add(entry);
                            }
                        }
                    } else {
                        incoming.add(body);
                    }
                    if (incoming.isEmpty()) {
                        return errorResponse(Response.Status.BAD_REQUEST, "No watch-state entries supplied");
                    }
                    int applied = WatchStateStore.mergeEntries(context, incoming);
                    JSONObject res = new JSONObject();
                    res.put("success", true);
                    res.put("applied", applied);
                    return jsonResponse(res);
                }

                // DELETE: drop one entry (?path=Movies/movie.mp4).
                if (Method.DELETE.equals(method)) {
                    if (isReadOnlyEnabled()) {
                        return readOnlyResponse();
                    }
                    String path = parms.get("path");
                    if (TextUtils.isEmpty(path)) {
                        return errorResponse(Response.Status.BAD_REQUEST, "Missing path parameter");
                    }
                    boolean removed = WatchStateStore.deleteEntry(context, path);
                    JSONObject res = new JSONObject();
                    res.put("success", removed);
                    res.put("path", path);
                    return jsonResponse(res);
                }

                return errorResponse(Response.Status.METHOD_NOT_ALLOWED, "Use GET, PUT/POST or DELETE");
            }

            case "/api/watch-state/resolve": {
                if (!Method.POST.equals(session.getMethod()) && !Method.PUT.equals(session.getMethod())) {
                    return errorResponse(Response.Status.METHOD_NOT_ALLOWED, "Use POST or PUT");
                }
                if (isReadOnlyEnabled()) {
                    return readOnlyResponse();
                }
                Map<String, String> files = new HashMap<>();
                session.parseBody(files);
                String postData = readJsonBody(session, files);
                if (TextUtils.isEmpty(postData)) {
                    return errorResponse(Response.Status.BAD_REQUEST, "JSON body required");
                }
                JSONObject body;
                try {
                    body = new JSONObject(postData);
                } catch (Exception e) {
                    return errorResponse(Response.Status.BAD_REQUEST, "Invalid JSON body");
                }
                String path = body.optString("path");
                String source = body.optString("source", WatchStateStore.SOURCE_WEB);
                if (TextUtils.isEmpty(path)) {
                    return errorResponse(Response.Status.BAD_REQUEST, "Missing path");
                }
                if (!WatchStateStore.SOURCE_PHONE.equals(source)
                        && !WatchStateStore.SOURCE_WEB.equals(source)) {
                    return errorResponse(Response.Status.BAD_REQUEST, "source must be phone or web");
                }
                JSONObject entry = WatchStateStore.resolveConflict(context, path, source);
                if (entry == null) {
                    return errorResponse(Response.Status.NOT_FOUND, "No watch state for this file");
                }
                JSONObject res = new JSONObject();
                res.put("success", true);
                res.put("source", source);
                res.put("entry", entry);
                return jsonResponse(res);
            }

            case "/api/player-settings": {
                Method method = session.getMethod();

                if (Method.GET.equals(method) || Method.HEAD.equals(method)) {
                    JSONObject settings = PlayerSettingsStore.toApiJson(context);
                    settings.put(PlayerSettingsStore.KEY_UPDATED_AT, System.currentTimeMillis());
                    JSONArray advanced = new JSONArray();
                    for (String key : PlayerSettingsStore.ADVANCED_KEYS) {
                        advanced.put(key);
                    }
                    JSONObject res = new JSONObject();
                    res.put("success", true);
                    res.put("settings", settings);
                    // Which settings the phone hides behind its Advanced screen.
                    res.put("advanced", advanced);
                    return jsonResponse(res);
                }

                if (Method.POST.equals(method) || Method.PUT.equals(method)) {
                    if (isReadOnlyEnabled()) {
                        return readOnlyResponse();
                    }
                    Map<String, String> files = new HashMap<>();
                    session.parseBody(files);
                    String postData = readJsonBody(session, files);
                    if (TextUtils.isEmpty(postData)) {
                        return errorResponse(Response.Status.BAD_REQUEST, "JSON body required");
                    }
                    JSONObject body;
                    try {
                        body = new JSONObject(postData);
                    } catch (Exception e) {
                        return errorResponse(Response.Status.BAD_REQUEST, "Invalid JSON body");
                    }
                    if (body.has("settings") && body.opt("settings") instanceof JSONObject) {
                        body = body.optJSONObject("settings");
                    }
                    int applied = PlayerSettingsStore.applyPatch(context, body);
                    JSONObject settings = PlayerSettingsStore.toApiJson(context);
                    settings.put(PlayerSettingsStore.KEY_UPDATED_AT, System.currentTimeMillis());
                    JSONObject res = new JSONObject();
                    res.put("success", true);
                    res.put("applied", applied);
                    res.put("settings", settings);
                    return jsonResponse(res);
                }

                return errorResponse(Response.Status.METHOD_NOT_ALLOWED, "Use GET or PUT/POST");
            }

            case "/api/zip": {
                return handleZip(session);
            }

            default:
                return errorResponse(Response.Status.NOT_FOUND, "API endpoint not found");
        }
    }

    private Response handleZip(IHTTPSession session) throws Exception {
        if (!storageHelper.isValid()) {
            return errorResponse(Response.Status.BAD_REQUEST, "Storage not ready");
        }
        Map<String, String> parms = session.getParms();
        String pathsParam = parms.get("paths");
        String pathParam = parms.get("path");

        List<String> pathsList = new ArrayList<>();
        if (pathsParam != null && !pathsParam.trim().isEmpty()) {
            String[] split = pathsParam.split(",");
            for (String p : split) {
                String clean = p.trim();
                if (!clean.isEmpty()) {
                    pathsList.add(clean);
                }
            }
        }

        final DocumentFile targetDoc;
        final String zipName;
        if (!pathsList.isEmpty()) {
            targetDoc = null;
            zipName = "selected_files.zip";
        } else {
            String cleanPath = pathParam != null ? pathParam : "";
            targetDoc = storageHelper.findByRelativePath(cleanPath);
            if (targetDoc == null) {
                return errorResponse(Response.Status.NOT_FOUND, "Target not found");
            }
            if (targetDoc.isFile()) {
                String fileName = targetDoc.getName();
                zipName = (fileName != null && !fileName.isEmpty() ? fileName : "file") + ".zip";
            } else {
                String folderName = targetDoc.getName();
                if (folderName == null || folderName.isEmpty()) {
                    folderName = storageHelper.getRootName();
                }
                zipName = folderName + ".zip";
            }
        }

        PipedInputStream pis = new PipedInputStream(65536);
        PipedOutputStream pos = new PipedOutputStream(pis);

        new Thread(() -> {
            try (ZipOutputStream zos = new ZipOutputStream(pos)) {
                zos.setLevel(Deflater.DEFAULT_COMPRESSION);
                Set<String> addedEntries = new HashSet<>();
                if (!pathsList.isEmpty()) {
                    for (String itemRelPath : pathsList) {
                        DocumentFile itemDoc = storageHelper.findByRelativePath(itemRelPath);
                        if (itemDoc == null || !itemDoc.exists()) {
                            continue;
                        }
                        if (itemDoc.isDirectory()) {
                            zipDirectoryRecursively(itemDoc, itemDoc.getName() + "/", zos, addedEntries);
                        } else {
                            zipFile(itemDoc, itemDoc.getName(), zos, addedEntries);
                        }
                    }
                } else if (targetDoc != null) {
                    if (targetDoc.isDirectory()) {
                        DocumentFile[] children = targetDoc.listFiles();
                        if (children != null) {
                            for (DocumentFile child : children) {
                                String name = child.getName();
                                if (name == null || name.startsWith(".")) {
                                    continue;
                                }
                                if (child.isDirectory()) {
                                    zipDirectoryRecursively(child, name + "/", zos, addedEntries);
                                } else {
                                    zipFile(child, name, zos, addedEntries);
                                }
                            }
                        }
                    } else {
                        String name = targetDoc.getName();
                        zipFile(targetDoc, name != null ? name : "file", zos, addedEntries);
                    }
                }
                zos.finish();
            } catch (Exception e) {
                AppLogger.log("PouchServer", "Zip streaming interrupted or completed", e);
            } finally {
                try {
                    pos.close();
                } catch (Exception ignored) {}
            }
        }, "ZipStreamingThread").start();

        String safeZipName = zipName.replace("\"", "_");
        Response res = newChunkedResponse(Response.Status.OK, "application/zip", pis);
        res.addHeader("Content-Disposition", "attachment; filename=\"" + safeZipName + "\"");
        return res;
    }

    private void zipFile(DocumentFile doc, String entryName, ZipOutputStream zos, Set<String> addedEntries) throws Exception {
        if (addedEntries.contains(entryName)) {
            return;
        }
        addedEntries.add(entryName);
        ZipEntry entry = new ZipEntry(entryName);
        long lastMod = doc.lastModified();
        if (lastMod > 0) {
            entry.setTime(lastMod);
        }
        zos.putNextEntry(entry);
        try (InputStream is = storageHelper.openInputStream(doc)) {
            if (is != null) {
                byte[] buf = new byte[16384];
                int n;
                while ((n = is.read(buf)) != -1) {
                    zos.write(buf, 0, n);
                }
            }
        }
        zos.closeEntry();
    }

    private void zipDirectoryRecursively(DocumentFile dir, String dirPrefix, ZipOutputStream zos, Set<String> addedEntries) throws Exception {
        if (!addedEntries.contains(dirPrefix)) {
            addedEntries.add(dirPrefix);
            ZipEntry dirEntry = new ZipEntry(dirPrefix);
            zos.putNextEntry(dirEntry);
            zos.closeEntry();
        }
        DocumentFile[] children = dir.listFiles();
        if (children == null) {
            return;
        }
        for (DocumentFile child : children) {
            String name = child.getName();
            if (name == null || name.startsWith(".")) {
                continue;
            }
            String childPath = dirPrefix + name;
            if (child.isDirectory()) {
                zipDirectoryRecursively(child, childPath + "/", zos, addedEntries);
            } else {
                zipFile(child, childPath, zos, addedEntries);
            }
        }
    }

    /**
     * Serves a server-generated JPEG poster for a video. The first request
     * extracts a frame on the phone; later requests hit the disk cache.
     */
    private Response handleThumbnail(IHTTPSession session) {
        Map<String, String> parms = session.getParms();
        String path = parms.get("path");
        if (TextUtils.isEmpty(path)) {
            return errorResponse(Response.Status.BAD_REQUEST, "Missing path");
        }
        DocumentFile doc = storageHelper.findByRelativePath(path);
        if (doc == null || !doc.isFile()) {
            return errorResponse(Response.Status.NOT_FOUND, "File not found");
        }
        String name = doc.getName();
        String mime = StorageHelper.getMimeType(name, doc.getType());
        if (!isVideoFile(name, mime)) {
            return errorResponse(Response.Status.BAD_REQUEST, "Not a video file");
        }
        File thumb = thumbnails.getThumbnail(doc, path,
                WebThumbnailCache.normalizeWidth(parms.get("w")));
        if (thumb == null) {
            return errorResponse(Response.Status.NOT_FOUND, "Thumbnail unavailable");
        }
        try {
            FileInputStream in = new FileInputStream(thumb);
            Response res = newFixedLengthResponse(Response.Status.OK, "image/jpeg",
                    in, thumb.length());
            res.addHeader("Cache-Control", "public, max-age=86400");
            return res;
        } catch (Exception e) {
            return errorResponse(Response.Status.INTERNAL_ERROR, "Cannot read thumbnail");
        }
    }

    private static boolean isVideoFile(String name, String mime) {
        if (mime != null && mime.startsWith("video/")) {
            return true;
        }
        switch (StorageHelper.getFileExtension(name)) {
            case "mp4":
            case "m4v":
            case "mkv":
            case "webm":
            case "mov":
            case "avi":
            case "wmv":
            case "flv":
            case "mpg":
            case "mpeg":
            case "ts":
            case "m2ts":
            case "3gp":
            case "3g2":
            case "vob":
            case "ogv":
            case "divx":
                return true;
            default:
                return false;
        }
    }

    /**
     * Handles media streaming with HTTP 206 Partial Content (Range requests) and regular file downloads.
     */
    private Response handleStream(IHTTPSession session) throws Exception {
        Map<String, String> parms = session.getParms();
        String path = parms.get("path");
        if (TextUtils.isEmpty(path)) {
            return errorResponse(Response.Status.BAD_REQUEST, "Missing path");
        }

        DocumentFile doc = storageHelper.findByRelativePath(path);
        if (doc == null || !doc.isFile()) {
            return errorResponse(Response.Status.NOT_FOUND, "File not found");
        }

        long fileLen = doc.length();
        String mime = StorageHelper.getMimeType(doc.getName(), doc.getType());
        boolean isDownload = "true".equalsIgnoreCase(parms.get("download"));

        Map<String, String> headers = session.getHeaders();
        String rangeHeader = headers.get("range");

        ParcelFileDescriptor pfd = storageHelper.openFileDescriptor(doc);
        if (pfd == null) {
            return errorResponse(Response.Status.INTERNAL_ERROR, "Cannot open file descriptor");
        }

        if (fileLen <= 0) {
            fileLen = pfd.getStatSize();
        }

        try {
            if (rangeHeader != null && rangeHeader.startsWith("bytes=") && fileLen > 0) {
                String rangeValue = rangeHeader.substring("bytes=".length()).trim();
                // Reject multiple ranges (comma) – only single range supported per RFC 7233
                if (rangeValue.contains(",")) {
                    pfd.close();
                    Response res = newFixedLengthResponse(Response.Status.RANGE_NOT_SATISFIABLE, MIME_PLAINTEXT, "");
                    res.addHeader("Content-Range", "bytes */" + fileLen);
                    return res;
                }
                long start = 0;
                long end = fileLen - 1;
                boolean rangeValid = false;
                boolean rangeParsed = false;

                int dashIdx = rangeValue.indexOf('-');
                if (dashIdx != -1 && rangeValue.indexOf('-', dashIdx + 1) == -1) {
                    String startStr = rangeValue.substring(0, dashIdx).trim();
                    String endStr = rangeValue.substring(dashIdx + 1).trim();

                    if (startStr.isEmpty() && !endStr.isEmpty()) {
                        // Suffix-byte-range: bytes=-500 (request last 500 bytes per RFC 7233)
                        if (endStr.matches("\\d+")) {
                            try {
                                long suffixLength = Long.parseLong(endStr);
                                if (suffixLength > 0) {
                                    start = Math.max(0, fileLen - suffixLength);
                                    end = fileLen - 1;
                                    rangeParsed = true;
                                    rangeValid = true;
                                } else {
                                    rangeParsed = true;
                                    rangeValid = false;
                                }
                            } catch (NumberFormatException e) {
                                rangeParsed = true;
                                rangeValid = false;
                            }
                        } else {
                            rangeParsed = true;
                            rangeValid = false;
                        }
                    } else if (!startStr.isEmpty()) {
                        if (startStr.matches("\\d+") && (endStr.isEmpty() || endStr.matches("\\d+"))) {
                            try {
                                start = Long.parseLong(startStr);
                                if (!endStr.isEmpty()) {
                                    end = Long.parseLong(endStr);
                                }
                                rangeParsed = true;
                                rangeValid = start >= 0 && end >= 0;
                            } catch (NumberFormatException e) {
                                rangeParsed = true;
                                rangeValid = false;
                            }
                        } else {
                            rangeParsed = true;
                            rangeValid = false;
                        }
                    } else {
                        // Both empty: bytes=- is invalid
                        rangeParsed = true;
                        rangeValid = false;
                    }
                } else {
                    // No dash or multiple dashes -> invalid
                    rangeParsed = true;
                    rangeValid = false;
                }

                if (rangeParsed && !rangeValid) {
                    pfd.close();
                    Response res = newFixedLengthResponse(Response.Status.RANGE_NOT_SATISFIABLE, MIME_PLAINTEXT, "");
                    res.addHeader("Content-Range", "bytes */" + fileLen);
                    return res;
                }
                // Only enforce range check if we actually parsed a range
                if (rangeParsed && (start > end || start >= fileLen)) {
                    pfd.close();
                    Response res = newFixedLengthResponse(Response.Status.RANGE_NOT_SATISFIABLE, MIME_PLAINTEXT, "");
                    res.addHeader("Content-Range", "bytes */" + fileLen);
                    return res;
                }
                // If no valid range parsed, fall through to full content (ignore malformed header)

                end = Math.min(end, fileLen - 1);
                long contentLength = end - start + 1;

                // AutoCloseInputStream closes pfd when stream is closed
                ParcelFileDescriptor.AutoCloseInputStream fis = new ParcelFileDescriptor.AutoCloseInputStream(pfd);
                // Seek to start position using FileChannel
                try {
                    fis.getChannel().position(start);
                } catch (Exception e) {
                    long skipped = 0;
                    while (skipped < start) {
                        long s = fis.skip(start - skipped);
                        if (s <= 0) {
                            break;
                        }
                        skipped += s;
                    }
                }

                BoundedInputStream boundedStream = new BoundedInputStream(fis, contentLength);
                Response res = newFixedLengthResponse(Response.Status.PARTIAL_CONTENT, mime,
                        new KickAwareInputStream(boundedStream, session.getRemoteIpAddress()), contentLength);
                res.addHeader("Content-Range", "bytes " + start + "-" + end + "/" + fileLen);
                res.addHeader("Accept-Ranges", "bytes");
                res.addHeader("Content-Length", String.valueOf(contentLength));
                if (isDownload) {
                    res.addHeader("Content-Disposition", "attachment; filename=\"" + doc.getName() + "\"");
                }
                return res;
            }

            // Full content request (200 OK) - AutoCloseInputStream closes pfd when stream is closed
            ParcelFileDescriptor.AutoCloseInputStream fis = new ParcelFileDescriptor.AutoCloseInputStream(pfd);
            Response res = newFixedLengthResponse(Response.Status.OK, mime,
                    new KickAwareInputStream(fis, session.getRemoteIpAddress()), fileLen);
            res.addHeader("Accept-Ranges", "bytes");
            res.addHeader("Content-Length", String.valueOf(fileLen));
            if (isDownload) {
                res.addHeader("Content-Disposition", "attachment; filename=\"" + doc.getName() + "\"");
            }
            return res;
        } catch (Exception e) {
            try {
                pfd.close();
            } catch (Exception ignored) {}
            throw e;
        }
    }

    private Response handleStaticAssets(String uri) {
        String assetPath = uri;
        if (assetPath.equals("/") || assetPath.isEmpty()) {
            assetPath = "/index.html";
        }
        if (assetPath.startsWith("/")) {
            assetPath = assetPath.substring(1);
        }

        try {
            InputStream is = context.getAssets().open("web/" + assetPath);
            String mime = StorageHelper.getMimeType(assetPath, "application/octet-stream");
            int available = is.available();
            Response res = newFixedLengthResponse(Response.Status.OK, mime, is, available);
            res.addHeader("Cache-Control", "no-store, no-cache, must-revalidate, max-age=0");
            res.addHeader("Pragma", "no-cache");
            res.addHeader("Expires", "0");
            return res;
        } catch (Exception e) {
            // If asset not found and not a file extension, fallback to index.html (SPA)
            if (!assetPath.contains(".")) {
                try {
                    InputStream is = context.getAssets().open("web/index.html");
                    Response fb = newFixedLengthResponse(Response.Status.OK, "text/html; charset=utf-8", is, is.available());
                    fb.addHeader("Cache-Control", "no-store, no-cache, must-revalidate, max-age=0");
                    fb.addHeader("Pragma", "no-cache");
                    fb.addHeader("Expires", "0");
                    return fb;
                } catch (Exception ignored) {}
            }
            return newFixedLengthResponse(Response.Status.NOT_FOUND, MIME_PLAINTEXT, "Asset not found: " + uri);
        }
    }

    private void addCorsHeaders(Response response) {
        response.addHeader("Access-Control-Allow-Origin", "*");
        response.addHeader("Access-Control-Allow-Methods", "GET, POST, OPTIONS, PUT, DELETE");
        response.addHeader("Access-Control-Allow-Headers", "Origin, X-Requested-With, Content-Type, Accept, Range, Authorization");
    }

    private String sanitizePath(String path) {
        if (path == null) {
            return "/";
        }
        // Strip query, limit length to avoid log injection, keep only safe chars
        String s = path.split("\\?")[0];
        if (s.length() > 100) {
            s = s.substring(0, 100);
        }
        return s.replaceAll("[\\r\\n]", "_");
    }

    /**
     * NanoHTTPD 2.3.1 only fills "postData" for POST bodies; a PUT body is
     * spooled to a temp file and exposed under "content" instead. Reading both
     * (plus the raw stream as a fallback) keeps JSON writes working for every
     * method, which matters for watch-state sync from the portal.
     */
    private static String readJsonBody(IHTTPSession session, Map<String, String> files) throws Exception {
        String postData = files.get("postData");
        if (!TextUtils.isEmpty(postData)) {
            return postData;
        }
        String tempPath = files.get("content");
        if (!TextUtils.isEmpty(tempPath)) {
            File temp = new File(tempPath);
            if (temp.isFile() && temp.length() > 0L) {
                if (temp.length() > MAX_REQUEST_BODY_BYTES) {
                    throw new PayloadTooLargeException();
                }
                try (InputStream in = new FileInputStream(temp)) {
                    return new String(readAll(in), StandardCharsets.UTF_8);
                }
            }
        }
        InputStream in = session.getInputStream();
        return in == null ? null : new String(readAll(in), StandardCharsets.UTF_8);
    }

    static byte[] readAll(InputStream in) throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buffer = new byte[8192];
        int total = 0;
        int read;
        while ((read = in.read(buffer)) != -1) {
            total += read;
            if (total > MAX_REQUEST_BODY_BYTES) {
                throw new PayloadTooLargeException();
            }
            out.write(buffer, 0, read);
        }
        return out.toByteArray();
    }

    private Response jsonResponse(JSONObject json) {
        return newFixedLengthResponse(Response.Status.OK, "application/json; charset=utf-8", json.toString());
    }

    private Response errorResponse(Response.Status status, String message) {
        JSONObject obj = new JSONObject();
        try {
            obj.put("error", message);
            obj.put("status", status.getRequestStatus());
        } catch (Exception ignored) {}
        return newFixedLengthResponse(status, "application/json; charset=utf-8", obj.toString());
    }
}
