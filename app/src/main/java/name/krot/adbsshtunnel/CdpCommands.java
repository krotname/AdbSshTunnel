package name.krot.adbsshtunnel;

/** Host-side SDK ADB commands; never opens a CDP listener on the phone. */
public final class CdpCommands {
    private CdpCommands() { }
    public static String target(boolean usb) { return usb ? "USB_SERIAL" : "127.0.0.1:15555"; }
    public static String ssh() {
        return "ssh -N -o StrictHostKeyChecking=yes -o ExitOnForwardFailure=yes"
            + " -L 127.0.0.1:15555:127.0.0.1:5555 -p " + BuildConfig.SSH_PORT + " -i YOUR_KEY USER@PHONE_ADDRESS";
    }
    public static String setup(boolean usb) {
        return (usb ? "adb devices -l\n" : "adb connect 127.0.0.1:15555\n")
            + "adb -s " + target(usb) + " forward --no-rebind tcp:9222 localabstract:chrome_devtools_remote\n"
            + "curl http://127.0.0.1:9222/json/version\n"
            + "curl http://127.0.0.1:9222/json/list";
    }
    public static String cleanup(boolean usb) {
        return "adb -s " + target(usb) + " forward --remove tcp:9222";
    }
}
