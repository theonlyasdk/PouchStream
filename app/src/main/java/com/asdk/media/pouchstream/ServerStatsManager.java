package com.asdk.media.pouchstream;

import android.os.SystemClock;
import android.text.TextUtils;

import org.json.JSONArray;
import org.json.JSONObject;

import java.net.InetAddress;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Queue;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Tracks connected clients, live transfer speeds, ring buffer of recent requests,
 * and session-level blocked IPs.
 */
public class ServerStatsManager {

    private static final int MAX_RECENT_REQUESTS = 100;
    private static final long RATE_WINDOW_MS = 2000L;
    private static final long ACTIVE_CLIENT_TIMEOUT_MS = 10000L;

    private static final Set<String> blockedIps = Collections.newSetFromMap(new ConcurrentHashMap<>());
    /** IP -> epoch millis until which new requests are refused (kick cooldown). */
    private static final Map<String, Long> kickedUntil = new ConcurrentHashMap<>();
    public static final long KICK_COOLDOWN_MS = 20000L;
    private static final Map<String, ClientInfo> clients = new ConcurrentHashMap<>();
    private static final LinkedList<RequestRecord> recentRequests = new LinkedList<>();
    private static final Object REQUEST_LOCK = new Object();

    private static final Queue<TransferSample> globalSamples = new ConcurrentLinkedQueue<>();
    private static final AtomicLong globalTotalBytes = new AtomicLong(0);
    private static final AtomicLong globalTotalRequests = new AtomicLong(0);
    private static volatile long serverStartTime = System.currentTimeMillis();

    private static final ExecutorService dnsExecutor = Executors.newFixedThreadPool(2);

    public static class TransferSample {
        public final long timestamp;
        public final long bytes;

        public TransferSample(long timestamp, long bytes) {
            this.timestamp = timestamp;
            this.bytes = bytes;
        }
    }


    public static class RequestRecord {
        public final long timestamp;
        public final String ip;
        public final long bytesSent;
        public final long durationMs;
        public final String method;
        public final String path;
        public final int statusCode;
        public final String userAgent;

        public RequestRecord(long timestamp, String ip, String method, String path,
                             int statusCode, long bytesSent, long durationMs, String userAgent) {
            this.timestamp = timestamp;
            this.ip = ip != null ? ip : "Unknown";
            this.method = method != null ? method : "GET";
            this.path = path != null ? path : "/";
            this.statusCode = statusCode;
            this.bytesSent = bytesSent;
            this.durationMs = durationMs;
            this.userAgent = userAgent != null ? userAgent : "";
        }

        public JSONObject toJson() {
            JSONObject obj = new JSONObject();
            try {
                obj.put("timestamp", timestamp);
                obj.put("ip", ip);
                obj.put("method", method);
                obj.put("path", path);
                obj.put("statusCode", statusCode);
                obj.put("bytesSent", bytesSent);
                obj.put("bytesSentFormatted", formatBytes(bytesSent));
                obj.put("durationMs", durationMs);
                obj.put("userAgent", userAgent);
            } catch (Exception ignored) {}
            return obj;
        }
    }

    public static class ClientInfo {
        public final String ip;
        public volatile String hostname;
        public volatile String deviceGuess;
        public volatile String userAgent;
        public volatile long firstSeen;
        public volatile long lastSeen;
        public volatile String currentPath;
        public final AtomicLong totalBytes = new AtomicLong(0);
        public final AtomicLong totalRequests = new AtomicLong(0);
        private final Queue<TransferSample> clientSamples = new ConcurrentLinkedQueue<>();

        public ClientInfo(String ip, String userAgent) {
            this.ip = ip;
            this.userAgent = userAgent != null ? userAgent : "";
            this.deviceGuess = guessDevice(this.userAgent, ip);
            this.hostname = ip;
            long now = System.currentTimeMillis();
            this.firstSeen = now;
            this.lastSeen = now;
            this.currentPath = "/";
            resolveHostnameAsync(ip);
        }

        private void resolveHostnameAsync(String ip) {
            if ("127.0.0.1".equals(ip) || "::1".equals(ip) || "localhost".equalsIgnoreCase(ip)) {
                this.hostname = "localhost";
                return;
            }
            dnsExecutor.execute(() -> {
                try {
                    InetAddress addr = InetAddress.getByName(ip);
                    String host = addr.getHostName();
                    if (!TextUtils.isEmpty(host) && !host.equals(ip)) {
                        this.hostname = host;
                    }
                } catch (Exception ignored) {}
            });
        }

        public void recordBytes(long bytes) {
            if (bytes <= 0) {
                return;
            }
            long now = System.currentTimeMillis();
            totalBytes.addAndGet(bytes);
            clientSamples.add(new TransferSample(now, bytes));
            pruneSamples(clientSamples, now);
        }

        public double getTransferRateBytesPerSec() {
            long now = System.currentTimeMillis();
            pruneSamples(clientSamples, now);
            long bytesInWindow = 0;
            for (TransferSample s : clientSamples) {
                if (now - s.timestamp <= RATE_WINDOW_MS) {
                    bytesInWindow += s.bytes;
                }
            }
            return (double) bytesInWindow / (RATE_WINDOW_MS / 1000.0);
        }

        public boolean isActive() {
            return (System.currentTimeMillis() - lastSeen) < ACTIVE_CLIENT_TIMEOUT_MS;
        }

        public JSONObject toJson() {
            JSONObject obj = new JSONObject();
            try {
                obj.put("ip", ip);
                obj.put("hostname", hostname);
                obj.put("device", deviceGuess);
                obj.put("userAgent", userAgent);
                obj.put("firstSeen", firstSeen);
                obj.put("lastSeen", lastSeen);
                obj.put("lastSeenAgoSeconds", Math.max(0, (System.currentTimeMillis() - lastSeen) / 1000));
                obj.put("isActive", isActive());
                obj.put("currentFile", currentPath);
                double rate = getTransferRateBytesPerSec();
                obj.put("transferRate", Math.round(rate));
                obj.put("transferRateFormatted", formatSpeed(rate));
                obj.put("totalServed", totalBytes.get());
                obj.put("totalServedFormatted", formatBytes(totalBytes.get()));
                obj.put("totalRequests", totalRequests.get());
                obj.put("isBlocked", isIpBlocked(ip));
            } catch (Exception ignored) {}
            return obj;
        }
    }


    private static void pruneSamples(Queue<TransferSample> queue, long now) {
        while (!queue.isEmpty()) {
            TransferSample s = queue.peek();
            if (s != null && now - s.timestamp > RATE_WINDOW_MS + 1000L) {
                queue.poll();
            } else {
                break;
            }
        }
    }

    public static void startSession() {
        serverStartTime = System.currentTimeMillis();
    }

    public static void reset() {
        clients.clear();
        globalSamples.clear();
        globalTotalBytes.set(0);
        globalTotalRequests.set(0);
        synchronized (REQUEST_LOCK) {
            recentRequests.clear();
        }
        serverStartTime = System.currentTimeMillis();
    }

    // --- Blocked IPs ---
    public static boolean isIpBlocked(String ip) {
        if (ip == null) {
            return false;
        }
        return blockedIps.contains(ip.trim());
    }


    public static void blockIp(String ip) {
        if (ip != null && !ip.trim().isEmpty()) {
            blockedIps.add(ip.trim());
            AppLogger.log("ServerStats", "IP blocked: " + ip.trim());
        }
    }

    public static void unblockIp(String ip) {
        if (ip != null) {
            blockedIps.remove(ip.trim());
            AppLogger.log("ServerStats", "IP unblocked: " + ip.trim());
        }
    }

    public static Set<String> getBlockedIps() {
        return Collections.unmodifiableSet(blockedIps);
    }

    public static void clearBlockedIps() {
        blockedIps.clear();
    }

    // --- Kicked clients (temporary disconnect) ---
    /**
     * Disconnects a client for a short cooldown without banning them. Active
     * streams abort on the next read, and every request in the meantime gets
     * 403 with Retry-After. After the cooldown the IP may connect again.
     */
    public static void kickIp(String ip, long cooldownMs) {
        if (ip == null || ip.trim().isEmpty()) {
            return;
        }
        String cleanIp = ip.trim();
        kickedUntil.put(cleanIp, System.currentTimeMillis() + Math.max(1000L, cooldownMs));
        clients.remove(cleanIp);
        AppLogger.log("ServerStats", "IP kicked: " + cleanIp + " (" + cooldownMs + "ms)");
    }

    public static boolean isIpKicked(String ip) {
        return getKickRemainingMs(ip) > 0;
    }

    public static long getKickRemainingMs(String ip) {
        if (ip == null) {
            return 0;
        }
        String cleanIp = ip.trim();
        Long until = kickedUntil.get(cleanIp);
        if (until == null) {
            return 0;
        }
        long remaining = until - System.currentTimeMillis();
        if (remaining <= 0) {
            kickedUntil.remove(cleanIp, until);
            return 0;
        }
        return remaining;
    }

    public static void clearKicked() {
        kickedUntil.clear();
    }

    // --- Client & Request Tracking ---
    public static ClientInfo getOrCreateClient(String ip, String userAgent) {
        if (ip == null || ip.isEmpty()) {
            ip = "Unknown";
        }
        final String cleanIp = ip.trim();
        return clients.computeIfAbsent(cleanIp, k -> new ClientInfo(cleanIp, userAgent));
    }


    public static void recordRequestStart(String ip, String userAgent, String method, String path) {
        if (ip == null) {
            ip = "Unknown";
        }
        ClientInfo client = getOrCreateClient(ip, userAgent);
        client.lastSeen = System.currentTimeMillis();
        if (userAgent != null && !userAgent.isEmpty() && TextUtils.isEmpty(client.userAgent)) {
            client.userAgent = userAgent;
            client.deviceGuess = guessDevice(userAgent, client.ip);
        }
        if (path != null && !"/api/poll".equals(path)) {
            client.currentPath = path;
        }
        client.totalRequests.incrementAndGet();
        globalTotalRequests.incrementAndGet();
    }

    public static void recordBytesTransferred(String ip, long bytes) {
        if (bytes <= 0) {
            return;
        }
        long now = System.currentTimeMillis();
        globalTotalBytes.addAndGet(bytes);
        globalSamples.add(new TransferSample(now, bytes));
        pruneSamples(globalSamples, now);

        if (ip != null) {
            ClientInfo client = clients.get(ip.trim());
            if (client != null) {
                client.recordBytes(bytes);
            }
        }
    }


    public static void recordRequestComplete(String ip, String userAgent, String method, String path,
                                          int statusCode, long bytesSent, long durationMs) {
        if (ip == null) {
            ip = "Unknown";
        }
        recordBytesTransferred(ip, bytesSent);

        if ("/api/poll".equals(path)) {
            return;
        }

        RequestRecord record = new RequestRecord(
                System.currentTimeMillis(), ip, method, path, statusCode, bytesSent, durationMs, userAgent);

        synchronized (REQUEST_LOCK) {
            recentRequests.addFirst(record);
            while (recentRequests.size() > MAX_RECENT_REQUESTS) {
                recentRequests.removeLast();
            }
        }
    }

    public static double getGlobalTransferRateBytesPerSec() {
        long now = System.currentTimeMillis();
        pruneSamples(globalSamples, now);
        long bytesInWindow = 0;
        for (TransferSample s : globalSamples) {
            if (now - s.timestamp <= RATE_WINDOW_MS) {
                bytesInWindow += s.bytes;
            }
        }
        return (double) bytesInWindow / (RATE_WINDOW_MS / 1000.0);
    }


    public static String getGlobalTransferRateFormatted() {
        return formatSpeed(getGlobalTransferRateBytesPerSec());
    }


    public static int getActiveClientsCount() {
        int count = 0;
        long now = System.currentTimeMillis();
        for (ClientInfo client : clients.values()) {
            if (now - client.lastSeen < ACTIVE_CLIENT_TIMEOUT_MS) {
                count++;
            }
        }
        return count;
    }


    public static List<ClientInfo> getAllClients() {
        List<ClientInfo> list = new ArrayList<>(clients.values());
        final long now = System.currentTimeMillis();
        Collections.sort(list, (a, b) -> {
            boolean aActive = (now - a.lastSeen) < ACTIVE_CLIENT_TIMEOUT_MS;
            boolean bActive = (now - b.lastSeen) < ACTIVE_CLIENT_TIMEOUT_MS;
            if (aActive != bActive) {
                return aActive ? -1 : 1;
            }
            int timeCmp = Long.compare(b.lastSeen, a.lastSeen);
            if (timeCmp != 0) {
                return timeCmp;
            }
            return a.ip.compareTo(b.ip);
        });
        return list;
    }

    public static List<RequestRecord> getRecentRequests() {
        synchronized (REQUEST_LOCK) {
            return new ArrayList<>(recentRequests);
        }
    }

    public static long getGlobalTotalBytes() {
        return globalTotalBytes.get();
     }

    public static long getGlobalTotalRequests() {
        return globalTotalRequests.get();
    }

    public static long getUptimeSeconds() {
        return Math.max(0, (System.currentTimeMillis() - serverStartTime) / 1000);
    }

    // --- JSON Response for /api/stats ---
    public static JSONObject getStatsJson() {
        JSONObject obj = new JSONObject();
        try {
            double rate = getGlobalTransferRateBytesPerSec();
            long totalBytes = globalTotalBytes.get();
            obj.put("activeClients", getActiveClientsCount());
            obj.put("totalClientsSeen", clients.size());
            obj.put("currentTransferRate", Math.round(rate));
            obj.put("currentTransferRateFormatted", formatSpeed(rate));
            obj.put("totalBytesServed", totalBytes);
            obj.put("totalBytesServedFormatted", formatBytes(totalBytes));
            obj.put("totalRequests", globalTotalRequests.get());
            obj.put("uptimeSeconds", getUptimeSeconds());

            JSONArray clientsArr = new JSONArray();
            for (ClientInfo c : getAllClients()) {
                clientsArr.put(c.toJson());
            }
            obj.put("clients", clientsArr);

            JSONArray blockedArr = new JSONArray();
            for (String b : blockedIps) {
                blockedArr.put(b);
            }
            obj.put("blockedIps", blockedArr);

            JSONArray requestsArr = new JSONArray();
            for (RequestRecord r : getRecentRequests()) {
                requestsArr.put(r.toJson());
            }
            obj.put("recentRequests", requestsArr);
        } catch (Exception ignored) {}
        return obj;
    }


    // --- Utilities ---
    public static String guessDevice(String ua, String ip) {
        if ("127.0.0.1".equals(ip) || "::1".equals(ip) || "localhost".equalsIgnoreCase(ip)) {
            return "Local Device";
        }
        if (ua == null || ua.trim().isEmpty()) {
            return "Unknown device";
        }
        String lower = ua.toLowerCase(Locale.US);

        String os = "Device";
        if (lower.contains("windows")) {
            os = "Windows";
        }
        else if (lower.contains("iphone")) {
            os = "iPhone";
        }
        else if (lower.contains("ipad")) {
            os = "iPad";
        }
        else if (lower.contains("macintosh") || lower.contains("mac os")) {
            os = "macOS";
        }
        else if (lower.contains("android")) {
            os = "Android";
        }
        else if (lower.contains("cros")) {
            os = "ChromeOS";
        }
        else if (lower.contains("linux")) {
            os = "Linux";
        }
        else if (lower.contains("tizen") || lower.contains("smart-tv") || lower.contains("web0s")) {
            os = "Smart TV";
        }

        String client = "";
        if (lower.contains("vlc")) {
            client = "VLC";
        }
        else if (lower.contains("mpv")) {
            client = "mpv";
        }
        else if (lower.contains("kodi")) {
            client = "Kodi";
        }
        else if (lower.contains("edg/")) {
            client = "Edge";
        }
        else if (lower.contains("chrome/") && !lower.contains("edg/")) {
            client = "Chrome";
        }
        else if (lower.contains("firefox/")) {
            client = "Firefox";
        }
        else if (lower.contains("safari/") && !lower.contains("chrome/")) {
            client = "Safari";
        }
        else if (lower.contains("curl")) {
            client = "cURL";
        }
        else if (lower.contains("python")) {
            client = "Python";
        }

        if (!client.isEmpty()) {
            return os + " \u2022 " + client;
        }
        return os;
    }

    public static String formatSpeed(double bytesPerSec) {
        if (bytesPerSec < 1024) {
            return String.format(Locale.US, "%.0f B/s", bytesPerSec);
        } else if (bytesPerSec < 1024 * 1024) {
            return String.format(Locale.US, "%.1f KB/s", bytesPerSec / 1024.0);
        } else {
            return String.format(Locale.US, "%.1f MB/s", bytesPerSec / (1024.0 * 1024.0));
        }
    }


    public static String formatBytes(long bytes) {
        if (bytes < 1024) {
            return bytes + " B";
        } else if (bytes < 1024 * 1024) {
            return String.format(Locale.US, "%.1f KB", bytes / 1024.0);
        } else if (bytes < 1024 * 1024 * 1024) {
            return String.format(Locale.US, "%.1f MB", bytes / (1024.0 * 1024.0));
        } else {
            return String.format(Locale.US, "%.2f GB", bytes / (1024.0 * 1024.0 * 1024.0));
        }
    }
}
