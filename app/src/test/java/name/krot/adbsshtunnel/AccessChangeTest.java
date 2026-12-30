package name.krot.adbsshtunnel;

import org.junit.Test;
import static org.junit.Assert.*;

public final class AccessChangeTest {
    @Test public void protectsRunningServerIncludingStatusOnlyAndStopDuringRecovery() {
        assertTrue(AccessChange.protect(true, true, false));
        assertTrue(AccessChange.protect(false, true, false));
        assertTrue(AccessChange.protect(true, false, true));
        assertFalse(AccessChange.protect(true, false, false));
        assertFalse(AccessChange.protect(false, false, false));
    }

    @Test public void confirmationCannotActOnNextTunnelOrBeReplayed() {
        AccessChange old = new AccessChange(3);
        assertFalse(old.claim(5));
        assertFalse(old.claim(3));
        AccessChange current = new AccessChange(5);
        assertTrue(current.claim(5));
        assertFalse(current.claim(5));
    }
}
