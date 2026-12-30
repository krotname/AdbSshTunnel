package name.krot.adbsshtunnel;

import java.net.Inet6Address;
import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/** Serialized on the service thread. Approval never leaves this instance. */
public final class VpnPolicy {
    public static final boolean DEFAULT_ONLY = false;
    public enum State { WAITING, BLOCKED, CONFLICT, NO_ADDRESS, CONFIRM, APPROVED, UNSUPPORTED }
    /** This is the entire public payload, in both modes. */
    static Map<String,Object> status(String version, boolean statusOnly) {
        return Map.of("appVersion", version, "mode", "vpn_only",
                "vpn", "connected", "ssh", "ready", "adb", statusOnly ? "unavailable" : "ready",
                "reason", statusOnly ? "ADB_UNAVAILABLE" : "OK", "checkedAt", java.time.Instant.now().toString());
    }

    /** An ADB withdrawal can leave the same status-only SSH process running. */
    public static final class Retries {
        private long revision;
        private int attempts, candidate;
        public int candidate() { return candidate; }
        public void rejected(int port) { candidate = port; }

        public long revision() { return revision; }
        public boolean current(long ticket) { return ticket == revision; }
        public void cancel() { revision++; attempts = candidate = 0; }
        public long nextDelay() { return attempts < 3 ? 1000L << attempts++ : 0; }
    }

    private Object network;
    private String device, ip;
    private int index;
    private State state = State.WAITING;
    private long epoch;

    public static boolean usable(String ip) {
        if (ip == null) return false;
        if (ip.indexOf(':') >= 0) {
            // A scoped, mapped or hostname-like value is never an approved VPN address.
            if (ip.indexOf('%') >= 0 || ip.indexOf('.') >= 0 || !ip.matches("[0-9a-fA-F:]+")) return false;
            try {
                InetAddress parsed = InetAddress.getByName(ip);
                return parsed instanceof Inet6Address && !parsed.isAnyLocalAddress()
                    && !parsed.isLoopbackAddress() && !parsed.isMulticastAddress()
                    && !parsed.isLinkLocalAddress() && !parsed.isSiteLocalAddress();
            } catch (UnknownHostException invalid) {
                return false;
            }
        }
        String[] octets = ip.split("[.]", -1);
        if (octets.length != 4) return false;
        for (String octet : octets) {
            if (!octet.matches("0|[1-9][0-9]{0,2}") || Integer.parseInt(octet) > 255) return false;
        }
        int first = Integer.parseInt(octets[0]);
        return first > 0 && first != 127 && first < 224 && !ip.startsWith("169.254.");
    }

    /** Keep the historical IPv4 choice on dual-stack VPN; use IPv6 when no usable IPv4 exists. */
    public static List<String> preferredVpnAddresses(Collection<String> addresses) {
        List<String> ipv4 = new ArrayList<>(), ipv6 = new ArrayList<>();
        for (String address : addresses) {
            if (!usable(address)) continue;
            if (address.indexOf(':') >= 0) ipv6.add(address);
            else ipv4.add(address);
        }
        Collections.sort(ipv4);
        Collections.sort(ipv6);
        return List.copyOf(ipv4.isEmpty() ? ipv6 : ipv4);
    }

    public void observe(Object id, String name, int ifindex, String address, State reason) {
        if (reason == State.CONFIRM && (id == null || name == null || name.isEmpty()
                || ifindex <= 0 || !usable(address))) reason = State.CONFLICT;
        if (reason == State.APPROVED) throw new IllegalArgumentException("Use confirm()");
        if (Objects.equals(network, id) && Objects.equals(device, name)
                && index == ifindex && Objects.equals(ip, address)
                && (state == reason || (state == State.APPROVED && reason == State.CONFIRM))) return;
        network = id;
        device = name;
        index = ifindex;
        ip = address;
        state = reason;
        epoch++;
    }

    public void clear() { observe(null, null, 0, null, State.WAITING); }
    public long epoch() { return epoch; }
    public State state() { return state; }
    public String device() { return device; }
    public String ip() { return ip; }
    public int index() { return index; }

    public boolean confirm(long displayedEpoch) {
        if (state != State.CONFIRM || epoch != displayedEpoch) return false;
        state = State.APPROVED;
        epoch++;
        return true;
    }

    public List<String> addresses() {
        return state == State.APPROVED ? List.of(ip) : List.of();
    }

    /** -1 means closed, 0 means status only, a positive value is a verified port. */
    public int plan(boolean enabled, boolean keys, int verified) {
        if (!enabled || !keys || addresses().isEmpty()) return -1;
        return verified >= 1024 && verified <= 65535 ? verified : 0;
    }
}
