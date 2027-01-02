# R8 optimizes and obfuscates release Java code. Keep only entry points
# referenced by name from app_process or native code.
-keep class name.krot.adbsshtunnel.RootWifiIdentityRoot {
    public static void main(java.lang.String[]);
}
-keep class name.krot.adbsshtunnel.BluetoothPanRecoveryRoot {
    public static void main(java.lang.String[]);
}
-keep class com.hardbacknutter.sshd.SshdService {
    public static java.lang.String getDropbearVersion();
    private static native java.lang.String loadedDropbearVersion();
}
-keep class name.krot.adbsshtunnel.HostKeyGenerator {
    public static native byte[] generate();
}
