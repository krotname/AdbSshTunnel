package name.krot.adbsshtunnel;

/** A settings link is not a successful system toggle. */
public final class UsbControlPolicy {
    public enum Backend { ROOT, SECURE_SETTINGS, MANUAL }
    private UsbControlPolicy() { }
    public static Backend backend(boolean rootConfigured, boolean secureGrant) {
        if (rootConfigured) return Backend.ROOT;
        return secureGrant ? Backend.SECURE_SETTINGS : Backend.MANUAL;
    }
}
