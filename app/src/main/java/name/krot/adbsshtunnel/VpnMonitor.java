package name.krot.adbsshtunnel;

import android.content.Context;
import android.net.ConnectivityManager;
import android.net.LinkAddress;
import android.net.LinkProperties;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.NetworkRequest;
import android.os.Handler;

import java.net.InetAddress;
import java.net.NetworkInterface;
import java.net.SocketException;
import java.util.Collections;
import java.util.HashSet;
import java.util.Set;

/** One registration per service generation. Retain no route tables or profile data. */
public final class VpnMonitor extends ConnectivityManager.NetworkCallback implements AutoCloseable {
    private final ConnectivityManager manager;
    private final VpnLinks<Network> links;
    private boolean registered;

    public VpnMonitor(Context context, VpnPolicy policy, Runnable changed) {
        manager = context.getSystemService(ConnectivityManager.class);
        links = new VpnLinks<>(policy, VpnMonitor::uniqueInterface, changed);
    }

    public void start(Handler main) {
        NetworkRequest request = new NetworkRequest.Builder()
                .removeCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)
                .addTransportType(NetworkCapabilities.TRANSPORT_VPN).build();
        try {
            manager.registerNetworkCallback(request, this, main);
            registered = true;
        } catch (RuntimeException denied) {
            links.unsupported();
        }
    }

    @Override public void onAvailable(Network network) { links.available(network); }
    @Override public void onLost(Network network) { links.lost(network); }

    @Override public void onCapabilitiesChanged(Network network, NetworkCapabilities caps) {
        links.capabilities(network, caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)
                && !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)
                && caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_SUSPENDED));
    }

    @Override public void onBlockedStatusChanged(Network network, boolean blocked) {
        links.blocked(network, blocked);
    }

    @Override public void onLinkPropertiesChanged(Network network, LinkProperties properties) {
        Set<String> ips = new HashSet<>();
        for (LinkAddress item : properties.getLinkAddresses()) {
            InetAddress address = item.getAddress();
            if (VpnPolicy.usable(address.getHostAddress())) ips.add(address.getHostAddress());
        }
        links.properties(network, properties.getInterfaceName(),
            new HashSet<>(VpnPolicy.preferredVpnAddresses(ips)));
    }

    public void refresh() { links.refresh(); }

    private static int uniqueInterface(String name, String ip) throws SocketException {
        InetAddress expected;
        try {
            expected = InetAddress.getByName(ip);
        } catch (java.net.UnknownHostException invalid) {
            return 0;
        }
        int index = 0;
        for (NetworkInterface nic : Collections.list(NetworkInterface.getNetworkInterfaces())) {
            for (InetAddress address : Collections.list(nic.getInetAddresses())) {
                if (!expected.equals(address)) continue;
                if (index != 0 || !name.equals(nic.getName()) || !nic.isUp() || nic.isLoopback()) return 0;
                index = nic.getIndex();
            }
        }
        return index;
    }

    @Override public void close() {
        links.close();
        if (!registered) return;
        registered = false;
        try { manager.unregisterNetworkCallback(this); } catch (RuntimeException ignored) { }
    }
}
