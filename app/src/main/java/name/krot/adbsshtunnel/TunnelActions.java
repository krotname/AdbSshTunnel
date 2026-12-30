package name.krot.adbsshtunnel;

/** A tile represents the user request, not the readiness of the SSH listener. */
public final class TunnelActions {
    private TunnelActions() { }

    public enum Tap { START, ASK_STOP, IGNORE }

    static Tap tap(boolean enabledAtTap, long revisionAtTap, boolean enabled, long revision) {
        if (revisionAtTap != revision || enabledAtTap != enabled) return Tap.IGNORE;
        return enabled ? Tap.ASK_STOP : Tap.START;
    }

    static boolean mayStop(long dialogRevision, boolean enabled, long revision) {
        return enabled && dialogRevision == revision;
    }

    // Leave time for the resolver to finish its 1/2/4-second retries. No idle polling.
    public static long discoveryDelayMillis(int attempt) {
        return attempt >= 0 && attempt < 3 ? 15_000L << attempt : 0L;
    }

    public static boolean retryBind(boolean enabled, boolean busy, boolean vpn, boolean bindFailed) {
        return enabled && !busy && vpn && bindFailed;
    }

    public static boolean retryDiscovery(int port, boolean subscriptionFailed) {
        return port == 0 || subscriptionFailed;
    }

    public static boolean retryFixedPort(int desiredPort, boolean rejected, boolean wireless,
                                         boolean modeBlocked) {
        return desiredPort == 0 && rejected && !wireless && !modeBlocked;
    }

    public enum Retry { START, KEEP, REDISCOVER, RECHECK }

    public static Retry retry(boolean active, boolean enabled, boolean busy,
                              boolean wireless, boolean debuggingEnabled, int desiredPort) {
        if (!enabled) return busy ? Retry.KEEP : Retry.START;
        if (!active) return Retry.START;
        if (busy) return Retry.KEEP;
        if (wireless && debuggingEnabled && desiredPort == 0) return Retry.REDISCOVER;
        return Retry.RECHECK;
    }
}
