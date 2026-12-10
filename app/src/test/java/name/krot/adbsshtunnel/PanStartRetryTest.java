package name.krot.adbsshtunnel;

import org.junit.Test;
import static org.junit.Assert.*;

public class PanStartRetryTest {
    @Test public void transientFailureRetainsPendingStart() throws Exception {
        int[] calls = {0}, pauses = {0};
        PanStartRetry.run(() -> ++calls[0] == 1 ? 5 : 0, () -> pauses[0]++);
        assertEquals(2, calls[0]);
        assertEquals(1, pauses[0]);
    }
    @Test public void permanentFailureIsBounded() throws Exception {
        int[] calls = {0}, pauses = {0};
        try {
            PanStartRetry.run(() -> { calls[0]++; return 5; }, () -> pauses[0]++);
            fail("Permanent failure must be reported");
        } catch (IllegalStateException expected) {
            assertEquals(3, calls[0]);
            assertEquals(2, pauses[0]);
        }
    }
    @Test public void unknownOutcomeDoesNotOverlapAnotherStart() throws Exception {
        int[] calls = {0};
        try {
            PanStartRetry.run(() -> { calls[0]++; return -1; }, () -> fail("No timeout retry"));
            fail("Timeout must be reported");
        } catch (IllegalStateException expected) {
            assertEquals(1, calls[0]);
        }
    }
}
