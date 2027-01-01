package name.krot.adbsshtunnel;

import java.util.List;
import java.util.regex.Pattern;

/** Main-thread, in-memory hints only. Radio data is never an access decision. */
final class WifiRoam {
    private static final Pattern UNICAST = Pattern.compile("(?i)[0-9a-f][02468ace](:[0-9a-f]{2}){5}");
    private NetworkMonitor.Entry binding;
    private int band;
    private String bssid;
    private boolean gap;

    void bind(List<NetworkMonitor.Entry> entries) {
        NetworkMonitor.Entry next = null;
        for (NetworkMonitor.Entry entry : entries) {
            if (entry.kind != NetworkSettings.Kind.WIFI) continue;
            // WifiManager reports the primary connection, not a per-Network sample.
            if (next != null || !entry.decision.allowed || entry.handle == 0
                    || entry.interfaceName == null || entry.addresses.isEmpty()) {
                next = null;
                break;
            }
            next = entry;
        }
        if (binding == null || next == null
                || !NetworkMonitor.sameListenerNetworks(List.of(binding), List.of(next))) disconnected();
        binding = next;
    }

    void interrupted() {
        if (binding != null && (band != 0 || bssid != null)) gap = true;
    }

    void disconnected() {
        gap = false;
        band = 0;
        bssid = null;
    }

    boolean bound() { return binding != null; }

    boolean observe(String ssid, int ipv4, int frequency, String ap) {
        if (binding == null || ssid == null || !ssid.equals(binding.identity) || ipv4 == 0
                || !binding.addresses.contains(address(ipv4))) return false;
        int current = bandOf(frequency);
        if (ap == null || !UNICAST.matcher(ap).matches() || "02:00:00:00:00:00".equals(ap)
                || "00:00:00:00:00:00".equals(ap)) ap = null;
        boolean moved = gap || (band != 0 && current != 0 && band != current)
                || (bssid != null && ap != null && !bssid.equalsIgnoreCase(ap));
        // Preserve known values through redaction, but do not count one roam twice
        // if the other field becomes visible only after the transition.
        gap = false;
        if (moved || current != 0) band = current;
        if (moved || ap != null) bssid = ap;
        return moved;
    }

    private static int bandOf(int mhz) {
        if (mhz >= 2412 && mhz <= 2484) return 2;
        if (mhz >= 4900 && mhz < 5925) return 5;
        if (mhz >= 5935 && mhz <= 7115) return 6;
        return 0;
    }

    // WifiInfo.getIpAddress() uses little-endian IPv4.
    private static String address(int ip) {
        return (ip & 255) + "." + ((ip >>> 8) & 255) + "." + ((ip >>> 16) & 255) + "." + (ip >>> 24);
    }
}
