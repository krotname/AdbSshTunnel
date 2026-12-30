package name.krot.adbsshtunnel;

import android.content.Context;
import android.net.Network;
import android.net.nsd.NsdManager;
import android.net.nsd.NsdServiceInfo;
import android.os.Build;
import java.util.UUID;

/** Optional, network-scoped DNS-SD. Never fall back to a device-wide registration. */
public final class LanAnnouncement {
    private static final String TYPE = "_adbssh._tcp";
    private static final String KEY = "announce_ssh_wifi";
    private Registration registration;

    public static boolean enabled(Context context) {
        return Build.VERSION.SDK_INT >= 33 && Settings.prefs(context).getBoolean(KEY, false);
    }

    public static void setEnabled(Context context, boolean enabled) {
        Settings.prefs(context).edit().putBoolean(KEY, enabled).apply();
    }

    private static String alias(Context context) {
        String value = Settings.prefs(context).getString("lan_alias", null);
        if (value == null) {
            value = "tunnel-" + UUID.randomUUID().toString().substring(0, 8);
            Settings.prefs(context).edit().putString("lan_alias", value).apply();
        }
        return value;
    }

    public static String label(Context context) { return alias(context) + "." + TYPE; }

    public void sync(Context context, Network network) {
        if (network == null || Build.VERSION.SDK_INT < 33 || !enabled(context)) { close(); return; }
        if (registration != null && network.equals(registration.network)) return;
        close();
        NsdManager nsd = context.getSystemService(NsdManager.class);
        if (nsd == null) return;
        Registration next = new Registration(nsd, network);
        NsdServiceInfo info = new NsdServiceInfo();
        info.setNetwork(network);
        info.setServiceType(TYPE);
        info.setServiceName(alias(context));
        info.setPort(BuildConfig.SSH_PORT);
        registration = next;
        try { nsd.registerService(info, NsdManager.PROTOCOL_DNS_SD, next); }
        catch (RuntimeException unavailable) { registration = null; }
    }

    public void close() {
        Registration old = registration;
        registration = null;
        if (old != null) old.withdraw();
    }

    private static final class Registration implements NsdManager.RegistrationListener {
        final NsdManager manager;
        final Network network;
        volatile boolean withdrawn;
        Registration(NsdManager manager, Network network) {
            this.manager = manager; this.network = network;
        }
        void withdraw() {
            withdrawn = true;
            try { manager.unregisterService(this); } catch (RuntimeException ignored) { }
        }
        @Override public void onServiceRegistered(NsdServiceInfo info) { if (withdrawn) withdraw(); }
        @Override public void onRegistrationFailed(NsdServiceInfo info, int error) { }
        @Override public void onServiceUnregistered(NsdServiceInfo info) { }
        @Override public void onUnregistrationFailed(NsdServiceInfo info, int error) { }
    }
}
