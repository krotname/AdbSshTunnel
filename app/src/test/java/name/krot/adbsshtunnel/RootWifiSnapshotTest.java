package name.krot.adbsshtunnel;

import static org.junit.Assert.*;
import java.util.Base64;
import java.util.List;
import java.util.Set;
import org.junit.Test;

public final class RootWifiSnapshotTest {
    private RootWifiSnapshot home() {
        return RootWifiSnapshot.parse(RootWifiSnapshot.encode(123456789L, "wlan0", "192.168.1.2", "Home"), 1000);
    }
    @Test public void identityRequiresTheCurrentHandleInterfaceAndAddress() {
        RootWifiSnapshot snapshot = home();
        assertNotNull(snapshot);
        assertEquals("Home", snapshot.identity(123456789L, "wlan0", List.of("192.168.1.2"), 1100));
        assertNull(snapshot.identity(123456790L, "wlan0", List.of("192.168.1.2"), 1100));
        assertNull(snapshot.identity(123456789L, "wlan1", List.of("192.168.1.2"), 1100));
        assertNull(snapshot.identity(123456789L, "wlan0", List.of("192.168.1.3"), 1100));
        assertNull(snapshot.identity(123456789L, null, List.of(), 1100));
    }
    @Test public void expiryAndClockReversalCloseAccess() {
        RootWifiSnapshot snapshot = home();
        assertEquals("Home", snapshot.identity(123456789L, "wlan0", List.of("192.168.1.2"), 8000));
        assertNull(snapshot.identity(123456789L, "wlan0", List.of("192.168.1.2"), 8001));
        assertNull(snapshot.identity(123456789L, "wlan0", List.of("192.168.1.2"), 999));
    }
    @Test public void rootIdentityStillRequiresAnExplicitTrustedRule() {
        String identity = home().identity(123456789L, "wlan0", List.of("192.168.1.2"), 1100);
        assertFalse(new NetworkPolicy(NetworkPolicy.Mode.ALLOWLIST, Set.of(), Set.of()).decide(identity).allowed);
        assertTrue(new NetworkPolicy(NetworkPolicy.Mode.ALLOWLIST, Set.of("Home"), Set.of()).decide(identity).allowed);
        assertFalse(new NetworkPolicy(NetworkPolicy.Mode.ALLOWLIST, Set.of("Home"), Set.of("Home")).decide(identity).allowed);
        assertFalse(new NetworkPolicy(NetworkPolicy.Mode.ALLOWLIST, Set.of("Other"), Set.of()).decide(identity).allowed);
        assertFalse(new NetworkPolicy(NetworkPolicy.Mode.DENYLIST, Set.of(), Set.of()).decide(null).allowed);
    }
    @Test public void exactUtf8SsidSurvivesProtocolWithoutShellInterpretation() {
        String ssid = " Сеть \"дом\" $x ";
        RootWifiSnapshot snapshot = RootWifiSnapshot.parse(RootWifiSnapshot.encode(9, "wlan0", "10.0.0.1", ssid), 0);
        assertNotNull(snapshot);
        assertEquals(ssid, snapshot.ssid);
    }
    @Test public void malformedOrExtraOutputCannotBecomeAnIdentity() {
        String good = RootWifiSnapshot.encode(9, "wlan0", "10.0.0.1", "Home");
        for (String reply : new String[]{"", "WIFI1\tNONE", "permission denied", good + "\nextra", good + "\textra",
                good.replace("WIFI1", "WIFI2"), good.replace("wlan0", "wlan0;id"), good.replace("\t9\t", "\t0\t"),
                good.replace("\t9\t", "\t9999999999999999999\t"), good.replace("10.0.0.1", "999.0.0.1"),
                good.replace("10.0.0.1", "127.0.0.1"), good.replace("10.0.0.1", "224.0.0.1"),
                good.replace("10.0.0.1", "010.0.0.1"), good.replace("10.0.0.1", "example.com")})
            assertNull(reply, RootWifiSnapshot.parse(reply, 0));
        assertNull(RootWifiSnapshot.parse(null, 0));
    }
    @Test public void invalidUtf8AndOversizedSsidsAreRejected() {
        for (byte[] data : new byte[][]{new byte[]{(byte)0xc3,(byte)0x28},new byte[33],new byte[0],new byte[]{0}}) {
            String reply = "WIFI1\t9\twlan0\t10.0.0.1\t" + Base64.getEncoder().encodeToString(data);
            assertNull(RootWifiSnapshot.parse(reply, 0));
        }
        assertNull(RootWifiSnapshot.parse("WIFI1\t9\twlan0\t10.0.0.1\t***", 0));
    }
}
