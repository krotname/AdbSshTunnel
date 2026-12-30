package name.krot.adbsshtunnel;

import org.junit.Test;
import static org.junit.Assert.*;
import static name.krot.adbsshtunnel.TunnelActions.*;

public class TunnelContinuityTest {
    @Test public void tileCannotBlindlyStopOnRepeatedClicksOrStaleUnlock() {
        assertEquals(Tap.START, tap(false, 5, false, 5));
        assertEquals(Tap.IGNORE, tap(false, 5, true, 6));
        assertEquals(Tap.IGNORE, tap(true, 6, false, 7));
        for (int i = 0; i < 10_000; ++i) {
            assertEquals(Tap.ASK_STOP, tap(true, 6, true, 6));
            assertFalse(mayStop(6, true, 8));
        }
        assertFalse(mayStop(6, false, 6));
        assertTrue(mayStop(6, true, 6));
    }

    @Test public void retryIsIdempotentEvenWhileStartingOrInLimitedMode() {
        for (int mask = 0; mask < 8; ++mask) {
            boolean wireless = (mask & 1) != 0, systemOn = (mask & 2) != 0;
            int port = (mask & 4) != 0 ? 39123 : 0;
            assertEquals(Retry.KEEP, retry(true, true, true, wireless, systemOn, port));
            assertEquals(Retry.START, retry(true, false, false, wireless, systemOn, port));
            assertEquals(Retry.START, retry(false, false, false, wireless, systemOn, port));
            assertEquals(Retry.KEEP, retry(true, false, true, wireless, systemOn, port));
            assertEquals(Retry.START, retry(false, true, false, wireless, systemOn, port));
            assertEquals(wireless && systemOn && port == 0 ? Retry.REDISCOVER : Retry.RECHECK,
                retry(true, true, false, wireless, systemOn, port));
        }
    }

    @Test public void explicitBindRetryRequiresAnIdleFailedVpnService() {
        for (int mask = 0; mask < 16; ++mask) {
            assertEquals(mask == 13, retryBind((mask & 1) != 0, (mask & 2) != 0,
                    (mask & 4) != 0, (mask & 8) != 0));
        }
    }

    @Test public void failedSubscriptionCanRetryWithoutRevokingTheOldPort() {
        assertTrue(retryDiscovery(0, false));
        assertFalse(retryDiscovery(43210, false));
        assertTrue(retryDiscovery(43210, true));
        assertEquals(0, discoveryDelayMillis(3));
    }

    @Test public void onlyRejectedFixedPortWithSuccessfulGuardIsRearmed() {
        for (int mask = 0; mask < 16; ++mask) {
            assertEquals(mask == 2, retryFixedPort((mask & 1) != 0 ? 5555 : 0,
                (mask & 2) != 0, (mask & 4) != 0, (mask & 8) != 0));
        }
    }

    @Test public void listenerRestartKeepsRejectedPortAndRemainingBudget() {
        VpnPolicy.Retries retries = new VpnPolicy.Retries();
        retries.rejected(5555);
        assertEquals(1000, retries.nextDelay());
        // A listener generation change is not an ADB configuration change.
        assertEquals(5555, retries.candidate());
        assertEquals(2000, retries.nextDelay());
        assertEquals(4000, retries.nextDelay());
        assertEquals(0, retries.nextDelay());
        long ticket = retries.revision();
        retries.cancel();
        assertFalse(retries.current(ticket));
        assertEquals(0, retries.candidate());
    }

    @Test public void silentDiscoveryHasAFiniteBudget() {
        assertEquals(0, discoveryDelayMillis(-1));
        assertEquals(15000, discoveryDelayMillis(0));
        assertEquals(30000, discoveryDelayMillis(1));
        assertEquals(60000, discoveryDelayMillis(2));
        assertEquals(0, discoveryDelayMillis(3));
        assertEquals(0, discoveryDelayMillis(Integer.MAX_VALUE));
    }

    @Test public void lostAdvertisementAloneIsNotAStopSignal() {
        WirelessEndpoint endpoint = new WirelessEndpoint();
        assertNull(endpoint.lost("other"));
        endpoint.verified("local", 39123);
        assertNull(endpoint.lost("other"));
        WirelessEndpoint.Check check = endpoint.lost("local");
        assertEquals(39123, check.port);
        assertNull(endpoint.lost("local"));
        assertFalse(endpoint.revoke(check, true));
        endpoint.verified("local", 39123);
        check = endpoint.lost("local");
        assertTrue(endpoint.revoke(check, false));
        assertFalse(endpoint.revoke(check, false));
    }

    @Test public void delayedLossCannotRevokeReplacementOrReopenAfterStop() {
        WirelessEndpoint endpoint = new WirelessEndpoint();
        for (int i = 0; i < 10_000; ++i) {
            endpoint.verified("local", 39123);
            WirelessEndpoint.Check stale = endpoint.lost("local");
            endpoint.verified("local", 41234);
            assertFalse(endpoint.revoke(stale, false));
            WirelessEndpoint.Check current = endpoint.lost("local");
            assertEquals(41234, current.port);
            endpoint.clear();
            assertFalse(endpoint.revoke(current, false));
            assertNull(endpoint.lost("local"));
        }
    }
}
