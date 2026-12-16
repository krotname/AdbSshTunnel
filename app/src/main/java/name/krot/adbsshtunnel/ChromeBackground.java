package name.krot.adbsshtunnel;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.os.Handler;
import android.os.Looper;

import androidx.browser.customtabs.CustomTabsClient;
import androidx.browser.customtabs.CustomTabsServiceConnection;

import java.util.concurrent.ForkJoinPool;

/** Optional Custom Tabs client. No CDP requests, URLs, root calls or wake locks. */
public final class ChromeBackground implements ChromeBinding.Host {
    private static final String KEY = "chrome_background";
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

    public void sync() { binding.setEnabled(requested(context)); }
    public void close() { binding.setEnabled(false); }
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
        context.sendBroadcast(new Intent("name.krot.adbsshtunnel.STATE").setPackage(context.getPackageName()));
    }
}
