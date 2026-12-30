package name.krot.adbsshtunnel;

import static org.junit.Assert.*;
import java.util.List;
import org.junit.Test;

public final class VpnPolicyTest {
    private static final String IP = "10.31.5.9";
    private final VpnPolicy policy = new VpnPolicy();
    private final Object network = new Object();

    private void observe(Object id, String ip) {
        policy.observe(id, "tun8", 19, ip, VpnPolicy.State.CONFIRM);
    }

    @Test public void t01_t02_t22NoAutomaticTrustOrPhysicalFallback() {
        assertFalse(VpnPolicy.DEFAULT_ONLY);
        assertTrue(policy.addresses().isEmpty());
        observe(network, IP);
        assertTrue(policy.addresses().isEmpty());
        assertTrue(policy.confirm(policy.epoch()));
        policy.clear();
        assertTrue(policy.addresses().isEmpty());
    }

    @Test public void t03_t04_t09_t16SameBindingSurvivesUnrelatedUpdates() {
        observe(network, IP);
        long stamp = policy.epoch();
        assertTrue(policy.confirm(stamp));
        long approved = policy.epoch();
        observe(network, IP);
        assertEquals(approved, policy.epoch());
        assertEquals(List.of(IP), policy.addresses());
        assertFalse(policy.confirm(stamp));
    }

    @Test public void t10_t11_t12OldNetworkAndLateApprovalAreRejected() {
        observe(network, IP);
        long old = policy.epoch();
        policy.clear();
        observe(network, IP);
        assertFalse(policy.confirm(old));
        assertTrue(policy.confirm(policy.epoch()));
        observe(new Object(), IP);
        assertTrue(policy.addresses().isEmpty());
        assertTrue(policy.confirm(policy.epoch()));
        observe(network, "10.31.5.10");
        assertTrue(policy.addresses().isEmpty());
        assertTrue(policy.confirm(policy.epoch()));
        observe(network, IP);
        assertTrue(policy.addresses().isEmpty());
        policy.observe(network, "tun8", 19, IP, VpnPolicy.State.BLOCKED);
        assertFalse(policy.confirm(policy.epoch()));
        assertTrue(policy.addresses().isEmpty());
    }

    @Test public void t06_t07MinimalStatusUsesOnlyPublicFields() {
        for (boolean limited : List.of(true, false)) {
            java.time.Instant now = java.time.Instant.now();
            java.util.Map<String,Object> data = VpnPolicy.status("test", limited);
            assertEquals(java.util.Set.of("appVersion", "mode", "vpn", "ssh", "adb", "reason", "checkedAt"),
                    data.keySet());
            assertEquals(limited ? "unavailable" : "ready", data.get("adb"));
            assertEquals(limited ? "ADB_UNAVAILABLE" : "OK", data.get("reason"));
            assertFalse(java.time.Instant.parse((String) data.get("checkedAt")).isBefore(now));
        }
    }

    @Test public void t08_t10WithdrawalCancelsRetryWithoutReplacingStatusServer() {
        VpnPolicy.Retries retries = new VpnPolicy.Retries();
        long prior = retries.revision();
        assertEquals(1000, retries.nextDelay());
        retries.cancel();
        assertFalse(retries.current(prior));
        assertEquals(1000, retries.nextDelay());
        assertEquals(2000, retries.nextDelay());
        assertEquals(4000, retries.nextDelay());
        assertEquals(0, retries.nextDelay());
    }

    @Test public void t15KeyPolicyDropsAdbDestination() {
        String line = KeyPolicy.restricted(List.of("fixture"), 0);
        assertFalse(line.contains(":5555"));
        assertTrue(line.contains(":19192"));
        assertTrue(line.contains("no-pty"));
    }

    @Test public void t04_t13IncompleteOrConflictingDataIsNotUsable() {
        for (VpnPolicy.State reason : List.of(VpnPolicy.State.WAITING,
                VpnPolicy.State.CONFLICT, VpnPolicy.State.NO_ADDRESS, VpnPolicy.State.BLOCKED)) {
            policy.observe(network, "tun8", 19, IP, reason);
            assertFalse(policy.confirm(policy.epoch()));
            assertTrue(policy.addresses().isEmpty());
        }
        assertFalse(VpnPolicy.usable("127.0.0.1"));
        assertFalse(VpnPolicy.usable("0.0.0.0"));
        assertFalse(VpnPolicy.usable("::"));
        assertFalse(VpnPolicy.usable("224.0.0.1"));
        assertTrue(VpnPolicy.usable(IP));
        for (String address : List.of("2001:db8::9", "fd12:3456:789a::1"))
            assertTrue(address, VpnPolicy.usable(address));
        for (String address : List.of("::", "::1", "fe80::1", "fe80::1%wlan0", "ff02::1",
                "::ffff:10.0.0.1", "2001:db8::zz", "host.example")) {
            assertFalse(address, VpnPolicy.usable(address));
        }
    }

    @Test public void ipv6VpnBindingKeepsTheSameConfirmAndPlanContract() {
        String ipv6 = "2001:db8:1::10";
        policy.observe(network, "tun9", 21, ipv6, VpnPolicy.State.CONFIRM);
        assertTrue(policy.addresses().isEmpty());
        assertTrue(policy.confirm(policy.epoch()));
        assertEquals(List.of(ipv6), policy.addresses());
        assertEquals(43210, policy.plan(true, true, 43210));
        policy.observe(new Object(), "tun9", 21, ipv6, VpnPolicy.State.CONFIRM);
        assertTrue(policy.addresses().isEmpty());
        assertTrue(policy.confirm(policy.epoch()));
    }

    @Test public void t06_t08_t10_t15_t20StoppedMissingKeysAndUnverifiedPort() {
        observe(network, IP);
        assertTrue(policy.confirm(policy.epoch()));
        assertEquals(-1, policy.plan(false, true, 33001));
        assertEquals(-1, policy.plan(true, false, 33001));
        assertEquals(0, policy.plan(true, true, 0));
        assertEquals(0, policy.plan(true, true, -1));
        assertEquals(0, policy.plan(true, true, 65536));
        assertEquals(33001, policy.plan(true, true, 33001));
        policy.clear();
        assertEquals(-1, policy.plan(true, true, 33001));
    }

    @Test public void dualStackVpnKeepsIpv4ChoiceAndIpv6OnlyUsesIpv6() {
        assertEquals(List.of("10.0.0.2"), VpnPolicy.preferredVpnAddresses(List.of("fd00::2", "10.0.0.2")));
        assertEquals(List.of("fd00::2"), VpnPolicy.preferredVpnAddresses(List.of("fe80::1", "fd00::2")));
        assertEquals(List.of("10.0.0.2", "10.0.0.3"),
            VpnPolicy.preferredVpnAddresses(List.of("10.0.0.3", "fd00::2", "10.0.0.2")));
    }
}
