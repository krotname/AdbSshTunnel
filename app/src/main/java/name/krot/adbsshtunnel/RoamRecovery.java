package name.krot.adbsshtunnel;

/** Main-thread ownership: at most one pending port change; a radio burst has a finite tail. */
public final class RoamRecovery {
    private static final long[] DELAYS = { 1500, 3500, 8000 };
    private int step = DELAYS.length;
    private int updating;
    private long revision;

    public void radioChanged() { step = 0; }
    public long nextDelay() { return step < DELAYS.length ? DELAYS[step++] : 0; }
    public void stop() { step = DELAYS.length; cancelUpdate(); }

    public void cancelUpdate() { updating = 0; revision++; }
    public long begin(int candidate) {
        if (candidate < 1024 || candidate > 65535 || candidate == updating) return 0;
        updating = candidate;
        return ++revision;
    }
    public boolean accept(long ticket, int desired) {
        if (ticket == 0 || ticket != revision || updating == 0 || updating != desired) return false;
        cancelUpdate();
        return true;
    }
}
