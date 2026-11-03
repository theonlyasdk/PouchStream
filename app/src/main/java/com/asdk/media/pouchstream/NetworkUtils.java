package com.asdk.media.pouchstream;

import android.content.Context;
import android.net.ConnectivityManager;
import android.net.NetworkCapabilities;

import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Enumeration;
import java.util.List;

public class NetworkUtils {

    public static class NetworkAddress {
        public final String address;
        public final String label;
        public final String interfaceName;

        public NetworkAddress(String address, String label, String interfaceName) {
            this.address = address;
            this.label = label;
            this.interfaceName = interfaceName;
        }

        public String getDisplayUrl(int port) {
            return "http://" + address + ":" + port;
        }

        public String getDisplayLabel() {
            return label + ": " + address;
        }

        @Override
        public boolean equals(Object o) {
            if (this == o) {
                return true;
            }
            if (o == null || getClass() != o.getClass()) {
                return false;
            }
            NetworkAddress that = (NetworkAddress) o;
            return address.equals(that.address);
        }

        @Override
        public int hashCode() {
            return address.hashCode();
        }
    }

    private static final String[] LOOPBACK_PREFIXES = {"127.", "0."};
    private static final String LINK_LOCAL_PREFIX = "169.254.";

    // Interface name prefixes for classification (order matters for priority)
    private static final String[][] INTERFACE_CLASSIFICATIONS = {
            {"wlan", "Wi-Fi"},
            {"eth", "Ethernet"},
            {"ap", "Hotspot"},
            {"rndis", "USB"},
            {"usb", "USB"},
            {"tiwlan", "Wi-Fi"},
            {"swlan", "Wi-Fi"},
    };

    // Prefixes to filter out (VPN, cellular, etc.)
    private static final String[] FILTERED_PREFIXES = {
            "tun",   // VPN
            "ppp",   // VPN / mobile data
            "tap",   // VPN
            "rmnet", // Cellular (Qualcomm)
            "ccmni", // Cellular (MediaTek)
            "pdp",   // Cellular (Samsung/Exynos)
            "rgby",  // Cellular
            "dummy", // Virtual
            "v4-wlan", // Virtual Wi-Fi
            "radio", // Radio interface
    };

    private static boolean isLoopback(String hostAddress) {
        if (hostAddress == null) {
            return true;
        }
        for (String prefix : LOOPBACK_PREFIXES) {
            if (hostAddress.startsWith(prefix)) {
                return true;
            }
        }
        return false;
    }

    private static boolean isLinkLocal(String hostAddress) {
        return hostAddress != null && hostAddress.startsWith(LINK_LOCAL_PREFIX);
    }

    private static boolean isFilteredInterface(String name) {
        for (String prefix : FILTERED_PREFIXES) {
            if (name.startsWith(prefix)) {
                return true;
            }
        }
        return false;
    }

    private static String classifyInterface(String name) {
        for (String[] classification : INTERFACE_CLASSIFICATIONS) {
            if (name.startsWith(classification[0])) {
                return classification[1];
            }
        }
        return null;
    }

    /**
     * Enumerates all local IPv4 addresses, filtering out loopback, VPN, cellular,
     * and link-local addresses. Returns labeled addresses sorted by priority:
     * Wi-Fi > Ethernet > Hotspot > USB > Other.
     */
    public static List<NetworkAddress> getAllLocalIpv4Addresses() {
        List<NetworkAddress> result = new ArrayList<>();
        try {
            Enumeration<NetworkInterface> interfaces = NetworkInterface.getNetworkInterfaces();
            while (interfaces.hasMoreElements()) {
                NetworkInterface intf = interfaces.nextElement();
                if (intf.isLoopback() || !intf.isUp()) {
                    continue;
                }

                String name = intf.getName().toLowerCase();
                if (isFilteredInterface(name)) {
                    continue;
                }

                String label = classifyInterface(name);
                // Skip unknown interfaces (likely not routable to LAN clients)
                if (label == null) {
                    continue;
                }

                for (InetAddress addr : Collections.list(intf.getInetAddresses())) {
                    if (addr instanceof Inet4Address && !addr.isLoopbackAddress()) {
                        String host = addr.getHostAddress();
                        if (host != null && !isLoopback(host) && !isLinkLocal(host)) {
                            result.add(new NetworkAddress(host, label, intf.getName()));
                        }
                    }
                }
            }
        } catch (Exception ignored) {
        }

        // Deduplicate by address (keep the first/labeled one)
        List<NetworkAddress> deduped = new ArrayList<>();
        for (NetworkAddress na : result) {
            boolean dup = false;
            for (NetworkAddress existing : deduped) {
                if (existing.address.equals(na.address)) {
                    dup = true;
                    break;
                }
            }
            if (!dup) {
                deduped.add(na);
            }
        }

        // Sort by priority: Wi-Fi first, then Ethernet, Hotspot, USB, other
        Collections.sort(deduped, new Comparator<NetworkAddress>() {
            @Override
            public int compare(NetworkAddress a, NetworkAddress b) {
                return Integer.compare(priorityOf(a.label), priorityOf(b.label));
            }
        });

        return deduped;
    }

    private static int priorityOf(String label) {
        switch (label) {
            case "Wi-Fi": return 0;
            case "Ethernet": return 1;
            case "Hotspot": return 2;
            case "USB": return 3;
            default: return 4;
        }
    }

    /**
     * Returns the best (most routable) local IPv4 address.
     * Falls back to 127.0.0.1 if nothing found.
     */
    public static String getBestLocalIpv4Address() {
        List<NetworkAddress> addresses = getAllLocalIpv4Addresses();
        if (!addresses.isEmpty()) {
            return addresses.get(0).address;
        }
        return "127.0.0.1";
    }

    /**
     * Legacy method for backward compatibility. Returns the best local IPv4 address.
     */
    public static String getLocalIpAddress(Context context) {
        return getBestLocalIpv4Address();
    }

    public static boolean isConnectedToNetwork(Context context) {
        try {
            ConnectivityManager cm = (ConnectivityManager) context.getSystemService(Context.CONNECTIVITY_SERVICE);
            if (cm != null) {
                NetworkCapabilities nc = cm.getNetworkCapabilities(cm.getActiveNetwork());
                if (nc != null) {
                    return nc.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                            || nc.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
                            || nc.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET);
                }
            }
        } catch (Exception ignored) {
        }
        return false;
    }
}
