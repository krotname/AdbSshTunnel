package name.krot.adbsshtunnel;

import org.junit.Test;

import java.net.InetAddress;
import java.util.Arrays;
import java.util.Collections;

import static org.junit.Assert.*;

public class WirelessSightingsTest {
    private static final String WIFI = "1:adb-self", OTHER = "2:adb-self";
    private static final int OLD = 37653, NEW = 38197;
    private final WirelessSightings events = new WirelessSightings();

    @Test public void anyLocalAddressSufficesButRemoteAndWildcardDoNot() throws Exception {
        InetAddress remote = InetAddress.getByAddress(new byte[] {(byte) 192, 0, 2, 1});
        InetAddress wildcard = InetAddress.getByAddress(new byte[4]);
        InetAddress loopback = InetAddress.getLoopbackAddress();
        assertFalse(AdbDiscovery.local(Collections.emptyList()));
        assertFalse(AdbDiscovery.local(Arrays.asList(null, wildcard, remote)));
        assertTrue(AdbDiscovery.local(Arrays.asList(remote, null, loopback, loopback)));
        assertTrue(AdbDiscovery.local(Collections.singletonList(loopback)));
    }

    @Test public void rejectedSecondHandshakeRearmsExactPortOnce() {
        assertTrue(events.verified(events.found(WIFI), OLD));
        events.listenerProbe(NEW, false);
        assertTrue(events.duplicate(events.found(WIFI), OLD));
        events.listenerProbe(OLD, false);
        WirelessSightings.Sighting next = events.found(WIFI);
        assertFalse(events.duplicate(next, OLD));
        assertTrue(events.verified(next, OLD));
        assertTrue(events.duplicate(events.found(WIFI), OLD));
        events.listenerProbe(OLD, false);
        events.listenerProbe(OLD, true);
        assertTrue(events.duplicate(events.found(WIFI), OLD));
        events.listenerProbe(OLD, false);
        events.clear();
        assertTrue(events.verified(events.found(WIFI), OLD));
    }

    @Test public void duplicateFloodDoesNotHideSameNameReplacement() {
        assertTrue(events.verified(events.found(WIFI), OLD));
        for (int i = 0; i < 10000; ++i) assertTrue(events.duplicate(events.found(WIFI), OLD));
        WirelessSightings.Sighting changed = events.found(WIFI);
        assertFalse(events.duplicate(changed, NEW));
        assertTrue(events.verified(changed, NEW));
        assertEquals(NEW, events.lost(WIFI).port);
    }

    @Test public void lostAndRefoundSameNameRequiresFreshVerification() {
        WirelessSightings.Sighting first = events.found(WIFI);
        assertTrue(events.verified(first, OLD));
        WirelessEndpoint.Check lost = events.lost(WIFI);
        assertNull(events.lost(WIFI));
        assertFalse(events.current(first));
        assertFalse(events.revoke(lost, true));
        WirelessSightings.Sighting back = events.found(WIFI);
        assertFalse(events.duplicate(back, OLD));
        assertFalse(events.verified(back, OLD)); // Already published, but rearmed for lost.
        assertTrue(events.revoke(events.lost(WIFI), false));
    }

    @Test public void lateLostAndOlderRetriesCannotUndoNetworkHandover() {
        assertTrue(events.verified(events.found(WIFI), OLD));
        WirelessEndpoint.Check late = events.lost(WIFI);
        WirelessSightings.Sighting stale = events.found(WIFI);
        assertTrue(events.verified(events.found(OTHER), NEW));
        assertFalse(events.revoke(late, false));
        assertFalse(events.current(stale));
        assertFalse(events.verified(stale, OLD));
        assertNull(events.lost(WIFI));
        assertEquals(NEW, events.lost(OTHER).port);
    }

    @Test public void failedReplacementRetainsVerifiedSessionAndCanRecover() {
        assertTrue(events.verified(events.found(WIFI), OLD));
        WirelessSightings.Sighting change = events.found(WIFI);
        assertTrue(events.takeProbe(change, NEW, 0));
        int previous = events.previous(change, NEW);
        assertEquals(OLD, previous);
        assertFalse(events.failed(change, previous, true));
        assertTrue(events.duplicate(change, OLD));
        assertFalse(events.takeProbe(change, NEW, 1));
        assertTrue(events.takeProbe(change, NEW, 2));
        assertEquals(0, events.previous(change, NEW));
        assertTrue(events.takeProbe(change, NEW, 3));
        assertTrue(events.verified(change, NEW));
    }

    @Test public void fallbackSpendsOneProbeButDoesNotIgnoreFreshFirstRetry() {
        events.verified(events.found(WIFI), OLD);
        WirelessSightings.Sighting change = events.found(WIFI);
        assertTrue(events.takeProbe(change, NEW, 0));
        assertEquals(OLD, events.previous(change, NEW));
        assertTrue(events.takeProbe(change, NEW + 1, 1));
        assertFalse(events.takeProbe(change, NEW + 1, 2));
        assertTrue(events.takeProbe(change, NEW + 2, 3));
        assertFalse(events.takeProbe(change, NEW + 3, 3));
    }

    @Test public void failureOfBothPortsRevokesOnceAndAllowsRecovery() {
        events.verified(events.found(WIFI), OLD);
        WirelessSightings.Sighting change = events.found(WIFI);
        int previous = events.previous(change, NEW);
        assertTrue(events.failed(change, previous, false));
        assertFalse(events.failed(change, previous, false));
        assertNull(events.lost(OTHER));
        assertTrue(events.verified(change, NEW));
    }

    @Test public void replacementSupersededDuringProbeCannotPublishOrRevoke() {
        events.verified(events.found(WIFI), OLD);
        WirelessSightings.Sighting stale = events.found(WIFI);
        int previous = events.previous(stale, NEW);
        WirelessSightings.Sighting next = events.found(WIFI);
        assertFalse(events.failed(stale, previous, false));
        assertFalse(events.verified(stale, NEW));
        assertTrue(events.duplicate(next, OLD));
        events.clear();
        assertFalse(events.current(next));
        assertFalse(events.verified(next, NEW));
        assertNull(events.lost(WIFI));
    }
}
