package name.krot.adbsshtunnel;

import android.content.Context;
import android.net.*;
import android.os.Handler;
import android.os.Looper;
import java.io.*;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.Socket;
import java.net.UnknownHostException;
import java.security.GeneralSecurityException;
import java.util.*;
import java.util.function.IntConsumer;
import javax.net.ssl.SSLHandshakeException;

/** Owned by the foreground service. Only the transport worker performs socket I/O. */
public final class GuestSession implements AutoCloseable {
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ConnectivityManager manager;
    private final HandoffTransport transport;
    private final NetworkMonitor.Entry wifi;
    private final IntConsumer status, finished;
    private NetworkMonitor.Entry mobile;
    private List<NetworkMonitor.Entry> entries = Collections.emptyList();
    private Network requested;
    private boolean registered, closed, connected, listening;

    public GuestSession(Context context, HandoffTransport transport, NetworkMonitor.Entry wifi,
                        IntConsumer status, IntConsumer finished) {
        manager = context.getSystemService(ConnectivityManager.class);
        this.transport = transport;
        this.wifi = wifi;
        this.status = status;
        this.finished = finished;
    }

    static boolean usable(NetworkMonitor.Entry entry) {
        if (entry.handle == 0 || entry.addresses.isEmpty() || entry.identity == null
                || entry.identity.isEmpty()) return false;
        if (entry.kind == NetworkSettings.Kind.WIFI)
            return entry.decision.reason == NetworkPolicy.Reason.NOT_LISTED;
        return entry.kind == NetworkSettings.Kind.MOBILE &&
                (entry.decision.allowed || entry.decision.reason == NetworkPolicy.Reason.NOT_LISTED);
    }

    public static NetworkMonitor.Entry guest(List<NetworkMonitor.Entry> networks) {
        NetworkMonitor.Entry result = null;
        for (NetworkMonitor.Entry entry : networks) {
            if (entry.kind != NetworkSettings.Kind.WIFI) continue;
            if (result != null || !usable(entry)) return null;
            result = entry;
        }
        return result;
    }

    static boolean present(NetworkMonitor.Entry original, List<NetworkMonitor.Entry> networks) {
        for (NetworkMonitor.Entry entry : networks) {
            if (usable(entry) && original.decision.reason == entry.decision.reason &&
                    NetworkMonitor.sameListenerNetworks(Collections.singletonList(original),
                            Collections.singletonList(entry))) return true;
        }
        return false;
    }

    private final Runnable deadline = () -> finish(mobile == null
            ? R.string.guest_cell_unavailable : R.string.guest_timeout);

    private final ConnectivityManager.NetworkCallback callback = new ConnectivityManager.NetworkCallback() {
        @Override public void onAvailable(Network network) {
            if (closed || connected) return;
            if (mobile != null && !network.equals(requested)) {
                finish(R.string.guest_changed);
                return;
            }
            requested = network;
            advance();
        }
        @Override public void onLost(Network network) {
            if (!connected && network.equals(requested)) finish(R.string.guest_changed);
        }
        @Override public void onUnavailable() {
            registered = false; // Android already released this request.
            if (!connected) finish(R.string.guest_cell_unavailable);
        }
    };

    public void start() {
        status.accept(R.string.guest_request);
        main.postDelayed(deadline, 25000);
        try {
            manager.requestNetwork(new NetworkRequest.Builder()
                    .addTransportType(NetworkCapabilities.TRANSPORT_CELLULAR)
                    .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                    .addCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)
                    .build(), callback, main, 20000);
            registered = true;
        } catch (RuntimeException e) { finish(R.string.guest_cell_unavailable); }
    }

    public boolean update(List<NetworkMonitor.Entry> networks, boolean localReady) {
        entries = networks;
        listening = localReady;
        if (!present(wifi, networks) || (!connected && mobile != null && !present(mobile, networks)))
            return false;
        advance();
        return true;
    }

    private void advance() {
        if (closed || !listening || mobile != null || requested == null) return;
        for (NetworkMonitor.Entry entry : entries) {
            if (entry.kind != NetworkSettings.Kind.MOBILE || entry.handle != requested.getNetworkHandle())
                continue;
            if (!usable(entry)) {
                if (entry.decision.reason == NetworkPolicy.Reason.DENIED ||
                        entry.decision.reason == NetworkPolicy.Reason.DISABLED)
                    finish(R.string.guest_denied);
                return;
            }
            mobile = entry;
            main.removeCallbacks(deadline);
            main.postDelayed(deadline, 45000);
            status.accept(R.string.guest_mobile);
            Network cell = requested;
            new Thread(() -> run(cell), "guest-ssh").start();
            return;
        }
    }

    private static HandoffTransport.Path path(Network network) {
        return new HandoffTransport.Path() {
            @Override public Socket create() throws IOException {
                return network.getSocketFactory().createSocket();
            }
            @Override public InetAddress resolve(String host) throws IOException {
                for (InetAddress address : network.getAllByName(host)) {
                    if (address instanceof Inet4Address && !address.isAnyLocalAddress() &&
                            !address.isLoopbackAddress() && !address.isMulticastAddress())
                        return address;
                }
                throw new UnknownHostException();
            }
        };
    }

    private void run(Network cell) {
        try {
            transport.run(path(cell), path(Network.fromNetworkHandle(wifi.handle)), BuildConfig.SSH_PORT,
                    () -> main.post(() -> { if (!closed) status.accept(R.string.guest_switch); }),
                    () -> main.post(() -> {
                        if (closed) return;
                        connected = true;
                        main.removeCallbacks(deadline);
                        releaseMobile();
                        status.accept(R.string.guest_active);
                    }));
            main.post(() -> finish(R.string.guest_ended));
        } catch (SSLHandshakeException | GeneralSecurityException e) {
            main.post(() -> finish(R.string.guest_certificate));
        } catch (IOException | RuntimeException e) {
            main.post(() -> finish(connected ? R.string.guest_ended : R.string.guest_failed));
        }
    }

    private void finish(int reason) {
        if (!closed) finished.accept(reason);
    }

    private void releaseMobile() {
        if (registered) {
            registered = false;
            try { manager.unregisterNetworkCallback(callback); } catch (IllegalArgumentException ignored) { }
        }
    }

    @Override public void close() {
        if (closed) return;
        closed = true;
        main.removeCallbacksAndMessages(null);
        releaseMobile();
        new Thread(transport::close, "guest-close").start();
    }
}
