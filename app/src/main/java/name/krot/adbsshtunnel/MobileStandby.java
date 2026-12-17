package name.krot.adbsshtunnel;

import android.content.Context;
import android.net.ConnectivityManager;
import android.net.NetworkCapabilities;
import android.net.NetworkRequest;

import java.util.function.Supplier;

/** One service-owned cellular request. Calls are serialized on the main looper. */
public final class MobileStandby implements AutoCloseable {
    private static final String KEY = "mobile_standby";
    private final Supplier<Runnable> acquire;
    private Runnable release;
    private boolean failed;

    public MobileStandby(Context context) {
        this(() -> request(context));
    }

    MobileStandby(Supplier<Runnable> acquire) {
        this.acquire = acquire;
    }

    public static boolean selected(Context context) {
        return Settings.prefs(context).getBoolean(KEY, false);
    }

    static void select(Context context, boolean selected) {
        Settings.prefs(context).edit().putBoolean(KEY, selected).apply();
    }

    private static Runnable request(Context context) {
        ConnectivityManager manager = context.getSystemService(ConnectivityManager.class);
        // NetworkMonitor remains the sole source of identities, addresses and policy decisions.
        ConnectivityManager.NetworkCallback callback = new ConnectivityManager.NetworkCallback();
        NetworkRequest request = new NetworkRequest.Builder()
                .addTransportType(NetworkCapabilities.TRANSPORT_CELLULAR)
                .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                .addCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)
                .build();
        manager.requestNetwork(request, callback);
        return () -> manager.unregisterNetworkCallback(callback);
    }

    public void sync(Context context) {
        update(selected(context), Settings.enabled(context), Settings.vpnOnly(context));
    }

    void update(boolean selected, boolean enabled, boolean vpnOnly) {
        if (!selected || !enabled || vpnOnly) {
            close();
            return;
        }
        failed = false;
        if (release == null) {
            try { release = acquire.get(); }
            catch (RuntimeException denied) { failed = true; }
        }
    }

    public boolean failed() { return failed; }

    @Override public void close() {
        failed = false;
        if (release == null) return;
        try {
            release.run();
            release = null;
        } catch (IllegalArgumentException alreadyReleased) {
            release = null;
        } catch (RuntimeException unavailable) {
            // Retain the callback for a later release, never allocate a duplicate.
            failed = true;
        }
    }
}
