package name.krot.adbsshtunnel;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;

/** Safe diagnostics only: the child never supplies display text or identifiers. */
public enum ListenerFailure {
    NONE, POLICY, NETWORK, ADDRESS, BUSY, BIND, CONFIG, PROCESS, TIMEOUT, CONTROL, LAUNCH, EXIT;

    public static boolean ready(File receipt) {
        if (receipt == null) return true; // Guest mode has no receipt.
        if (receipt.length() != 1) return false;
        try (FileInputStream input = new FileInputStream(receipt)) {
            return input.read() == '1' && input.read() == -1;
        } catch (IOException | SecurityException ignored) { return false; }
    }

    public static ListenerFailure read(File receipt, ListenerFailure fallback) {
        if (receipt == null || receipt.length() != 2) return fallback;
        try (FileInputStream input = new FileInputStream(receipt)) {
            if (input.read() != '!') return fallback;
            int reason = input.read();
            if (input.read() != -1) return fallback;
            switch (reason) {
                case 'P': return POLICY;
                case 'N': return NETWORK;
                case 'A': return ADDRESS;
                case 'B': return BUSY;
                case 'F': return BIND;
                case 'C': return CONFIG;
                default: return fallback;
            }
        } catch (IOException | SecurityException ignored) { return fallback; }
    }

    public boolean routeSensitive() {
        return this == POLICY || this == NETWORK || this == ADDRESS || this == BIND
                || this == PROCESS || this == TIMEOUT;
    }
}
