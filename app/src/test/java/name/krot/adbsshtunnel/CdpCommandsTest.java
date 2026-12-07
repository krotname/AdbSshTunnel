package name.krot.adbsshtunnel;

import org.junit.Test;
import static org.junit.Assert.*;

public final class CdpCommandsTest {
    @Test public void usbUsesAnExplicitDeviceWithoutStartingNetworkAdb() {
        assertTrue(CdpCommands.setup(true).startsWith("adb devices -l\n"));
        assertTrue(CdpCommands.setup(true).contains("adb -s USB_SERIAL forward --no-rebind"));
        assertFalse(CdpCommands.setup(true).contains("adb connect"));
        assertFalse(CdpCommands.setup(true).contains("tcpip"));
    }
    @Test public void wirelessKeepsTheExistingSshSecurityBoundary() {
        assertTrue(CdpCommands.ssh().contains("StrictHostKeyChecking=yes"));
        assertTrue(CdpCommands.ssh().contains("-L 127.0.0.1:15555:127.0.0.1:5555"));
        assertFalse(CdpCommands.ssh().contains(":9222"));
        assertTrue(CdpCommands.setup(false).contains("adb -s 127.0.0.1:15555 forward --no-rebind"));
    }
    @Test public void bothModesUseOnlyChromeAndScopedCleanup() {
        for (boolean usb : new boolean[]{true, false}) {
            String setup = CdpCommands.setup(usb);
            assertTrue(setup.contains("localabstract:chrome_devtools_remote"));
            assertTrue(setup.contains("http://127.0.0.1:9222/json/version"));
            assertTrue(setup.contains("http://127.0.0.1:9222/json/list"));
            assertEquals("adb -s " + CdpCommands.target(usb) + " forward --remove tcp:9222", CdpCommands.cleanup(usb));
            assertFalse(setup.contains("su "));
            assertFalse(setup.contains("0.0.0.0"));
        }
    }
}
