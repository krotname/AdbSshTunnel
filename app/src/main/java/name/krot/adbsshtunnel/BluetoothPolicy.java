package name.krot.adbsshtunnel;

/** Pure Bluetooth pairing decision; contains no Android state. */
public final class BluetoothPolicy {
    /** Single action the home card offers for the current adapter state. */
    public enum Action {
        /** No adapter: only system settings can explain it. */
        SETTINGS,
        /** Android 12+ hides the adapter: the app needs BLUETOOTH_CONNECT first. */
        ALLOW,
        /** Adapter is off; one tap asks Android to enable it. */
        ENABLE,
        /** Adapter is on; one tap disables it, the card opens pairing. */
        DISABLE,
        /** Adapter is turning on/off: wait for the system broadcast. */
        WAIT
    }
    /** What the status line shows. */
    public enum Status { UNSUPPORTED, NO_PERMISSION, OFF, TURNING, ON }
    // Mirror of BluetoothAdapter states, without an Android dependency.
    public static final int STATE_OFF = 10;
    public static final int STATE_TURNING_ON = 11;
    public static final int STATE_ON = 12;
    public static final int STATE_TURNING_OFF = 13;
    private BluetoothPolicy() { }
    public static Action action(boolean adapterPresent, boolean permissionGranted, int adapterState) {
        if (!adapterPresent) return Action.SETTINGS;
        if (!permissionGranted) return Action.ALLOW;
        if (adapterState == STATE_ON) return Action.DISABLE;
        if (adapterState == STATE_OFF) return Action.ENABLE;
        return Action.WAIT;
    }
    public static Status status(boolean adapterPresent, boolean permissionGranted, int adapterState) {
        if (!adapterPresent) return Status.UNSUPPORTED;
        if (!permissionGranted) return Status.NO_PERMISSION;
        if (adapterState == STATE_ON) return Status.ON;
        if (adapterState == STATE_OFF) return Status.OFF;
        return Status.TURNING;
    }
}
