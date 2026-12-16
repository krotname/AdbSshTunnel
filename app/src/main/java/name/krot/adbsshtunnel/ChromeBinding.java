package name.krot.adbsshtunnel;

/** One foreground service owns one registration. All transitions run on the main thread. */
final class ChromeBinding {
    interface Host {
        boolean bind(Attempt attempt);
        void unbind();
        void schedule(Runnable callback, long delayMs);
        void cancel(Runnable callback);
        void changed();
    }

    private final Host host;
    private final Runnable timeout = this::failed;
    private final Runnable retry = this::connect;
    private Attempt current;
    private int retries;
    private volatile String state = "off";

    ChromeBinding(Host host) { this.host = host; }
    String state() { return state; }

    void setEnabled(boolean enabled) {
        if (!enabled) {
            host.cancel(retry);
            release();
            update("off");
        } else if ("off".equals(state)) {
            retries = 0;
            connect();
        }
    }

    private void connect() {
        current = new Attempt();
        update("connecting");
        host.schedule(timeout, 15000);
        if (!host.bind(current)) failed();
    }

    private void failed() {
        release();
        update("unavailable");
        if (retries < 3) host.schedule(retry, 2000L << retries++);
    }

    private void release() {
        host.cancel(timeout);
        if (current != null) {
            current = null;
            host.unbind();
        }
    }

    private void update(String value) {
        if (state.equals(value)) return;
        state = value;
        host.changed();
    }

    // Android can deliver a callback from an old registration after a rapid off/on.
    final class Attempt {
        boolean connected() {
            if (this != current) return false;
            host.cancel(timeout);
            update("bound");
            return true;
        }

        void disconnected() {
            if (this != current) return;
            // Give Android a chance to reconnect the existing registration first.
            update("connecting");
            host.cancel(timeout);
            host.schedule(timeout, 15000);
        }

        void died() { if (this == current) failed(); }
    }
}
