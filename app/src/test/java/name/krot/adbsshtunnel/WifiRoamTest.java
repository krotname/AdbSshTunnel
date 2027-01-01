package name.krot.adbsshtunnel;

import java.util.List;
import java.util.Set;
import org.junit.Test;
import static org.junit.Assert.*;

public final class WifiRoamTest {
    private static final int IP = 0x050200c0; // 192.0.2.5
    private static final String AP = "02:00:00:00:00:ab";
    private static final String OTHER = "02:00:00:00:00:cd";
    private final WifiRoam roam = new WifiRoam();

    public WifiRoamTest() {
        NetworkPolicy policy = new NetworkPolicy(NetworkPolicy.Mode.ALLOWLIST, Set.of("lab"), Set.of());
        roam.bind(List.of(new NetworkMonitor.Entry(NetworkSettings.Kind.WIFI, "lab", "Wi-Fi",
                "wlan0", 5L, List.of("192.0.2.5"), policy.decide("lab"))));
    }

    @Test public void reconnectOnSameBindingStillSignalsOnceAfterSupplicantGap() {
        roam.interrupted();
        assertFalse(roam.observe("lab", IP, 2412, AP));
        roam.interrupted();
        assertFalse(roam.observe(null, IP, 5180, OTHER));
        assertTrue(roam.observe("lab", IP, 5180, OTHER));
        assertFalse(roam.observe("lab", IP, 5180, OTHER));
        roam.interrupted();
        assertTrue(roam.observe("lab", IP, 5180, OTHER));
        roam.interrupted();
        roam.disconnected();
        assertFalse(roam.observe("lab", IP, 2412, AP));
    }

    @Test public void detectsBothDirectionsEvenWithRedactedBssid() {
        assertFalse(roam.observe("lab", IP, 2412, null));
        assertTrue(roam.observe("lab", IP, 5180, "02:00:00:00:00:00"));
        assertFalse(roam.observe("lab", IP, 5745, null));
        assertTrue(roam.observe("lab", IP, 2484, null));
        assertTrue(roam.observe("lab", IP, 5935, null));
        assertFalse(roam.observe("lab", IP, 7115, null));
        assertTrue(roam.observe("lab", IP, 5805, null));
    }

    @Test public void ignoresSignalAndChannelNoiseButNotAnotherAp() {
        assertFalse(roam.observe("lab", IP, 2412, AP));
        for (int i = 0; i < 10000; i++)
            assertFalse(roam.observe("lab", IP, i % 2 == 0 ? 2462 : 2412, "02:00:00:00:00:AB"));
        assertTrue(roam.observe("lab", IP, 2462, OTHER));
        assertFalse(roam.observe("lab", IP, 2462, OTHER));
        assertTrue(roam.observe("lab", IP, 5180, AP));
        assertFalse(roam.observe("lab", IP, 5180, AP));
    }

    @Test public void redactionDoesNotInventOrMaskATransition() {
        assertFalse(roam.observe("lab", IP, -1, null));
        assertFalse(roam.observe("lab", IP, 5180, AP));
        for (String hidden : List.of("", "02:00:00:00:00:00", "00:00:00:00:00:00",
                "ff:ff:ff:ff:ff:ff", "unknown"))
            assertFalse(roam.observe("lab", IP, 0, hidden));
        assertTrue(roam.observe("lab", IP, -1, OTHER));
        assertFalse(roam.observe("lab", IP, 2412, OTHER));
        assertTrue(roam.observe("lab", IP, 5955, null));
        assertFalse(roam.observe("lab", IP, 5955, AP));
    }

    @Test public void ignoresUnrelatedOrStalePrimaryConnectionAndResetsAfterDisconnect() {
        assertFalse(roam.observe("lab", IP, 2412, AP));
        assertFalse(roam.observe(null, IP, 5180, OTHER));
        assertFalse(roam.observe("other", IP, 5180, OTHER));
        assertFalse(roam.observe("lab", 0, 5180, OTHER));
        assertFalse(roam.observe("lab", IP + 1, 5180, OTHER));
        assertFalse(roam.observe("lab", IP, 2412, AP));
        roam.disconnected();
        assertFalse(roam.observe("lab", IP, 5180, OTHER));
        assertTrue(roam.observe("lab", IP, 2412, AP));
    }
}
