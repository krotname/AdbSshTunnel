package name.krot.adbsshtunnel;

import android.Manifest;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Build;
import android.widget.LinearLayout;
import java.io.IOException;
import java.io.PrintWriter;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Future;
import java.util.function.Consumer;

/** Full and RuStore distribution hooks. Huawei compiles a separate no-root implementation. */
public final class Distribution implements DistributionApi {
    private static final Distribution INSTANCE = new Distribution();
    private Distribution() { }
    public static Distribution get() { return INSTANCE; }

    @Override public boolean rootMode(Context context) {
        return Settings.prefs(context).getBoolean("root_mode", false);
    }

    @Override public boolean usesRootWifi(Context context) { return rootMode(context); }

    @Override public boolean rootConfigured(Context context) {
        return RootSettings.configured(context);
    }

    @Override public String validateAdbMode(Context context, boolean root) {
        if (root && !RootSettings.configured(context))
            return "Root ADB controller is not installed; set it up in the app";
        return null;
    }

    @Override public void setAdbMode(Context context, boolean root) {
        Settings.prefs(context).edit().putBoolean("root_mode", root).commit();
    }

    @Override public boolean guardReady(Intent intent) {
        return intent != null && intent.getBooleanExtra("root_guard_ready", false);
    }

    @Override public boolean policyAccepted(Context context) { return true; }

    @Override public String rootGuardProgress() { return "Checking root ADB protection"; }

    @Override public Future<?> verifyRootGuard(ExecutorService executor, Consumer<String> finished) {
        return executor.submit(() -> {
            String failure = null;
            try { RootHelper.verifyGuard(); }
            catch (IOException e) { failure = e.getMessage(); }
            catch (InterruptedException e) { Thread.currentThread().interrupt(); failure = "Root check interrupted"; }
            finished.accept(failure);
        });
    }

    @Override public int adbTileLabel(Context context) {
        return rootMode(context) ? R.string.root_adb
            : Build.VERSION.SDK_INT < 30 ? R.string.legacy_adb_mode : R.string.wireless_title;
    }

    @Override public AdbPanel createAdbPanel(MainActivity activity) {
        return new RootAdbPanel(activity);
    }

    @Override public boolean showPolicyGateIfNeeded(MainActivity activity) { return true; }

    @Override public void addSettingsLink(MainActivity activity, LinearLayout parent) { }

    @Override public void onBoot(Context context, Intent intent, Runnable finished) {
        if (RootSettings.configured(context)) RootMaintenanceJob.schedule(context);
        if (Intent.ACTION_MY_PACKAGE_REPLACED.equals(intent.getAction()) && RootSettings.configured(context)) {
            new Thread(() -> {
                try { RootHelper.configure(context, RootSettings.read(context)); }
                catch (Exception e) {
                    Settings.prefs(context).edit().putString("root_controller_error", e.getMessage()).apply();
                } finally { finished.run(); }
            }, "controller-update").start();
        } else finished.run();
    }

    @Override public boolean chromeBootRequested(Context context) { return rootMode(context); }

    @Override public void openChromeFromHome() throws IOException, InterruptedException {
        RootHelper.openChromeFromHome();
    }

    @Override public WirelessMonitor createWirelessMonitor(Context context, Consumer<Boolean> listener) {
        return new WirelessDebuggingHold(context, listener);
    }

    @Override public PanMaintenance createPanMaintenance(Context context) {
        return new BluetoothPanRecovery(context);
    }

    @Override public WifiBackend createWifiBackend(Context context) { return new RootWifiBackend(); }

    @Override public UsbControlPolicy.Backend usbBackend(Context context) {
        boolean grant = BuildConfig.WIRELESS_HOLD_SUPPORTED && context.checkSelfPermission(
            Manifest.permission.WRITE_SECURE_SETTINGS) == PackageManager.PERMISSION_GRANTED;
        return UsbControlPolicy.backend(RootSettings.configured(context), grant);
    }

    @Override public String usbManualError(Context context) {
        return "USB debugging needs root or the system settings grant";
    }

    @Override public String usbUnreadableError(Context context) {
        return "USB debugging state is not readable on this Android version; use root mode or system settings";
    }

    @Override public String usbBackendError(Context context) {
        return "USB debugging requires root or a system settings grant";
    }

    @Override public Integer readRootUsbState() throws IOException, InterruptedException {
        Integer observed = UsbControlPolicy.rootState(RootHelper.status());
        if (observed == null) throw new IOException("Controller did not return a verified USB state");
        return observed;
    }

    @Override public void setRootUsbState(Context context, boolean enabled)
            throws IOException, InterruptedException {
        RootHelper.setUsbDebugging(context, enabled);
    }

    @Override public UiText.Problem classifyProblem(String state) { return RootProblems.classify(state); }

    @Override public String localizeStatus(Context context, String state) {
        return RootProblems.localize(context, state);
    }

    @Override public String rootWifiHiddenReason(Context context) {
        return usesRootWifi(context) ? context.getString(R.string.hidden_wifi_root) : null;
    }

    @Override public void dump(PrintWriter writer, Context context) {
        writer.println("root_mode=" + rootMode(context));
    }
}
