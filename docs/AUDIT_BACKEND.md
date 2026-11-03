# Backend Audit
Scope: Android/Java backend (ServerService, NanoHTTPD routes and handlers, StorageHelper/DocumentFile access, BoundedInputStream, NetworkUtils, auth, zip streaming, thumbnails, boot receiver, notification and lifecycle management).
Date: 2026-11-02

| Severity | Count |
| :--- | :--- |
| Critical | 2 |
| High | 5 |
| Medium | 4 |
| Low | 2 |

---

## Critical

### B-001: Unbounded File Read into Memory in `readFileToString`
- **Severity**: Critical
- **Category**: Performance / Bug
- **File**: `app/src/main/java/com/asdk/media/pouchstream/StorageHelper.java:253-270`
- **Description**: `readFileToString` reads target files into a UTF-8 string buffer without enforcing any file size limit. Requesting `/api/read` on large files (such as multi-gigabyte media or disk images) causes unbounded heap allocation and crashes the foreground service with `OutOfMemoryError`.
- **Evidence**:
```java
        ContentResolver cr = context.getContentResolver();
        try (InputStream is = cr.openInputStream(doc.getUri());
             BufferedReader reader = new BufferedReader(new InputStreamReader(is, StandardCharsets.UTF_8))) {
            StringBuilder sb = new StringBuilder();
            char[] buf = new char[4096];
            int n;
            while ((n = reader.read(buf)) != -1) {
                sb.append(buf, 0, n);
            }
```
- **Suggested Fix**: Check `doc.length()` before reading and return an HTTP 413 or error status if the file size exceeds a safe threshold (e.g., 2 MB or 5 MB).

### B-002: Unbounded Request Body Buffering in `readAll`
- **Severity**: Critical
- **Category**: Security / Performance
- **File**: `app/src/main/java/com/asdk/media/pouchstream/PouchServer.java:1081-1088`
- **Description**: `readAll` buffers the incoming request body into an unbounded `ByteArrayOutputStream` without checking Content-Length or enforcing a byte cap. A remote client can stream an arbitrary amount of data to JSON endpoints (such as `/api/save`), causing heap exhaustion and crashing the server process.
- **Evidence**:
```java
    private static byte[] readAll(InputStream in) throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buffer = new byte[8192];
        int read;
        while ((read = in.read(buffer)) != -1) {
            out.write(buffer, 0, read);
        }
        return out.toByteArray();
    }
```
- **Suggested Fix**: Enforce a strict byte limit during stream reads (e.g., max 5 MB) and reject oversized requests immediately with HTTP 413 (Payload Too Large).

---

## High

### B-003: Plaintext Credentials Stored in SharedPreferences with Backup Enabled
- **Severity**: High
- **Category**: Security
- **File**: `app/src/main/java/com/asdk/media/pouchstream/PouchServer.java:64-66`, `app/src/main/java/com/asdk/media/pouchstream/ServerService.java:48-50`, `app/src/main/AndroidManifest.xml:16`
- **Description**: HTTP Basic Auth username and password are saved as plaintext strings in unencrypted SharedPreferences. Because `android:allowBackup="true"` is enabled without excluding `pouchstream_prefs.xml`, credentials can be extracted via backup or device inspection.
- **Evidence**:
```java
            String expUser = prefs.getString(ServerService.KEY_AUTH_USER, "");
            String expPass = prefs.getString(ServerService.KEY_AUTH_PASS, "");
            return user.equals(expUser) && pass.equals(expPass);
```
- **Suggested Fix**: Store a salted cryptographic hash of the password rather than plaintext, migrate to AndroidX `EncryptedSharedPreferences`, and exclude credential preferences in `dataExtractionRules`.

### B-004: Excessive SAF IPC Round-Trips on Path Resolution and Polling
- **Severity**: High
- **Category**: Performance
- **File**: `app/src/main/java/com/asdk/media/pouchstream/StorageHelper.java:108-119`, `165-170`, `240-251`, `app/src/main/java/com/asdk/media/pouchstream/PouchServer.java:286-288`
- **Description**: `findByRelativePath` performs sequential `DocumentFile.findFile()` binder IPC queries for every path component, while `listDirectory` and `getDirectorySignature` iterate full folder trees with individual `lastModified()` and `length()` calls. In deep or large directories, recurring `/api/poll` requests trigger severe binder contention and UI freezing.
- **Evidence**:
```java
        for (String part : parts) {
            if (part.equals(".") || part.isEmpty()) continue;
            if (part.equals("..")) continue; // Avoid escaping root

            DocumentFile next = current.findFile(part);
            if (next == null) {
                return null;
            }
```
- **Suggested Fix**: Query `ContentResolver` directly with projection columns (`COLUMN_DOCUMENT_ID`, `COLUMN_DISPLAY_NAME`, `COLUMN_SIZE`, `COLUMN_LAST_MODIFIED`) in a single query rather than traversing through `DocumentFile`, and cache resolved tree paths.

### B-005: Unbounded Thread Spawning During ZIP Streaming
- **Severity**: High
- **Category**: Performance / Resource Leak
- **File**: `app/src/main/java/com/asdk/media/pouchstream/PouchServer.java:697-738`
- **Description**: Every ZIP archive download initiates an unmanaged raw background thread (`new Thread(...).start()`) without concurrency limits. Simultaneous ZIP requests can exhaust thread capacity and native memory under heavy client load.
- **Evidence**:
```java
        PipedInputStream pis = new PipedInputStream(65536);
        PipedOutputStream pos = new PipedOutputStream(pis);

        new Thread(() -> {
            try (ZipOutputStream zos = new ZipOutputStream(pos)) {
                zos.setLevel(Deflater.DEFAULT_COMPRESSION);
                Set<String> addedEntries = new HashSet<>();
```
- **Suggested Fix**: Restrict concurrent compression jobs using a bounded `ThreadPoolExecutor` or `Semaphore`, responding with HTTP 503 when the pool is saturated.

### B-006: Header Injection in Content-Disposition Filename
- **Severity**: High
- **Category**: Security
- **File**: `app/src/main/java/com/asdk/media/pouchstream/PouchServer.java:988`, `1000`
- **Description**: `doc.getName()` is concatenated directly into the `Content-Disposition` header without escaping quotes or stripping CRLF control characters. Filenames containing quotes or carriage returns can corrupt headers or cause HTTP response splitting.
- **Evidence**:
```java
                if (isDownload) {
                    res.addHeader("Content-Disposition", "attachment; filename=\"" + doc.getName() + "\"");
                }
                return res;
            }
```
- **Suggested Fix**: Sanitize filenames by removing `\r` and `\n`, replacing or escaping quotes, and encoding the filename parameter per RFC 6266 / RFC 5987.

### B-007: Permissive Fallback in Path Traversal Confinement Check
- **Severity**: High
- **Category**: Security
- **File**: `app/src/main/java/com/asdk/media/pouchstream/StorageHelper.java:146-160`
- **Description**: `isSafeDescendant` defaults to returning `true` if the target cannot be verified via tree URI IDs or canonical `/storage` paths. This fail-open fallback permits potential directory traversal when using non-standard storage providers.
- **Evidence**:
```java
        } catch (Exception ignored) {}
        // If we cannot verify, be conservative: allow only if doc is listed under rootDoc via findFile (already)
        // But require at least that doc exists under tree – we already found via findFile, so allow
        return true;
    }
```
- **Suggested Fix**: Implement a fail-closed policy that returns `false` if descendant validation cannot be definitively verified.

---

## Medium

### B-008: Unbounded Key Locks Accumulation in Thumbnail Cache
- **Severity**: Medium
- **Category**: Resource Leak
- **File**: `app/src/main/java/com/asdk/media/pouchstream/WebThumbnailCache.java:36`, `54-56`
- **Description**: `WebThumbnailCache` inserts lock objects into `keyLocks` (`ConcurrentHashMap<String, Object>`) for every thumbnail key requested, but never evicts them. Long-running sessions browsing large media collections continuously leak memory.
- **Evidence**:
```java
    /** One lock per cache key so simultaneous requests do not decode the same video twice. */
    private final ConcurrentHashMap<String, Object> keyLocks = new ConcurrentHashMap<>();
...
        Object freshLock = new Object();
        Object existing = keyLocks.putIfAbsent(key, freshLock);
        Object lock = existing != null ? existing : freshLock;
```
- **Suggested Fix**: Use a striped lock pool or clear locks from the map after thumbnail generation completes.

### B-009: High-Frequency Notification Polling Interval
- **Severity**: Medium
- **Category**: Performance
- **File**: `app/src/main/java/com/asdk/media/pouchstream/ServerService.java:624-631`
- **Description**: `notificationStatsRunnable` posts an updated notification every 2000ms. Continuous notification rebuilds cause unnecessary CPU wakeups, battery consumption, and main-thread overhead while the server is active.
- **Evidence**:
```java
    private final Runnable notificationStatsRunnable = new Runnable() {
        @Override
        public void run() {
            if (!isRunning() || server == null) return;
            updateNotificationStats();
            mainHandler.postDelayed(this, 2000);
        }
    };
```
- **Suggested Fix**: Increase the stats update interval to 5–10 seconds and only post notification updates when transfer rates or client counts change significantly.

### B-010: Unreliable `is.available()` Used as Asset Content-Length
- **Severity**: Medium
- **Category**: Bug / Performance
- **File**: `app/src/main/java/com/asdk/media/pouchstream/PouchServer.java:1023-1024`, `1034`
- **Description**: `handleStaticAssets` relies on `InputStream.available()` to set the Content-Length header for bundled web assets. Per Java specifications, `available()` is an estimate of unblocked bytes and does not guarantee the full asset length, risking truncated content delivery.
- **Evidence**:
```java
            InputStream is = context.getAssets().open("web/" + assetPath);
            String mime = StorageHelper.getMimeType(assetPath, "application/octet-stream");
            int available = is.available();
            Response res = newFixedLengthResponse(Response.Status.OK, mime, is, available);
```
- **Suggested Fix**: Use `AssetManager.openFd()` to obtain the precise descriptor length, or read the asset into a byte array before serving.

### B-011: Wildcard CORS Headers Exposing Authenticated Endpoints
- **Severity**: Medium
- **Category**: Security
- **File**: `app/src/main/java/com/asdk/media/pouchstream/PouchServer.java:1046-1049`
- **Description**: `addCorsHeaders` sets `Access-Control-Allow-Origin: *` while accepting `Authorization`. Websites loaded in any browser on the local network can issue cross-origin requests to read directory contents or initiate actions if the user is authenticated.
- **Evidence**:
```java
    private void addCorsHeaders(Response response) {
        response.addHeader("Access-Control-Allow-Origin", "*");
        response.addHeader("Access-Control-Allow-Methods", "GET, POST, OPTIONS, PUT, DELETE");
        response.addHeader("Access-Control-Allow-Headers", "Origin, X-Requested-With, Content-Type, Accept, Range, Authorization");
    }
```
- **Suggested Fix**: Validate incoming `Origin` headers against expected local network hostnames/IPs or restrict wildcard origins on mutating endpoints.

---

## Low

### B-012: Unchecked Foreground Service Start on Non-Standard Boot Actions
- **Severity**: Low
- **Category**: Lifecycle / Bug
- **File**: `app/src/main/java/com/asdk/media/pouchstream/BootReceiver.java:15`, `25-29`
- **Description**: `BootReceiver` triggers `startForegroundService` on `"android.intent.action.QUICKBOOT_POWERON"`. While standard `ACTION_BOOT_COMPLETED` is exempt from API 31+ background start restrictions, OEM-specific actions like `QUICKBOOT_POWERON` can throw `ForegroundServiceStartNotAllowedException` on certain devices.
- **Evidence**:
```java
        if (Intent.ACTION_BOOT_COMPLETED.equals(action)
                || Intent.ACTION_MY_PACKAGE_REPLACED.equals(action)
                || "android.intent.action.QUICKBOOT_POWERON".equals(action)) {
...
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    context.startForegroundService(svc);
```
- **Suggested Fix**: Wrap `startForegroundService` in a try-catch block for `ForegroundServiceStartNotAllowedException` on API 31+, or delegate boot initialization through `WorkManager`.

### B-013: Non-Looping Skip in `BoundedInputStream`
- **Severity**: Low
- **Category**: Bug
- **File**: `app/src/main/java/com/asdk/media/pouchstream/BoundedInputStream.java:55-65`
- **Description**: `BoundedInputStream.skip(n)` invokes `in.skip(toSkip)` once. If the underlying stream produces a partial skip (common in content resolver streams), `skip()` returns without consuming the remaining requested offset.
- **Evidence**:
```java
    @Override
    public long skip(long n) throws IOException {
        if (remaining <= 0 || n <= 0) {
            return 0;
        }
        long toSkip = Math.min(n, remaining);
        long skipped = in.skip(toSkip);
```
- **Suggested Fix**: Execute `in.skip()` in a loop and fall back to reading into a discard buffer if `skip()` returns zero before satisfying the requested count.

---

## Not Verified

- **WakeLock retention without timeout during OS Doze mode**: `ServerService` acquires `PowerManager.PARTIAL_WAKE_LOCK` with `@SuppressLint("WakelockTimeout")` without an explicit timeout. Verifying whether aggressive OEM battery-management daemons terminate the process during extended deep sleep requires on-device hardware testing.

---

## Areas Reviewed

- `app/src/main/java/com/asdk/media/pouchstream/PouchServer.java` (Server routes, request dispatch, auth, streaming, zip, upload, CORS)
- `app/src/main/java/com/asdk/media/pouchstream/ServerService.java` (Foreground service, wake/Wi-Fi locks, notification, lifecycle)
- `app/src/main/java/com/asdk/media/pouchstream/StorageHelper.java` (SAF tree traversal, path safety checks, directory listing, signature computation)
- `app/src/main/java/com/asdk/media/pouchstream/BoundedInputStream.java` (HTTP range stream bounds limiting)
- `app/src/main/java/com/asdk/media/pouchstream/WebThumbnailCache.java` (Thumbnail caching, concurrency locks, semaphores)
- `app/src/main/java/com/asdk/media/pouchstream/NetworkUtils.java` (IPv4 address discovery and interface resolution)
- `app/src/main/java/com/asdk/media/pouchstream/BootReceiver.java` (Boot and restart broadcast receiver)
- `app/src/main/java/com/asdk/media/pouchstream/KickAwareInputStream.java` (Client kick disconnect detection)
- `app/src/main/java/com/asdk/media/pouchstream/CountingInputStream.java` (Network byte transfer counter)
- `app/src/main/java/com/asdk/media/pouchstream/SettingsActivity.java` (Preferences and configuration)
- `app/src/main/AndroidManifest.xml` (Permissions, foreground service types, backup rules)
