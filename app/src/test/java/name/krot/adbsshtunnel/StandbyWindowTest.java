package name.krot.adbsshtunnel;

import org.junit.Test;
import static org.junit.Assert.*;

public class StandbyWindowTest {
    @Test public void recommendedDurationAndLimits() {
        assertEquals(120, StandbyWindow.editorMinutes(StandbyWindow.OFF, 1000));
        assertEquals(120, StandbyWindow.editorMinutes(StandbyWindow.MANUAL, 1000));
        assertEquals(120, StandbyWindow.minutes("2", "00"));
        assertEquals(1, StandbyWindow.minutes("00", "01"));
        assertEquals(5999, StandbyWindow.minutes("99", "59"));
        for (String bad : new String[]{"", " ", "-1", "+2", "100", "1.5", "999999999999"}) {
            assertEquals(-1, StandbyWindow.minutes(bad, "10"));
            assertEquals(-1, StandbyWindow.minutes("1", bad));
        }
        assertEquals(-1, StandbyWindow.minutes("0", "0"));
        assertEquals(-1, StandbyWindow.minutes("2", "60"));
        assertEquals(1, StandbyWindow.editorMinutes(1001, 1000));
        assertEquals(2, StandbyWindow.editorMinutes(61001, 1000));
    }

    @Test public void legacyManualIsStableAndTimersExpireFailClosed() {
        assertEquals(0, StandbyWindow.current(true, 0, -1, 8, 100));
        assertEquals(-1, StandbyWindow.current(false, 0, -1, 8, 100));
        assertEquals(-1, StandbyWindow.current(true, 5000, 7, 8, 100));
        assertEquals(-1, StandbyWindow.current(true, 5000, -1, -1, 100));
        assertEquals(-1, StandbyWindow.current(true, Long.MAX_VALUE, 7, 7, 100));
        assertEquals(5000, StandbyWindow.current(true, 5000, 7, 7, 4999));
        assertEquals(-1, StandbyWindow.current(true, 5000, 7, 7, 5000));
        assertEquals(-1, StandbyWindow.current(true, 5000, 7, 7, 5001));
    }

    @Test public void renewingAndReceivingOldAlarmsKeepsOneRequest() {
        int[] events = new int[2];
        MobileStandby owner = new MobileStandby(() -> {
            events[0]++;
            return () -> events[1]++;
        });
        for (int i = 0; i < 10000; ++i) {
            long current = StandbyWindow.current(true, 60000L + i, 1, 1, 59999L + i);
            owner.update(current != StandbyWindow.OFF, true, false);
        }
        assertArrayEquals(new int[]{1, 0}, events);
        for (int i = 0; i < 100; ++i) {
            long current = StandbyWindow.current(true, 69999, 1, 1, 70000 + i);
            owner.update(current != StandbyWindow.OFF, true, false);
        }
        assertArrayEquals(new int[]{1, 1}, events);
    }
}
