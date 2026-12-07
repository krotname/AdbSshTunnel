package name.krot.adbsshtunnel;

import org.junit.Test;
import static org.junit.Assert.*;

public final class UsbControlPolicyTest {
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
