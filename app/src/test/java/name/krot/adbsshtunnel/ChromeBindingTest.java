package name.krot.adbsshtunnel;

import org.junit.Test;
import static org.junit.Assert.*;

public final class ChromeBindingTest implements ChromeBinding.Host {
    private final ChromeBinding binding = new ChromeBinding(this);
    private ChromeBinding.Attempt active;
    private Runnable pending;
    private int calls, releases;
    private boolean available = true;
    private long delay;

    @Override public boolean bind(ChromeBinding.Attempt attempt) {
        assertNull(active);
        active = attempt;
        calls++;
        return available;
    }
    @Override public void unbind() { assertNotNull(active); active = null; releases++; }
    @Override public void schedule(Runnable callback, long ms) {
        assertNull(pending);
        pending = callback;
        delay = ms;
    }
    @Override public void cancel(Runnable callback) { if (pending == callback) pending = null; }
    @Override public void changed() { }

    private void advance(long ms) {
        assertEquals(ms, delay);
        Runnable next = pending;
        pending = null;
        next.run();
    }

    @Test public void defaultOffAndRepeatedServiceStarts() {
        binding.setEnabled(false);
        assertEquals("off", binding.state());
        assertEquals(0, calls);
        binding.setEnabled(true);
        assertEquals("connecting", binding.state());
        assertTrue(active.connected());
        binding.setEnabled(true);
        assertEquals(1, calls);
        assertEquals("bound", binding.state());
        assertNull(pending);
        binding.setEnabled(false);
        binding.setEnabled(false);
        assertEquals(1, releases);
        assertEquals("off", binding.state());
    }

    @Test public void browserMissingHasBoundedRetriesAndManualRecovery() {
        available = false;
        binding.setEnabled(true);
        advance(2000);
        advance(4000);
        advance(8000);
        assertNull(pending);
        assertEquals(4, releases);
        assertEquals("unavailable", binding.state());
        binding.setEnabled(false);
        available = true;
        binding.setEnabled(true);
        assertTrue(active.connected());
        assertNull(pending);
    }

    @Test public void systemReconnectUsesOriginalRegistration() {
        binding.setEnabled(true);
        active.connected();
        active.disconnected();
        assertEquals("connecting", binding.state());
        assertTrue(active.connected());
        assertNull(pending);
        assertEquals(1, calls);
    }

    @Test public void timeoutAndPackageUpdateCannotRestoreOldRegistration() {
        binding.setEnabled(true);
        ChromeBinding.Attempt stale = active;
        advance(15000);
        advance(2000);
        assertFalse(stale.connected());
        stale.died();
        assertTrue(active.connected());
        active.died();
        assertEquals("unavailable", binding.state());
        binding.setEnabled(false);
        assertNull(pending);
        assertEquals(2, releases);
    }

    @Test public void stoppingDuringConnectCancelsTimeout() {
        binding.setEnabled(true);
        ChromeBinding.Attempt old = active;
        binding.setEnabled(false);
        assertNull(pending);
        binding.setEnabled(true);
        old.disconnected();
        old.died();
        assertFalse(old.connected());
        assertTrue(active.connected());
        assertNull(pending);
    }
}
