package name.krot.adbsshtunnel;

import static org.junit.Assert.*;
import java.security.SecureRandom;
import org.junit.Test;

public final class ApiTokenTest {
    @Test public void createsLowercaseHexTokens() {
        String first = ApiToken.create(new SecureRandom());
        String second = ApiToken.create(new SecureRandom());
        assertTrue(first.matches("[0-9a-f]{64}"));
        assertTrue(second.matches("[0-9a-f]{64}"));
        assertNotEquals(first, second);
    }
    @Test public void matchesOnlyTheExactToken() {
        assertTrue(ApiToken.matches("abc123", "abc123"));
        assertFalse(ApiToken.matches("abc123", "abc124"));
        assertFalse(ApiToken.matches("abc123", "abc12"));
        assertFalse(ApiToken.matches("abc123", ""));
        assertFalse(ApiToken.matches("abc123", null));
        assertFalse(ApiToken.matches(null, "abc123"));
        assertFalse(ApiToken.matches(null, null));
    }
}
