package name.krot.adbsshtunnel;

import android.content.Context;
import java.io.IOException;
import java.util.List;

/** Root-helper Wi-Fi proof; the same binding checks as before remain in NetworkMonitor. */
final class RootWifiBackend implements DistributionApi.WifiBackend {
    @Override public boolean active(Context context) {
        return Settings.prefs(context).getBoolean("root_mode", false);
    }

    @Override public void acquire(Context context) {
        RootHelper.acquireWifiSession(context);
    }

    @Override public void release() {
        RootHelper.releaseWifiSession();
    }

    @Override public DistributionApi.WifiProof read(Context context, long started)
            throws IOException, InterruptedException {
        RootWifiSnapshot snapshot = RootWifiSnapshot.parse(RootHelper.readWifiIdentity(context), started);
        if (snapshot == null) return null;
        return new DistributionApi.WifiProof() {
            @Override public String identity(long handle, String iface, List<String> addresses, long now) {
                return snapshot.identity(handle, iface, addresses, now);
            }

            @Override public long expiresAt() {
                return started + RootWifiSnapshot.MAX_AGE_MS;
            }

            @Override public long networkHandle() {
                return snapshot.handle;
            }
        };
    }
}
