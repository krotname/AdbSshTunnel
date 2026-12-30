package name.krot.adbsshtunnel;

import java.net.Inet4Address;
import java.net.Inet6Address;
import java.net.InetAddress;

/** Format and classify physical unicast addresses without changing tunnel policy. */
public final class NetworkAddresses {
    private NetworkAddresses() { }

    /** A usable physical address: IPv4 as before, plus non-link-local IPv6. */
    public static boolean usableLinkAddress(InetAddress address) {
        if (address == null || address.isAnyLocalAddress() || address.isLoopbackAddress()
                || address.isMulticastAddress()) return false;
        if (address instanceof Inet4Address) return true;
        return address instanceof Inet6Address && !address.isLinkLocalAddress()
                && !address.isSiteLocalAddress();
    }

    public static boolean isIpv6(String address) {
        return address != null && address.indexOf(':') >= 0;
    }

    /** Dropbear accepts a bracketed IPv6 literal followed by the port. */
    public static String listenSpec(String address, int port) {
        if (address == null || address.isEmpty()) throw new IllegalArgumentException("Address is required");
        return isIpv6(address) ? "[" + address + "]:" + port : address + ":" + port;
    }

    /** OpenSSH destination form used in shared instructions. */
    public static String sshHost(String address) {
        if (address == null || address.isEmpty()) throw new IllegalArgumentException("Address is required");
        return isIpv6(address) ? "[" + address + "]" : address;
    }
}
