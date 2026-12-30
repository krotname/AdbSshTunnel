package name.krot.adbsshtunnel;

import org.junit.Test;
import static org.junit.Assert.*;

public class RecoveryBudgetTest {
    @Test public void shortLivedStartsAndDuplicateCallbacksCannotLoop() {
        RecoveryBudget b = new RecoveryBudget();
        for (int i = 0; i < 4; ++i) {
            b.ready(1000L * i);
            assertEquals(1000L << i, b.failed(1000L * i + 5));
            assertTrue(b.blocked());
            assertEquals(0, b.failed(1000L * i + 8));
            assertTrue(b.consume());
            assertFalse(b.consume());
        }
        assertEquals(0, b.failed(5000));
        assertTrue(b.paused());
        assertFalse(b.consume());
        b.reset();
        assertFalse(b.blocked());
        assertEquals(1000, b.failed(6000));
    }

    @Test public void onlyStableListenerResetsAttemptsWithoutAnIdleTimer() {
        RecoveryBudget b = new RecoveryBudget();
        assertEquals(1000, b.failed(1));
        assertTrue(b.consume());
        b.ready(1010);
        assertEquals(2000, b.failed(61009));
        assertTrue(b.consume());
        b.ready(64000);
        assertEquals(1000, b.failed(124000));
        b.reset();
        assertFalse(b.consume());
    }

    @Test public void boundedJournalDoesNotExposeBackingStorageOrFloodDuplicates() {
        RecoveryEvents events = new RecoveryEvents();
        for (int i = 1; i <= 12; i++) { events.record(i); events.record(i); }
        events.snapshot()[1] = -1;
        assertArrayEquals(new int[]{12, 11, 10, 9, 8, 7, 6, 5}, events.snapshot());
    }
}
