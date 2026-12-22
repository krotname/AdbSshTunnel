package com.hardbacknutter.sshd;

/** One burst of ADB traffic. All timestamps use elapsed realtime in milliseconds. */
final class ForwardWindow {
    private final long idleMs;
    private long deadline;

    ForwardWindow(boolean charging) {
        // The desktop helper sends a pulse every 3 s during a silent command.
        idleMs = charging ? 8_000L : 5_000L;
    }

    boolean expired(long at) { return at >= deadline; }
    long deadline() { return deadline; }

    long renew(long at, long now) {
        long until = at + idleMs;
        if (until <= now || until <= deadline) return 0;
        deadline = until;
        return until - now;
    }
}
