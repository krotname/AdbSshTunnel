package name.krot.adbsshtunnel;

import org.junit.Test;
import static org.junit.Assert.*;

public final class UsbControlPolicyTest {
    @Test public void controllerReadbackIsStrictAndIndependentOfAnAppProjection() {
        assertEquals(Integer.valueOf(1), UsbControlPolicy.rootState("enabled=1\nusb_adb=1\nadb_key_timeout=0\n"));
        assertEquals(Integer.valueOf(0), UsbControlPolicy.rootState("usb_adb=0\r\n"));
        assertNull(UsbControlPolicy.rootState("usb_adb=unknown\n"));
        assertNull(UsbControlPolicy.rootState("usb_adb=0\nusb_adb=1\n"));
        assertNull(UsbControlPolicy.rootState("usb_adb=1;id\n"));
        assertNull(UsbControlPolicy.rootState("enabled=1\n"));
    }
    @Test public void configuredRootOwnsItsHoldEvenWhenSystemGrantExists() {
        assertEquals(UsbControlPolicy.Backend.ROOT, UsbControlPolicy.backend(true, true));
        assertEquals(UsbControlPolicy.Backend.ROOT, UsbControlPolicy.backend(true, false));
    }
    @Test public void explicitlyGrantedSystemPermissionCanControlWithoutRoot() {
        assertEquals(UsbControlPolicy.Backend.SECURE_SETTINGS, UsbControlPolicy.backend(false, true));
    }
    @Test public void noPermissionMeansManualSettingsNotAFakeToggle() {
        assertEquals(UsbControlPolicy.Backend.MANUAL, UsbControlPolicy.backend(false, false));
    }
}
