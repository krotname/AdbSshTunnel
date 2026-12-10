package name.krot.adbsshtunnel;

import java.util.ArrayDeque;

/** Monotonic retry budget; a healthy link must not erase the restart rate limit. */
final class PanRecoveryBudget {
    private final ArrayDeque<Long> restarts = new ArrayDeque<>();
    private long nextProbe;
    private boolean linkChangeMayReset = true;
    boolean mayProbe(long now) {
        while (!restarts.isEmpty() && now - restarts.peekFirst() >= 60_000) restarts.removeFirst();
        return now >= nextProbe && restarts.size() < 3;
    }
    void interfacesChanged() { if (linkChangeMayReset) nextProbe = 0; }
    void completed(long now, boolean restarted) {
        if (restarted) restarts.addLast(now);
        nextProbe = now + (restarted ? 3_000 : 30_000);
        linkChangeMayReset = true;
    }
    void failed(long now) { nextProbe = now + 60_000; linkChangeMayReset = false; }
}
