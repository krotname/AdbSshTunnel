package name.krot.adbsshtunnel;

import java.util.function.BooleanSupplier;

final class AgentStateReadback {
    private static final int SHELL_UID = 2000;

    private AgentStateReadback() { }

    static boolean read(int uid, boolean hasDump, String method, String arg,
                        BooleanSupplier hasExtras, BooleanSupplier enabled) {
        if (uid != SHELL_UID || !hasDump) throw new SecurityException();
        if (!"get_enabled".equals(method) || arg != null || hasExtras.getAsBoolean())
            throw new IllegalArgumentException();
        return enabled.getAsBoolean();
    }
}
