package com.hardbacknutter.sshd;

import org.junit.Test;
import static org.junit.Assert.*;

public class ForwardWindowTest {
    @Test public void oneBurstUsesItsInitialPowerSource() {
        ForwardWindow battery = new ForwardWindow(false);
        assertEquals(5_000, battery.renew(100, 100));
        assertFalse(battery.expired(5_099));
        assertTrue(battery.expired(5_100));
        ForwardWindow charging = new ForwardWindow(true);
        assertEquals(8_000, charging.renew(5_100, 5_100));
        assertEquals(13_100, charging.deadline());
    }

    @Test public void queuedOrDuplicateEventsCannotBuyMoreTime() {
        ForwardWindow window = new ForwardWindow(false);
        assertEquals(0, window.renew(0, 5_000));
        assertEquals(0, window.deadline());
        assertEquals(750, window.renew(5_100, 9_350));
        assertEquals(0, window.renew(5_100, 9_400));
        assertEquals(0, window.renew(5_000, 9_410));
        assertEquals(10_100, window.deadline());
    }

    @Test public void silentTaskAndContinuousTrafficKeepTheLeaseBounded() {
        ForwardWindow window = new ForwardWindow(false);
        assertEquals(5_000, window.renew(0, 0));
        for (int i = 1; i <= 100_000; i++) {
            long at = i * 3_000L;
            assertFalse(window.expired(at + 1_999));
            assertEquals(3_001, window.renew(at, at + 1_999));
        }
        assertTrue(window.expired(300_005_000L));
    }
}
