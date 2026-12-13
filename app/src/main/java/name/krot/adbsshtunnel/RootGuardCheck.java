package name.krot.adbsshtunnel;

import java.io.IOException;

/** One cancellable startup check. The controller may need a 30-second watcher cycle after adbd changes port. */
final class RootGuardCheck {
    private RootGuardCheck() { }

    static final class ControllerFailure extends IOException {
        private final int exitCode;
        ControllerFailure(int exitCode, String output) {
            super("Root controller request failed (exit " + exitCode + ")" + (output.isEmpty() ? "" : ": " + output));
            this.exitCode = exitCode;
        }
    }

    interface Check { void run() throws IOException, InterruptedException; }
    interface Pause { void waitMillis(long millis) throws InterruptedException; }

    static void verify(Check check, Pause pause) throws IOException, InterruptedException {
        for (int attempt = 0; ; attempt++) {
            if (Thread.interrupted()) throw new InterruptedException();
            try {
                check.run();
                return;
            } catch (ControllerFailure e) {
                // Only RC_GUARD and RC_LOCK can settle on their own. Never repeat a permission request.
                if ((e.exitCode != 5 && e.exitCode != 7) || attempt >= 5) throw e;
                pause.waitMillis(1000L << attempt);
            }
        }
    }
}
