package name.krot.adbsshtunnel;

import static org.junit.Assert.*;
import java.util.*;
import org.junit.Test;

public final class BluetoothTransportTest {
    @Test public void recognisesKernelPanInterfaceNames() {
        for (String name : new String[]{"bnep0", "bnep1", "bnep12", "bt-pan", "bt-pan0", "bt-pan12"})
            assertTrue(name, BluetoothTransport.isPanInterface(name));
        for (String name : new String[]{"bnep", "bnep123", "bt-pan123", "wlan0", "eth0",
                "BNEP0", "bnep0x", "", " bnep0"}) {
            if (name == null) continue;
            assertFalse(name, BluetoothTransport.isPanInterface(name));
        }
        assertFalse(BluetoothTransport.isPanInterface(null));
    }
    @Test public void discoversOnlyUpInterfacesWithAddresses() {
        List<BluetoothTransport.RawIface> raw = List.of(
            new BluetoothTransport.RawIface("bnep1", true, List.of("192.168.44.2")),
            new BluetoothTransport.RawIface("bnep0", true, List.of("192.168.44.1", "192.168.44.1")),
            new BluetoothTransport.RawIface("wlan0", true, List.of("192.168.1.2")),
            new BluetoothTransport.RawIface("bnep2", false, List.of("192.168.45.1")),
            new BluetoothTransport.RawIface("bt-pan", true, List.of()),
            new BluetoothTransport.RawIface("bt-pan0", true, List.of(" ", "192.168.46.1")));
        List<BluetoothTransport.Pan> pans = BluetoothTransport.discover(raw);
        assertEquals(3, pans.size());
        assertEquals("bnep0", pans.get(0).name);
        assertEquals(List.of("192.168.44.1"), pans.get(0).addresses);
        assertEquals("bnep1", pans.get(1).name);
        assertEquals("bt-pan0", pans.get(2).name);
        assertEquals(List.of("192.168.46.1"), pans.get(2).addresses);
    }
    @Test public void discoveryIsDeterministicAndEmptyForNoInterfaces() {
        assertTrue(BluetoothTransport.discover(null).isEmpty());
        assertTrue(BluetoothTransport.discover(List.of()).isEmpty());
        List<BluetoothTransport.RawIface> first = List.of(
            new BluetoothTransport.RawIface("bt-pan", true, List.of("192.168.47.2", "192.168.47.1")));
        List<BluetoothTransport.RawIface> second = List.of(
            new BluetoothTransport.RawIface("bt-pan", true, List.of("192.168.47.1", "192.168.47.2")));
        assertEquals(BluetoothTransport.discover(first).get(0).addresses,
            BluetoothTransport.discover(second).get(0).addresses);
        assertEquals(List.of("192.168.47.1", "192.168.47.2"), BluetoothTransport.discover(first).get(0).addresses);
    }
}
