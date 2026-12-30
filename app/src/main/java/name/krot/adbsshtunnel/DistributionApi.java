package name.krot.adbsshtunnel;

import android.content.Context;
import android.content.Intent;
import android.widget.LinearLayout;
import java.io.IOException;
import java.io.PrintWriter;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Future;
import java.util.function.Consumer;

/** Behavior supplied by each distribution without exposing privileged code to all flavors. */
public interface DistributionApi {
    interface WifiProof {
        String identity(long handle, String iface, List<String> addresses, long now);
        long expiresAt();
        long networkHandle();
    }

    interface WifiBackend {
        boolean active(Context context);
        void acquire(Context context);
        void release();
        WifiProof read(Context context, long started) throws IOException, InterruptedException;
    }

    interface WirelessMonitor extends AutoCloseable {
        void start();
        void networksChanged(List<NetworkMonitor.Entry> entries);
        void dump(PrintWriter writer);
        @Override void close();
    }

    interface PanMaintenance extends AutoCloseable {
        String state();
        @Override void close();
    }

    boolean rootMode(Context context);
    boolean usesRootWifi(Context context);
    boolean rootConfigured(Context context);
    String validateAdbMode(Context context, boolean root);
    void setAdbMode(Context context, boolean root);
    boolean guardReady(Intent intent);
    boolean policyAccepted(Context context);
    String rootGuardProgress();
    Future<?> verifyRootGuard(ExecutorService executor, Consumer<String> finished);
    int adbTileLabel(Context context);
    AdbPanel createAdbPanel(MainActivity activity);
    boolean showPolicyGateIfNeeded(MainActivity activity);
    void addSettingsLink(MainActivity activity, LinearLayout parent);
    void onBoot(Context context, Intent intent, Runnable finished);
    boolean chromeBootRequested(Context context);
    void openChromeFromHome() throws IOException, InterruptedException;
    WirelessMonitor createWirelessMonitor(Context context, Consumer<Boolean> listener);
    PanMaintenance createPanMaintenance(Context context);
    WifiBackend createWifiBackend(Context context);
    UsbControlPolicy.Backend usbBackend(Context context);
    String usbManualError(Context context);
    String usbUnreadableError(Context context);
    String usbBackendError(Context context);
    Integer readRootUsbState() throws IOException, InterruptedException;
    void setRootUsbState(Context context, boolean enabled) throws IOException, InterruptedException;
    UiText.Problem classifyProblem(String state);
    String localizeStatus(Context context, String state);
    String rootWifiHiddenReason(Context context);
    void dump(PrintWriter writer, Context context);
}
