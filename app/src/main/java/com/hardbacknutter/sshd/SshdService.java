package com.hardbacknutter.sshd;

import android.app.*;
import android.content.*;
import android.os.*;
import android.service.quicksettings.TileService;
import android.content.pm.ServiceInfo;
import java.io.*;
import java.net.*;
import java.util.concurrent.*;
import java.util.*;
import name.krot.adbsshtunnel.*;

/** JNI keeps its upstream class name. The server always runs under the app UID. */
// Lint loses the main service's connectedDevice attribute when a flavor manifest adds
// root-only services; check-release-apks.py verifies the merged manifest of every APK.
@android.annotation.SuppressLint("ForegroundServiceType")
public final class SshdService extends Service {
    public static volatile boolean running;
    public static volatile String state = "Stopped";
    private java.lang.Process serverProcess;
    private volatile int generation;
    private int discoveryGeneration;
    private boolean startupFailed;
    private int activePort;
    private int desiredPort, pendingPort;
    private NetworkMonitor networkMonitor;
    private final RouteCheck routeCheck = new RouteCheck();
    private boolean watchingDefault;
    private boolean modePending;
    private String modeFailure;
    private boolean adbRejected;
    private int physicalTarget = -1;
    private boolean physicalReady, apiRestricted;
    private LiveAdbTarget liveTarget;
    private final RoamRecovery roam = new RoamRecovery();
    private final Runnable roamStep = this::followRoam;
    private final RecoveryBudget recovery = new RecoveryBudget();
    private volatile ListenerFailure lastFailure = ListenerFailure.NONE;
    private volatile int consecutiveFailures;

    public static ListenerFailure lastStartFailure() {
        SshdService s = instance;
        return s == null ? ListenerFailure.NONE : s.lastFailure;
    }

    public static int startAttempts() {
        SshdService s = instance;
        return s == null ? 0 : s.consecutiveFailures;
    }

    private void clearStartFailure() {
        lastFailure = ListenerFailure.NONE;
        consecutiveFailures = 0;
    }
    private final RecoveryEvents events = new RecoveryEvents();
    private final LanAnnouncement announcement = new LanAnnouncement();
    private final Runnable restart = () -> {
        if (instance == this && Settings.enabled(this) && recovery.consume()) reconcile();
    };

    public static int[] recoveryEvents() {
        SshdService s = instance;
        return s == null ? new int[0] : s.events.snapshot();
    }

    public static void setAnnouncement(Context context, boolean enabled) {
        LanAnnouncement.setEnabled(context, enabled);
        SshdService s = instance;
        if (s != null) s.updateAnnouncement();
    }

    private void updateAnnouncement() {
        if (running && networkMonitor != null && physicalTarget >= 0 && guest == null
                && vpnMonitor == null && !Settings.vpnOnly(this) && Settings.enabled(this)
                && LanAnnouncement.enabled(this)) {
            announcement.sync(this, networkMonitor.announcementNetwork(listenerNetworks));
        } else announcement.close();
    }

    private void resetRecovery() {
        main.removeCallbacks(restart);
        recovery.reset();
    }

    private boolean discovered;
    private final android.net.ConnectivityManager.NetworkCallback defaultRoute =
        new android.net.ConnectivityManager.NetworkCallback() {
            @Override public void onAvailable(android.net.Network network) {
                if (!watchingDefault || instance != SshdService.this || !Settings.enabled(SshdService.this)) return;
                if (routeCheck.changed(network.getNetworkHandle())) {
                    boolean physical = guest == null && vpnMonitor == null && !Settings.vpnOnly(SshdService.this);
                    if (recovery.retryOnRoute(lastFailure, physical, running || serverProcess != null
                            || physicalTarget >= 0 || pendingPort != 0)) {
                        reconcile();
                        return;
                    }
                    checkListener();
                    updateAnnouncement();
                }
            }
            @Override public void onLost(android.net.Network network) {
                if (watchingDefault && routeCheck.lost(network.getNetworkHandle())) signalDiagnostics();
            }
        };

    private void watchDefaultRoute() {
        try {
            getSystemService(android.net.ConnectivityManager.class).registerDefaultNetworkCallback(defaultRoute, main);
            watchingDefault = true;
        } catch (RuntimeException unavailable) {
            // Never report a failed registration as a failed SSH listener.
            watchingDefault = false;
        }
    }

    private void checkListener() {
        java.lang.Process process = serverProcess;
        if (!running || process == null || !process.isAlive() || guest != null) return;
        long ticket = routeCheck.begin();
        if (ticket == 0) return;
        int token = generation;
        probes.execute(() -> {
            boolean ok = token == generation && LocalSshCheck.ready(name.krot.adbsshtunnel.BuildConfig.SSH_PORT);
            main.post(() -> {
                if (generation != token || process != serverProcess || !Settings.enabled(this)) return;
                RouteCheck.Result result = routeCheck.finish(ticket, ok && process.isAlive());
                if (result == RouteCheck.Result.LATEST) checkListener();
                else if (result == RouteCheck.Result.UPDATED) signalDiagnostics();
            });
        });
    }

    private void signalDiagnostics() {
        sendBroadcast(new Intent("name.krot.adbsshtunnel.STATE").setPackage(getPackageName()));
    }

    /** Same main-thread snapshot as the UI. No network, shell or permission requests. */
    public static LinkDiagnostics.Snapshot diagnostics(Context context, List<NetworkMonitor.Entry> visible) {
        SshdService s = instance;
        LinkDiagnostics.Facts f = new LinkDiagnostics.Facts();
        f.enabled = s != null && Settings.enabled(context);
        f.vpnOnly = Settings.vpnOnly(context);
        f.noKeys = Settings.keys(context).isEmpty();
        f.startFailed = !f.enabled && UiText.problem(state) == UiText.Problem.SSH_FAILED;
        if (!f.enabled) return LinkDiagnostics.describe(f);
        f.noNetworks = networks.isEmpty();
        f.networks = f.vpnOnly ? 0 : NetworkMonitor.listenerNetworks(networks).size();
        if (f.vpnOnly) {
            switch (s.vpn.state()) {
                case APPROVED: break;
                case CONFIRM: f.vpnReason = R.string.vpn_confirm; break;
                case CONFLICT: f.vpnReason = R.string.vpn_conflict; break;
                case BLOCKED: f.vpnReason = R.string.vpn_blocked; break;
                case NO_ADDRESS: f.vpnReason = R.string.vpn_no_address; break;
                case UNSUPPORTED: f.vpnReason = R.string.vpn_unsupported; break;
                default: f.vpnReason = R.string.vpn_waiting; break;
            }
        }
        if (!f.vpnOnly && f.networks == 0) {
            f.networkReason = NetworkReadiness.diagnosticReason(state, visible);
        }
        f.vpnFailed = s.vpnBindFailed;
        f.pending = s.pendingPort != 0 || ((s.vpnTarget == 0 || s.physicalTarget == 0) && !running);
        f.recovering = s.recovery.blocked();
        f.paused = s.recovery.paused();
        f.listening = running && s.serverProcess != null && s.serverProcess.isAlive();
        f.localCheckFailed = s.routeCheck.failed();
        f.adbFailed = s.adbRejected;
        f.wirelessOff = s.wirelessMonitor != null && !s.debuggingOn;
        f.discovery = s.wirelessMonitor != null && s.debuggingOn && s.desiredPort == 0;
        f.port = s.adbRejected || f.wirelessOff ? 0 : f.listening ? s.activePort : s.discovered ? s.desiredPort : 0;
        f.checkingMode = s.modePending || (f.pending && s.desiredPort > 0);
        if (s.modeFailure != null) {
            UiText.Problem problem = Distribution.get().classifyProblem(s.modeFailure);
            f.modeError = problem != null ? problem.title : R.string.problem_adb_title;
            f.modeAdvice = problem != null ? problem.todo : R.string.link_keep_path;
        }
        return LinkDiagnostics.describe(f);
    }

    private boolean debuggingOn;

    private final MobileStandby mobileStandby = new MobileStandby(this);

    public static void refreshMobileStandby() {
        SshdService service = instance;
        if (service != null) service.mobileStandby.sync(service);
    }

    public static boolean mobileStandbyFailed() {
        SshdService service = instance;
        return service != null && service.mobileStandby.failed();
    }
    private GuestSession guest;
    private int guestMessage;
    private DistributionApi.PanMaintenance panMaintenance;
    private ControlServer controlServer;
    private volatile long apiEpoch;
    private final VpnPolicy vpn = new VpnPolicy();
    private VpnMonitor vpnMonitor;
    private int vpnTarget = -1;
    private File listenerReceipt;
    private boolean vpnBindFailed;
    private final VpnPolicy.Retries vpnRetries = new VpnPolicy.Retries();
    private static volatile List<String> endpoints = List.of();
    private static final String STOP = "name.krot.adbsshtunnel.STOP";

    public static List<String> vpnAddresses() { return endpoints; }
    public static boolean vpnHasAdb() {
        SshdService service = instance;
        return service != null && running && service.vpnTarget > 0 && !endpoints.isEmpty();
    }

    /** UI calls run on the same main looper as the monitor. */
    public static VpnPolicy vpnPolicy() { return instance == null ? null : instance.vpn; }

    public static void confirmVpn(VpnPolicy displayed, long epoch) {
        SshdService service = instance;
        if (service == null || displayed != service.vpn || service.vpnMonitor == null
                || !Settings.enabled(service) || !Settings.vpnOnly(service)) return;
        service.vpnMonitor.refresh();
        if (displayed.confirm(epoch)) service.vpnChanged();
    }

    public static boolean setVpnOnly(Context context, boolean enabled) {
        if (guestRunning()) return false;
        if (Settings.vpnOnly(context) == enabled) return true;
        if (instance != null) {
            instance.stopNative();
            instance.stopControlApi();
            instance.closeVpn();
        }
        if (!Settings.prefs(context).edit().putBoolean("vpn_only", enabled).commit()) {
            select(context, false);
            return false;
        }
        if (enabled && instance != null) instance.mobileStandby.close();
        if (Settings.enabled(context)) select(context, true);
        return true;
    }

    private static volatile SshdService instance;
    /** True while the user-started service instance is alive in this process. */
    public static boolean isActive() { return instance != null; }
    private final ChromeBackground chrome = new ChromeBackground(this);

    public static String chromeBackgroundState(Context context) {
        if (!ChromeBackground.requested(context)) return "off";
        SshdService service = instance;
        String value = service == null ? "off" : service.chrome.state();
        return "off".equals(value) ? "waiting" : value;
    }

    /** Called by the local switch on the main thread. Does not restart SSH. */
    public static void setChromeBackground(Context context, boolean enabled) {
        ChromeBackground.request(context, enabled);
        SshdService service = instance;
        if (service != null && Settings.enabled(context)) service.chrome.sync();
    }
    public static volatile List<NetworkMonitor.Entry> networks = Collections.emptyList();
    private List<NetworkMonitor.Entry> listenerNetworks = Collections.emptyList();
    // Main-looper ownership spans service recreation. Never launch over a timed-out stop.
    private static CountDownLatch serverStopped = new CountDownLatch(0);
    private AdbDiscovery discovery;
    private DistributionApi.WirelessMonitor wirelessMonitor;
    private ForwardPower forwardPower;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService probes = IdleWorker.serial("ssh-probe");
    private Future<?> rootCheck;
    private String rootGuardStatus;
    public static String getDropbearVersion() {
        System.loadLibrary("jni-dropbear");
        return loadedDropbearVersion();
    }
    private static native String loadedDropbearVersion();
    public static boolean select(Context c, boolean selected) {
        if (selected && !Distribution.get().policyAccepted(c)) return false;
        if (selected) {
            try {
                KeyPolicy.parse(Settings.keys(c));
            }
            catch (IOException e) {
                Settings.setEnabled(c, false);
                c.stopService(new Intent(c, SshdService.class));
                state = e.getMessage();
                TileService.requestListeningState(c, new ComponentName(c, TunnelTile.class));
                c.sendBroadcast(new Intent("name.krot.adbsshtunnel.STATE").setPackage(c.getPackageName()));
                return false;
            }
        }
        Settings.setEnabled(c, selected);
        if (!selected && instance != null && Looper.myLooper() == Looper.getMainLooper()) instance.mobileStandby.close();
        if (!selected && Looper.myLooper() == Looper.getMainLooper() && instance != null
                && instance.vpnMonitor != null) {
            instance.stopNative();
            instance.closeVpn();
        }
        if (selected) c.startForegroundService(new Intent(c, SshdService.class).putExtra("from_activity", c instanceof Activity));
        else c.stopService(new Intent(c, SshdService.class));
        TileService.requestListeningState(c, new ComponentName(c, TunnelTile.class));
        return true;
    }
    /**
     * Creates a fresh server host key, closes active SSH sessions and restarts an enabled tunnel.
     * Must run on the main looper so the service state and its network callbacks stay serialized.
     */
    public static String rotateHostKey(Context context) throws IOException {
        if (Looper.myLooper() != Looper.getMainLooper())
            throw new IllegalStateException("Host key rotation must run on the main thread");
        SshdService service = instance;
        if (service != null) {
            service.stopNative();
            service.desiredPort = 0;
            service.listenerNetworks = Collections.emptyList();
        }
        try {
            return HostKeyStore.rotate(
                new File(name.krot.adbsshtunnel.Settings.config(context), HostKeyStore.FILE_NAME),
                HostKeyGenerator::generate);
        } finally {
            // A failed write leaves the old key in place; an enabled tunnel must resume either way.
            if (name.krot.adbsshtunnel.Settings.enabled(context)) select(context, true);
        }
    }
    private Notification notification() {
        PendingIntent open = PendingIntent.getActivity(this, 0, new Intent(this, MainActivity.class), PendingIntent.FLAG_IMMUTABLE);
        PendingIntent stop = PendingIntent.getService(this, 1,
            new Intent(this, SshdService.class).setAction(STOP), PendingIntent.FLAG_IMMUTABLE);
        return new Notification.Builder(this, "tunnel").setContentTitle("ADB SSH Tunnel")
            .addAction(new Notification.Action.Builder(null, getString(R.string.vpn_stop), stop).build())
            .setContentText(name.krot.adbsshtunnel.UiText.status(this, state))
            .setStyle(new Notification.BigTextStyle().bigText(name.krot.adbsshtunnel.UiText.status(this, state)))
            .setSmallIcon(name.krot.adbsshtunnel.R.drawable.ic_notification)
            .setContentIntent(open).setOngoing(true).build();
    }
    private void publish(String text) {
        if (text.equals(state) && vpnMonitor == null) return;
        state = text;
        getSystemService(NotificationManager.class).notify(19191, notification());
        TileService.requestListeningState(this, new ComponentName(this, TunnelTile.class));
        sendBroadcast(new Intent("name.krot.adbsshtunnel.STATE").setPackage(getPackageName()));
    }
    private void enterForeground() {
        getSystemService(NotificationManager.class).createNotificationChannel(new NotificationChannel("tunnel", "ADB SSH Tunnel", NotificationManager.IMPORTANCE_LOW));
        state = "Starting";
        startForeground(19191, notification(), Build.VERSION.SDK_INT >= 34 ? ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE : 0);
        instance = this;
        name.krot.adbsshtunnel.StandbyTimer.restore(this);
        watchDefaultRoute();
    }
    private void stopControlApi() {
        ++apiEpoch;
        if (controlServer != null) { controlServer.close(); controlServer = null; }
    }

    private void startControlApi(boolean restricted) {
        if (controlServer != null && apiRestricted == restricted) return;
        if (controlServer != null) stopControlApi();
        apiRestricted = restricted;
        try {
            long epoch = ++apiEpoch;
            ControlServer server = new ControlServer();
            server.start(name.krot.adbsshtunnel.BuildConfig.API_PORT, name.krot.adbsshtunnel.Settings.apiToken(this),
                new AndroidControlBackend(this, restricted, () -> apiEpoch == epoch));
            controlServer = server;
        } catch (java.io.IOException error) {
            android.util.Log.w("AdbSshTunnel", "Control API unavailable: " + error.getMessage());
        }
    }
    /** Re-read system observations on foreground return, never borrow an activity SSID. */
    public static void reobserveNetworks() {
        SshdService s = instance;
        if (s == null || !Settings.enabled(s) || s.networkMonitor == null
                || !NetworkReadiness.canReobserve(running, s.physicalTarget >= 0 || s.pendingPort != 0,
                    s.guest != null || s.vpnMonitor != null || Settings.vpnOnly(s)
                    || Distribution.get().rootMode(s), networks)) return;
        s.networkMonitor.refresh();
    }

    /** Re-evaluates saved network rules without restarting the SSH server. */
    public static void refreshNetworkPolicies() {
        SshdService service = instance;
        if (service != null && service.networkMonitor != null) service.networkMonitor.refreshPolicies();
    }

    // In-process UI only. Never accept a destination via an intent or the control API.
    public static boolean guestRunning() { return instance != null && instance.guest != null; }
    public static int guestStatus() { return instance == null ? 0 : instance.guestMessage; }
    public static int startGuest(String address) {
        SshdService service = instance;
        if (service != null && Settings.vpnOnly(service)) return R.string.vpn_guest;
        if (service == null || !Settings.enabled(service) || service.desiredPort == 0)
            return R.string.guest_start_tunnel;
        if (service.guest != null) return 0;
        NetworkMonitor.Entry wifi = GuestSession.guest(networks);
        if (wifi == null) return R.string.guest_network;
        HandoffTransport transport;
        try { transport = new HandoffTransport(address); }
        catch (IllegalArgumentException e) { return R.string.guest_format; }
        service.stopNative();
        service.listenerNetworks = Collections.emptyList();
        service.guest = new GuestSession(service, transport, wifi, service::guestProgress, service::endGuest);
        service.guest.start();
        service.reconcile();
        return 0;
    }
    public static void cancelGuest() {
        if (guestRunning()) instance.endGuest(R.string.guest_ended);
    }
    private void guestProgress(int message) {
        guestMessage = message;
        if (message == R.string.guest_active) publish("Guest Wi-Fi connected");
        else if (message == R.string.guest_switch) publish("Guest Wi-Fi switching");
        else if (message == R.string.guest_mobile) publish("Guest Wi-Fi key exchange");
        else publish("Guest Wi-Fi requesting mobile");
    }
    private void endGuest(int message) {
        stopNative();
        guestMessage = message;
        reconcile();
    }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && STOP.equals(intent.getAction())) Settings.setEnabled(this, false);
        boolean restoring = intent != null && Intent.ACTION_MY_PACKAGE_REPLACED.equals(intent.getAction());
        try {
            // Stop may have won after the receiver requested this start. Do not create
            // a control listener or publish a running instance until promotion succeeds.
            if (!Settings.enabled(this) || !Distribution.get().policyAccepted(this)) {
                mobileStandby.close();
                stopNative();
                closeVpn();
                stopSelf(startId);
                return START_NOT_STICKY;
            }
            if (restoring && instance == this) return START_STICKY;
            if (instance != this) enterForeground();
        } catch (RuntimeException denied) {
            android.util.Log.w("AdbSshTunnel", "Foreground service refused: " + denied.getClass().getSimpleName());
            startupFailed = true;
            state = "Foreground service refused";
            stopSelf(startId);
            return START_NOT_STICKY;
        }
        boolean guardReady = intent != null && Distribution.get().guardReady(intent);
        // Restore the opted-in binding, not the separate boot launch.
        if (!guardReady) chrome.sync();
        // Retry a pending guard check or failed ADB probe after the controller
        // becomes ready. Reconcile keeps healthy servers and pending probes intact.
        if (guardReady && networkMonitor != null && Distribution.get().rootMode(this)) {
            if (desiredPort == 0) checkRootGuard();
            else reconcile();
            return START_STICKY;
        }
        physicalReady = false;
        cancelRootCheck();
        stopNative();
        cancelDiscovery();
        if (wirelessMonitor != null) { wirelessMonitor.close(); wirelessMonitor = null; }
        if (networkMonitor != null) networkMonitor.close();
        closeVpn();
        if (Settings.vpnOnly(this)) {
            stopControlApi();
            vpnMonitor = new VpnMonitor(this, vpn, this::vpnChanged);
        } else startControlApi(false);
        desiredPort = 0; networks = Collections.emptyList(); listenerNetworks = Collections.emptyList();
        debuggingOn = false; discovered = false; adbRejected = false;
        networkMonitor = new NetworkMonitor(this, entries -> {
            networks = entries;
            if (wirelessMonitor != null) wirelessMonitor.networksChanged(entries);
            if (vpnMonitor != null) vpnMonitor.refresh();
            else reconcile();
        }, vpnMonitor == null && !Distribution.get().rootMode(this) ? this::onWifiRoamed : null);
        networkMonitor.start();
        if (vpnMonitor != null) {
            vpnMonitor.start(main);
            reconcile();
        }
        if (Distribution.get().rootMode(this)) {
            if (panMaintenance == null) panMaintenance = Distribution.get().createPanMaintenance(this);
        } else if (panMaintenance != null) {
            panMaintenance.close();
            panMaintenance = null;
        }
        startupFailed = false;
        try { KeyPolicy.parse(Settings.keys(this)); } catch (IOException e) {
            if (!restoring) Settings.setEnabled(this, false);
            startupFailed = true;
            publish(e.getMessage());
            stopSelf(startId);
            return START_NOT_STICKY;
        }
        mobileStandby.sync(this);
        boolean rootMode = Distribution.get().rootMode(this);
        physicalReady = true;
        if (rootMode) checkRootGuard();
        else if (Build.VERSION.SDK_INT < 30) {
            // Android 10 has no TLS discovery. The user explicitly enables adbd
            // over USB; only an RSA-authenticated loopback ADB endpoint is accepted.
            desiredPort = 5555;
            reconcile();
        }
        else {
            wirelessMonitor = Distribution.get().createWirelessMonitor(this, this::wirelessChanged);
            wirelessMonitor.start();
            wirelessMonitor.networksChanged(networks);
        }
        return START_STICKY;
    }
    private boolean wirelessEnabled() {
        return wirelessMonitor != null && android.provider.Settings.Global.getInt(
            getContentResolver(), "adb_wifi_enabled", 0) == 1;
    }

    private boolean canFollowRoam() {
        if (instance != this || !Settings.enabled(this) || guest != null || vpnMonitor != null
                || Settings.vpnOnly(this) || Distribution.get().rootMode(this) || !wirelessEnabled()) return false;
        for (NetworkMonitor.Entry entry : listenerNetworks)
            if (entry.kind == NetworkSettings.Kind.WIFI) return true;
        return false;
    }

    private void cancelRoam() {
        main.removeCallbacks(roamStep);
        roam.stop();
    }

    private void onWifiRoamed() {
        if (!canFollowRoam()) return;
        checkListener();
        main.removeCallbacks(roamStep);
        roam.radioChanged();
        discoverWireless(true, desiredPort);
        scheduleRoamStep();
    }

    private void scheduleRoamStep() {
        long delay = roam.nextDelay();
        if (delay > 0) main.postDelayed(roamStep, delay);
    }

    private void followRoam() {
        if (!canFollowRoam()) return;
        // Read the current candidate, not the one captured before the handover.
        if (desiredPort > 0) discoverWireless(false, desiredPort);
        scheduleRoamStep();
    }

    private int portObservation;

    private void checkWithdrawal(int observation) {
        int previous = activePort;
        LiveAdbTarget target = liveTarget;
        roam.cancelUpdate();
        roam.takeDeferred();
        desiredPort = previous;
        probes.execute(() -> {
            boolean keep = tlsResponds(previous);
            main.post(() -> {
                if (portObservation != observation || liveTarget != target || activePort != previous
                        || instance != this || !Settings.enabled(this) || !wirelessEnabled()) return;
                if (keep) {
                    subscriptionFailed = true;
                } else {
                    vpnRetries.cancel();
                    desiredPort = 0;
                    discovered = false;
                    adbRejected = true;
                    discoveryAttempt = 0;
                    reconcile();
                }
                scheduleDiscoveryRetry();
                signalDiagnostics();
            });
        });
    }

    private void updateLivePort(int port) {
        long ticket = roam.begin(port);
        if (ticket == 0) return;
        int old = activePort;
        LiveAdbTarget target = liveTarget;
        probes.execute(() -> {
            boolean verified = tlsResponds(port);
            boolean keep = !verified && tlsResponds(old);
            main.post(() -> {
                if (target != liveTarget || !roam.accept(ticket, desiredPort) || instance != this
                        || !Settings.enabled(this) || !wirelessEnabled() || guest != null
                        || Settings.vpnOnly(this) || Distribution.get().rootMode(this)) return;
                boolean deferred = roam.takeDeferred();
                if (discovery != null) discovery.listenerProbe(port, verified);
                if (!verified) {
                    desiredPort = keep ? old : 0;
                    discovered = keep;
                    adbRejected = !keep;
                    subscriptionFailed = true;
                    scheduleDiscoveryRetry();
                    reconcile();
                    signalDiagnostics();
                    return;
                }
                try { target.publish(port); }
                catch (IOException | RuntimeException unavailable) {
                    launchFailed("Cannot update ADB target"); return;
                }
                ++portObservation;
                physicalTarget = activePort = port;
                adbRejected = false;
                vpnRetries.cancel();
                Settings.prefs(this).edit().putInt("adb_port", port).apply();
                publishReady(port);
                if (deferred) discoverWireless(false, activePort);
            });
        });
    }

    private static boolean tlsResponds(int port) {
        try { AdbTlsProbe.verify(port); return true; }
        catch (IOException ignored) { return false; }
    }

    private void publishReady(int port) {
        publish("SSH :" + name.krot.adbsshtunnel.BuildConfig.SSH_PORT + " → ADB :" + port + " · client target 127.0.0.1:5555");
    }

    private boolean subscriptionFailed;
    private final Runnable retryDiscovery = () -> {
        if (instance == this && Settings.enabled(this) && wirelessEnabled()
                && !Distribution.get().rootMode(this)
                && TunnelActions.retryDiscovery(desiredPort, subscriptionFailed))
            discoverWireless(false, desiredPort);
    };
    private int discoveryAttempt;

    private void cancelDiscovery() {
        ++portObservation;
        main.removeCallbacks(retryDiscovery);
        subscriptionFailed = false;
        ++discoveryGeneration;
        if (discovery != null) { discovery.close(); discovery = null; }
    }

    private void wirelessChanged(boolean enabled) {
        cancelRoam();
        String before = state;
        debuggingOn = enabled; discovered = false; adbRejected = false;
        cancelDiscovery();
        vpnRetries.cancel();
        desiredPort = 0;
        resetRecovery();
        if (!enabled && guest != null) { endGuest(R.string.guest_changed); }
        else reconcile();
        if (before.equals(state)) signalDiagnostics();
        if (enabled) discoverWireless(true);
    }

    private void discoverWireless(boolean resetBudget) {
        discoverWireless(resetBudget, 0);
    }

    private void discoverWireless(boolean resetBudget, int verified) {
        if (roam.deferSubscription()) return;
        cancelDiscovery();
        if (resetBudget) discoveryAttempt = 0;
        int token = discoveryGeneration;
        discovery = new AdbDiscovery(this, (port, message) -> main.post(() -> {
            if (token != discoveryGeneration || !Settings.enabled(this) || !wirelessEnabled()
                    || Distribution.get().rootMode(this)) return;
            int observation = ++portObservation;
            if (port == 0 && running && liveTarget != null && activePort > 0) {
                checkWithdrawal(observation);
                return;
            }
            if (port == 0 || desiredPort != port) {
                vpnRetries.cancel();
                if (desiredPort != port) resetRecovery();
            }
            if (desiredPort > 0 && port > 0 && desiredPort != port)
                events.record(R.string.recovery_adb_changed);
            boolean changed = desiredPort != port || adbRejected;
            String previousState = state;
            boolean lost = desiredPort > 0 && port == 0;
            discovered = port > 0;
            adbRejected = false;
            desiredPort = port;
            if (port != 0) main.removeCallbacks(retryDiscovery);
            if (port == 0 && guest != null) endGuest(R.string.guest_changed);
            else reconcile();
            if (changed && previousState.equals(state)) signalDiagnostics();
            if (lost) { discoveryAttempt = 0; scheduleDiscoveryRetry(); }
        }), () -> main.post(() -> {
            if (token != discoveryGeneration || instance != this || !Settings.enabled(this)
                    || !wirelessEnabled() || Distribution.get().rootMode(this)) return;
            subscriptionFailed = true;
            scheduleDiscoveryRetry();
        }));
        discovery.start(verified);
        if (verified == 0) scheduleDiscoveryRetry();
    }

    private void scheduleDiscoveryRetry() {
        main.removeCallbacks(retryDiscovery);
        long delay = TunnelActions.discoveryDelayMillis(discoveryAttempt);
        if (delay > 0) {
            ++discoveryAttempt;
            main.postDelayed(retryDiscovery, delay);
        }
    }

    /** Recheck from the UI without replaying the configuration/start intent. Main thread only. */
    public static boolean retry(Activity activity) {
        SshdService s = instance;
        boolean active = s != null;
        if (active && Settings.enabled(activity) && s.guest == null) {
            if (s.subscriptionFailed && s.wirelessEnabled()) {
                s.discoverWireless(true, s.desiredPort); return true;
            }
            if (s.recovery.blocked()) {
                s.resetRecovery(); s.vpnBindFailed = false; s.reconcile(); return true;
            }
            if (running && s.activePort == 0) {
                s.vpnRetries.cancel();
                if (s.wirelessEnabled()) s.discoverWireless(true);
                else if (Distribution.get().rootMode(activity) && !s.modePending) s.checkRootGuard();
                else if (Build.VERSION.SDK_INT < 30) { s.desiredPort = 5555; s.reconcile(); }
                return true;
            }
        }
        boolean busy = active && (running || s.serverProcess != null || s.pendingPort != 0
            || s.guest != null || (s.rootCheck != null && !s.rootCheck.isDone()));
        if (active && TunnelActions.retryBind(Settings.enabled(activity), busy,
                s.vpnMonitor != null, s.vpnBindFailed)) {
            s.vpnBindFailed = false;
            s.vpnRetries.cancel();
            s.reconcile();
            return true;
        }
        switch (TunnelActions.retry(active, Settings.enabled(activity), busy,
                active && s.wirelessMonitor != null, active && s.wirelessEnabled(), active ? s.desiredPort : 0)) {
            case START: return select(activity, true);
            case KEEP: break;
            case REDISCOVER: s.discoverWireless(true); break;
            case RECHECK:
                if (Distribution.get().rootMode(activity) && s.desiredPort == 0)
                    s.checkRootGuard();
                else s.reconcile();
                break;
        }
        return true;
    }

    private void checkRootGuard() {
        cancelRootCheck();
        int token = ++discoveryGeneration;
        rootGuardStatus = Distribution.get().rootGuardProgress();
        modePending = true; modeFailure = null;
        publish(rootGuardStatus);
        rootCheck = Distribution.get().verifyRootGuard(probes, error -> main.post(() -> {
            if (token != discoveryGeneration || !Settings.enabled(this) || !Distribution.get().rootMode(this)) return;
            rootGuardStatus = error;
            modePending = false; modeFailure = error;
            signalDiagnostics();
            if (error != null) { reconcile(); return; }
            desiredPort = 5555; reconcile();
        }));
    }
    private void cancelRootCheck() {
        Future<?> request = rootCheck;
        rootCheck = null;
        rootGuardStatus = null;
        modePending = false; modeFailure = null;
        if (request != null) request.cancel(true);
    }
    private void closeVpn() {
        if (vpnMonitor != null) vpnMonitor.close();
        vpnMonitor = null;
        vpn.clear();
        vpnBindFailed = false;
        vpnRetries.cancel();
    }

    private void vpnChanged() {
        stopProcess();
        resetRecovery();
        vpnBindFailed = false;
        vpnRetries.cancel();
        reconcile();
    }

    public static boolean vpnFailed() { return instance != null && instance.vpnBindFailed; }

    private void reconcileVpn() {
        if (vpnMonitor == null) return;
        if (vpnBindFailed) { publish(getString(R.string.vpn_unsupported)); return; }
        if (recovery.blocked()) return;
        boolean keys = !Settings.keys(this).isEmpty();
        int candidate = vpn.plan(Settings.enabled(this), keys, desiredPort);
        if (candidate < 0) {
            if (vpnTarget >= 0) stopProcess();
            publish(VpnText.message(this, vpn.state()));
            return;
        }
        if (vpnTarget == candidate && (running || pendingPort == candidate)) return;
        startForPort(candidate, Build.VERSION.SDK_INT >= 30
                && !Distribution.get().rootMode(this), new TreeSet<>(vpn.addresses()));
    }

    private void reconcile() {
        if (!Settings.enabled(this)) return;
        if (Settings.vpnOnly(this)) { reconcileVpn(); return; }
        if (vpnMonitor != null) return;
        if (guest != null) {
            if (!guest.update(networks, running && activePort == desiredPort)) {
                endGuest(R.string.guest_changed);
                return;
            }
            if (guest == null || desiredPort == 0 || pendingPort == desiredPort ||
                    (running && activePort == desiredPort)) return;
            if (running || pendingPort != 0) {
                endGuest(R.string.guest_changed);
                return;
            }
            startForPort(desiredPort, Build.VERSION.SDK_INT >= 30 &&
                    !Distribution.get().rootMode(this), new TreeSet<>());
            return;
        }
        List<NetworkMonitor.Entry> allowed = NetworkMonitor.listenerNetworks(networks);
        if (!NetworkMonitor.sameListenerNetworks(listenerNetworks, allowed)) {
            int previous = running && activePort == desiredPort ? activePort : 0;
            stopBindings();
            listenerNetworks = allowed;
            if (allowed.isEmpty()) events.record(R.string.recovery_network_lost);
            else if (wirelessMonitor != null && debuggingOn && wirelessEnabled()) {
                discoverWireless(true, previous);
                if (canFollowRoam()) { roam.radioChanged(); scheduleRoamStep(); }
            } else if (TunnelActions.retryFixedPort(desiredPort, adbRejected,
                    wirelessMonitor != null, modePending || modeFailure != null)) {
                vpnRetries.cancel();
                desiredPort = 5555;
            }
        }
        if (allowed.isEmpty()) {
            boolean foregroundOnly = !Distribution.get().rootMode(this)
                    && !NetworkMonitor.backgroundWifiAllowed(this)
                    && UiText.granted(this, android.Manifest.permission.ACCESS_FINE_LOCATION)
                    && UiText.locationOn(this);
            publish(NetworkReadiness.closed(networks, foregroundOnly));
            return;
        }
        if (!physicalReady || modePending || recovery.blocked()) return;
        if (Settings.keys(this).isEmpty()) { stopNative(); return; }
        if (physicalTarget == desiredPort) {
            roam.cancelUpdate();
            if (roam.takeDeferred() && liveTarget != null) discoverWireless(false, activePort);
            return;
        }
        if (running && liveTarget != null && activePort > 0 && desiredPort >= 1024
                && wirelessEnabled() && !Distribution.get().rootMode(this)) {
            updateLivePort(desiredPort);
            return;
        }
        SortedSet<String> addresses = new TreeSet<>();
        for (NetworkMonitor.Entry entry : allowed) addresses.addAll(entry.addresses);
        startForPort(desiredPort, Build.VERSION.SDK_INT >= 30 && !Distribution.get().rootMode(this), addresses);
    }
    private static void probeAdb(int port, boolean wireless, boolean root) throws IOException {
        if (wireless) AdbTlsProbe.verify(port);
        else if (!root) AdbTlsProbe.verifyAuthenticatedPlain(port);
        else AdbTlsProbe.verifyPlain(port);
    }

    // A rejected candidate must not interrupt an established status-only connection.
    private void retryAdb(int port, boolean wireless, boolean root) {
        int token = generation;
        long ticket = vpnRetries.revision();
        long delay = vpnRetries.nextDelay();
        if (delay <= 0) return;
        main.postDelayed(() -> {
            if (!canRetryAdb(token, ticket, root)) return;
            probes.execute(() -> {
                boolean verified;
                try { probeAdb(port, wireless, root); verified = true; }
                catch (IOException unavailable) { verified = false; }
                final boolean accepted = verified;
                main.post(() -> {
                    if (!canRetryAdb(token, ticket, root)) return;
                    if (!accepted) { retryAdb(port, wireless, root); return; }
                    desiredPort = port;
                    reconcile();
                });
            });
        }, delay);
    }

    private boolean canRetryAdb(int token, long ticket, boolean root) {
        return token == generation && instance == this && vpnRetries.current(ticket)
            && desiredPort == 0 && Settings.enabled(this) && guest == null
            && root == Distribution.get().rootMode(this) && (vpnMonitor != null) == Settings.vpnOnly(this)
            && (root || Build.VERSION.SDK_INT < 30 || wirelessEnabled());
    }

    private void startForPort(int port, boolean wireless, SortedSet<String> addresses) {
        boolean rootMode = Distribution.get().rootMode(this);
        stopProcess();
        if (serverStopped.getCount() != 0) {
            launchFailed("Previous SSH server is still stopping", ListenerFailure.PROCESS);
            return;
        }
        final boolean vpnOnly = vpnMonitor != null;
        if (vpnOnly != Settings.vpnOnly(this)) return;
        if (vpnOnly) {
            if (vpn.addresses().isEmpty() || !addresses.equals(new TreeSet<>(vpn.addresses()))) return;
            vpnTarget = port;
        } else if (guest == null) physicalTarget = port;
        int token = ++generation;
        pendingPort = port;
        publish(port > 0 ? "Checking local ADB " + port
            : vpnOnly ? getString(R.string.vpn_starting) : "Starting");
        probes.execute(() -> {
            String failure = null;
            try { if (port != 0) probeAdb(port, wireless, rootMode); }
            catch (IOException e) { failure = "Local ADB unavailable; configure debugging first"; }
            final String error = failure;
            main.post(() -> {
                if (token != generation || !Settings.enabled(this) || rootMode != Distribution.get().rootMode(this)) return;
                if (vpnOnly != Settings.vpnOnly(this)) return;
                boolean changed = port != 0 && adbRejected != (error != null);
                if (port != 0) adbRejected = error != null;
                if (changed) signalDiagnostics();
                if (wireless && discovery != null) discovery.listenerProbe(port, error == null);
                if (guest == null && error != null) {
                    vpnRetries.rejected(port);
                    desiredPort = 0;
                    if (wireless && discovery != null) scheduleDiscoveryRetry();
                    reconcile();
                    return;
                }
                if (error != null) {
                    pendingPort = 0;
                    if (guest != null) stopNative();
                    publish(error);
                    return;
                }
                try {
                    if (vpnOnly) {
                        vpnMonitor.refresh();
                        if (token != generation || vpn.plan(Settings.enabled(this),
                                !Settings.keys(this).isEmpty(), port) != port) return;
                    }
                    startControlApi(port == 0);
                    if (controlServer == null) { launchFailed("Control API unavailable", ListenerFailure.CONTROL); return; }
                    Settings.writePolicy(this, port == 0 ? 0 : 5555);
                    File config = Settings.config(this);
                    List<String> arguments = new ArrayList<>(Arrays.asList("sshd", "-e", "-R", "-F", "-s", "-k", "-T", "3", "-c", "/system/bin/false"));
                    arguments.add("-p"); arguments.add("127.0.0.1:" + name.krot.adbsshtunnel.BuildConfig.SSH_PORT);
                    for (String address : addresses) {
                        arguments.add("-p");
                        arguments.add(NetworkAddresses.listenSpec(address, name.krot.adbsshtunnel.BuildConfig.SSH_PORT));
                    }
                    List<String> command = new ArrayList<>(Arrays.asList(
                        new File(getApplicationInfo().nativeLibraryDir, "libtunnel-server.so").getPath(),
                        Integer.toString(android.os.Process.myPid()), getApplicationInfo().nativeLibraryDir,
                        config.getPath(), getFilesDir().getPath(), Integer.toString(port),
                        Integer.toString(name.krot.adbsshtunnel.BuildConfig.API_PORT)));
                    command.addAll(arguments);
                    ProcessBuilder builder = new ProcessBuilder(command)
                        .redirectInput(new File("/dev/null")).redirectOutput(new File("/dev/null"))
                        .redirectError(new File(config, "dropbear.err"));
                    final File receipt;
                    if (vpnOnly) {
                        receipt = File.createTempFile("vpn-", ".ready", getCacheDir());
                        listenerReceipt = receipt;
                        Map<String, String> env = builder.environment();
                        env.put("TUNNEL_VPN_IP", vpn.ip());
                        env.put("TUNNEL_VPN_DEVICE", vpn.device());
                        env.put("TUNNEL_VPN_INDEX", Integer.toString(vpn.index()));
                        env.put("TUNNEL_VPN_PORT", Integer.toString(name.krot.adbsshtunnel.BuildConfig.SSH_PORT));
                        env.put("TUNNEL_VPN_READY", receipt.getAbsolutePath());
                    } else {
                        if (guest == null) {
                            builder.environment().put("TUNNEL_WIFI_HANDLES",
                                    WifiBindingPlan.encode(listenerNetworks, addresses));
                            if (wireless && port > 0) {
                                liveTarget = new LiveAdbTarget(getNoBackupFilesDir(), port);
                                builder.environment().put("TUNNEL_ADB_TARGET_FILE", liveTarget.path());
                            }
                            receipt = File.createTempFile("physical-", ".ready", getCacheDir());
                            listenerReceipt = receipt;
                            builder.environment().put("TUNNEL_PHYSICAL_READY", receipt.getAbsolutePath());
                        } else receipt = null;
                        if (port == 0) builder.environment().put("TUNNEL_STATUS_ONLY", "1");
                    }
                    if (port != 0) forwardPower = new ForwardPower(this, main, builder);
                    java.lang.Process startedProcess = builder.start();
                    serverProcess = startedProcess;
                    CountDownLatch stopped = new CountDownLatch(1); serverStopped = stopped;
                    activePort = port;
                    Settings.prefs(this).edit().putInt("adb_port", port).apply();
                    new Thread(() -> {
                        boolean interrupted = false;
                        while (startedProcess.isAlive()) {
                            try { startedProcess.waitFor(); }
                            catch (InterruptedException e) { interrupted = true; }
                        }
                        ListenerFailure cause = ListenerFailure.read(receipt, ListenerFailure.PROCESS);
                        stopped.countDown();
                        if (interrupted) Thread.currentThread().interrupt();
                        main.post(() -> {
                            ListenerFailure failureReason = ListenerFailure.onExit(
                                    serverProcess, generation, startedProcess, token, running, cause);
                            if (failureReason == ListenerFailure.NONE) return;
                            serverProcess = null;
                            launchFailed("SSH exited; enable the tunnel to retry", failureReason);
                        });
                    }, "ssh-exit").start();
                    probes.execute(() -> {
                        boolean ready = false;
                        for (int attempt = 0; attempt < 10 && token == generation; attempt++) {
                            ready = LocalSshCheck.ready(name.krot.adbsshtunnel.BuildConfig.SSH_PORT)
                                    && ListenerFailure.ready(receipt) && startedProcess.isAlive();
                            if (ready) break;
                            try { Thread.sleep(150); } catch (InterruptedException e) { Thread.currentThread().interrupt(); break; }
                        }
                        final boolean listening = ready;
                        ListenerFailure reason = ready ? ListenerFailure.NONE
                                : ListenerFailure.read(receipt, ListenerFailure.TIMEOUT);
                        main.post(() -> {
                            if (token != generation || !Settings.enabled(this)) return;
                            if (vpnOnly) vpnMonitor.refresh();
                            // The exit watcher owns failures between the probe and this callback.
                            if (token != generation || serverProcess != startedProcess || !startedProcess.isAlive()) return;
                            if (!listening) { launchFailed("SSH listener failed", reason); return; }
                            if (vpnOnly) endpoints = vpn.addresses();
                            running = true;
                            pendingPort = 0;
                            recovery.ready(SystemClock.elapsedRealtime());
                            clearStartFailure();
                            events.record(port == 0 ? R.string.recovery_waiting_adb : R.string.recovery_ready);
                            updateAnnouncement();
                            if (port > 0) vpnRetries.cancel();
                            else if (vpnRetries.candidate() > 0)
                                retryAdb(vpnRetries.candidate(), wireless, rootMode);
                            if (vpnOnly) {
                                publish(getString(port == 0 ? R.string.vpn_limited : R.string.vpn_ready));
                                return;
                            }
                            if (port == 0) {
                                publish("SSH status only");
                                return;
                            }
                            if (guest != null) {
                                guestProgress(R.string.guest_request);
                                reconcile();
                                return;
                            }
                            publishReady(port);
                        });
                    });
                } catch (IOException e) { launchFailed(e.getMessage(), ListenerFailure.LAUNCH); }
                catch (UnsupportedOperationException | SecurityException unavailable) {
                    launchFailed("Listener configuration unavailable", ListenerFailure.CONFIG);
                }
            });
        });
    }
    private void launchFailed(String message) {
        launchFailed(message, ListenerFailure.LAUNCH);
    }

    private void launchFailed(String message, ListenerFailure reason) {
        if (guest != null) { failAndStop(message); return; }
        stopProcess();
        if (instance != this || !Settings.enabled(this)) return;
        lastFailure = reason;
        consecutiveFailures++;
        android.util.Log.w("AdbSshTunnel", "SSH failure=" + reason.name() + " count=" + consecutiveFailures);
        events.record(R.string.recovery_listener_exit);
        long delay = recovery.failed(SystemClock.elapsedRealtime());
        if (delay > 0) {
            events.record(R.string.recovery_retry);
            publish("Recovering SSH");
            main.postDelayed(restart, delay);
        } else if (recovery.paused()) {
            vpnBindFailed = vpnMonitor != null;
            events.record(R.string.recovery_paused);
            publish("SSH retries paused");
        }
    }

    private void failAndStop(String message) {
        Settings.setEnabled(this, false); startupFailed = true;
        stopNative(); publish(message); stopSelf();
    }
    private void stopNative() {
        clearStartFailure();
        stopBindings();
    }

    // Losing an address is not an explicit stop: retain the last failure until a successful bind.
    private void stopBindings() {
        cancelRoam();
        resetRecovery();
        if (guest != null) {
            guest.close();
            guest = null;
            guestMessage = R.string.guest_ended;
        }
        stopProcess();
    }
    private void stopProcess() {
        roam.cancelUpdate();
        roam.takeDeferred();
        if (liveTarget != null) { liveTarget.close(); liveTarget = null; }
        announcement.close();
        physicalTarget = -1;
        routeCheck.invalidate();
        if (vpnTarget >= 0) {
            stopControlApi();
            vpnTarget = -1;
            endpoints = List.of();
            Settings.prefs(this).edit().remove("adb_port").apply();
        }
        if (listenerReceipt != null) {
            if (!listenerReceipt.delete()) android.util.Log.w("AdbSshTunnel", "Cannot remove readiness marker");
            listenerReceipt = null;
        }
        if (forwardPower != null) { forwardPower.close(); forwardPower = null; }
        ++generation; running = false; activePort = 0; pendingPort = 0;
        if (Settings.port(this) != 0) Settings.prefs(this).edit().remove("adb_port").apply();
        if (serverProcess != null) {
            serverProcess.destroyForcibly(); serverProcess = null;
            try { serverStopped.await(1, TimeUnit.SECONDS); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
        }
        // Native parent-death guards close forwarding children with this server.
        // Other app-owned processes can be active root-helper requests.
    }
    @Override public void onDestroy() {
        if (watchingDefault) {
            watchingDefault = false;
            try { getSystemService(android.net.ConnectivityManager.class).unregisterNetworkCallback(defaultRoute); }
            catch (RuntimeException ignored) { }
        }
        mobileStandby.close();
        chrome.close();
        if (panMaintenance != null) { panMaintenance.close(); panMaintenance = null; }
        stopControlApi();
        closeVpn();
        if (instance == this) instance = null;
        cancelDiscovery();
        if (wirelessMonitor != null) { wirelessMonitor.close(); wirelessMonitor = null; }
        cancelRootCheck();
        stopNative();
        if (networkMonitor != null) networkMonitor.close(); networkMonitor = null; networks = Collections.emptyList();
        probes.shutdownNow(); main.removeCallbacksAndMessages(null);
        if (!startupFailed) state = "Stopped";
        TileService.requestListeningState(this, new ComponentName(this, TunnelTile.class));
        sendBroadcast(new Intent("name.krot.adbsshtunnel.STATE").setPackage(getPackageName()));
        super.onDestroy();
    }
    @Override public IBinder onBind(Intent intent) { return null; }
    @Override protected void dump(FileDescriptor descriptor, PrintWriter writer, String[] args) {
        writer.println("adb_forward_cpu=" + (forwardPower != null && forwardPower.held()));
        writer.println("ssh_last_failure=" + lastFailure.name() + " consecutive_failures=" + consecutiveFailures);
        writer.println("recovery_paused=" + recovery.paused() + " status_only=" + (running && activePort == 0));
        writer.println("route_monitor=" + watchingDefault + " local_ssh_failed=" + routeCheck.failed()
            + " mode_check_failed=" + (modeFailure != null) + " adb_probe_failed=" + adbRejected);
        writer.print("ssh_enabled=" + Settings.enabled(this));
        Distribution.get().dump(writer, this);
        writer.println();
        writer.println("chrome_background=" + chromeBackgroundState(this));
        if (wirelessMonitor != null) wirelessMonitor.dump(writer);
        else writer.println("wireless_hold: inactive");
        if (panMaintenance != null) writer.println("bluetooth_pan_recovery=" + panMaintenance.state());
    }
}
