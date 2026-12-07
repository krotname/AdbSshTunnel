package name.krot.adbsshtunnel;

/** A settings link is not a successful system toggle. */
public final class UsbControlPolicy {
    public enum Backend { ROOT, SECURE_SETTINGS, MANUAL }
    private UsbControlPolicy() { }
    public static Integer rootState(String report) {
        if (report == null) return null;
        Integer value = null; boolean seen = false;
        for (String line : report.split("\\R")) {
            if (!line.startsWith("usb_adb=")) continue;
            if (seen) return null;
            seen = true;
            if (line.equals("usb_adb=0")) value = 0;
            else if (line.equals("usb_adb=1")) value = 1;
            else return null;
        }
        return value;
    }
    public static Backend backend(boolean rootConfigured, boolean secureGrant) {
        if (rootConfigured) return Backend.ROOT;
        return secureGrant ? Backend.SECURE_SETTINGS : Backend.MANUAL;
    }
}
