package name.krot.adbsshtunnel;

import java.io.*;
import java.util.*;
import org.junit.Test;
import static org.junit.Assert.*;
import static name.krot.adbsshtunnel.NetworkSettings.Kind.*;

public final class GuestSessionTest {
    private static NetworkMonitor.Entry network(NetworkSettings.Kind kind, long handle, String id,
                                                NetworkPolicy.Mode mode) {
        return new NetworkMonitor.Entry(kind, id, "test", "fixture", handle, List.of("192.0.2.4"),
                new NetworkPolicy(mode, Set.of("home", "blocked"), Set.of("blocked")).decide(id));
    }

    @Test public void onlyUnlistedKnownWifi() {
        NetworkPolicy.Mode mode = NetworkPolicy.Mode.ALLOWLIST;
        NetworkMonitor.Entry guest = network(WIFI, 10, "guest", mode);
        assertSame(guest, GuestSession.guest(List.of(guest)));
        for (String id : new String[]{"blocked", "home", null, "", "<unknown ssid>"}) {
            assertFalse(GuestSession.usable(network(WIFI, 10, id, mode)));
        }
        assertFalse(GuestSession.usable(network(WIFI, 10, "guest", NetworkPolicy.Mode.DISABLED)));
        assertFalse(GuestSession.usable(network(WIFI, 10, "guest", NetworkPolicy.Mode.BLOCKLIST)));
        assertFalse(GuestSession.usable(network(BLUETOOTH, 10, "guest", mode)));
        assertNull(GuestSession.guest(List.of(guest, network(WIFI, 11, "other", mode))));
        assertFalse(GuestSession.present(guest, List.of(network(WIFI, 11, "guest", mode))));
        assertFalse(GuestSession.present(guest, List.of(network(WIFI, 10, "other", mode))));
        assertTrue(GuestSession.present(guest, List.of(guest, network(MOBILE, 11, "12345", mode))));
        assertTrue(GuestSession.usable(network(MOBILE, 11, "12345", mode)));
        assertFalse(GuestSession.usable(network(MOBILE, 11, "blocked", mode)));
        assertFalse(GuestSession.usable(network(MOBILE, 11, null, mode)));
    }

    @Test public void endpointRequiresFullPinAndPort() {
        String pin = "#" + "ab".repeat(32);
        new HandoffTransport("example.org:443" + pin).close();
        for (String bad : new String[]{"host:0", "host:65536", "ssh://host:4", "user@host:4", ":13"})
            assertThrows(IllegalArgumentException.class, () -> new HandoffTransport(bad + pin));
        assertThrows(IllegalArgumentException.class, () -> new HandoffTransport("host:443#abcd"));
    }

    @Test public void newKeysEndsMobileBytesExactly() throws Exception {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        DataOutputStream out = new DataOutputStream(bytes);
        out.writeBytes("SSH-2.0-OpenSSH\r\n");
        for (int type : new int[]{20, 30, 21}) {
            out.writeInt(12);
            out.writeByte(10);
            out.writeByte(type);
            out.write(new byte[10]);
        }
        byte[] expected = bytes.toByteArray();
        out.writeByte(42);
        ByteArrayInputStream source = new ByteArrayInputStream(bytes.toByteArray());
        ByteArrayOutputStream sent = new ByteArrayOutputStream();
        HandoffTransport.exchange(source, sent);
        assertArrayEquals(expected, sent.toByteArray());
        assertEquals(42, source.read());
        for (int length : new int[]{0, 11, expected.length - 1})
            assertThrows(IOException.class, () -> HandoffTransport.exchange(
                    new ByteArrayInputStream(expected, 0, length), sent));
    }
}
