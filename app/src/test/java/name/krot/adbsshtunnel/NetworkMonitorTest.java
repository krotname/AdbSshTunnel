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

    private static NetworkMonitor.Entry wifi(String identity, long handle, String address, NetworkPolicy policy) {
        return new NetworkMonitor.Entry(NetworkSettings.Kind.WIFI, identity, identity, "wlan0", handle,
            List.of(address), policy.decide(identity));
    }

    @Test public void ignoresDeniedNetworksWhenSelectingListeners() {
        NetworkPolicy policy = new NetworkPolicy(NetworkPolicy.Mode.ALLOWLIST, Set.of("home"), Set.of());
        NetworkMonitor.Entry home = wifi("home", 5L, "192.0.2.5", policy);
        NetworkMonitor.Entry denied = entry("bnep0", policy);
        NetworkMonitor.Entry otherDenied = entry("bnep1", policy);
        List<NetworkMonitor.Entry> listeners = NetworkMonitor.listenerNetworks(List.of(home));
        assertTrue(NetworkMonitor.sameListenerNetworks(listeners,
            NetworkMonitor.listenerNetworks(List.of(denied, home))));
        assertTrue(NetworkMonitor.sameListenerNetworks(listeners,
            NetworkMonitor.listenerNetworks(List.of(otherDenied, home))));
    }

    @Test public void replacesListenersAfterHandoffWithTheSameAddress() {
        NetworkPolicy policy = new NetworkPolicy(NetworkPolicy.Mode.ALLOWLIST, Set.of("home", "guest"), Set.of());
        List<NetworkMonitor.Entry> before = List.of(wifi("home", 5L, "192.0.2.5", policy));
        List<NetworkMonitor.Entry> after = List.of(wifi("guest", 5L, "192.0.2.5", policy));
        assertFalse(NetworkMonitor.sameListenerNetworks(
            NetworkMonitor.listenerNetworks(before), NetworkMonitor.listenerNetworks(after)));
    }

    @Test public void removesListenerWhenPolicyRevokesAnActiveNetwork() {
        NetworkPolicy allowed = new NetworkPolicy(NetworkPolicy.Mode.ALLOWLIST, Set.of("home"), Set.of());
        NetworkPolicy revoked = new NetworkPolicy(NetworkPolicy.Mode.ALLOWLIST, Set.of("home"), Set.of("home"));
        List<NetworkMonitor.Entry> before = List.of(wifi("home", 5L, "192.0.2.5", allowed));
        List<NetworkMonitor.Entry> after = List.of(wifi("home", 5L, "192.0.2.5", revoked));
        assertTrue(NetworkMonitor.listenerNetworks(after).isEmpty());
        assertFalse(NetworkMonitor.sameListenerNetworks(
            NetworkMonitor.listenerNetworks(before), NetworkMonitor.listenerNetworks(after)));
    }

    @Test public void keepsIdenticalEntries() {
        NetworkPolicy policy = new NetworkPolicy(NetworkPolicy.Mode.ALLOWLIST, Set.of("bnep0"), Set.of());
        assertTrue(NetworkMonitor.sameEntries(List.of(entry("bnep0", policy)), List.of(entry("bnep0", policy))));
    }

    @Test public void sameListenerSurvivesRoamingInBothDirections() {
        NetworkPolicy policy = new NetworkPolicy(NetworkPolicy.Mode.ALLOWLIST, Set.of("lab"), Set.of());
        List<NetworkMonitor.Entry> first = List.of(wifi("lab", 5L, "192.0.2.5", policy));
        List<NetworkMonitor.Entry> next = List.of(wifi("lab", 5L, "192.0.2.5", policy));
        WifiRoam roam = new WifiRoam();
        roam.bind(first);
        assertFalse(roam.observe("lab", 0x050200c0, 2412, null));
        roam.bind(next);
        assertTrue(roam.observe("lab", 0x050200c0, 5180, null));
        roam.bind(first);
        assertTrue(roam.observe("lab", 0x050200c0, 2462, null));
        assertTrue(NetworkMonitor.sameListenerNetworks(
                NetworkMonitor.listenerNetworks(first), NetworkMonitor.listenerNetworks(next)));
    }

    @Test public void losingOrReplacingTheWifiBindingDropsTheRadioBaseline() {
        NetworkPolicy policy = new NetworkPolicy(NetworkPolicy.Mode.ALLOWLIST, Set.of("lab", "other"), Set.of());
        NetworkPolicy denied = new NetworkPolicy(NetworkPolicy.Mode.ALLOWLIST, Set.of(), Set.of());
        NetworkMonitor.Entry active = wifi("lab", 5L, "192.0.2.5", policy);
        WifiRoam roam = new WifiRoam();
        for (List<NetworkMonitor.Entry> change : List.of(
                List.<NetworkMonitor.Entry>of(), List.of(entry("bnep0", policy)),
                List.of(wifi("lab", 5L, "192.0.2.5", denied)),
                List.of(active, wifi("lab", 6L, "192.0.2.6", policy)),
                List.of(wifi("other", 5L, "192.0.2.5", policy)),
                List.of(wifi("lab", 6L, "192.0.2.5", policy)),
                List.of(wifi("lab", 5L, "192.0.2.6", policy)),
                List.of(new NetworkMonitor.Entry(NetworkSettings.Kind.WIFI, "lab", "Wi-Fi",
                        "wlan1", 5L, active.addresses, policy.decide("lab"))))) {
            roam.bind(List.of(active));
            assertFalse(roam.observe("lab", 0x050200c0, 2412, null));
            roam.bind(change);
            assertFalse(roam.observe("lab", 0x050200c0, 5180, null));
            roam.bind(List.of(active));
            assertFalse(roam.observe("lab", 0x050200c0, 5180, null));
            roam.bind(List.of());
        }
    }

    @Test public void losingAnUnrelatedNetworkKeepsTheWifiProof() {
        DistributionApi.WifiProof proof = new DistributionApi.WifiProof() {
            @Override public String identity(long handle, String iface, List<String> addresses, long now) {
                return "home";
            }
            @Override public long expiresAt() { return 1000; }
            @Override public long networkHandle() { return 42L; }
        };
        assertFalse(NetworkMonitor.shouldInvalidateWifiProof(proof, 7L));
        assertTrue(NetworkMonitor.shouldInvalidateWifiProof(proof, 42L));
        assertFalse(NetworkMonitor.shouldInvalidateWifiProof(null, 42L));
    }
}
