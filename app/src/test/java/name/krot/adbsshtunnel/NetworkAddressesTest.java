package name.krot.adbsshtunnel;

import java.net.InetAddress;
import org.junit.Test;
import static org.junit.Assert.*;

public final class NetworkAddressesTest {
    @Test public void preservesIpv4AndBracketsIpv6ForDropbearAndOpenSsh() {
        assertEquals("192.0.2.5:19191", NetworkAddresses.listenSpec("192.0.2.5", 19191));
        assertEquals("[2001:db8::5]:19191", NetworkAddresses.listenSpec("2001:db8::5", 19191));
        assertEquals("192.0.2.5", NetworkAddresses.sshHost("192.0.2.5"));
        assertEquals("[2001:db8::5]", NetworkAddresses.sshHost("2001:db8::5"));
    }

    @Test public void acceptsGlobalAndUniqueLocalIpv6ButRejectsScopedOrNonUnicast() throws Exception {
        for (String address : new String[]{"192.0.2.5", "2001:db8::5", "fd00::5"})
            assertTrue(address, NetworkAddresses.usableLinkAddress(InetAddress.getByName(address)));
        for (String address : new String[]{"127.0.0.1", "0.0.0.0", "224.0.0.1", "::1", "::",
                "fe80::1", "ff02::1"})
            assertFalse(address, NetworkAddresses.usableLinkAddress(InetAddress.getByName(address)));
    }
}
