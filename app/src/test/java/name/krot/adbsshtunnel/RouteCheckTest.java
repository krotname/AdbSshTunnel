package name.krot.adbsshtunnel;

import org.junit.Test;
import static org.junit.Assert.*;
import static name.krot.adbsshtunnel.RouteCheck.Result.*;

public class RouteCheckTest {
    @Test public void idleAndDuplicateCallbacksProduceNoExtraProbes() {
        RouteCheck gate = new RouteCheck();
        assertEquals(0, gate.begin());
        assertTrue(gate.changed(11));
        long ticket = gate.begin();
        for (int i = 0; i < 100000; ++i) {
            assertFalse(gate.changed(11));
            assertEquals(0, gate.begin());
        }
        assertEquals(UNCHANGED, gate.finish(ticket, true));
        assertFalse(gate.changed(11));
        assertFalse(gate.failed());
    }

    @Test public void coalesceBurstDiscardOldResultAndIgnoreOldLoss() {
        RouteCheck gate = new RouteCheck();
        gate.changed(1);
        long first = gate.begin();
        for (int i = 2; i <= 10001; ++i) {
            assertTrue(gate.changed(i));
            gate.lost(i - 1);
            assertEquals(0, gate.begin());
        }
        assertEquals(LATEST, gate.finish(first, false));
        assertFalse(gate.failed());
        long latest = gate.begin();
        assertEquals(OBSOLETE, gate.finish(first, false));
        assertEquals(UPDATED, gate.finish(latest, false));
        assertTrue(gate.failed());
        assertEquals(UPDATED, gate.finish(gate.begin(), true));
        assertFalse(gate.failed());
    }

    @Test public void losingTheFailedRouteClearsOnlyItsOwnWarning() {
        RouteCheck gate = new RouteCheck();
        gate.changed(30);
        assertEquals(UPDATED, gate.finish(gate.begin(), false));
        assertFalse(gate.lost(29));
        assertTrue(gate.failed());
        assertTrue(gate.lost(30));
        assertFalse(gate.failed());
        assertFalse(gate.lost(30));
    }

    @Test public void explicitStopAndRouteLossCancelLateFailures() {
        RouteCheck gate = new RouteCheck();
        gate.changed(40);
        long old = gate.begin();
        gate.invalidate();
        assertEquals(OBSOLETE, gate.finish(old, false));
        long next = gate.begin();
        gate.lost(40);
        assertEquals(OBSOLETE, gate.finish(next, false));
        assertFalse(gate.failed());
        assertEquals(0, gate.begin());
    }
}
