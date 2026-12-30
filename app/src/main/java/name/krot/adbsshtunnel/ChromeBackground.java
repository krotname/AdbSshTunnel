package name.krot.adbsshtunnel;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;

import androidx.browser.customtabs.CustomTabsClient;
import androidx.browser.customtabs.CustomTabsServiceConnection;

import java.util.concurrent.ForkJoinPool;

/** Custom Tabs binding in both modes, plus a separately enabled first launch in Root ADB. */
public final class ChromeBackground implements ChromeBinding.Host {
    private static final String KEY = "chrome_background";
    private static final String BOOT = "chrome_open_after_boot";
    private final ChromeBoot.Window boot = new ChromeBoot.Window();
    private final Runnable launch = this::launchFromHome;
    private final Context context;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final ChromeBinding binding = new ChromeBinding(this);
    private volatile CustomTabsServiceConnection connection;

    public ChromeBackground(Context context) { this.context = context; }

    public static boolean requested(Context context) {
        return Settings.prefs(context).getBoolean(KEY, false);
    }

    public static void request(Context context, boolean enabled) {
        Settings.prefs(context).edit().putBoolean(KEY, enabled).apply();
    }

    public void sync() {
        if (!bootRequested(context)) cancelBoot();
        binding.setEnabled(requested(context));
    }

    private void cancelBoot() {
        boot.cancel();
        handler.removeCallbacks(launch);
    }

    public void close() {
        cancelBoot();
        binding.setEnabled(false);
    }

    public static void requestBoot(Context context, boolean enabled) {
        Settings.prefs(context).edit().putBoolean(BOOT, enabled).apply();
    }

    public static boolean bootSelected(Context context) {
        return Settings.prefs(context).getBoolean(BOOT, false);
    }

    public static boolean bootRequested(Context context) {
        return Settings.enabled(context) && requested(context) && bootSelected(context)
                && Distribution.get().chromeBootRequested(context);
    }

    /** Only reached for BOOT_COMPLETED after successful root guard verification. */
    public void afterBoot() {
        boot.arm(SystemClock.elapsedRealtime());
        scheduleLaunchIfReady();
    }

    // The root check and Custom Tabs connection can finish in either order.
    private void scheduleLaunchIfReady() {
        handler.removeCallbacks(launch);
        if (boot.ready(SystemClock.elapsedRealtime(), binding.state())) {
            handler.postDelayed(launch, 2500);
        }
    }

    private void launchFromHome() {
        if (!boot.take(SystemClock.elapsedRealtime(), binding.state()) || !bootRequested(context)) return;
        ForkJoinPool.commonPool().execute(() -> {
            android.app.KeyguardManager lock = context.getSystemService(android.app.KeyguardManager.class);
            android.os.UserManager user = context.getSystemService(android.os.UserManager.class);
            if (lock == null || user == null || lock.isKeyguardLocked() || !user.isUserUnlocked()
                    || !user.isSystemUser() || !bootRequested(context) || !"bound".equals(binding.state())) return;
            try { Distribution.get().openChromeFromHome(); }
            catch (java.io.IOException | SecurityException ignored) { /* Manual launch remains available. */ }
            catch (InterruptedException interrupted) { Thread.currentThread().interrupt(); }
        });
    }
    public String state() { return binding.state(); }

    @Override public boolean bind(ChromeBinding.Attempt attempt) {
        connection = new CustomTabsServiceConnection() {
            @Override public void onCustomTabsServiceConnected(ComponentName name, CustomTabsClient client) {
                if (!attempt.connected()) return;
                // Warm up a cold browser after boot without navigating or bringing it on screen.
                ForkJoinPool.commonPool().execute(() -> {
                    if (connection != this) return;
                    try { client.warmup(0L); }
                    catch (RuntimeException ignored) { /* Binding alone can still keep Chrome active. */ }
                });
            }

            @Override public void onServiceDisconnected(ComponentName name) { attempt.disconnected(); }
            @Override public void onBindingDied(ComponentName name) { attempt.died(); }
            @Override public void onNullBinding(ComponentName name) { attempt.died(); }
        };
        try {
            return CustomTabsClient.bindCustomTabsServicePreservePriority(
                    context, "com.android.chrome", connection);
        } catch (SecurityException | IllegalArgumentException | IllegalStateException denied) {
            return false;
        }
    }

    @Override public void unbind() {
        CustomTabsServiceConnection old = connection;
        connection = null;
        try { context.unbindService(old); }
        catch (IllegalArgumentException | SecurityException ignored) { /* Bind was rejected. */ }
    }

    @Override public void schedule(Runnable callback, long delayMs) {
        handler.postDelayed(callback, delayMs);
    }

    @Override public void cancel(Runnable callback) { handler.removeCallbacks(callback); }

    @Override public void changed() {
        scheduleLaunchIfReady();
        context.sendBroadcast(new Intent("name.krot.adbsshtunnel.STATE").setPackage(context.getPackageName()));
    }
}
