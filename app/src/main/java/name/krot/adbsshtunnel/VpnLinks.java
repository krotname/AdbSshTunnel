package name.krot.adbsshtunnel;

import java.net.SocketException;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/** Collect callback data for one registration. The Link instance marks each new observation. */
final class VpnLinks<N> {
    interface Resolver {
        int index(String name, String ip) throws SocketException;
    }

    private static final class Link {
        boolean vpn, unblocked, hasProperties;
        String device;
        final Set<String> ips = new HashSet<>();
    }

    private final Map<N, Link> links = new HashMap<>();
    private final VpnPolicy policy;
    private final Resolver resolver;
    private final Runnable changed;
    private boolean closed;

    VpnLinks(VpnPolicy policy, Resolver resolver, Runnable changed) {
        this.policy = policy;
        this.resolver = resolver;
        this.changed = changed;
    }

    void available(N network) {
        if (!closed && links.putIfAbsent(network, new Link()) == null) refresh();
    }

    void lost(N network) {
        if (links.remove(network) != null) refresh();
    }

    void capabilities(N network, boolean vpn) {
        Link link = links.get(network);
        if (link == null) return;
        link.vpn = vpn;
        refresh();
    }

    void blocked(N network, boolean blocked) {
        Link link = links.get(network);
        if (link == null) return;
        link.unblocked = !blocked;
        refresh();
    }

    void properties(N network, String name, Set<String> ips) {
        Link link = links.get(network);
        if (link == null) return;
        link.device = name;
        link.ips.clear();
        for (String address : ips) if (VpnPolicy.usable(address)) link.ips.add(address);
        link.hasProperties = true;
        refresh();
    }

    void close() {
        closed = true;
        links.clear();
        policy.clear();
    }

    void unsupported() {
        close();
        unavailable(VpnPolicy.State.UNSUPPORTED);
    }

    /** Physical callbacks recheck address conflicts without granting physical access. */
    void refresh() {
        if (closed) return;
        if (links.isEmpty()) { unavailable(VpnPolicy.State.WAITING); return; }
        if (links.size() != 1) { unavailable(VpnPolicy.State.CONFLICT); return; }
        Link link = links.values().iterator().next();
        if (!link.vpn || !link.unblocked || !link.hasProperties || link.device == null) {
            unavailable(VpnPolicy.State.BLOCKED);
            return;
        }
        if (link.ips.isEmpty()) { unavailable(VpnPolicy.State.NO_ADDRESS); return; }
        if (link.ips.size() == 1) {
            String ip = link.ips.iterator().next();
            int index;
            try {
                index = resolver.index(link.device, ip);
            } catch (SocketException | RuntimeException unavailable) {
                index = 0;
            }
            if (index > 0) {
                update(link, link.device, index, ip, VpnPolicy.State.CONFIRM);
                return;
            }
        }
        unavailable(VpnPolicy.State.CONFLICT);
    }

    private void unavailable(VpnPolicy.State reason) { update(null, null, 0, null, reason); }

    private void update(Link link, String name, int index, String ip, VpnPolicy.State reason) {
        long before = policy.epoch();
        policy.observe(link, name, index, ip, reason);
        if (before != policy.epoch()) changed.run();
    }
}
