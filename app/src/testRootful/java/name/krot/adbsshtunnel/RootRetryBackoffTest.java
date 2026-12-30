package name.krot.adbsshtunnel;

import org.junit.Test;
import static org.junit.Assert.*;

public final class RootRetryBackoffTest {
    @Test public void failedStartsBackOffExponentiallyAndCapAtOneMinute() {
        RootRetryBackoff backoff = new RootRetryBackoff();
        assertTrue(backoff.ready(0));
        backoff.failed(100);
        assertFalse(backoff.ready(5_099));
        assertTrue(backoff.ready(5_100));
        backoff.failed(5_100);
        assertFalse(backoff.ready(15_099));
        assertTrue(backoff.ready(15_100));
        backoff.failed(20_000);
        assertFalse(backoff.ready(39_999));
        assertTrue(backoff.ready(40_000));
        backoff.failed(40_000);
        assertFalse(backoff.ready(79_999));
        assertTrue(backoff.ready(80_000));
        backoff.failed(80_000);
        assertFalse(backoff.ready(139_999));
        assertTrue(backoff.ready(140_000));
    }

    @Test public void successAndResetAllowAnImmediateFreshAttempt() {
        RootRetryBackoff backoff = new RootRetryBackoff();
        backoff.failed(0);
        backoff.succeeded();
        assertTrue(backoff.ready(1));
        backoff.failed(10);
        assertFalse(backoff.ready(5_009));
        assertTrue(backoff.ready(5_010));
        backoff.reset();
        assertTrue(backoff.ready(5_011));
        backoff.failed(20_000);
        assertFalse(backoff.ready(24_999));
        assertTrue(backoff.ready(25_000));
    }
}
