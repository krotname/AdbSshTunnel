package name.krot.adbsshtunnel;

import static org.junit.Assert.*;
import static name.krot.adbsshtunnel.PackageRestore.Result.*;
import org.junit.Test;

public final class PackageRestoreTest {
    private static final String KEY = "ssh-ed25519 AAAAC3NzaC1lZDI1NTE5AAAAINdamAGCsQq31Uv+08lkBzoO4XLz2qYjJa8CGmj3B1Ea";
    private boolean enabled = true;
    private int attempts;

    private boolean start() { attempts++; return true; }

    @Test public void previouslyEnabledRequestsExactlyOneStart() {
        assertEquals(REQUESTED, PackageRestore.request(() -> enabled, () -> true, () -> false, () -> KEY, this::start));
        assertEquals(1, attempts);
    }

    @Test public void disabledActiveOrUnapprovedNeverStarts() {
        assertEquals(SKIPPED, PackageRestore.request(() -> false, () -> true, () -> false, () -> KEY, this::start));
        assertEquals(SKIPPED, PackageRestore.request(() -> true, () -> true, () -> true, () -> KEY, this::start));
        assertEquals(POLICY_REQUIRED, PackageRestore.request(() -> true, () -> false, () -> false, () -> KEY, this::start));
        assertEquals(INVALID_KEYS, PackageRestore.request(() -> true, () -> true, () -> false, () -> "", this::start));
        assertEquals(0, attempts);
    }

    @Test public void stopDuringValidationWins() {
        assertEquals(SKIPPED, PackageRestore.request(() -> enabled, () -> true, () -> false,
            () -> { enabled = false; return KEY; }, this::start));
        assertFalse(enabled);
        assertEquals(0, attempts);
    }

    @Test public void denialIsNotSuccessOrARetry() {
        assertEquals(REFUSED, PackageRestore.request(() -> true, () -> true, () -> false, () -> KEY,
            () -> { attempts++; throw new IllegalStateException(); }));
        assertEquals(REFUSED, PackageRestore.request(() -> true, () -> true, () -> false, () -> KEY, () -> false));
        assertEquals(REFUSED, PackageRestore.request(() -> true, () -> { throw new SecurityException(); },
            () -> false, () -> KEY, this::start));
        assertEquals(1, attempts);
    }
}
