package name.krot.adbsshtunnel;

import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.widget.LinearLayout;
import java.io.IOException;
import java.io.PrintWriter;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Future;
import java.util.function.Consumer;

/** AppGallery/Huawei distribution: manual Wireless Debugging only, with no privileged code. */
public final class Distribution implements DistributionApi {
    private static final Distribution INSTANCE = new Distribution();
    private static final WifiBackend NO_WIFI_BACKEND = new WifiBackend() {
        @Override public boolean active(Context context) { return false; }
        @Override public void acquire(Context context) { }
        @Override public void release() { }
        @Override public WifiProof read(Context context, long started) { return null; }
    };
    private static final PanMaintenance NO_PAN_MAINTENANCE = new PanMaintenance() {
        @Override public String state() { return "inactive"; }
        @Override public void close() { }
    };
    private Distribution() { }
    public static Distribution get() { return INSTANCE; }

    @Override public boolean rootMode(Context context) { return false; }
    @Override public boolean usesRootWifi(Context context) { return false; }
    @Override public boolean rootConfigured(Context context) { return false; }

    @Override public String validateAdbMode(Context context, boolean root) {
        return root ? "ADB mode is not available in this build" : null;
    }

    @Override public void setAdbMode(Context context, boolean root) {
        // The Huawei build never reads a saved root ADB preference.
    }

    @Override public boolean guardReady(Intent intent) { return false; }
    @Override public boolean policyAccepted(Context context) { return PrivacyGate.accepted(context); }
    @Override public String rootGuardProgress() { return null; }
    @Override public Future<?> verifyRootGuard(ExecutorService executor, Consumer<String> finished) {
        return null;
    }

    @Override public int adbTileLabel(Context context) {
        return Build.VERSION.SDK_INT < 30 ? R.string.legacy_adb_mode : R.string.wireless_title;
    }

    @Override public AdbPanel createAdbPanel(MainActivity activity) {
        return new HuaweiAdbPanel(activity);
    }

    @Override public boolean showPolicyGateIfNeeded(MainActivity activity) {
        return PrivacyGate.showIfNeeded(activity);
    }

    @Override public void addSettingsLink(MainActivity activity, LinearLayout parent) {
        PrivacyGate.addSettingsLink(activity, parent);
    }

    @Override public void onBoot(Context context, Intent intent, Runnable finished) { finished.run(); }
    @Override public boolean chromeBootRequested(Context context) { return false; }
    @Override public void openChromeFromHome() throws IOException, InterruptedException { }

    @Override public WirelessMonitor createWirelessMonitor(Context context, Consumer<Boolean> listener) {
        return new BasicWirelessDebuggingMonitor(context, listener);
    }

    @Override public PanMaintenance createPanMaintenance(Context context) { return NO_PAN_MAINTENANCE; }
    @Override public WifiBackend createWifiBackend(Context context) { return NO_WIFI_BACKEND; }
    @Override public UsbControlPolicy.Backend usbBackend(Context context) {
        return UsbControlPolicy.Backend.MANUAL;
    }

    @Override public String usbManualError(Context context) {
        return "USB debugging is controlled manually in Developer options";
    }

    @Override public String usbUnreadableError(Context context) {
        return "USB debugging state is not readable on this Android version";
    }

    @Override public String usbBackendError(Context context) {
        return "USB debugging is unavailable in this build";
    }

    @Override public Integer readRootUsbState() throws IOException {
        throw new IOException("Unsupported in this build");
    }

    @Override public void setRootUsbState(Context context, boolean enabled) throws IOException {
        throw new IOException("Unsupported in this build");
    }

    @Override public UiText.Problem classifyProblem(String state) { return null; }
    @Override public String localizeStatus(Context context, String state) { return null; }
    @Override public String rootWifiHiddenReason(Context context) { return null; }

    @Override public void dump(PrintWriter writer, Context context) {
        writer.print(" adb_mode=wireless");
    }
}
