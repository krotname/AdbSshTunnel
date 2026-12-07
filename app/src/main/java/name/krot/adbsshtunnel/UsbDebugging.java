package name.krot.adbsshtunnel;

import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.provider.Settings;
import java.io.IOException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;

/** USB debugging only: never controls charging, data role or Android RSA keys. */
public final class UsbDebugging {
    private static final AtomicBoolean busy = new AtomicBoolean();
    private UsbDebugging() { }
    public static boolean busy() { return busy.get(); }
    public static Integer state(Context c) {
        try {
            int value = Settings.Global.getInt(c.getContentResolver(), "adb_enabled");
            return value == 0 || value == 1 ? value : null;
        } catch (Settings.SettingNotFoundException | SecurityException e) { return null; }
    }
    public static UsbControlPolicy.Backend backend(Context c) {
        boolean grant = BuildConfig.WIRELESS_HOLD_SUPPORTED && c.checkSelfPermission(
            android.Manifest.permission.WRITE_SECURE_SETTINGS) == PackageManager.PERMISSION_GRANTED;
        return UsbControlPolicy.backend(RootSettings.configured(c), grant);
    }
    public static boolean request(Context context, boolean enabled, Consumer<String> completed) {
        if (!busy.compareAndSet(false, true)) return false;
        Context app = context.getApplicationContext();
        new Thread(() -> {
            String failure = null;
            try {
                switch (backend(app)) {
                    case ROOT: RootHelper.setUsbDebugging(app, enabled); break;
                    case SECURE_SETTINGS:
                        if (!Settings.Global.putInt(app.getContentResolver(), "adb_enabled", enabled ? 1 : 0))
                            throw new IOException("Android rejected USB debugging setting");
                        break;
                    default: throw new IOException("USB debugging requires root or a system settings grant");
                }
                Thread.sleep(350);
                Integer observed = state(app);
                if (observed == null || observed != (enabled ? 1 : 0))
                    throw new IOException("USB debugging readback does not match the requested state");
            } catch (Exception e) {
                if (e instanceof InterruptedException) Thread.currentThread().interrupt();
                failure = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
            } finally {
                busy.set(false);
                app.sendBroadcast(new Intent("name.krot.adbsshtunnel.STATE").setPackage(app.getPackageName()));
            }
            completed.accept(failure);
        }, "usb-debugging").start();
        return true;
    }
}
