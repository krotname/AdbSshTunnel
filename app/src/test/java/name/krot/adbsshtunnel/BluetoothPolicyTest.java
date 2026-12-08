package name.krot.adbsshtunnel;

import static org.junit.Assert.*;
import org.junit.Test;

public final class BluetoothPolicyTest {
    @Test public void missingAdapterOpensSettings() {
        assertEquals(BluetoothPolicy.Action.SETTINGS,
            BluetoothPolicy.action(false, false, -1));
        assertEquals(BluetoothPolicy.Action.SETTINGS,
            BluetoothPolicy.action(false, true, BluetoothPolicy.STATE_ON));
        assertEquals(BluetoothPolicy.Status.UNSUPPORTED,
            BluetoothPolicy.status(false, true, BluetoothPolicy.STATE_ON));
    }
    @Test public void missingPermissionAsksToAllowFirst() {
        assertEquals(BluetoothPolicy.Action.ALLOW,
            BluetoothPolicy.action(true, false, BluetoothPolicy.STATE_ON));
        assertEquals(BluetoothPolicy.Action.ALLOW,
            BluetoothPolicy.action(true, false, BluetoothPolicy.STATE_OFF));
        assertEquals(BluetoothPolicy.Status.NO_PERMISSION,
            BluetoothPolicy.status(true, false, BluetoothPolicy.STATE_ON));
    }
    @Test public void onOpensPairingAndOffOffersEnable() {
        assertEquals(BluetoothPolicy.Action.SETTINGS,
            BluetoothPolicy.action(true, true, BluetoothPolicy.STATE_ON));
        assertEquals(BluetoothPolicy.Status.ON,
            BluetoothPolicy.status(true, true, BluetoothPolicy.STATE_ON));
        assertEquals(BluetoothPolicy.Action.ENABLE,
            BluetoothPolicy.action(true, true, BluetoothPolicy.STATE_OFF));
        assertEquals(BluetoothPolicy.Status.OFF,
            BluetoothPolicy.status(true, true, BluetoothPolicy.STATE_OFF));
    }
    @Test public void turningStatesWaitForBroadcast() {
        for (int state : new int[]{BluetoothPolicy.STATE_TURNING_ON,
            BluetoothPolicy.STATE_TURNING_OFF, -1, 0, 99}) {
            assertEquals("state " + state, BluetoothPolicy.Action.WAIT,
                BluetoothPolicy.action(true, true, state));
            assertEquals("state " + state, BluetoothPolicy.Status.TURNING,
                BluetoothPolicy.status(true, true, state));
        }
    }
}
