package name.krot.adbsshtunnel;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import org.junit.Test;
import static org.junit.Assert.*;

public class RoamRecoveryTest {
    @Test public void delayedPortMigrationHasFiniteWorkEvenWithoutLossCallback() {
        RoamRecovery window = new RoamRecovery();
        assertEquals(0, window.nextDelay());
        window.radioChanged();
        assertEquals(1500, window.nextDelay());
        assertEquals(3500, window.nextDelay());
        assertEquals(8000, window.nextDelay());
        for (int i = 0; i < 10000; i++) assertEquals(0, window.nextDelay());
        window.radioChanged();
        assertEquals(1500, window.nextDelay());
        window.stop();
        assertEquals(0, window.nextDelay());
    }

    @Test public void lateProbeCannotRestoreObsoletePortAfterBackAndForthRoam() {
        RoamRecovery window = new RoamRecovery();
        assertEquals(0, window.begin(0));
        long first = window.begin(41001);
        assertEquals(0, window.begin(41001));
        long other = window.begin(41002);
        long newest = window.begin(41001);
        assertFalse(window.accept(first, 41001));
        assertFalse(window.accept(other, 41002));
        assertTrue(window.accept(newest, 41001));
        assertFalse(window.accept(newest, 41001));
        long stopped = window.begin(41003);
        window.stop();
        assertFalse(window.accept(stopped, 41003));
    }

    @Test public void roamDuringSwapOnlyRearmsAfterTheCandidateWasDecided() {
        RoamRecovery window = new RoamRecovery();
        assertFalse(window.deferSubscription());
        long q = window.begin(42002);
        assertTrue(window.deferSubscription());
        assertTrue(window.deferSubscription());
        long r = window.begin(42003);
        assertFalse(window.accept(q, 42003));
        assertTrue(window.accept(r, 42003));
        assertTrue(window.takeDeferred());
        assertFalse(window.takeDeferred());
        window.begin(42004);
        assertTrue(window.deferSubscription());
        window.stop();
        assertFalse(window.takeDeferred());
    }

    @Test public void atomicSwitchChangesOnlyNewReadsAndNeverReusesPriorGeneration() throws Exception {
        Path parent = Files.createTempDirectory("port-test");
        try {
            LiveAdbTarget old = new LiveAdbTarget(parent.toFile(), 42000);
            Path path = Path.of(old.path());
            try (old; var channel = Files.newInputStream(path)) {
                old.publish(43000);
                assertEquals("42000", new String(channel.readAllBytes(), java.nio.charset.StandardCharsets.US_ASCII));
                assertEquals("43000", new String(Files.readAllBytes(path), java.nio.charset.StandardCharsets.US_ASCII));
                assertThrows(IOException.class, () -> old.publish(0));
                assertThrows(IOException.class, () -> old.publish(65536));
                assertEquals("43000", new String(Files.readAllBytes(path), java.nio.charset.StandardCharsets.US_ASCII));
            }
            assertFalse(Files.exists(path));
            assertThrows(IOException.class, () -> old.publish(44000));
            try (LiveAdbTarget next = new LiveAdbTarget(parent.toFile(), 44000)) {
                assertNotEquals(old.path(), next.path());
            }
            assertThrows(IOException.class, () -> new LiveAdbTarget(parent.toFile(), 1023));
        } finally { Files.delete(parent); }
    }

    private static NetworkMonitor.Entry entry(boolean wifi, long handle, String address, boolean approved) {
        NetworkPolicy policy = new NetworkPolicy(NetworkPolicy.Mode.ALLOWLIST,
                approved ? Set.of("home") : Set.of(), Set.of());
        return new NetworkMonitor.Entry(wifi ? NetworkSettings.Kind.WIFI : NetworkSettings.Kind.MOBILE,
            "home", "home", wifi ? "wlan0" : "rmnet0", handle, List.of(address), policy.decide("home"));
    }

    @Test public void bindingUsesSortedArgumentsNotObservationOrder() throws IOException {
        var v4 = entry(true, 710, "192.0.2.7", true);
        var v6 = entry(true, 710, "2001:db8::4", true);
        var mobile = entry(false, 98, "192.0.2.4", true);
        assertEquals("0,710,710", WifiBindingPlan.encode(List.of(v6, v4, mobile),
                new TreeSet<>(List.of("2001:db8::4", "192.0.2.7", "192.0.2.4"))));
    }

    @Test public void invalidOrAmbiguousBindingsFailClosed() {
        String ip = "192.0.2.5";
        var ips = new TreeSet<>(List.of(ip));
        var a = entry(true, 12, ip, true);
        for (var b : List.of(entry(false, 0, ip, true), entry(true, 13, ip, true),
                entry(true, 0, ip, true), entry(true, 12, ip, false))) {
            assertThrows(IOException.class, () -> WifiBindingPlan.encode(List.of(a, b), ips));
        }
        assertThrows(IOException.class, () -> WifiBindingPlan.encode(List.of(), ips));
        assertThrows(IOException.class, () -> WifiBindingPlan.encode(List.of(a), new TreeSet<>()));
    }
}
