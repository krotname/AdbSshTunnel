package name.krot.adbsshtunnel;

import org.junit.Test;
import static org.junit.Assert.*;

public class BluetoothPanRecoveryRootTest {
    @Test public void nativePanStateMustBeExplicitlyOn() {
        assertTrue(BluetoothPanRecoveryRoot.panEnabled("Profile: PanService\n  mTetherOn: true\n"));
        assertFalse(BluetoothPanRecoveryRoot.panEnabled("Profile: PanService\n  mTetherOn: false\n"));
        assertFalse(BluetoothPanRecoveryRoot.panEnabled("Profile: Other\n  mTetherOn: true\n"));
        assertFalse(BluetoothPanRecoveryRoot.panEnabled("Profile: PanService\nProfile: Other\n mTetherOn: true\n"));
        assertFalse(BluetoothPanRecoveryRoot.panEnabled("Permission denied\n"));
    }
}
