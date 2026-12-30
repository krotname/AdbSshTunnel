package name.krot.adbsshtunnel;

import android.content.Context;
import android.net.*;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import javax.net.ssl.HttpsURLConnection;

/** User-requested external address lookup; never declares inbound reachability. */
public final class NetworkDiagnostics {
    private NetworkDiagnostics() { }

    private static final class External {
        final InetAddress address;
        final String text;
        External(InetAddress address, String text) { this.address = address; this.text = text; }
        boolean ipv4() { return address instanceof Inet4Address; }
    }

    public static String inspect(Context context) throws IOException {
        ConnectivityManager manager = context.getSystemService(ConnectivityManager.class);
        Network network = manager.getActiveNetwork();
        if (network == null) throw new IOException("No active network");
        NetworkCapabilities capabilities = manager.getNetworkCapabilities(network);
        LinkProperties links = manager.getLinkProperties(network);
        List<Inet4Address> local4 = new ArrayList<>();
        List<Inet6Address> local6 = new ArrayList<>();
        if (links != null) for (LinkAddress link : links.getLinkAddresses()) {
            InetAddress address = link.getAddress();
            if (address instanceof Inet4Address) local4.add((Inet4Address) address);
            else if (address instanceof Inet6Address && NetworkAddresses.usableLinkAddress(address))
                local6.add((Inet6Address) address);
        }
        External external = null;
        IOException failure = null;
        if (!local4.isEmpty()) {
            try { external = lookup(network, "https://api.ipify.org", false); }
            catch (IOException error) { failure = error; }
        }
        if (external == null && !local6.isEmpty()) {
            try { external = lookup(network, "https://api6.ipify.org", true); }
            catch (IOException error) { failure = error; }
        }
        if (external == null) {
            if (failure != null) throw failure;
            throw new IOException("No usable IPv4 or IPv6 address");
        }
        if (!network.equals(manager.getActiveNetwork())) throw new IOException("Network changed; refresh again");
        StringBuilder result = new StringBuilder("External IP: ").append(external.text)
            .append("\nActive interface IP: ");
        boolean any = false;
        for (Inet4Address address : local4) { result.append(address.getHostAddress()).append(' '); any = true; }
        for (Inet6Address address : local6) { result.append(address.getHostAddress()).append(' '); any = true; }
        if (!any) result.append("none");
        result.append('\n');
        if (capabilities != null && capabilities.hasTransport(NetworkCapabilities.TRANSPORT_VPN))
            result.append("VPN is active. The external address may identify its exit; incoming access to this phone requires a separate route.");
        else if (external.ipv4() && local4.stream().anyMatch(NetworkDiagnostics::carrierNat))
            result.append("The interface uses carrier NAT space (100.64.0.0/10). Direct incoming access needs a public IPv4 from the operator or another tunnel.");
        else if (local4.contains(external.address) || local6.contains(external.address))
            result.append("External and interface addresses match. Operator filtering or a firewall may still block incoming SSH.");
        else if (capabilities != null && capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI))
            result.append("The external address differs from Wi-Fi. Incoming WAN access may require router port forwarding; this app does not change the router.");
        else result.append("External and interface addresses differ. NAT is present; a public address alone does not provide an incoming mapping.");
        return result.append("\nIncoming SSH reachability must be tested from another network.").toString();
    }

    private static External lookup(Network network, String endpoint, boolean ipv6) throws IOException {
        HttpsURLConnection connection = (HttpsURLConnection) network.openConnection(new URL(endpoint));
        connection.setConnectTimeout(4000); connection.setReadTimeout(4000);
        connection.setInstanceFollowRedirects(false);
        String external;
        try {
            if (connection.getResponseCode() != 200)
                throw new IOException("Public IP service returned HTTP " + connection.getResponseCode());
            try (InputStream stream = connection.getInputStream(); ByteArrayOutputStream buffer = new ByteArrayOutputStream()) {
                for (int b; buffer.size() < 128 && (b = stream.read()) != -1;) buffer.write(b);
                external = new String(buffer.toByteArray(), StandardCharsets.US_ASCII).trim();
            }
        } finally { connection.disconnect(); }
        if (ipv6) {
            if (!external.matches("[0-9a-fA-F:]{2,39}")) throw new IOException("Invalid public IPv6 response");
        } else if (!external.matches("[0-9]{1,3}(\\.[0-9]{1,3}){3}")) {
            throw new IOException("Invalid public IPv4 response");
        }
        InetAddress publicAddress = InetAddress.getByName(external);
        if (ipv6 ? !isPublicIpv6(publicAddress) : !isPublicIpv4(publicAddress))
            throw new IOException("Public IP service returned a non-public address");
        return new External(publicAddress, external);
    }

    static boolean isPublicIpv4(InetAddress address) {
        if (!(address instanceof Inet4Address)) return false;
        byte[] bytes = address.getAddress();
        int first = bytes[0] & 255, second = bytes[1] & 255;
        int third = bytes[2] & 255, fourth = bytes[3] & 255;
        // IANA IPv4 Special-Purpose Address Registry: retain globally reachable exceptions.
        if (first == 192 && second == 0 && third == 0) return fourth == 9 || fourth == 10;
        if (first == 192 && ((second == 0 && third == 2) || (second == 88 && third == 99))) return false;
        if (first == 198 && (second == 18 || second == 19 || (second == 51 && third == 100))) return false;
        if (first == 203 && second == 0 && third == 113) return false;
        return first != 0 && first < 224 && !address.isLoopbackAddress()
            && !address.isSiteLocalAddress() && !address.isLinkLocalAddress()
            && !carrierNat(address);
    }

    static boolean isPublicIpv6(InetAddress address) {
        if (!(address instanceof Inet6Address)) return false;
        if (address.isAnyLocalAddress() || address.isLoopbackAddress() || address.isMulticastAddress()
                || address.isLinkLocalAddress() || address.isSiteLocalAddress()) return false;
        byte[] bytes = address.getAddress();
        if ((bytes[0] & 0xfe) == 0xfc) return false; // unique-local fc00::/7
        if ((bytes[0] & 0xff) == 0x20 && (bytes[1] & 0xff) == 0x01
                && (bytes[2] & 0xff) == 0x0d && (bytes[3] & 0xff) == 0xb8) return false; // documentation
        return true;
    }

    private static boolean carrierNat(InetAddress address) {
        byte[] bytes = address.getAddress();
        return bytes.length == 4 && (bytes[0] & 255) == 100 && (bytes[1] & 255) >= 64 && (bytes[1] & 255) <= 127;
    }
}
