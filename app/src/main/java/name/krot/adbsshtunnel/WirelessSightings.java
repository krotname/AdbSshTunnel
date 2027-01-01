package name.krot.adbsshtunnel;

import java.util.HashMap;
import java.util.Map;

/** NSD generations and the last published loopback port. Guarded by AdbDiscovery. */
final class WirelessSightings {
    static final class Sighting {
        final String key;
        private final long sequence;
        private int fallbackFor;
        private boolean afterLoss;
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
    private boolean settling;

    // A new subscription has no trustworthy NSD key yet. Never infer one
    // from the previous network, even if its loopback endpoint still works.
    boolean retain(int port, boolean verified) {
        if (!verified || port < 1024 || port > 65535) return false;
        publishedPort = port;
        return true;
    }

    boolean hasPort() {
        return publishedPort != 0;
    }

    // Decide before close() clears the sightings, but notify only after teardown.
    Runnable subscriptionFailure(Runnable resubscribe, Runnable unavailable) {
        return hasPort() && !recheck ? resubscribe : unavailable;
    }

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

    enum Resolution { IGNORE, RETRY, PROBE }

    Resolution resolution(Sighting sighting, int hint, int port, int attempt) {
        if (!current(sighting)) return Resolution.IGNORE;
        if (port < 1024 || port > 65535) return Resolution.RETRY;
        // After handover even a hintless first result can be the old cached
        // port. Track its key for lost, but allow the cache time to catch up.
        if (publishedKey == null && port == publishedPort && !recheck) {
            verified(sighting, port);
            settling = true;
        }
        if (staleCache(sighting, hint, port)) {
            if (attempt < 3) return Resolution.RETRY;
            // Never keep a silent duplicate on the strength of the old STLS.
        } else if (duplicate(sighting, port)) return Resolution.IGNORE;
        return takeProbe(sighting, port, attempt) ? Resolution.PROBE : Resolution.RETRY;
    }

    boolean staleCache(Sighting sighting, int hint, int resolved) {
        // A found notification may carry a new port before resolve catches up.
        // Treat the hint as a reason to retry, never as a destination.
        return current(sighting) && publishedPort != 0
                && (publishedKey == null || (announced && sighting.key.equals(publishedKey)))
                && (settling || (hint >= 1024 && hint <= 65535 && hint != resolved))
                && resolved == publishedPort && !recheck;
    }

    boolean duplicate(Sighting sighting, int port) {
        // Found has no reliable port. Deduplicate only after resolving it, and
        // never reuse a verification across a lost/found boundary.
        if (!current(sighting) || recheck || port == 0 || port != publishedPort) return false;
        if (publishedKey == null || sighting.afterLoss) {
            // The handover or preceding lost check already verified this port.
            verified(sighting, port);
            return true;
        }
        if (!announced || !sighting.key.equals(publishedKey)) return false;
        accepted = sighting.sequence;
        return true;
    }

    boolean verified(Sighting sighting, int port) {
        if (!current(sighting)) return false;
        boolean changed = port != publishedPort || recheck;
        recheck = false;
        settling = false;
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
        if (sighting.afterLoss || sighting.fallbackFor != 0 || sighting.probesLeft == 0) return 0;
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

    boolean obsoleteLoss(String key, int port) {
        Sighting sighting = live.get(key);
        if (sighting != null && sighting.afterLoss && !announced) return true;
        return announced && key.equals(publishedKey) && port >= 1024 && port <= 65535
                && port != publishedPort && sighting != null && sighting.sequence == accepted;
    }

    Sighting recovery(String key) {
        Sighting sighting = live.get(key);
        return sighting != null && sighting.afterLoss && current(sighting) ? sighting : null;
    }

    WirelessEndpoint.Check lost(String key) {
        Sighting pending = live.remove(key);
        WirelessEndpoint.Check check = endpoint.lost(key);
        if (check != null) {
            announced = false;
            settling = false;
            // A late goodbye for the old instance can follow its replacement's
            // found. Invalidate old callbacks but allow one fresh resolution of
            // that name, without leapfrogging a later found on another network.
            if (pending != null && pending.sequence > accepted) {
                Sighting recovery = new Sighting(key, pending.sequence);
                recovery.afterLoss = true;
                live.put(key, recovery);
            }
        }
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
        settling = false;
    }

    void clear() {
        live.clear();
        endpoint.clear();
        forgetPort();
    }
}
