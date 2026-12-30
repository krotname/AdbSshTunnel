package name.krot.adbsshtunnel;

import static org.junit.Assert.*;
import java.util.List;
import java.util.Set;
import org.junit.Test;

public final class VpnLinksTest {
    private final VpnPolicy policy = new VpnPolicy();
    private int index = 12;
    private final VpnLinks<String> links = new VpnLinks<>(policy, (name, ip) -> index, () -> {});
    private final String ip = "10.34.2.1";

    private void event(String network, char code) {
        switch (code) {
            case 'c': links.capabilities(network, true); break;
            case 'p': links.properties(network, "tun3", Set.of(ip)); break;
            case 'u': links.blocked(network, false); break;
            default: fail();
        }
    }

    @Test public void t03_t04_t16PermutationsAndDuplicateEvents() {
        for (String order : List.of("cpu", "cup", "pcu", "puc", "ucp", "upc")) {
            links.available("first");
            for (char code : order.toCharArray()) {
                assertFalse(policy.confirm(policy.epoch()));
                event("first", code);
            }
            assertTrue(policy.confirm(policy.epoch()));
            long approved = policy.epoch();
            links.available("first");
            for (char code : order.toCharArray()) event("first", code);
            assertEquals(approved, policy.epoch());
            assertEquals(List.of(ip), policy.addresses());
            links.lost("first");
            assertTrue(policy.addresses().isEmpty());
            event("first", 'p');
            assertEquals(VpnPolicy.State.WAITING, policy.state());
        }
    }

    @Test public void t10_t11_t12_t13BlockReplacementConflictAndWithdrawal() {
        links.available("first");
        for (char code : "cup".toCharArray()) event("first", code);
        assertTrue(policy.confirm(policy.epoch()));
        links.blocked("first", true);
        assertTrue(policy.addresses().isEmpty());
        links.blocked("first", false);
        assertTrue(policy.confirm(policy.epoch()));
        links.available("second");
        assertEquals(VpnPolicy.State.CONFLICT, policy.state());
        for (char code : "cup".toCharArray()) event("second", code);
        links.lost("first");
        assertEquals(VpnPolicy.State.CONFIRM, policy.state());
        assertTrue(policy.confirm(policy.epoch()));
        index = 0;
        links.refresh();
        assertEquals(VpnPolicy.State.CONFLICT, policy.state());
        links.properties("second", "tun3", Set.of());
        assertEquals(VpnPolicy.State.NO_ADDRESS, policy.state());
        links.close();
        links.available("late");
        for (char code : "cup".toCharArray()) event("late", code);
        assertFalse(policy.confirm(policy.epoch()));
        assertTrue(policy.addresses().isEmpty());
    }
}
