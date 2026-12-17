package name.krot.adbsshtunnel;

import org.junit.Test;
import static org.junit.Assert.*;

public class MobileStandbyTest {
    @Test public void onlySelectedNormalServiceHoldsOneRequest() {
        int[] calls = {0, 0};
        MobileStandby hold = new MobileStandby(() -> {
            calls[0]++;
            return () -> calls[1]++;
        });
        hold.update(false, true, false);
        hold.update(true, false, false);
        hold.update(true, true, true);
        assertArrayEquals(new int[]{0, 0}, calls);
        hold.update(true, true, false);
        hold.update(true, true, false);
        assertArrayEquals(new int[]{1, 0}, calls);
        hold.update(true, true, true);
        assertArrayEquals(new int[]{1, 1}, calls);
        hold.update(true, true, false);
        hold.update(false, true, false);
        hold.update(true, true, false);
        hold.update(true, false, false);
        hold.update(true, true, false);
        hold.close();
        hold.close();
        assertArrayEquals(new int[]{4, 4}, calls);
        assertFalse(hold.failed());
    }

    @Test public void rejectedRequestCanRetry() {
        int[] calls = {0};
        MobileStandby hold = new MobileStandby(() -> {
            if (++calls[0] == 1) throw new SecurityException();
            return () -> calls[0]++;
        });
        hold.update(true, true, false);
        assertTrue(hold.failed());
        hold.update(true, true, false);
        assertFalse(hold.failed());
        hold.close();
        assertEquals(3, calls[0]);
    }

    @Test public void failedReleaseKeepsOwnershipUntilRetried() {
        int[] calls = {0, 0};
        MobileStandby hold = new MobileStandby(() -> {
            calls[0]++;
            return () -> {
                if (++calls[1] == 1) throw new IllegalStateException();
            };
        });
        hold.update(true, true, false);
        hold.close();
        assertTrue(hold.failed());
        hold.update(true, true, false);
        hold.close();
        assertFalse(hold.failed());
        assertArrayEquals(new int[]{1, 2}, calls);
    }
}
