package name.krot.adbsshtunnel;

import android.bluetooth.BluetoothAdapter;
import android.content.Context;
import android.content.Intent;
import android.os.Handler;
import com.hardbacknutter.sshd.SshdService;
import android.os.Looper;
import androidx.appcompat.app.AppCompatDelegate;
import androidx.core.os.LocaleListCompat;
import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/** Connects the pure control API to existing app policies; no second source of truth. */
public final class AndroidControlBackend implements ControlApi.Backend {
    private final Context context;
    private final Handler main = new Handler(Looper.getMainLooper());

    private final boolean statusOnly;
    private final java.util.function.BooleanSupplier current;

    public AndroidControlBackend(Context context, boolean statusOnly, java.util.function.BooleanSupplier current) {
        this.context = context.getApplicationContext();
        this.statusOnly = statusOnly;
        this.current = current;
    }

    @Override public boolean statusOnly() { return statusOnly || !current.getAsBoolean(); }

    @Override public Map<String,Object> vpnStatus() throws ControlApi.ApiException {
        if (!current.getAsBoolean() || !SshdService.running || !Settings.vpnOnly(context))
            throw new ControlApi.ApiException(409, "vpn_inactive", "No active VPN listener");
        return Map.of("appVersion", BuildConfig.VERSION_NAME, "mode", "vpn_only",
                "vpn", "connected", "ssh", "ready", "adb", statusOnly ? "unavailable" : "ready",
                "reason", statusOnly ? "ADB_UNAVAILABLE" : "OK", "checkedAt", java.time.Instant.now().toString());
    }

    private void restartIfEnabled() {
        if (current.getAsBoolean() && Settings.enabled(context)) SshdService.select(context, true);
    }

    private static Map<String,Object> map() { return new LinkedHashMap<>(); }

    @Override public Map<String,Object> status() {
        Map<String,Object> status = map();
        status.put("version", BuildConfig.VERSION_NAME);
        status.put("package", BuildConfig.APPLICATION_ID);
        status.put("api_version", ControlApi.VERSION);
        status.put("enabled", Settings.enabled(context));
        status.put("running", SshdService.running);
        status.put("state", SshdService.state);
        status.put("ssh_port", BuildConfig.SSH_PORT);
        status.put("api_port", BuildConfig.API_PORT);
        status.put("adb_port", Settings.port(context));
        status.put("root_mode", rootMode());
        status.put("networks", entries());
        status.put("usb", usb());
        status.put("bluetooth", bluetooth());
        status.put("keys", keys().get("count"));
        return status;
    }

    @Override public Map<String,Object> tunnel() {
        Map<String,Object> tunnel = map();
        tunnel.put("enabled", Settings.enabled(context));
        tunnel.put("running", SshdService.running);
        tunnel.put("chrome_background", SshdService.chromeBackgroundState(context));
        tunnel.put("state", SshdService.state);
        tunnel.put("ssh_port", BuildConfig.SSH_PORT);
        tunnel.put("api_port", BuildConfig.API_PORT);
        tunnel.put("adb_port", Settings.port(context));
        tunnel.put("addresses", Settings.vpnOnly(context) ? SshdService.vpnAddresses() : addresses(SshdService.networks));
        return tunnel;
    }

    @Override public Map<String,Object> setTunnel(boolean enabled) throws ControlApi.ApiException {
        if (enabled) {
            if (!Settings.enabled(context)) throw new ControlApi.ApiException(409, "conflict",
                "The tunnel is stopped; enable it in the app. The API is reachable only while the tunnel runs");
            return tunnel();
        }
        if (!Settings.enabled(context)) return tunnel();
        // Let the HTTP response leave the socket before the service and API stop.
        main.postDelayed(() -> { if (current.getAsBoolean()) SshdService.select(context, false); }, 300);
        Map<String,Object> result = map();
        result.put("enabled", false);
        result.put("scheduled", true);
        return result;
    }

    @Override public Map<String,Object> networks() throws ControlApi.ApiException {
        Map<String,Object> result = map();
        for (NetworkSettings.Kind kind : NetworkSettings.Kind.values()) result.put(kindName(kind), network(kindName(kind)));
        return result;
    }

    @Override public Map<String,Object> network(String kind) throws ControlApi.ApiException {
        NetworkSettings.Kind resolved = kindOrThrow(kind);
        NetworkPolicy policy = NetworkSettings.read(context, resolved);
        Map<String,Object> result = map();
        result.put("kind", kindName(resolved));
        result.put("mode", policy.mode.name().toLowerCase(Locale.ROOT));
        result.put("allow", List.copyOf(new TreeSet<>(policy.allow)));
        result.put("deny", List.copyOf(new TreeSet<>(policy.deny)));
        List<Map<String,Object>> current = new ArrayList<>();
        for (NetworkMonitor.Entry entry : SshdService.networks) {
            if (entry.kind != resolved) continue;
            current.add(entry(entry, policy));
        }
        result.put("current", current);
        return result;
    }

    @Override public Map<String,Object> setNetwork(String kind, String mode, List<String> allow, List<String> deny)
            throws ControlApi.ApiException {
        NetworkSettings.Kind resolved = kindOrThrow(kind);
        NetworkPolicy.Mode parsed = modeOrThrow(mode);
        try {
            for (String identity : allow) NetworkSettings.validate(resolved, identity);
            for (String identity : deny) NetworkSettings.validate(resolved, identity);
            NetworkSettings.save(context, resolved, parsed, new TreeSet<>(allow), new TreeSet<>(deny));
        } catch (IOException error) {
            throw new ControlApi.ApiException(400, "bad_request", error.getMessage());
        }
        SshdService.refreshNetworkPolicies();
        return network(kind);
    }

    @Override public Map<String,Object> networkAction(String kind, String identity, boolean allow)
            throws ControlApi.ApiException {
        NetworkSettings.Kind resolved = kindOrThrow(kind);
        try { NetworkSettings.validate(resolved, identity); }
        catch (IOException error) { throw new ControlApi.ApiException(400, "bad_request", error.getMessage()); }
        NetworkPolicy policy = NetworkSettings.read(context, resolved);
        NetworkAccess.Rules rules = allow ? NetworkAccess.allow(policy, identity) : NetworkAccess.revoke(policy, identity);
        try { NetworkSettings.save(context, resolved, policy.mode, rules.allow, rules.deny); }
        catch (IOException error) { throw new ControlApi.ApiException(500, "internal", error.getMessage()); }
        SshdService.refreshNetworkPolicies();
        return network(kind);
    }

    @Override public Map<String,Object> keys() {
        String text = Settings.keys(context);
        int count = 0;
        for (String line : text.split("\n")) if (!line.trim().isEmpty()) count++;
        Map<String,Object> result = map();
        result.put("text", text);
        result.put("count", count);
        return result;
    }

    @Override public Map<String,Object> setKeys(String text) throws ControlApi.ApiException {
        try {
            Settings.saveKeys(context, text);
        } catch (IOException error) {
            boolean save = error.getMessage() != null && error.getMessage().startsWith("Cannot save");
            throw new ControlApi.ApiException(save ? 500 : 400, save ? "internal" : "bad_request", error.getMessage());
        }
        // The file and the running server change together; the response leaves first.
        if (Settings.vpnOnly(context)) main.post(this::restartIfEnabled);
        else main.postDelayed(this::restartIfEnabled, 300);
        return keys();
    }

    @Override public Map<String,Object> usb() {
        Map<String,Object> result = map();
        Integer usbState = UsbDebugging.state(context);
        result.put("state", usbState);
        result.put("readable", usbState != null);
        result.put("backend", UsbDebugging.backend(context).name().toLowerCase(Locale.ROOT));
        result.put("busy", UsbDebugging.busy());
        result.put("checking", UsbDebugging.checking());
        return result;
    }

    @Override public Map<String,Object> setUsb(boolean enabled) throws ControlApi.ApiException {
        if (UsbDebugging.backend(context) == UsbControlPolicy.Backend.MANUAL)
            throw new ControlApi.ApiException(409, "conflict", "USB debugging needs root or the system settings grant");
        if (UsbDebugging.backend(context) == UsbControlPolicy.Backend.SECURE_SETTINGS
            && UsbDebugging.state(context) == null)
            throw new ControlApi.ApiException(409, "conflict",
                "USB debugging state is not readable on this Android version; use root mode or system settings");
        CountDownLatch done = new CountDownLatch(1);
        String[] failure = new String[1];
        if (!UsbDebugging.request(context, enabled, message -> { failure[0] = message; done.countDown(); }))
            throw new ControlApi.ApiException(409, "conflict", "USB toggle is busy");
        try {
            if (!done.await(8, TimeUnit.SECONDS)) throw new ControlApi.ApiException(504, "timeout", "USB readback timed out");
        } catch (InterruptedException error) {
            Thread.currentThread().interrupt();
            throw new ControlApi.ApiException(500, "internal", "USB toggle was interrupted");
        }
        if (failure[0] != null && failure[0].contains("not readable"))
            throw new ControlApi.ApiException(409, "conflict", failure[0]);
        if (failure[0] != null) throw new ControlApi.ApiException(500, "internal", failure[0]);
        return usb();
    }

    @Override public Map<String,Object> bluetooth() {
        Map<String,Object> result = map();
        result.put("status", BluetoothPairing.status(context).name().toLowerCase(Locale.ROOT));
        result.put("state", BluetoothPairing.stateInt(context));
        result.put("paired", BluetoothPairing.pairedCount(context));
        result.put("permission", BluetoothPairing.hasPermission(context));
        return result;
    }

    @Override public Map<String,Object> setBluetooth(boolean enabled) throws ControlApi.ApiException {
        BluetoothAdapter adapter = BluetoothPairing.adapter(context);
        if (adapter == null) throw new ControlApi.ApiException(409, "conflict", "Bluetooth adapter is not available");
        if (!BluetoothPairing.hasPermission(context))
            throw new ControlApi.ApiException(409, "conflict", "Allow Nearby devices for the app first");
        try {
            if (enabled && !adapter.isEnabled()) {
                context.startActivity(new Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
                return bluetooth();
            }
            if (!enabled && adapter.isEnabled()) adapter.disable();
        } catch (SecurityException error) {
            throw new ControlApi.ApiException(409, "conflict", "Bluetooth needs the app in the foreground or the system dialog");
        }
        return bluetooth();
    }

    @Override public Map<String,Object> bluetoothPairing() throws ControlApi.ApiException {
        if (!BluetoothPairing.openPairing(context))
            throw new ControlApi.ApiException(409, "conflict", "Pairing needs the app in the foreground");
        Map<String,Object> result = map();
        result.put("opened", true);
        return result;
    }

    @Override public Map<String,Object> adbMode() {
        Map<String,Object> result = map();
        result.put("root", rootMode());
        result.put("configured", RootSettings.configured(context));
        return result;
    }

    @Override public Map<String,Object> setAdbMode(boolean root) throws ControlApi.ApiException {
        if (root && !RootSettings.configured(context))
            throw new ControlApi.ApiException(409, "conflict",
                "Root ADB controller is not installed; set it up in the app");
        Settings.prefs(context).edit().putBoolean("root_mode", root).commit();
        if (Settings.enabled(context)) main.post(this::restartIfEnabled);
        return adbMode();
    }

    @Override public Map<String,Object> diagnostics() throws ControlApi.ApiException {
        Map<String,Object> result = map();
        try { result.put("text", NetworkDiagnostics.inspect(context)); }
        catch (IOException error) { throw new ControlApi.ApiException(500, "internal", error.getMessage()); }
        return result;
    }

    @Override public Map<String,Object> connection() {
        Map<String,Object> result = map();
        result.put("enabled", Settings.enabled(context));
        result.put("state", SshdService.state);
        result.put("ssh_port", BuildConfig.SSH_PORT);
        result.put("api_port", BuildConfig.API_PORT);
        result.put("adb_port", Settings.port(context));
        result.put("addresses", Settings.vpnOnly(context) ? SshdService.vpnAddresses() : addresses(SshdService.networks));
        result.put("ssh_adb", "ssh -N -L 15555:127.0.0.1:5555 -p " + BuildConfig.SSH_PORT + " -i YOUR_KEY USER@PHONE");
        result.put("ssh_api", "ssh -N -L 19192:127.0.0.1:19192 -p " + BuildConfig.SSH_PORT + " -i YOUR_KEY USER@PHONE");
        result.put("adb", "adb connect 127.0.0.1:15555");
        return result;
    }

    @Override public Map<String,Object> language() {
        Map<String,Object> result = map();
        String tag = AppCompatDelegate.getApplicationLocales().toLanguageTags();
        result.put("tag", tag.isEmpty() ? "system" : tag);
        return result;
    }

    @Override public Map<String,Object> setLanguage(String tag) {
        String language = "system".equals(tag) ? "" : tag;
        CountDownLatch applied = new CountDownLatch(1);
        main.post(() -> {
            try { AppCompatDelegate.setApplicationLocales(LocaleListCompat.forLanguageTags(language)); }
            finally { applied.countDown(); }
        });
        try { applied.await(2, TimeUnit.SECONDS); }
        catch (InterruptedException error) { Thread.currentThread().interrupt(); }
        return language();
    }

    private boolean rootMode() { return Settings.prefs(context).getBoolean("root_mode", false); }

    private List<Map<String,Object>> entries() {
        List<Map<String,Object>> result = new ArrayList<>();
        java.util.EnumMap<NetworkSettings.Kind, NetworkPolicy> policies = new java.util.EnumMap<>(NetworkSettings.Kind.class);
        for (NetworkSettings.Kind kind : NetworkSettings.Kind.values())
            policies.put(kind, NetworkSettings.read(context, kind));
        for (NetworkMonitor.Entry entry : SshdService.networks) result.add(entry(entry, policies.get(entry.kind)));
        return result;
    }

    /** The saved policy decides immediately; the monitor entry may lag a restart. */
    private Map<String,Object> entry(NetworkMonitor.Entry entry, NetworkPolicy policy) {
        NetworkPolicy.Decision decision = policy == null ? entry.decision : policy.decide(entry.identity);
        Map<String,Object> result = map();
        result.put("kind", kindName(entry.kind));
        result.put("identity", entry.identity);
        result.put("label", entry.label);
        result.put("interface", entry.interfaceName);
        result.put("addresses", entry.addresses);
        result.put("allowed", decision.allowed);
        result.put("reason", decision.reason.name().toLowerCase(Locale.ROOT));
        return result;
    }

    private List<String> addresses(List<NetworkMonitor.Entry> entries) {
        Set<String> result = new TreeSet<>();
        for (NetworkMonitor.Entry entry : entries) if (entry.decision.allowed) result.addAll(entry.addresses);
        return List.copyOf(result);
    }

    private static String kindName(NetworkSettings.Kind kind) { return kind.name().toLowerCase(Locale.ROOT); }

    private static NetworkSettings.Kind kindOrThrow(String kind) throws ControlApi.ApiException {
        if (kind == null) throw new ControlApi.ApiException(400, "bad_request", "kind is required");
        for (NetworkSettings.Kind value : NetworkSettings.Kind.values())
            if (kindName(value).equals(kind)) return value;
        throw new ControlApi.ApiException(400, "bad_request", "unknown network kind");
    }

    private static NetworkPolicy.Mode modeOrThrow(String mode) throws ControlApi.ApiException {
        for (NetworkPolicy.Mode value : NetworkPolicy.Mode.values())
            if (value.name().toLowerCase(Locale.ROOT).equals(mode)) return value;
        throw new ControlApi.ApiException(400, "bad_request", "unknown network mode");
    }
}