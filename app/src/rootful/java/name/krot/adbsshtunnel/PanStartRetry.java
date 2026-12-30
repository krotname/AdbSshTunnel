package name.krot.adbsshtunnel;

/** Pending start belongs to one bounded stop/start transaction, never a later probe. */
final class PanStartRetry {
    interface Attempt { int start() throws Exception; }
    interface Pause { void await() throws Exception; }
    private PanStartRetry() { }
    static void run(Attempt attempt, Pause pause) throws Exception {
        int result = -1;
        for (int count = 0; count < 3; count++) {
            result = attempt.start();
            if (result == 0) return;
            // A timeout has an unknown outcome. Do not overlap another start with it.
            if (result < 0) throw new IllegalStateException("Bluetooth tethering callback timed out");
            if (count < 2) pause.await();
        }
        throw new IllegalStateException("Bluetooth tethering callback: " + result);
    }
}
