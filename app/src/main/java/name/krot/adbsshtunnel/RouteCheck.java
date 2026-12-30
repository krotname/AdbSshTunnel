package name.krot.adbsshtunnel;

/** Main-thread state. Keep at most one outstanding probe and the newest route. */
public final class RouteCheck {
    private long route;
    private long revision;
    private long pending;
    private boolean failed;

    public boolean changed(long handle) {
        if (handle == 0 || handle == route) return false;
        route = handle;
        revision++;
        return true;
    }

    public boolean lost(long handle) {
        if (handle != route) return false;
        route = 0;
        revision++;
        boolean notify = failed;
        failed = false;
        return notify;
    }

    public long begin() {
        if (route == 0 || pending != 0) return 0;
        pending = revision;
        return pending;
    }

    public enum Result { OBSOLETE, LATEST, UNCHANGED, UPDATED }

    public Result finish(long ticket, boolean ok) {
        if (ticket == 0 || ticket != pending) return Result.OBSOLETE;
        pending = 0;
        if (revision != ticket) return route == 0 ? Result.OBSOLETE : Result.LATEST;
        if (failed == !ok) return Result.UNCHANGED;
        failed = !ok;
        return Result.UPDATED;
    }

    public void invalidate() {
        revision++;
        pending = 0;
        failed = false;
    }

    public boolean failed() { return failed; }
}
