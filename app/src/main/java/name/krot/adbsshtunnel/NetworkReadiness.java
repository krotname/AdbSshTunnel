package name.krot.adbsshtunnel;

import java.util.List;

/** A rule permits a name. Only a fresh service observation permits a listener. */
public final class NetworkReadiness {
    public static final String DENIED = "SSH closed: no allowed network. Check lists and Android permissions";
    public static final String EMPTY = "No available Wi-Fi, mobile or Bluetooth network";
    public static final String BACKGROUND = "Wi-Fi name unavailable to background service";
    public static final String UNKNOWN = "Network identity unavailable";
    public static final String NO_ADDRESS = "Permitted network has no usable address";
    public static final String STALE = "Service has not verified this network";
    private NetworkReadiness() { }

    /** Called only after listener selection yielded no usable network. */
    public static String closed(List<NetworkMonitor.Entry> entries, boolean foregroundOnly) {
        if (entries.isEmpty()) return EMPTY;
        boolean unidentified = false, unidentifiedWifi = false;
        for (NetworkMonitor.Entry entry : entries) {
            if (entry.decision.allowed) return NO_ADDRESS;
            if (entry.decision.reason == NetworkPolicy.Reason.UNKNOWN) {
                unidentified = true;
                if (entry.kind == NetworkSettings.Kind.WIFI) unidentifiedWifi = true;
            }
        }
        if (unidentifiedWifi) return foregroundOnly ? BACKGROUND : "Open the app to identify Wi-Fi";
        return unidentified ? UNKNOWN : DENIED;
    }

    /** Presentation only. Never forward the screen SSID to the service. */
    public static String display(String service, List<NetworkMonitor.Entry> visible) {
        if (DENIED.equals(service) || EMPTY.equals(service)) {
            for (NetworkMonitor.Entry entry : visible) {
                if (entry.decision.allowed) return entry.addresses.isEmpty() ? NO_ADDRESS : STALE;
            }
        }
        return service;
    }

    public static int diagnosticReason(String state, List<NetworkMonitor.Entry> visible) {
        return UiText.networkReason(display(state, visible));
    }

    public static boolean permissionGranted(int[] results) {
        for (int result : results) if (result == android.content.pm.PackageManager.PERMISSION_GRANTED) return true;
        return false;
    }

    public static boolean canReobserve(boolean running, boolean pending, boolean special,
                                       List<NetworkMonitor.Entry> current) {
        return !running && !pending && !special && NetworkMonitor.listenerNetworks(current).isEmpty();
    }
}
