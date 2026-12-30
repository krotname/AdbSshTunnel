package name.krot.adbsshtunnel;

/** Failed root helper starts back off without hiding the network failure. */
final class RootRetryBackoff {
    static final long INITIAL_MS = 5_000;
    static final long MAX_MS = 60_000;
    private long nextAt = Long.MIN_VALUE;
    private long delay = INITIAL_MS;

    boolean ready(long now) { return now >= nextAt; }

    void succeeded() {
        delay = INITIAL_MS;
        nextAt = Long.MIN_VALUE;
    }

    void failed(long now) {
        nextAt = now + delay;
        delay = Math.min(MAX_MS, delay * 2);
    }

    void reset() {
        delay = INITIAL_MS;
        nextAt = Long.MIN_VALUE;
    }
}
