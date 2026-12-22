package name.krot.adbsshtunnel;

import static org.junit.Assert.*;
import java.util.Set;
import org.junit.Test;

public final class NetworkAccessTest {
    @Test public void waitForDelayedIdentityOnlyDuringEachInitialScan() {
        for (int resume = 0; resume < 1000; resume++) {
            assertTrue(NetworkAccess.awaitingIdentity(true, false, null));
            assertTrue(NetworkAccess.awaitingIdentity(true, false, ""));
            assertTrue(NetworkAccess.awaitingIdentity(true, false, "<unknown ssid>"));
            assertFalse(NetworkAccess.awaitingIdentity(true, false, "Office"));
            assertTrue(NetworkAccess.awaitingIdentity(false, true, null));
            assertFalse(NetworkAccess.awaitingIdentity(false, true, "Office"));
            assertFalse(NetworkAccess.awaitingIdentity(false, false, null));
            assertFalse(NetworkAccess.awaitingIdentity(false, false, "Office"));
        }
    }

    private static NetworkPolicy policy(NetworkPolicy.Mode mode, Set<String> allow, Set<String> deny) {
        return new NetworkPolicy(mode, allow, deny);
    }
    private static NetworkPolicy saved(NetworkPolicy before, NetworkAccess.Rules rules) {
        return new NetworkPolicy(before.mode, rules.allow, rules.deny);
    }

    @Test public void oneTapOpensTheCurrentNetworkInEveryListMode() {
        NetworkPolicy[] closed = {
            policy(NetworkPolicy.Mode.ALLOWLIST, Set.of(), Set.of()),
            policy(NetworkPolicy.Mode.ALLOWLIST, Set.of("Home"), Set.of("Home")),
            policy(NetworkPolicy.Mode.BLOCKLIST, Set.of(), Set.of("Home")),
        };
        for (NetworkPolicy before : closed) {
            assertEquals(NetworkAccess.Action.ALLOW, NetworkAccess.action(before, "Home"));
            NetworkPolicy after = saved(before, NetworkAccess.allow(before, "Home"));
            assertTrue(after.decide("Home").allowed);
            assertEquals(NetworkAccess.Action.REVOKE, NetworkAccess.action(after, "Home"));
        }
    }

    @Test public void revokeClosesTheNetworkAgainInEveryListMode() {
        NetworkPolicy[] open = {
            policy(NetworkPolicy.Mode.ALLOWLIST, Set.of("Home"), Set.of()),
            policy(NetworkPolicy.Mode.BLOCKLIST, Set.of(), Set.of()),
        };
        for (NetworkPolicy before : open) {
            assertEquals(NetworkAccess.Action.REVOKE, NetworkAccess.action(before, "Home"));
            NetworkPolicy after = saved(before, NetworkAccess.revoke(before, "Home"));
            assertFalse(after.decide("Home").allowed);
            assertEquals(NetworkAccess.Action.ALLOW, NetworkAccess.action(after, "Home"));
        }
    }

    @Test public void otherEntriesAndTheModeAreKept() {
        NetworkPolicy allowlist = policy(NetworkPolicy.Mode.ALLOWLIST, Set.of("Office"), Set.of("Guest"));
        NetworkAccess.Rules opened = NetworkAccess.allow(allowlist, "Home");
        assertEquals(Set.of("Office", "Home"), opened.allow);
        assertEquals(Set.of("Guest"), opened.deny);
        NetworkAccess.Rules closed = NetworkAccess.revoke(saved(allowlist, opened), "Home");
        assertEquals(Set.of("Office"), closed.allow);
        assertEquals(Set.of("Guest"), closed.deny);

        NetworkPolicy blocklist = policy(NetworkPolicy.Mode.BLOCKLIST, Set.of("Office"), Set.of("Guest"));
        NetworkAccess.Rules denied = NetworkAccess.revoke(blocklist, "Home");
        assertEquals(Set.of("Office"), denied.allow);
        assertEquals(Set.of("Guest", "Home"), denied.deny);
        assertEquals(Set.of("Guest"), NetworkAccess.allow(saved(blocklist, denied), "Home").deny);
    }

    @Test public void identityIsExactAndCaseSensitive() {
        NetworkPolicy before = policy(NetworkPolicy.Mode.ALLOWLIST, Set.of("Home"), Set.of());
        assertEquals(NetworkAccess.Action.ALLOW, NetworkAccess.action(before, "home"));
        NetworkAccess.Rules rules = NetworkAccess.allow(before, "home");
        assertEquals(Set.of("Home", "home"), rules.allow);
    }

    @Test public void unknownIdentityAsksToIdentifyAndCannotBeSaved() {
        NetworkPolicy blocklist = policy(NetworkPolicy.Mode.BLOCKLIST, Set.of(), Set.of());
        for (String unknown : new String[] {null, "", "<unknown ssid>"}) {
            assertEquals(NetworkAccess.Action.IDENTIFY, NetworkAccess.action(blocklist, unknown));
            assertThrows(IllegalArgumentException.class, () -> NetworkAccess.allow(blocklist, unknown));
            assertThrows(IllegalArgumentException.class, () -> NetworkAccess.revoke(blocklist, unknown));
        }
    }

    @Test public void disabledTransportIsLeftToTheEditor() {
        NetworkPolicy disabled = policy(NetworkPolicy.Mode.DISABLED, Set.of("Home"), Set.of());
        assertEquals(NetworkAccess.Action.SETTINGS, NetworkAccess.action(disabled, "Home"));
        assertEquals(NetworkAccess.Action.SETTINGS, NetworkAccess.action(disabled, null));
    }

    @Test public void savedRulesCannotBeChangedByTheCaller() {
        NetworkAccess.Rules rules = NetworkAccess.allow(policy(NetworkPolicy.Mode.ALLOWLIST, Set.of(), Set.of()), "Home");
        assertThrows(UnsupportedOperationException.class, () -> rules.allow.add("Guest"));
        assertThrows(UnsupportedOperationException.class, () -> rules.deny.add("Guest"));
    }
}
