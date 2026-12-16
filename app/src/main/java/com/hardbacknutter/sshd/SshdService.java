package com.hardbacknutter.sshd;

import android.app.*;
import android.content.*;
import android.os.*;
import android.service.quicksettings.TileService;
import android.Manifest;
import android.content.pm.PackageManager;
import android.content.pm.ServiceInfo;
import java.io.*;
import java.net.*;
import java.util.concurrent.*;
import java.util.*;
import name.krot.adbsshtunnel.*;

/** JNI keeps its upstream class name. The server always runs under the app UID. */
public final class SshdService extends Service {
    static { System.loadLibrary("jni-dropbear"); }
    public static volatile boolean running;
    public static volatile String state = "Stopped";
    /** True when root mode or a location foreground service supports background Wi-Fi identity reads. */
    public static volatile boolean readsWifi;
    private java.lang.Process serverProcess;
    private volatile int generation;
    private int discoveryGeneration;
    private boolean startupFailed;
    private int activePort;
    private int desiredPort, pendingPort;
    private NetworkMonitor networkMonitor;
    private GuestSession guest;
    private int guestMessage;
    private BluetoothPanRecovery panRecovery;
    private ControlServer controlServer;
    private static volatile SshdService instance;
    private final ChromeBackground chrome = new ChromeBackground(this);
    private boolean chromeBootPending;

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
    private CountDownLatch serverStopped = new CountDownLatch(0);
    private AdbDiscovery discovery;
    private WirelessDebuggingHold wirelessHold;
    private ForwardPower forwardPower;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService probes = Executors.newSingleThreadExecutor();
    private Future<?> rootCheck;
    private String rootGuardStatus;
    public static native String getDropbearVersion();
    public static boolean select(Context c, boolean selected) {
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
        if (selected) c.startForegroundService(new Intent(c, SshdService.class).putExtra("from_activity", c instanceof Activity));
        else c.stopService(new Intent(c, SshdService.class));
        TileService.requestListeningState(c, new ComponentName(c, TunnelTile.class));
        return true;
    }
    private Notification notification() {
        PendingIntent open = PendingIntent.getActivity(this, 0, new Intent(this, MainActivity.class), PendingIntent.FLAG_IMMUTABLE);
        return new Notification.Builder(this, "tunnel").setContentTitle("ADB SSH Tunnel")
            .setContentText(name.krot.adbsshtunnel.UiText.status(this, state))
            .setStyle(new Notification.BigTextStyle().bigText(name.krot.adbsshtunnel.UiText.status(this, state)))
            .setSmallIcon(name.krot.adbsshtunnel.R.drawable.ic_notification)
            .setContentIntent(open).setOngoing(true).build();
    }
    private void publish(String text) {
        if (text.equals(state)) return;
        state = text;
        getSystemService(NotificationManager.class).notify(19191, notification());
        TileService.requestListeningState(this, new ComponentName(this, TunnelTile.class));
        sendBroadcast(new Intent("name.krot.adbsshtunnel.STATE").setPackage(getPackageName()));
    }
    @Override public void onCreate() {
        super.onCreate();
        instance = this;
        startControlApi();
        getSystemService(NotificationManager.class).createNotificationChannel(new NotificationChannel("tunnel", "ADB SSH Tunnel", NotificationManager.IMPORTANCE_LOW));
        state = "Starting";
        startForeground(19191, notification(), Build.VERSION.SDK_INT >= 34 ? ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE : 0);
    }
    private void startControlApi() {
        if (controlServer != null) return;
        try {
            ControlServer server = new ControlServer();
            server.start(name.krot.adbsshtunnel.BuildConfig.API_PORT, name.krot.adbsshtunnel.Settings.apiToken(this),
                new AndroidControlBackend(this));
            controlServer = server;
        } catch (java.io.IOException error) {
            android.util.Log.w("AdbSshTunnel", "Control API unavailable: " + error.getMessage());
        }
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
        if (!Settings.enabled(this)) { stopSelf(); return START_NOT_STICKY; }
        chrome.sync();
        if (intent != null && Intent.ACTION_BOOT_COMPLETED.equals(intent.getAction())) {
            chromeBootPending = ChromeBackground.bootRequested(this);
        }
        if (!ChromeBackground.bootRequested(this)) chromeBootPending = false;
        // Retry a pending guard check or failed ADB probe after the controller
        // becomes ready. Reconcile keeps healthy servers and pending probes intact.
        if (intent != null && intent.getBooleanExtra("root_guard_ready", false)
            && networkMonitor != null && Settings.prefs(this).getBoolean("root_mode", false)) {
            if (desiredPort == 0) checkRootGuard();
            else reconcile();
            return START_STICKY;
        }
        cancelRootCheck();
        stopNative();
        ++discoveryGeneration;
        if (wirelessHold != null) { wirelessHold.close(); wirelessHold = null; }
        if (discovery != null) { discovery.close(); discovery = null; }
        if (networkMonitor != null) networkMonitor.close();
        desiredPort = 0; networks = Collections.emptyList(); listenerNetworks = Collections.emptyList();
        readsWifi = NetworkMonitor.usesRootWifi(this);
        if (readsWifi) startForeground(19191, notification(),
            Build.VERSION.SDK_INT >= 34 ? ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE : 0);
        if (!readsWifi && checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
            && ((intent != null && intent.getBooleanExtra("from_activity", false))
                || checkSelfPermission(Manifest.permission.ACCESS_BACKGROUND_LOCATION) == PackageManager.PERMISSION_GRANTED)) {
            try { startForeground(19191, notification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION
                | (Build.VERSION.SDK_INT >= 34 ? ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE : 0)); readsWifi = true; }
            catch (SecurityException e) { publish("Open the app to identify Wi-Fi"); }
        }
        networkMonitor = new NetworkMonitor(this, entries -> {
            networks = entries;
            if (wirelessHold != null) wirelessHold.networksChanged(entries);
            reconcile();
        });
        networkMonitor.start();
        if (panRecovery == null) panRecovery = new BluetoothPanRecovery(this);
        startupFailed = false;
        try { KeyPolicy.parse(Settings.keys(this)); } catch (IOException e) { Settings.setEnabled(this, false); startupFailed = true; publish(e.getMessage()); stopSelf(); return START_NOT_STICKY; }
        boolean rootMode = Settings.prefs(this).getBoolean("root_mode", false);
        if (rootMode) checkRootGuard();
        else if (Build.VERSION.SDK_INT < 30) {
            // Android 10 has no TLS discovery. The user explicitly enables adbd
            // over USB; only an RSA-authenticated loopback ADB endpoint is accepted.
            desiredPort = 5555;
            reconcile();
        }
        else {
            wirelessHold = new WirelessDebuggingHold(this, enabled -> {
                int token = ++discoveryGeneration;
                if (discovery != null) { discovery.close(); discovery = null; }
                desiredPort = 0; stopNative();
                publish("Waiting for Wireless Debugging");
                if (!enabled) return;
                discovery = new AdbDiscovery(this, (port, message) -> main.post(() -> {
                    if (token != discoveryGeneration || !Settings.enabled(this) || Settings.prefs(this).getBoolean("root_mode", false)) return;
                    desiredPort = port;
                    if (port == 0) { stopNative(); publish(message); }
                    else reconcile();
                }));
                discovery.start();
            });
            wirelessHold.start();
            wirelessHold.networksChanged(networks);
        }
        return START_STICKY;
    }
    private void checkRootGuard() {
        cancelRootCheck();
        int token = ++discoveryGeneration;
        rootGuardStatus = "Checking root ADB protection";
        publish(rootGuardStatus);
        rootCheck = probes.submit(() -> {
            String failure = null;
            try { RootHelper.verifyGuard(); }
            catch (IOException e) { failure = e.getMessage(); }
            catch (InterruptedException e) { Thread.currentThread().interrupt(); failure = "Root check interrupted"; }
            final String error = failure;
            main.post(() -> {
                if (token != discoveryGeneration || !Settings.enabled(this) || !Settings.prefs(this).getBoolean("root_mode", false)) return;
                rootGuardStatus = error;
                if (error != null) { publish(error); return; }
                desiredPort = 5555; reconcile();
                if (chromeBootPending) {
                    chromeBootPending = false;
                    chrome.afterBoot();
                }
            });
        });
    }
    private void cancelRootCheck() {
        Future<?> request = rootCheck;
        rootCheck = null;
        rootGuardStatus = null;
        if (request != null) request.cancel(true);
    }
    private void reconcile() {
        if (!Settings.enabled(this)) return;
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
                    !Settings.prefs(this).getBoolean("root_mode", false), new TreeSet<>());
            return;
        }
        List<NetworkMonitor.Entry> allowed = NetworkMonitor.listenerNetworks(networks);
        if (!NetworkMonitor.sameListenerNetworks(listenerNetworks, allowed)) {
            stopNative();
            listenerNetworks = allowed;
        }
        if (allowed.isEmpty()) {
            publish(networks.isEmpty() ? "No available Wi-Fi, mobile or Bluetooth network"
                : "SSH closed: no allowed network. Check lists and Android permissions");
            return;
        }
        if (desiredPort == 0) {
            publish(rootGuardStatus != null ? rootGuardStatus : "Waiting for local ADB: configure the selected mode");
            return;
        }
        if (activePort == desiredPort && (running || pendingPort == desiredPort)) return;
        if (pendingPort == desiredPort) return;
        SortedSet<String> addresses = new TreeSet<>();
        for (NetworkMonitor.Entry entry : allowed) addresses.addAll(entry.addresses);
        startForPort(desiredPort, Build.VERSION.SDK_INT >= 30 && !Settings.prefs(this).getBoolean("root_mode", false), addresses);
    }
    private void startForPort(int port, boolean wireless, SortedSet<String> addresses) {
        boolean rootMode = Settings.prefs(this).getBoolean("root_mode", false);
        stopProcess();
        int token = ++generation;
        pendingPort = port;
        publish("Checking local ADB " + port);
        probes.execute(() -> {
            String failure = null;
            try {
                if (wireless) AdbTlsProbe.verify(port);
                else if (!rootMode) AdbTlsProbe.verifyAuthenticatedPlain(port);
                else AdbTlsProbe.verifyPlain(port);
            }
            catch (IOException e) { failure = "Local ADB unavailable; configure debugging first"; }
            final String error = failure;
            main.post(() -> {
                if (token != generation || !Settings.enabled(this) || rootMode != Settings.prefs(this).getBoolean("root_mode", false)) return;
                if (error != null) {
                    pendingPort = 0;
                    if (guest != null) stopNative();
                    publish(error);
                    return;
                }
                try {
                    Settings.writePolicy(this, 5555);
                    File config = Settings.config(this);
                    List<String> arguments = new ArrayList<>(Arrays.asList("sshd", "-e", "-R", "-F", "-s", "-k", "-T", "3", "-c", "/system/bin/false"));
                    arguments.add("-p"); arguments.add("127.0.0.1:" + name.krot.adbsshtunnel.BuildConfig.SSH_PORT);
                    for (String address : addresses) { arguments.add("-p"); arguments.add(address + ":" + name.krot.adbsshtunnel.BuildConfig.SSH_PORT); }
                    List<String> command = new ArrayList<>(Arrays.asList(
                        new File(getApplicationInfo().nativeLibraryDir, "libtunnel-server.so").getPath(),
                        Integer.toString(android.os.Process.myPid()), getApplicationInfo().nativeLibraryDir,
                        config.getPath(), getFilesDir().getPath(), Integer.toString(port),
                        Integer.toString(name.krot.adbsshtunnel.BuildConfig.API_PORT)));
                    command.addAll(arguments);
                    ProcessBuilder builder = new ProcessBuilder(command)
                        .redirectInput(new File("/dev/null")).redirectOutput(new File("/dev/null"))
                        .redirectError(new File(config, "dropbear.err"));
                    forwardPower = new ForwardPower(this, main, builder);
                    java.lang.Process startedProcess = builder.start();
                    serverProcess = startedProcess;
                    CountDownLatch stopped = new CountDownLatch(1); serverStopped = stopped;
                    activePort = port;
                    Settings.prefs(this).edit().putInt("adb_port", port).apply();
                    new Thread(() -> {
                        try { startedProcess.waitFor(); }
                        catch (InterruptedException e) { Thread.currentThread().interrupt(); }
                        finally { stopped.countDown(); }
                        main.post(() -> {
                            if (serverProcess == startedProcess && token == generation) { serverProcess = null; failAndStop("SSH exited; enable the tunnel to retry"); }
                        });
                    }, "ssh-exit").start();
                    probes.execute(() -> {
                        boolean ready = false;
                        for (int attempt = 0; attempt < 10 && token == generation; attempt++) {
                            try (Socket socket = new Socket()) {
                                socket.connect(new InetSocketAddress("127.0.0.1", name.krot.adbsshtunnel.BuildConfig.SSH_PORT), 300); socket.setSoTimeout(300);
                                String banner = new BufferedReader(new InputStreamReader(socket.getInputStream())).readLine();
                                ready = banner != null && banner.startsWith("SSH-2.0-dropbear");
                                if (ready) break;
                            } catch (IOException ignored) { }
                            try { Thread.sleep(150); } catch (InterruptedException e) { Thread.currentThread().interrupt(); break; }
                        }
                        final boolean listening = ready;
                        main.post(() -> {
                            if (token != generation) return;
                            if (!listening) { failAndStop("SSH listener failed"); return; }
                            running = true;
                            pendingPort = 0;
                            if (guest != null) {
                                guestProgress(R.string.guest_request);
                                reconcile();
                                return;
                            }
                            publish("SSH :" + name.krot.adbsshtunnel.BuildConfig.SSH_PORT + " → ADB :" + port + " · client target 127.0.0.1:5555");
                        });
                    });
                } catch (IOException e) { failAndStop(e.getMessage()); }
            });
        });
    }
    private void failAndStop(String message) {
        Settings.setEnabled(this, false); startupFailed = true;
        stopNative(); publish(message); stopSelf();
    }
    private void stopNative() {
        if (guest != null) {
            guest.close();
            guest = null;
            guestMessage = R.string.guest_ended;
        }
        stopProcess();
    }
    private void stopProcess() {
        if (forwardPower != null) { forwardPower.close(); forwardPower = null; }
        ++generation; running = false; activePort = 0; pendingPort = 0;
        if (serverProcess != null) {
            serverProcess.destroyForcibly(); serverProcess = null;
            try { serverStopped.await(1, TimeUnit.SECONDS); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
        }
        // Native parent-death guards close forwarding children with this server.
        // Other app-owned processes can be active root-helper requests.
    }
    @Override public void onDestroy() {
        chrome.close();
        if (panRecovery != null) { panRecovery.close(); panRecovery = null; }
        readsWifi = false;
        if (controlServer != null) { controlServer.close(); controlServer = null; }
        if (instance == this) instance = null;
        ++discoveryGeneration;
        if (wirelessHold != null) { wirelessHold.close(); wirelessHold = null; }
        cancelRootCheck();
        stopNative(); if (discovery != null) discovery.close(); discovery = null;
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
        writer.println("ssh_enabled=" + Settings.enabled(this)
            + " root_mode=" + Settings.prefs(this).getBoolean("root_mode", false));
        writer.println("chrome_background=" + chromeBackgroundState(this));
        if (wirelessHold != null) wirelessHold.dump(writer);
        else writer.println("wireless_hold: inactive");
        if (panRecovery != null) writer.println("bluetooth_pan_recovery=" + panRecovery.state());
    }
}
