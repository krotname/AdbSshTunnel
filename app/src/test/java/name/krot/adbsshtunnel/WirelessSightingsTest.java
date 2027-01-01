package name.krot.adbsshtunnel;

import org.junit.Test;

import java.net.InetAddress;
import java.util.Arrays;
import java.util.Collections;

import static name.krot.adbsshtunnel.WirelessSightings.Resolution.*;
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

    @Test public void foreignResolutionCannotStandInForTheRequestedInstance() {
        assertFalse(AdbDiscovery.matches("adb-self", 1, "adb-other", 1));
        assertFalse(AdbDiscovery.matches("adb-self", 1, "adb-self", 2));
        assertFalse(AdbDiscovery.matches("adb-self", 1, null, 1));
        assertTrue(AdbDiscovery.matches("adb-self", 1, "ADB-SELF", 1));
        assertTrue(AdbDiscovery.matches("adb-self", 0, "adb-self", 2));
        assertTrue(AdbDiscovery.matches("adb-self", 1, "adb-self", 0));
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

    @Test public void handoverRequiresRealStlsAndAdoptsFirstAnnouncementSilently() {
        assertFalse(events.retain(OLD, false));
        assertFalse(events.retain(0, true));
        assertFalse(events.retain(65536, true));
        assertFalse(events.hasPort());
        assertTrue(events.retain(OLD, true));
        assertTrue(events.hasPort());
        assertNull(events.lost(WIFI)); // No key inherited from the old network.
        WirelessSightings.Sighting fresh = events.found(OTHER);
        assertTrue(events.staleCache(fresh, NEW, OLD));
        assertTrue(events.duplicate(fresh, OLD));
        assertEquals(OLD, events.lost(OTHER).port);
    }

    @Test public void retainedPortWithNoAnnouncementIsCheckedOnFinalSubscription() {
        assertTrue(events.retain(OLD, true));
        assertNull(events.lost(WIFI));
        events.clear();
        WirelessSightings last = new WirelessSightings();
        assertFalse(last.retain(OLD, false));
        assertFalse(last.hasPort());
        WirelessSightings.Sighting stale = last.found(WIFI);
        assertEquals(PROBE, last.resolution(stale, 0, OLD, 0));
        assertEquals(0, last.previous(stale, OLD));
        assertEquals(PROBE, last.resolution(stale, 0, NEW, 1));
        assertTrue(last.verified(stale, NEW));
    }

    @Test public void singleRetainedFoundCanResolveToReplacementWithoutAnotherEvent() {
        for (int hint : new int[] { 0, OLD, NEW }) {
            WirelessSightings fresh = new WirelessSightings();
            assertTrue(fresh.retain(OLD, true));
            WirelessSightings.Sighting found = fresh.found(WIFI);
            for (int attempt = 0; attempt < 3; ++attempt) {
                assertEquals(RETRY, fresh.resolution(found, hint, OLD, attempt));
                assertEquals(1 << attempt, AdbDiscovery.retryDelaySeconds(attempt));
            }
            assertEquals(PROBE, fresh.resolution(found, hint, NEW, 3));
            assertTrue(fresh.verified(found, NEW));
            assertEquals(IGNORE, fresh.resolution(fresh.found(WIFI), 0, NEW, 0));
            assertEquals(NEW, fresh.lost(WIFI).port);
        }
    }

    @Test public void expiredCacheWindowChecksOldPortAndRevokesExactlyOnce() {
        assertTrue(events.retain(OLD, true));
        WirelessSightings.Sighting found = events.found(WIFI);
        for (int attempt = 0; attempt < 3; ++attempt)
            assertEquals(RETRY, events.resolution(found, NEW, OLD, attempt));
        assertEquals(PROBE, events.resolution(found, NEW, OLD, 3));
        assertEquals(0, AdbDiscovery.retryDelaySeconds(3));
        int previous = events.previous(found, OLD);
        assertEquals(OLD, previous);
        assertTrue(events.failed(found, previous, false));
        assertFalse(events.failed(found, previous, false));
        assertFalse(events.hasPort());
        WirelessSightings.Sighting replacement = events.found(WIFI);
        assertEquals(PROBE, events.resolution(replacement, 0, NEW, 0));
        assertTrue(events.verified(replacement, NEW));
    }

    @Test public void settledPortDoesNotRestartOrReprobeOnHealthyDuplicates() {
        assertTrue(events.retain(OLD, true));
        WirelessSightings.Sighting first = events.found(WIFI);
        assertEquals(RETRY, events.resolution(first, 0, OLD, 0));
        WirelessSightings.Sighting latest = events.found(WIFI);
        assertEquals(IGNORE, events.resolution(first, 0, OLD, 1));
        assertEquals(RETRY, events.resolution(latest, 0, OLD, 0));
        assertEquals(PROBE, events.resolution(latest, 0, OLD, 3));
        assertFalse(events.verified(latest, OLD));
        for (int i = 0; i < 10000; ++i)
            assertEquals(IGNORE, events.resolution(events.found(WIFI), 0, OLD, 0));
    }

    @Test public void lossDuringSettlingAndLateOldFoundCannotUndoNewPort() {
        assertTrue(events.retain(OLD, true));
        WirelessSightings.Sighting first = events.found(WIFI);
        assertEquals(RETRY, events.resolution(first, 0, OLD, 0));
        assertNull(events.lost(OTHER));
        WirelessEndpoint.Check loss = events.lost(WIFI);
        assertEquals(OLD, loss.port);
        assertEquals(IGNORE, events.resolution(first, 0, OLD, 1));
        WirelessSightings.Sighting late = events.found(WIFI);
        assertEquals(PROBE, events.resolution(late, OLD, OLD, 0));
        WirelessSightings.Sighting next = events.found(WIFI);
        assertEquals(PROBE, events.resolution(next, 0, NEW, 0));
        assertTrue(events.verified(next, NEW));
        assertFalse(events.verified(late, OLD));
        assertFalse(events.revoke(loss, false));
        assertEquals(NEW, events.lost(WIFI).port);
    }

    @Test public void listenerRejectionOverridesSettlingButOnlyForMatchingPort() {
        assertTrue(events.retain(OLD, true));
        WirelessSightings.Sighting first = events.found(WIFI);
        events.listenerProbe(NEW, false);
        assertEquals(RETRY, events.resolution(first, 0, OLD, 0));
        events.listenerProbe(OLD, false);
        assertEquals(PROBE, events.resolution(first, NEW, OLD, 1));
        assertTrue(events.verified(first, OLD));
        assertEquals(IGNORE, events.resolution(events.found(WIFI), 0, OLD, 0));
    }

    @Test public void failedSubscriptionKeepsPortUntilFreshSubscriptionVerifiesReplacement() {
        assertTrue(events.retain(OLD, true));
        int[] published = { OLD };
        int[] retries = { 0 };
        Runnable failure = events.subscriptionFailure(() -> ++retries[0], () -> published[0] = 0);
        events.clear();
        failure.run();
        assertEquals(1, retries[0]);
        assertEquals(OLD, published[0]);

        WirelessSightings next = new WirelessSightings();
        assertTrue(next.retain(published[0], true));
        assertTrue(next.duplicate(next.found(WIFI), OLD));
        WirelessSightings.Sighting replacement = next.found(WIFI);
        assertFalse(next.duplicate(replacement, NEW));
        assertTrue(next.verified(replacement, NEW));
        assertEquals(NEW, next.lost(WIFI).port);
    }

    @Test public void failedSubscriptionDoesNotPreserveMissingOrRejectedPort() {
        Runnable retry = () -> fail("No healthy port to preserve");
        int[] revoked = { 0 };
        Runnable unavailable = () -> ++revoked[0];
        events.subscriptionFailure(retry, unavailable).run();
        assertTrue(events.retain(OLD, true));
        events.listenerProbe(OLD, false);
        events.subscriptionFailure(retry, unavailable).run();
        assertEquals(2, revoked[0]);
    }

    @Test public void differentPortAfterHandoverStillNeedsVerification() {
        assertTrue(events.retain(OLD, true));
        WirelessSightings.Sighting found = events.found(OTHER);
        assertFalse(events.duplicate(found, NEW));
        assertTrue(events.verified(found, NEW));
        assertTrue(events.obsoleteLoss(OTHER, OLD));
        assertFalse(events.obsoleteLoss(OTHER, NEW));
        assertFalse(events.obsoleteLoss(OTHER, 0));
        assertEquals(NEW, events.lost(OTHER).port);
    }

    @Test public void changedFoundHintRetriesStaleCacheButCannotPublishItsPort() {
        events.verified(events.found(WIFI), OLD);
        WirelessSightings.Sighting found = events.found(WIFI);
        assertTrue(events.staleCache(found, NEW, OLD));
        assertFalse(events.staleCache(found, 0, OLD));
        assertFalse(events.staleCache(found, OLD, OLD));
        assertFalse(events.staleCache(found, OLD, NEW));
        assertFalse(events.staleCache(found, NEW, NEW));
        assertFalse(events.duplicate(found, NEW));
        assertEquals(OLD, events.lost(WIFI).port);
        assertFalse(events.staleCache(found, NEW, OLD));
    }

    @Test public void lateGoodbyeDuringReplacementAllowsFreshResolutionNotOldCallbacks() {
        events.verified(events.found(WIFI), OLD);
        WirelessSightings.Sighting pending = events.found(WIFI);
        WirelessEndpoint.Check lost = events.lost(WIFI);
        assertEquals(OLD, lost.port);
        assertFalse(events.verified(pending, NEW));
        WirelessSightings.Sighting recovery = events.recovery(WIFI);
        assertNotNull(recovery);
        assertTrue(events.obsoleteLoss(WIFI, 0));
        assertTrue(events.verified(recovery, NEW));
        assertFalse(events.revoke(lost, false));
        assertFalse(events.obsoleteLoss(WIFI, NEW));
        assertEquals(NEW, events.lost(WIFI).port);
        assertNull(events.recovery(WIFI));
    }

    @Test public void lateGoodbyeReusesTheJustCompletedStlsCheck() {
        events.verified(events.found(WIFI), OLD);
        events.found(WIFI);
        WirelessEndpoint.Check lost = events.lost(WIFI);
        assertFalse(events.revoke(lost, true));
        WirelessSightings.Sighting recovery = events.recovery(WIFI);
        assertEquals(0, events.previous(recovery, NEW));
        assertTrue(events.duplicate(recovery, OLD));
        assertNotNull(events.lost(WIFI));
    }

    @Test public void recoveryCannotLeapfrogLaterEventsOrStop() {
        events.verified(events.found(WIFI), OLD);
        events.found(WIFI);
        WirelessSightings.Sighting newer = events.found(OTHER);
        events.lost(WIFI);
        WirelessSightings.Sighting recovery = events.recovery(WIFI);
        assertNotNull(recovery);
        assertTrue(events.verified(newer, NEW));
        assertFalse(events.verified(recovery, OLD));
        assertNull(events.recovery(WIFI));
        events.clear();
        assertFalse(events.hasPort());
        assertFalse(events.verified(newer, NEW));
    }

    @Test public void ordinaryLossHasNoRecoveryWork() {
        events.verified(events.found(WIFI), OLD);
        assertTrue(events.duplicate(events.found(WIFI), OLD));
        assertNotNull(events.lost(WIFI));
        assertNull(events.recovery(WIFI));
        events.found(OTHER);
        assertNull(events.lost(OTHER));
        assertNull(events.recovery(OTHER));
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
