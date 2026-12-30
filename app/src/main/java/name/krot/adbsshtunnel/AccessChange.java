package name.krot.adbsshtunnel;

/** A local confirmation belongs to one selection of the tunnel, never a later restart. */
final class AccessChange {
    private final long revision;
    private boolean consumed;

    AccessChange(long revision) { this.revision = revision; }

    boolean claim(long currentRevision) {
        if (consumed) return false;
        consumed = true;
        return currentRevision == revision;
    }

    static boolean protect(boolean enabled, boolean running, boolean stopping) {
        // Also protect a stop while an enabled tunnel is being recovered.
        return running || (enabled && stopping);
    }
}
