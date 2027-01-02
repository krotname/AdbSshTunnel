package name.krot.adbsshtunnel;

import java.util.function.BooleanSupplier;
import java.util.function.Supplier;

final class AgentStateReadback {
    private static final int SHELL_UID = 2000;

    private AgentStateReadback() { }

    static boolean read(int uid, boolean hasDump, String method, String arg,
                        BooleanSupplier hasExtras, Supplier<Object> enabled) {
        if (uid != SHELL_UID || !hasDump) throw new SecurityException();
        if (!("get_enabled".equals(method) || "get_wireless".equals(method))
                || arg != null || hasExtras.getAsBoolean())
            throw new IllegalArgumentException();
        Object value = enabled.get();
        if (!(value instanceof Boolean)) throw new IllegalStateException("No saved selection");
        return (Boolean) value;
    }
}
