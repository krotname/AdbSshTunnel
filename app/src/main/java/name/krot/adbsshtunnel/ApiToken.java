package name.krot.adbsshtunnel;

import java.security.SecureRandom;

/** Bearer token for the loopback control API; never logged or sent anywhere. */
public final class ApiToken {
    private ApiToken() { }
    public static String create(SecureRandom random) { throw new UnsupportedOperationException("not implemented"); }
    public static boolean matches(String expected, String supplied) { throw new UnsupportedOperationException("not implemented"); }
}
