package name.krot.adbsshtunnel;

import java.util.HashMap;
import java.util.Map;

/** NSD generations and the last published loopback port. Guarded by AdbDiscovery. */
final class WirelessSightings {
    static final class Sighting {
        final String key;
        private final long sequence;
        private int fallbackFor;
        private int probesLeft = 4; // Initial STLS and the existing 1/2/4 s retry window.

        private Sighting(String key, long sequence) {
            this.key = key;
            this.sequence = sequence;
        }
    }

    private final Map<String, Sighting> live = new HashMap<>();
    private final WirelessEndpoint endpoint = new WirelessEndpoint();
    private long next, accepted;
    private String publishedKey;
    private int publishedPort;
    private boolean announced;
    private boolean recheck;

    void listenerProbe(int port, boolean ok) {
        if (port > 0 && port == publishedPort) recheck = !ok;
    }

    Sighting found(String key) {
        Sighting sighting = new Sighting(key, ++next);
        live.put(key, sighting);
        return sighting;
    }

    boolean current(Sighting sighting) {
        // An older retry (even under another name) cannot undo a replacement.
        return sighting.sequence >= accepted && live.get(sighting.key) == sighting;
    }

    boolean duplicate(Sighting sighting, int port) {
        // Found has no reliable port. Deduplicate only after resolving it, and
        // never reuse a verification across a lost/found boundary.
        if (!current(sighting) || !announced || recheck || port != publishedPort
                || !sighting.key.equals(publishedKey)) return false;
        accepted = sighting.sequence;
        return true;
    }

    boolean verified(Sighting sighting, int port) {
        if (!current(sighting)) return false;
        boolean changed = port != publishedPort || recheck;
        recheck = false;
        accepted = sighting.sequence;
        publishedKey = sighting.key;
        publishedPort = port;
        announced = true;
        endpoint.verified(publishedKey, port);
        return changed;
    }

    // One check of the last good port per replacement, not per retry.
    int previous(Sighting sighting, int rejectedPort) {
        if (!current(sighting) || publishedPort == 0) return 0;
        if (rejectedPort == publishedPort) return publishedPort;
        if (sighting.fallbackFor != 0 || sighting.probesLeft == 0) return 0;
        --sighting.probesLeft;
        sighting.fallbackFor = rejectedPort;
        return publishedPort;
    }

    boolean takeProbe(Sighting sighting, int port, int attempt) {
        // Rechecking the last good port spends one of the existing probes.
        // Resolve at every retry, but save a final probe for a late cache update.
        if (sighting.probesLeft == 0 || (sighting.probesLeft == 1 && attempt < 3)) return false;
        if (attempt == 1 && port == sighting.fallbackFor) return false;
        --sighting.probesLeft;
        return true;
    }

    boolean failed(Sighting sighting, int previous, boolean stillVerified) {
        if (stillVerified || !current(sighting) || previous == 0 || previous != publishedPort) return false;
        accepted = sighting.sequence;
        endpoint.clear();
        forgetPort();
        return true;
    }

    WirelessEndpoint.Check lost(String key) {
        live.remove(key);
        WirelessEndpoint.Check check = endpoint.lost(key);
        if (check != null) announced = false;
        return check;
    }

    boolean revoke(WirelessEndpoint.Check check, boolean verified) {
        if (!endpoint.revoke(check, verified)) return false;
        forgetPort();
        return true;
    }

    private void forgetPort() {
        announced = false;
        publishedKey = null;
        publishedPort = 0;
        recheck = false;
    }

    void clear() {
        live.clear();
        endpoint.clear();
        forgetPort();
    }
}
