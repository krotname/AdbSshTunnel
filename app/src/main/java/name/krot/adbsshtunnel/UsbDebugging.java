package name.krot.adbsshtunnel;

import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Build;
import android.provider.Settings;
import java.io.IOException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;

/** USB debugging only: never controls charging, data role or Android RSA keys. */
public final class UsbDebugging {
    private static final AtomicBoolean busy = new AtomicBoolean();
    private static final AtomicBoolean reading = new AtomicBoolean();
    private static final java.util.concurrent.atomic.AtomicLong generation = new java.util.concurrent.atomic.AtomicLong();
    private static volatile Integer rootState;
    private UsbDebugging() { }
    public static boolean busy() { return busy.get(); }
    public static boolean checking() { return reading.get(); }
    public static Integer state(Context c) {
        if (backend(c) == UsbControlPolicy.Backend.ROOT) return rootState;
        return systemState(c);
    }
    private static Integer systemState(Context c) {
        // A protected system USB broadcast confirms an active ADB function even
        // when an app-visible developer-setting projection is masked.
        boolean broadcast = false;
        try {
            Intent usb = c.registerReceiver(null, new android.content.IntentFilter("android.hardware.usb.action.USB_STATE"));
            broadcast = usb != null && usb.getBooleanExtra("adb", false);
        } catch (RuntimeException ignored) { /* Fall back to the settings provider. */ }
        if (broadcast) return 1;
        // Prefer the provider value over a process-local Settings cache/projection.
        Integer reported = null;
        try (android.database.Cursor cursor = c.getContentResolver().query(
                Settings.Global.getUriFor("adb_enabled"), new String[]{"value"}, null, null, null)) {
            if (cursor != null && cursor.moveToFirst()) {
                int column = cursor.getColumnIndex("value");
                String value = column < 0 ? null : cursor.getString(column);
                if ("0".equals(value)) reported = 0;
                if ("1".equals(value)) reported = 1;
            }
        } catch (RuntimeException ignored) { /* Use the supported Settings API fallback. */ }
        if (reported == null) {
            try {
                int value = Settings.Global.getInt(c.getContentResolver(), "adb_enabled");
                if (value == 0 || value == 1) reported = value;
            } catch (Settings.SettingNotFoundException | SecurityException ignored) { }
        }
        if (reported != null && reported == 1) return 1;
        // Android 16+ masks this legacy projection for apps: they read 0 even while
        // ADB is on. An unreadable value is reported as unknown instead of a lie.
        if (reported != null && reported == 0 && Build.VERSION.SDK_INT >= 36) return null;
        return reported;
    }
    public static UsbControlPolicy.Backend backend(Context c) {
        boolean grant = BuildConfig.WIRELESS_HOLD_SUPPORTED && c.checkSelfPermission(
            android.Manifest.permission.WRITE_SECURE_SETTINGS) == PackageManager.PERMISSION_GRANTED;
        return UsbControlPolicy.backend(RootSettings.configured(c), grant);
    }
    private static Integer readRootState() throws IOException, InterruptedException {
        Integer observed = UsbControlPolicy.rootState(RootHelper.status());
        if (observed == null) throw new IOException("Controller did not return a verified USB state");
        return observed;
    }
    public static void refreshState(Context context) {
        if (backend(context) != UsbControlPolicy.Backend.ROOT || busy.get() || !reading.compareAndSet(false, true)) return;
        Context app = context.getApplicationContext();
        long token = generation.get();
        new Thread(() -> {
            Integer observed = null;
            try { observed = readRootState(); }
            catch (Exception e) { if (e instanceof InterruptedException) Thread.currentThread().interrupt(); }
            if (generation.get() == token && !busy.get()) rootState = observed;
            reading.set(false);
            app.sendBroadcast(new Intent("name.krot.adbsshtunnel.STATE").setPackage(app.getPackageName()));
        }, "usb-state").start();
    }
    public static boolean request(Context context, boolean enabled, Consumer<String> completed) {
        if (backend(context) == UsbControlPolicy.Backend.SECURE_SETTINGS && systemState(context) == null) {
            completed.accept("USB debugging state is not readable on this Android version; use root mode or system settings");
            return true;
        }
        if (!busy.compareAndSet(false, true)) return false;
        generation.incrementAndGet();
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
                long deadline = android.os.SystemClock.elapsedRealtime() + 10000;
                Integer observed;
                do {
                    Thread.sleep(100);
                    observed = backend(app) == UsbControlPolicy.Backend.ROOT ? readRootState() : systemState(app);
                    if (observed != null && observed == (enabled ? 1 : 0)) break;
                } while (android.os.SystemClock.elapsedRealtime() < deadline);
                if (backend(app) == UsbControlPolicy.Backend.ROOT) rootState = observed;
                if (observed == null || observed != (enabled ? 1 : 0))
                    throw new IOException("USB debugging readback does not match the requested state");
            } catch (Exception e) {
                if (backend(app) == UsbControlPolicy.Backend.ROOT) rootState = null;
                if (e instanceof InterruptedException) Thread.currentThread().interrupt();
                failure = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
            } finally {
                generation.incrementAndGet();
                busy.set(false);
                app.sendBroadcast(new Intent("name.krot.adbsshtunnel.STATE").setPackage(app.getPackageName()));
            }
            completed.accept(failure);
        }, "usb-debugging").start();
        return true;
    }
}