package name.krot.adbsshtunnel;

import java.util.List;
import java.util.Set;
import org.junit.Test;
import static org.junit.Assert.*;

public final class NetworkMonitorTest {
    private static NetworkMonitor.Entry entry(String identity, NetworkPolicy policy) {
        return new NetworkMonitor.Entry(NetworkSettings.Kind.BLUETOOTH, identity, "Bluetooth PAN", identity, 1L,
            List.of("192.168.44.1"), policy.decide(identity));
    }

    @Test public void replacesAnEntryWhenOnlyTheDecisionChanged() {
        NetworkMonitor.Entry blocked = entry("bnep0", new NetworkPolicy(
            NetworkPolicy.Mode.ALLOWLIST, Set.of(), Set.of()));
        NetworkMonitor.Entry allowed = entry("bnep0", new NetworkPolicy(
            NetworkPolicy.Mode.ALLOWLIST, Set.of("bnep0"), Set.of()));
        assertFalse(NetworkMonitor.sameEntries(List.of(blocked), List.of(allowed)));
    }

    @Test public void keepsIdenticalEntries() {
        NetworkPolicy policy = new NetworkPolicy(NetworkPolicy.Mode.ALLOWLIST, Set.of("bnep0"), Set.of());
        assertTrue(NetworkMonitor.sameEntries(List.of(entry("bnep0", policy)), List.of(entry("bnep0", policy))));
    }
}
