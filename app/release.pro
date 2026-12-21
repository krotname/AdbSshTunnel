# R8 optimizes and obfuscates release Java code. Keep only entry points
# referenced by name from app_process or native code.
-keep class name.krot.adbsshtunnel.RootWifiIdentityRoot {
    public static void main(java.lang.String[]);
}
-keep class name.krot.adbsshtunnel.BluetoothPanRecoveryRoot {
    public static void main(java.lang.String[]);
}
-keep class com.hardbacknutter.sshd.SshdService {
    public static native java.lang.String getDropbearVersion();
}
-keep class name.krot.adbsshtunnel.HostKeyGenerator {
    public static native byte[] generate();
}
