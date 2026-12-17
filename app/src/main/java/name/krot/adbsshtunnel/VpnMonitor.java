package name.krot.adbsshtunnel;

import android.content.Context;
import android.net.ConnectivityManager;
import android.net.LinkAddress;
import android.net.LinkProperties;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.NetworkRequest;
import android.os.Handler;

import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.net.SocketException;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/** One registration per service generation. Retain no route tables or profile data. */
public final class VpnMonitor extends ConnectivityManager.NetworkCallback implements AutoCloseable {
    private static final class Link {
        boolean vpn, unblocked, hasProperties;
        String device;
        final Set<String> ips = new HashSet<>();
    }

    private final ConnectivityManager manager;
    private final Map<Network, Link> links = new HashMap<>();
    private final Runnable changed;
    private final VpnPolicy policy;
    private boolean closed;

    public VpnMonitor(Context context, VpnPolicy policy, Runnable changed) {
        this.manager = context.getSystemService(ConnectivityManager.class);
        this.policy = policy;
        this.changed = changed;
    }

    public void start(Handler main) {
        NetworkRequest request = new NetworkRequest.Builder()
                .removeCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)
                .addTransportType(NetworkCapabilities.TRANSPORT_VPN).build();
        try {
            manager.registerNetworkCallback(request, this, main);
        } catch (RuntimeException denied) {
            closed = true;
            unavailable(VpnPolicy.State.UNSUPPORTED);
        }
    }

    @Override public void onAvailable(Network network) {
        if (closed) return;
        if (links.putIfAbsent(network, new Link()) == null) refresh();
    }

    @Override public void onLost(Network network) {
        if (links.remove(network) != null) refresh();
    }

    @Override public void onCapabilitiesChanged(Network network, NetworkCapabilities caps) {
        Link link = links.get(network);
        if (link == null) return;
        link.vpn = caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)
                && !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)
                && caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_SUSPENDED);
        refresh();
    }

    @Override public void onBlockedStatusChanged(Network network, boolean blocked) {
        Link link = links.get(network);
        if (link == null) return;
        link.unblocked = !blocked;
        refresh();
    }

    @Override public void onLinkPropertiesChanged(Network network, LinkProperties properties) {
        Link link = links.get(network);
        if (link == null) return;
        link.device = properties.getInterfaceName();
        link.ips.clear();
        for (LinkAddress item : properties.getLinkAddresses()) {
            InetAddress address = item.getAddress();
            if (address instanceof Inet4Address && VpnPolicy.usable(address.getHostAddress()))
                link.ips.add(address.getHostAddress());
        }
        link.hasProperties = true;
        refresh();
    }

    /** Physical callbacks recheck address conflicts without granting physical access. */
    public void refresh() {
        if (closed) return;
        if (links.isEmpty()) { unavailable(VpnPolicy.State.WAITING); return; }
        if (links.size() != 1) { unavailable(VpnPolicy.State.CONFLICT); return; }
        Link link = links.values().iterator().next();
        if (!link.vpn || !link.unblocked || !link.hasProperties || link.device == null) {
            unavailable(VpnPolicy.State.BLOCKED);
            return;
        }
        if (link.ips.isEmpty()) { unavailable(VpnPolicy.State.NO_IPV4); return; }
        if (link.ips.size() == 1) {
            String ip = link.ips.iterator().next();
            try {
                int index = uniqueInterface(link.device, ip);
                if (index > 0) {
                    update(link, link.device, index, ip, VpnPolicy.State.CONFIRM);
                    return;
                }
            } catch (SocketException | RuntimeException unavailable) {
                // Incomplete enumeration cannot establish a unique binding.
            }
        }
        unavailable(VpnPolicy.State.CONFLICT);
    }

    private static int uniqueInterface(String name, String ip) throws SocketException {
        int index = 0;
        for (NetworkInterface nic : Collections.list(NetworkInterface.getNetworkInterfaces())) {
            for (InetAddress address : Collections.list(nic.getInetAddresses())) {
                if (!ip.equals(address.getHostAddress())) continue;
                if (index != 0 || !name.equals(nic.getName()) || !nic.isUp() || nic.isLoopback()) return 0;
                index = nic.getIndex();
            }
        }
        return index;
    }

    private void unavailable(VpnPolicy.State reason) { update(null, null, 0, null, reason); }

    private void update(Link link, String name, int index, String ip, VpnPolicy.State reason) {
        long before = policy.epoch();
        policy.observe(link, name, index, ip, reason);
        if (before != policy.epoch()) changed.run();
    }

    @Override public void close() {
        if (closed) return;
        closed = true;
        links.clear();
        try { manager.unregisterNetworkCallback(this); } catch (RuntimeException ignored) { }
    }
}
