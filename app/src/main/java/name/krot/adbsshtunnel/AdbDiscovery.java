package name.krot.adbsshtunnel;

import android.content.Context;
import android.net.nsd.*;
import android.net.wifi.WifiManager;
import android.os.Build;
import android.os.ext.SdkExtensions;
import java.net.*;
import java.util.Collections;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;

/** Android's connect service, not its pairing service. No root or private API. */
public final class AdbDiscovery implements AutoCloseable {
    public interface Listener { void onPort(int port, String state); }
    private final NsdManager manager;
    private final Listener callback;
    private final Runnable onSubscriptionFailed;
    private final WifiManager.MulticastLock multicastLock;
    private final ScheduledExecutorService resolver = Executors.newSingleThreadScheduledExecutor();
    private final ServiceResolveQueue<ResolveRequest> resolveQueue = new ServiceResolveQueue<>(this::resolve);
    private final WirelessSightings sightings = new WirelessSightings();
    private volatile boolean closed;
    private boolean started, reportedFailure;
    private static final class ResolveRequest {
        final NsdServiceInfo service;
        final WirelessSightings.Sighting sighting;
        final int attempt;
        ResolveRequest(NsdServiceInfo service, WirelessSightings.Sighting sighting, int attempt) {
            this.service = service; this.sighting = sighting; this.attempt = attempt;
        }
    }
    private final NsdManager.DiscoveryListener discovery = new NsdManager.DiscoveryListener() {
        public void onDiscoveryStarted(String type) { }
        public void onDiscoveryStopped(String type) { releaseMulticast(); }
        public void onStartDiscoveryFailed(String type, int code) {
            discoveryFailed("ADB discovery unavailable: " + code);
        }
        public void onStopDiscoveryFailed(String type, int code) { }
        public void onServiceFound(NsdServiceInfo service) {
            synchronized (AdbDiscovery.this) {
                if (closed) return;
                WirelessSightings.Sighting sighting = sightings.found(key(service));
                resolveQueue.offer(sighting.key, new ResolveRequest(service, sighting, 0));
            }
        }
        public void onServiceLost(NsdServiceInfo s) {
            synchronized (AdbDiscovery.this) {
                if (closed) return;
                String key = key(s);
                if (sightings.obsoleteLoss(key, s.getPort())) return;
                resolveQueue.remove(key);
                WirelessEndpoint.Check check = sightings.lost(key);
                if (check == null) return;
                // An announcement can disappear while adbd is still serving this port.
                try { resolver.execute(() -> verifyLost(check)); }
                catch (RejectedExecutionException ignored) { return; }
                WirelessSightings.Sighting recovery = sightings.recovery(key);
                if (recovery != null) {
                    // Resolve afresh; never trust a lost notification as an address or port.
                    resolveQueue.offer(key, new ResolveRequest(s, recovery, 3));
                }
            }
        }
    };
    private void verifyLost(WirelessEndpoint.Check check) {
        if (closed) return;
        boolean verified = responds(check.port);
        synchronized (this) {
            if (!closed && sightings.revoke(check, verified))
                callback.onPort(0, "ADB discovery unavailable");
        }
    }

    private synchronized boolean current(ResolveRequest request) {
        return !closed && sightings.current(request.sighting);
    }
    // NSD can cache the previous port across a quick off/on. The update to
    // that same service name can arrive just after the first one-shot retry.
    static int retryDelaySeconds(int attempt) {
        return attempt >= 0 && attempt < 3 ? 1 << attempt : 0;
    }
    private void retry(ResolveRequest request) {
        int delay = retryDelaySeconds(request.attempt);
        if (delay == 0 || !current(request)) return;
        try {
            resolver.schedule(() -> {
                synchronized (AdbDiscovery.this) {
                    if (current(request)) resolveQueue.offer(request.sighting.key,
                        new ResolveRequest(request.service, request.sighting, request.attempt + 1));
                }
            }, delay, TimeUnit.SECONDS);
        } catch (RejectedExecutionException ignored) { }
    }
    private void resolve(ResolveRequest request, Runnable completed) {
        if (!current(request)) { completed.run(); return; }
        AtomicBoolean finished = new AtomicBoolean();
        try {
            manager.resolveService(request.service, new NsdManager.ResolveListener() {
                public void onResolveFailed(NsdServiceInfo s, int code) {
                    if (!finished.compareAndSet(false, true)) return;
                    completed.run();
                    retry(request);
                }
                public void onServiceResolved(NsdServiceInfo s) {
                    if (!finished.compareAndSet(false, true)) return;
                    try {
                        if (current(request)) resolver.execute(() -> verify(request, s));
                    } catch (RejectedExecutionException ignored) { /* closed */ }
                    finally { completed.run(); }
                }
            });
        } catch (RuntimeException e) {
            if (!finished.compareAndSet(false, true)) return;
            completed.run();
            retry(request);
        }
    }

    private static long network(NsdServiceInfo service) {
        if (Build.VERSION.SDK_INT >= 33 && service.getNetwork() != null)
            return service.getNetwork().getNetworkHandle();
        return 0;
    }

    private static String key(NsdServiceInfo service) {
        // The same instance name can be visible on two networks during handover.
        return network(service) + ":" + service.getServiceName();
    }

    static boolean matches(String found, long source, String resolved, long target) {
        // Legacy NSD does not always supply a network. Reject known conflicts.
        return found != null && !found.isEmpty() && found.equalsIgnoreCase(resolved)
                && (source == 0 || target == 0 || source == target);
    }

    static boolean local(Iterable<InetAddress> hosts) throws SocketException {
        SocketException failure = null;
        for (InetAddress host : hosts) {
            if (host == null || host.isAnyLocalAddress() || host.isMulticastAddress()) continue;
            try {
                if (host.isLoopbackAddress() || NetworkInterface.getByInetAddress(host) != null) return true;
            } catch (SocketException e) { failure = e; }
        }
        if (failure != null) throw failure;
        return false;
    }

    private void verify(ResolveRequest request, NsdServiceInfo resolved) {
        if (!current(request)) return;
        final int port;
        try {
            if (!matches(request.service.getServiceName(), network(request.service),
                    resolved.getServiceName(), network(resolved))) {
                retry(request);
                return;
            }
            if (!local(Build.VERSION.SDK_INT >= 34 ? resolved.getHostAddresses()
                    : Collections.singletonList(resolved.getHost()))) return;
            port = resolved.getPort();
        } catch (Exception e) { retry(request); return; }
        synchronized (this) {
            if (closed) return;
            WirelessSightings.Resolution action = sightings.resolution(request.sighting,
                    request.service.getPort(), port, request.attempt);
            if (action == WirelessSightings.Resolution.IGNORE) return;
            if (action == WirelessSightings.Resolution.RETRY) {
                retry(request);
                return;
            }
        }
        if (!responds(port)) {
            final int previous;
            synchronized (this) { previous = sightings.previous(request.sighting, port); }
            if (previous != 0) {
                boolean stillVerified = previous != port && responds(previous);
                synchronized (this) {
                    if (!closed && sightings.failed(request.sighting, previous, stillVerified))
                        callback.onPort(0, "ADB discovery unavailable");
                }
            }
            retry(request);
            return;
        }
        synchronized (this) {
            if (!closed && sightings.verified(request.sighting, port))
                callback.onPort(port, "Wireless Debugging: " + port);
        }
    }

    private static boolean responds(int port) {
        // Only loopback, never one socket per advertised address.
        try { AdbTlsProbe.verify(port); return true; }
        catch (Exception ignored) { return false; }
    }

    /** The service does a second handshake immediately before binding. */
    public synchronized void listenerProbe(int port, boolean ok) {
        if (!closed) sightings.listenerProbe(port, ok);
    }

    public AdbDiscovery(Context c, Listener callback) {
        this(c, callback, () -> { });
    }

    /** A failed subscription with a live port needs a new discovery, not a port revocation. */
    public AdbDiscovery(Context c, Listener callback, Runnable onSubscriptionFailed) {
        this.onSubscriptionFailed = onSubscriptionFailed;
        manager = c.getSystemService(NsdManager.class); this.callback = callback;
        WifiManager wifi = c.getApplicationContext().getSystemService(WifiManager.class);
        boolean needsLock = Build.VERSION.SDK_INT < 33 || SdkExtensions.getExtensionVersion(Build.VERSION_CODES.TIRAMISU) < 7;
        multicastLock = needsLock && wifi != null ? wifi.createMulticastLock("adb-discovery") : null;
        if (multicastLock != null) multicastLock.setReferenceCounted(false);
    }
    public void start() { start(0); }

    /** Start a fresh subscription after a network change. The caller keeps the
     * already published endpoint until STLS fails or a replacement is verified. */
    public synchronized void start(int previouslyVerifiedPort) {
        if (closed || started) return;
        started = true;
        if (previouslyVerifiedPort == 0) {
            subscribe();
            return;
        }
        resolver.execute(() -> {
            if (closed) return;
            boolean healthy = previouslyVerifiedPort >= 1024 && previouslyVerifiedPort <= 65535
                    && responds(previouslyVerifiedPort);
            synchronized (AdbDiscovery.this) {
                if (closed) return;
                if (!sightings.retain(previouslyVerifiedPort, healthy)) {
                    reportedFailure = true;
                    callback.onPort(0, "ADB discovery unavailable");
                }
                if (!closed) subscribe();
            }
        });
    }

    private void subscribe() {
        try {
            if (multicastLock != null) multicastLock.acquire();
            manager.discoverServices("_adb-tls-connect._tcp.", NsdManager.PROTOCOL_DNS_SD, discovery);
        } catch (RuntimeException e) { discoveryFailed("ADB discovery unavailable"); }
    }

    private synchronized void discoveryFailed(String message) {
        if (closed) return;
        Runnable notify = sightings.subscriptionFailure(onSubscriptionFailed, () -> {
            if (!reportedFailure) callback.onPort(0, message);
        });
        close();
        notify.run();
    }
    private synchronized void releaseMulticast() { if (multicastLock != null && multicastLock.isHeld()) multicastLock.release(); }
    public synchronized void close() {
        closed = true;
        sightings.clear();
        resolveQueue.close();
        /* Cleanup must never fail the service: discovery may already be stopped,
         * unregistered or unavailable on this device. */
        try { manager.stopServiceDiscovery(discovery); }
        catch (RuntimeException ignored) { }
        finally { releaseMulticast(); resolver.shutdownNow(); }
    }
}
