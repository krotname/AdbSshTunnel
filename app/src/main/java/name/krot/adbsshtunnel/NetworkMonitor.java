package name.krot.adbsshtunnel;

import android.Manifest;
import android.content.*;
import android.content.pm.PackageManager;
import android.location.LocationManager;
import android.net.*;
import android.net.wifi.*;
import android.os.*;
import android.telephony.*;
import androidx.core.content.ContextCompat;
import java.io.IOException;
import java.net.*;
import java.util.*;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/** Uses physical Internet networks, including those underneath a VPN, never IMS. */
public final class NetworkMonitor implements AutoCloseable {
    public interface Listener { void onNetworks(List<Entry> entries); }
    public static final class Entry {
        public final NetworkSettings.Kind kind;
        public final String identity, label, interfaceName;
        public final long handle;
        public final List<String> addresses;
        public final NetworkPolicy.Decision decision;
        Entry(NetworkSettings.Kind kind, String identity, String label, String iface,
              long handle, List<String> addresses, NetworkPolicy.Decision decision) {
            this.kind = kind; this.identity = identity; this.label = label;
            this.interfaceName = iface; this.handle = handle;
            this.addresses = Collections.unmodifiableList(addresses); this.decision = decision;
        }
    }
    private static final class Observed {
        NetworkCapabilities capabilities;
        LinkProperties links;
        boolean blocked = true;
    }
    private final Context context;
    private final ConnectivityManager manager;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Listener listener;
    private final Runnable onWifiRoamed;
    private final WifiRoam wifiRoam;
    private final Runnable signalHint = this::observeWifiRoam;
    private final Map<Network, Observed> observed = new HashMap<>();
    private boolean closed, registered, receiverRegistered;
    private final Map<Integer, PhoneWatch> phones = new HashMap<>();
    private SubscriptionManager subscriptions;
    private boolean subscriptionsRegistered;
    private final SubscriptionManager.OnSubscriptionsChangedListener subscriptionChanges = new SubscriptionManager.OnSubscriptionsChangedListener() {
        @Override public void onSubscriptionsChanged() { clearPhones(); emit(); }
    };
    private static final class PhoneWatch {
        final TelephonyManager manager;
        final PhoneStateListener listener;
        PhoneWatch(TelephonyManager manager, PhoneStateListener listener) { this.manager = manager; this.listener = listener; }
    }
    private ConnectivityManager.NetworkCallback callback;
    private ScheduledExecutorService bluetoothScanner;
    private ScheduledExecutorService wifiScanner;
    private final DistributionApi.WifiBackend wifiBackend;
    private DistributionApi.WifiProof wifiProof;
    private long wifiGeneration, wifiProofReadAt, resolvedWifiGeneration = -1;
    private boolean wifiReading, wifiRegistration, wifiLease;
    private volatile List<Entry> bluetoothEntries = Collections.emptyList();
    private final BroadcastReceiver location = new BroadcastReceiver() {
        @SuppressWarnings("deprecation")
        @Override public void onReceive(Context c, Intent i) {
            if (closed) return;
            if (LocationManager.MODE_CHANGED_ACTION.equals(i.getAction())) {
                if (!usesRootWifi(context)) refresh();
                return;
            }
            if (WifiManager.RSSI_CHANGED_ACTION.equals(i.getAction())) {
                // A real network callback takes priority over an RSSI burst.
                if (wifiRoam != null && wifiRoam.bound() && !wifiRegistration
                        && !main.hasCallbacks(signalHint)) main.postDelayed(signalHint, 1000);
                return;
            }
            if (!usesRootWifi(context)) {
                if (WifiManager.NETWORK_STATE_CHANGED_ACTION.equals(i.getAction())) observeWifiRoam();
                return;
            }
            // Discard an in-flight read, but keep a live binding during routine Wi-Fi events.
            ++wifiGeneration;
            NetworkInfo info = i.getParcelableExtra(WifiManager.EXTRA_NETWORK_INFO);
            if ((WifiManager.WIFI_STATE_CHANGED_ACTION.equals(i.getAction())
                    && i.getIntExtra(WifiManager.EXTRA_WIFI_STATE, WifiManager.WIFI_STATE_UNKNOWN) != WifiManager.WIFI_STATE_ENABLED)
                    || (info != null && !info.isConnected())) {
                wifiProof = null; emit();
            }
            requestWifiProof(true);
        }
    };
    public static boolean usesRootWifi(Context context) { return Distribution.get().usesRootWifi(context); }
    public NetworkMonitor(Context context, Listener listener) {
        this(context, listener, null);
    }
    public NetworkMonitor(Context context, Listener listener, Runnable onWifiRoamed) {
        this.onWifiRoamed = onWifiRoamed;
        wifiRoam = onWifiRoamed == null ? null : new WifiRoam();
        this.context = context; this.listener = listener;
        manager = context.getSystemService(ConnectivityManager.class);
        wifiBackend = Distribution.get().createWifiBackend(context);
    }
    private final class Callback extends ConnectivityManager.NetworkCallback {
            Callback() { super(); }
            @androidx.annotation.RequiresApi(31) Callback(int flags) { super(flags); }
            private boolean current() { return !closed && callback == this; }
            private void updated(Network network) {
                emit();
                Observed state = observed.get(network);
                if (current() && state != null && state.capabilities != null
                        && state.capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI))
                    observeWifiRoam();
            }
            @Override public void onAvailable(Network network) {
                if (!current()) return;
                observed.put(network, new Observed()); emit();
            }
            @Override public void onCapabilitiesChanged(Network network, NetworkCapabilities caps) {
                if (!current()) return;
                Observed state = observed.get(network);
                if (state == null) return; // Already lost; only onAvailable starts an observation.
                state.capabilities = caps; updated(network);
                requestWifiProof();
            }
            @Override public void onLinkPropertiesChanged(Network network, LinkProperties links) {
                if (!current()) return;
                Observed previous = observed.get(network);
                if (previous == null) return;
                if ((previous.capabilities == null
                        || previous.capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI))
                        && !sameWifiBinding(previous.links, links)) invalidateWifiProof();
                previous.links = links; updated(network);
                requestWifiProof();
            }
            @Override public void onLost(Network network) {
                if (!current()) return;
                if (shouldInvalidateWifiProof(wifiProof, network.getNetworkHandle())) invalidateWifiProof();
                observed.remove(network); emit();
            }
            @Override public void onBlockedStatusChanged(Network network, boolean blocked) {
                if (!current()) return;
                Observed state = observed.get(network);
                if (state == null) return;
                state.blocked = blocked; updated(network);
            }
    }
    public void start() {
        if (closed) return;
        try {
            IntentFilter identities = new IntentFilter(LocationManager.MODE_CHANGED_ACTION);
            identities.addAction(WifiManager.NETWORK_STATE_CHANGED_ACTION);
            identities.addAction(WifiManager.WIFI_STATE_CHANGED_ACTION);
            if (wifiRoam != null) identities.addAction(WifiManager.RSSI_CHANGED_ACTION);
            ContextCompat.registerReceiver(context, location,
                identities, ContextCompat.RECEIVER_NOT_EXPORTED);
            receiverRegistered = true;
            registerNetworks();
            if (wifiRegistration) {
                wifiLease = true;
                wifiBackend.acquire(context);
            }
            startBluetoothScan();
            syncWifiScan();
            subscriptions = context.getSystemService(SubscriptionManager.class);
            if (subscriptions != null && ContextCompat.checkSelfPermission(context, Manifest.permission.READ_PHONE_STATE) == PackageManager.PERMISSION_GRANTED) {
                if (Build.VERSION.SDK_INT >= 30)
                    subscriptions.addOnSubscriptionsChangedListener(context.getMainExecutor(), subscriptionChanges);
                else subscriptions.addOnSubscriptionsChangedListener(subscriptionChanges);
                subscriptionsRegistered = true;
            }
        } catch (RuntimeException e) { close(); listener.onNetworks(Collections.emptyList()); }
    }
    private void registerNetworks() {
        wifiRegistration = wifiBackend.active(context);
        callback = Build.VERSION.SDK_INT >= 31 && !wifiRegistration
            ? new Callback(ConnectivityManager.NetworkCallback.FLAG_INCLUDE_LOCATION_INFO) : new Callback();
        manager.registerNetworkCallback(new NetworkRequest.Builder()
            .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            .addCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN).build(), callback, main);
        registered = true;
    }
    public void refresh() {
        if (closed) return;
        ConnectivityManager.NetworkCallback previous = callback;
        callback = null;
        boolean wasRegistered = registered;
        registered = false;
        invalidateWifiProof();
        observed.clear();
        emit();
        try {
            if (wasRegistered) manager.unregisterNetworkCallback(previous);
            registerNetworks();
            if (wifiRegistration && !wifiLease) {
                wifiLease = true;
                wifiBackend.acquire(context);
            } else if (!wifiRegistration && wifiLease) {
                wifiLease = false;
                wifiBackend.release();
            }
            syncWifiScan();
        } catch (RuntimeException e) { close(); listener.onNetworks(Collections.emptyList()); }
    }
    private boolean canReadWifi() {
        LocationManager locationManager = context.getSystemService(LocationManager.class);
        return ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
            && locationManager != null && locationManager.isLocationEnabled();
    }
    /** True when non-root Wi-Fi identity is allowed while no activity is visible. */
    public static boolean backgroundWifiAllowed(Context context) {
        return ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
            && ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_BACKGROUND_LOCATION) == PackageManager.PERMISSION_GRANTED
            && context.getSystemService(LocationManager.class) != null
            && context.getSystemService(LocationManager.class).isLocationEnabled();
    }
    @SuppressWarnings("deprecation")
    private String wifiIdentity(NetworkCapabilities caps) {
        if (!canReadWifi()) return null;
        WifiInfo info = caps.getTransportInfo() instanceof WifiInfo ? (WifiInfo) caps.getTransportInfo() : null;
        if (info == null && Build.VERSION.SDK_INT <= 30) {
            WifiManager wifi = context.getApplicationContext().getSystemService(WifiManager.class);
            if (wifi != null) info = wifi.getConnectionInfo();
        }
        return ssid(info);
    }
    private static String ssid(WifiInfo info) {
        if (info == null) return null;
        String ssid = info.getSSID();
        if (ssid == null || WifiManager.UNKNOWN_SSID.equals(ssid)) return null;
        return ssid.length() >= 2 && ssid.startsWith("\"") && ssid.endsWith("\"")
            ? ssid.substring(1, ssid.length() - 1) : ssid;
    }
    // Both broadcasts and capabilities can be queued, redacted or duplicated. Sample the
    // same live primary connection for every hint, never a cached callback or intent extra.
    @SuppressWarnings("deprecation")
    private void observeWifiRoam() {
        if (closed || wifiRoam == null || !wifiRoam.bound() || wifiRegistration) return;
        main.removeCallbacks(signalHint);
        boolean moved;
        try {
            if (usesRootWifi(context) || !canReadWifi()) return;
            WifiManager wifi = context.getApplicationContext().getSystemService(WifiManager.class);
            WifiInfo info = wifi == null ? null : wifi.getConnectionInfo();
            if (info == null) return;
            SupplicantState state = info.getSupplicantState();
            if (state == SupplicantState.DISCONNECTED || state == SupplicantState.INTERFACE_DISABLED
                    || state == SupplicantState.INACTIVE) wifiRoam.interrupted();
            if (state != SupplicantState.COMPLETED) return;
            moved = wifiRoam.observe(ssid(info), info.getIpAddress(), info.getFrequency(), info.getBSSID());
        } catch (RuntimeException unavailable) { return; }
        if (moved) onWifiRoamed.run();
    }
    @SuppressWarnings("deprecation")
    private TelephonyManager mobileManager(NetworkCapabilities caps) {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.READ_PHONE_STATE) != PackageManager.PERMISSION_GRANTED) return null;
        NetworkSpecifier specifier = Build.VERSION.SDK_INT >= 30 ? caps.getNetworkSpecifier() : null;
        int subscription = SubscriptionManager.INVALID_SUBSCRIPTION_ID;
        if (Build.VERSION.SDK_INT >= 30 && specifier instanceof TelephonyNetworkSpecifier)
            subscription = ((TelephonyNetworkSpecifier) specifier).getSubscriptionId();
        if (subscription == SubscriptionManager.INVALID_SUBSCRIPTION_ID) {
            long mobileNetworks = observed.values().stream().filter(value -> value.capabilities != null
                && value.capabilities.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)
                && value.capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)).count();
            if (mobileNetworks == 1) subscription = Build.VERSION.SDK_INT >= 30
                ? SubscriptionManager.getActiveDataSubscriptionId() : SubscriptionManager.getDefaultDataSubscriptionId();
        }
        if (subscription == SubscriptionManager.INVALID_SUBSCRIPTION_ID) return null;
        TelephonyManager phone = context.getSystemService(TelephonyManager.class);
        if (phone == null || subscriptions == null || subscriptions.getActiveSubscriptionInfo(subscription) == null) return null;
        PhoneWatch watched = phones.get(subscription);
        if (watched != null) return watched.manager;
        TelephonyManager scoped = phone.createForSubscriptionId(subscription);
        PhoneStateListener events = new PhoneStateListener() {
            @Override public void onServiceStateChanged(ServiceState state) { emit(); }
            @Override public void onActiveDataSubscriptionIdChanged(int id) { emit(); }
        };
        phones.put(subscription, new PhoneWatch(scoped, events));
        try { scoped.listen(events, PhoneStateListener.LISTEN_SERVICE_STATE | PhoneStateListener.LISTEN_ACTIVE_DATA_SUBSCRIPTION_ID_CHANGE); }
        catch (RuntimeException e) { phones.remove(subscription); return null; }
        return scoped;
    }
    private void emit() {
        if (closed) return;
        List<Entry> entries = new ArrayList<>();
        for (Map.Entry<Network, Observed> item : observed.entrySet()) {
            NetworkCapabilities caps = item.getValue().capabilities;
            LinkProperties links = item.getValue().links;
            if (caps == null || links == null || !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                || !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN) || caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) continue;
            NetworkSettings.Kind kind;
            if (caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) kind = NetworkSettings.Kind.WIFI;
            else if (caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)) kind = NetworkSettings.Kind.MOBILE;
            else continue;
            String id = null, label = kind == NetworkSettings.Kind.WIFI ? "Wi-Fi" : "Mobile";
            try {
                if (kind == NetworkSettings.Kind.WIFI) {
                    if (!wifiBackend.active(context)) id = wifiIdentity(caps);
                } else {
                    TelephonyManager phone = mobileManager(caps);
                    if (phone != null) {
                        String operator = phone.getNetworkOperator();
                        if (operator != null && operator.matches("[0-9]{5,6}")) id = operator;
                        String name = phone.getNetworkOperatorName();
                        if (name != null && !name.isEmpty()) label += " · " + name;
                    }
                }
            } catch (SecurityException ignored) { }
            List<String> addresses = new ArrayList<>();
            for (LinkAddress link : links.getLinkAddresses()) {
                InetAddress address = link.getAddress();
                if (!item.getValue().blocked && caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_SUSPENDED)
                    && NetworkAddresses.usableLinkAddress(address)) addresses.add(address.getHostAddress());
            }
            Collections.sort(addresses);
            if (kind == NetworkSettings.Kind.WIFI && wifiBackend.active(context) && wifiProof != null)
                id = wifiProof.identity(item.getKey().getNetworkHandle(), links.getInterfaceName(), addresses, SystemClock.elapsedRealtime());
            entries.add(new Entry(kind, id, label, links.getInterfaceName(), item.getKey().getNetworkHandle(),
                addresses, NetworkSettings.read(context, kind).decide(id)));
        }
        entries.addAll(bluetoothEntries);
        entries.sort(Comparator.comparingLong((Entry entry) -> entry.handle)
            .thenComparing(entry -> entry.kind.name())
            .thenComparing(entry -> entry.identity == null ? "" : entry.identity));
        if (wifiRoam != null) {
            wifiRoam.bind(entries);
            if (!wifiRoam.bound()) main.removeCallbacks(signalHint);
        }
        listener.onNetworks(Collections.unmodifiableList(entries));
    }
    @Override public void close() {
        closed = true;
        main.removeCallbacks(signalHint);
        if (wifiRoam != null) wifiRoam.bind(Collections.emptyList());
        synchronized (this) { if (bluetoothScanner != null) { bluetoothScanner.shutdownNow(); bluetoothScanner = null; } }
        stopWifiScan();
        if (wifiLease) {
            wifiLease = false;
            wifiBackend.release();
        }
        invalidateWifiProof();
        if (registered) { manager.unregisterNetworkCallback(callback); registered = false; }
        if (receiverRegistered) { context.unregisterReceiver(location); receiverRegistered = false; }
        if (subscriptionsRegistered) { subscriptions.removeOnSubscriptionsChangedListener(subscriptionChanges); subscriptionsRegistered = false; }
        clearPhones();
        observed.clear();
    }
    @SuppressWarnings("deprecation")
    private void clearPhones() {
        for (PhoneWatch phone : phones.values()) {
            try { phone.manager.listen(phone.listener, PhoneStateListener.LISTEN_NONE); }
            catch (RuntimeException ignored) { }
        }
        phones.clear();
    }

    /** Only the UI waits. An unsuccessful lookup also completes the initial check. */
    boolean awaitingWifiName() {
        return wifiRegistration && wifiScanner != null && resolvedWifiGeneration != wifiGeneration;
    }
    private void invalidateWifiProof() { ++wifiGeneration; wifiProof = null; }
    static boolean shouldInvalidateWifiProof(DistributionApi.WifiProof proof, long networkHandle) {
        return proof != null && proof.networkHandle() == networkHandle;
    }
    private static boolean sameWifiBinding(LinkProperties before, LinkProperties after) {
        if (before == null || after == null || !Objects.equals(before.getInterfaceName(), after.getInterfaceName())) return false;
        Set<String> left = new HashSet<>(), right = new HashSet<>();
        for (LinkAddress address : before.getLinkAddresses())
            if (NetworkAddresses.usableLinkAddress(address.getAddress())) left.add(address.getAddress().getHostAddress());
        for (LinkAddress address : after.getLinkAddresses())
            if (NetworkAddresses.usableLinkAddress(address.getAddress())) right.add(address.getAddress().getHostAddress());
        return left.equals(right);
    }
    private void stopWifiScan() {
        ScheduledExecutorService old = wifiScanner;
        wifiScanner = null;
        wifiReading = false;
        if (old != null) old.shutdownNow();
    }
    private void syncWifiScan() {
        if (!wifiRegistration || closed) { stopWifiScan(); return; }
        if (wifiScanner != null) return;
        wifiScanner = Executors.newSingleThreadScheduledExecutor(task -> {
            Thread thread = new Thread(task, "wifi-proof"); thread.setDaemon(true); return thread;
        });
        ScheduledExecutorService owner = wifiScanner;
        owner.scheduleWithFixedDelay(() -> main.post(() -> {
            if (wifiScanner == owner) requestWifiProof();
        }), 0, 3, TimeUnit.SECONDS);
    }
    private void requestWifiProof() {
        requestWifiProof(false);
    }
    private void requestWifiProof(boolean force) {
        if (closed || wifiReading || wifiScanner == null) return;
        if (!wifiBackend.active(context)) {
            if (wifiProof != null) { invalidateWifiProof(); emit(); }
            return;
        }
        if (!force && wifiProof != null && SystemClock.elapsedRealtime() - wifiProofReadAt < 2500) return;
        boolean wifiPresent = false;
        for (Observed entry : observed.values())
            if (entry.capabilities != null && entry.capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) wifiPresent = true;
        if (!wifiPresent) return;
        wifiReading = true;
        long generation = wifiGeneration, started = SystemClock.elapsedRealtime();
        ScheduledExecutorService owner = wifiScanner;
        owner.execute(() -> {
            DistributionApi.WifiProof result = null;
            try { result = wifiBackend.read(context, started); }
            catch (IOException | RuntimeException ignored) { }
            catch (InterruptedException interrupted) { Thread.currentThread().interrupt(); }
            DistributionApi.WifiProof reply = result;
            main.post(() -> {
                if (wifiScanner != owner) return;
                wifiReading = false;
                if (closed) return;
                if (generation != wifiGeneration) { requestWifiProof(true); return; }
                resolvedWifiGeneration = generation;
                wifiProof = wifiBackend.active(context) ? reply : null;
                wifiProofReadAt = started;
                emit();
                if (wifiProof != null) {
                    DistributionApi.WifiProof accepted = wifiProof;
                    long delay = Math.max(1, wifiProof.expiresAt() - SystemClock.elapsedRealtime());
                    main.postDelayed(() -> { if (!closed && wifiProof == accepted) { wifiProof = null; emit(); } }, delay);
                }
            });
        });
    }

    /** Bluetooth PAN interfaces appear and vanish without a ConnectivityManager callback. */
    private synchronized void startBluetoothScan() {
        if (closed || bluetoothScanner != null) return;
        ScheduledExecutorService scanner = Executors.newSingleThreadScheduledExecutor(runnable -> {
            Thread thread = new Thread(runnable, "bluetooth-pan");
            thread.setDaemon(true);
            return thread;
        });
        bluetoothScanner = scanner;
        scanner.scheduleWithFixedDelay(() -> {
            if (!closed) scanBluetooth();
        }, 0, 2, TimeUnit.SECONDS);
    }

    /** Re-reads saved policies and reports again without waiting for a system event. */
    public void refreshPolicies() {
        if (closed) return;
        main.post(() -> {
            if (closed) return;
            if (wifiRegistration != wifiBackend.active(context)) refresh();
            else emit();
            requestWifiProof(); scanBluetooth();
        });
    }

    private void scanBluetooth() {
        List<BluetoothTransport.RawIface> raw = new ArrayList<>();
        try {
            Enumeration<NetworkInterface> interfaces = NetworkInterface.getNetworkInterfaces();
            while (interfaces != null && interfaces.hasMoreElements()) {
                NetworkInterface networkInterface = interfaces.nextElement();
                if (networkInterface == null) continue;
                String name = networkInterface.getName();
                if (!BluetoothTransport.isPanInterface(name)) continue;
                boolean up;
                try { up = networkInterface.isUp(); } catch (SocketException error) { up = false; }
                List<String> addresses = new ArrayList<>();
                try {
                    for (InterfaceAddress link : networkInterface.getInterfaceAddresses()) {
                        InetAddress address = link.getAddress();
                        if (NetworkAddresses.usableLinkAddress(address))
                            addresses.add(address.getHostAddress());
                    }
                } catch (RuntimeException ignored) { }
                raw.add(new BluetoothTransport.RawIface(name, up, addresses));
            }
        } catch (SocketException | RuntimeException error) {
            raw.clear();
        }
        NetworkPolicy policy = NetworkSettings.read(context, NetworkSettings.Kind.BLUETOOTH);
        List<Entry> updated = new ArrayList<>();
        for (BluetoothTransport.Pan pan : BluetoothTransport.discover(raw)) {
            updated.add(new Entry(NetworkSettings.Kind.BLUETOOTH, pan.name, "Bluetooth PAN", pan.name,
                pan.name.hashCode() & 0xffffffffL, pan.addresses, policy.decide(pan.name)));
        }
        List<Entry> previous = bluetoothEntries;
        if (!sameEntries(previous, updated)) {
            bluetoothEntries = Collections.unmodifiableList(updated);
            main.post(this::emit);
        }
    }

    /** Only an observed, unambiguous Wi-Fi binding already accepted for this listener. */
    public Network announcementNetwork(List<Entry> allowed) {
        if (closed) return null;
        Network result = null;
        for (Entry entry : allowed) {
            if (entry.kind != NetworkSettings.Kind.WIFI || !entry.decision.allowed
                    || entry.addresses.isEmpty() || entry.handle == 0) continue;
            for (Network network : observed.keySet()) {
                if (network.getNetworkHandle() != entry.handle) continue;
                if (result != null) return null;
                result = network;
            }
        }
        return result;
    }

    public static List<Entry> listenerNetworks(List<Entry> entries) {
        List<Entry> listeners = new ArrayList<>();
        for (Entry entry : entries) {
            if (entry.decision.allowed && !entry.addresses.isEmpty()) listeners.add(entry);
        }
        return listeners;
    }

    public static boolean sameListenerNetworks(List<Entry> left, List<Entry> right) {
        if (left.size() != right.size()) return false;
        for (int index = 0; index < left.size(); index++) {
            Entry old = left.get(index), current = right.get(index);
            // The same address can belong to a different network after a handoff.
            if (old.handle != current.handle || old.kind != current.kind
                || !Objects.equals(old.identity, current.identity)
                || !Objects.equals(old.interfaceName, current.interfaceName)
                || !old.addresses.equals(current.addresses)) return false;
        }
        return true;
    }

    static boolean sameEntries(List<Entry> left, List<Entry> right) {
        if (left.size() != right.size()) return false;
        for (int i = 0; i < left.size(); i++) {
            Entry a = left.get(i), b = right.get(i);
            if (!a.identity.equals(b.identity) || a.addresses.size() != b.addresses.size()) return false;
            if (a.decision.allowed != b.decision.allowed || a.decision.reason != b.decision.reason) return false;
            for (int j = 0; j < a.addresses.size(); j++)
                if (!a.addresses.get(j).equals(b.addresses.get(j))) return false;
        }
        return true;
    }
}
