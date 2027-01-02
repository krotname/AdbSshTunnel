package name.krot.adbsshtunnel;

/** Main-looper circuit breaker. Only failures consume work; no periodic reset task. */
public final class RecoveryBudget {
    private static final long STABLE_MS = 60_000L;
    private long readyAt = -1;
    private int attempts;
    private boolean pending, paused;

    public void reset() {
        attempts = 0;
        readyAt = -1;
        pending = paused = false;
    }

    public void ready(long now) { readyAt = now; }
    public boolean blocked() { return pending || paused; }
    public boolean paused() { return paused; }

    /** One more attempt for a new route, not a new budget. Never restart a healthy listener. */
    public boolean retryOnRoute(ListenerFailure reason, boolean physical, boolean active) {
        if (!paused || pending || active || !physical || !reason.routeSensitive()) return false;
        paused = false;
        return true;
    }

    public long failed(long now) {
        if (blocked()) return 0;
        if (readyAt >= 0 && now - readyAt >= STABLE_MS) attempts = 0;
        readyAt = -1;
        if (attempts == 4) { paused = true; return 0; }
        pending = true;
        return 1000L << attempts++;
    }

    public boolean consume() {
        if (!pending) return false;
        pending = false;
        return true;
    }
}
