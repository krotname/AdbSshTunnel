package name.krot.adbsshtunnel;

import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;

/** Bearer token for the loopback control API; never logged or sent anywhere. */
public final class ApiToken {
    private static final int BYTES = 32;

    private ApiToken() { }

    public static String create(SecureRandom random) {
        byte[] bytes = new byte[BYTES];
        random.nextBytes(bytes);
        StringBuilder out = new StringBuilder(BYTES * 2);
        for (byte value : bytes) {
            out.append(Character.forDigit((value >> 4) & 0xf, 16));
            out.append(Character.forDigit(value & 0xf, 16));
        }
        return out.toString();
    }

    /** Constant-time comparison for equal-length tokens; null never matches. */
    public static boolean matches(String expected, String supplied) {
        if (expected == null || supplied == null) return false;
        byte[] left = expected.getBytes(StandardCharsets.UTF_8);
        byte[] right = supplied.getBytes(StandardCharsets.UTF_8);
        if (left.length == 0 || left.length != right.length) return false;
        int difference = 0;
        for (int i = 0; i < left.length; i++) difference |= left[i] ^ right[i];
        return difference == 0;
    }
}
