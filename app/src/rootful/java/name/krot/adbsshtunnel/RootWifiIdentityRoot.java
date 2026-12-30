package name.krot.adbsshtunnel;

import android.annotation.SuppressLint;
import android.content.Context;
import android.net.ConnectivityManager;
import android.net.LinkAddress;
import android.net.LinkProperties;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.wifi.SupplicantState;
import android.net.wifi.WifiInfo;
import android.net.wifi.WifiManager;
import android.os.Looper;
import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.io.PrintWriter;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.nio.charset.StandardCharsets;
import java.util.Objects;

/** Fixed read-only root entry point; no SSID or network input is accepted from a shell. */
public final class RootWifiIdentityRoot {
    private RootWifiIdentityRoot() { }
    public static void main(String[] args) throws Exception {
        boolean stream = args.length == 1 && "--stream".equals(args[0]);
        if ((!stream && args.length != 0) || android.os.Process.myUid() != 0)
            throw new SecurityException("Root required");
        if (stream) {
            stream();
            return;
        }
        Thread deadline = new Thread(() -> {
            try { Thread.sleep(2500); System.exit(2); } catch (InterruptedException ignored) { }
        }, "wifi-read-deadline");
        deadline.setDaemon(true); deadline.start();
        try {
            Context context = systemContext();
            String reply = read(context);
            System.out.println(reply == null ? "WIFI1\tNONE" : reply);
            System.exit(0);
        } catch (Throwable error) { System.err.println("Wi-Fi root read failed"); System.exit(1); }
    }
    private static Context systemContext() throws Exception {
        Looper.prepareMainLooper();
        Class<?> activity = Class.forName("android.app.ActivityThread");
        Object thread = activity.getMethod("systemMain").invoke(null);
        return (Context) activity.getMethod("getSystemContext").invoke(thread);
    }
    private static void stream() throws Exception {
        Context context = systemContext();
        BufferedReader input = new BufferedReader(new InputStreamReader(System.in, StandardCharsets.UTF_8));
        PrintWriter output = new PrintWriter(new OutputStreamWriter(System.out, StandardCharsets.UTF_8), true);
        String command;
        while ((command = input.readLine()) != null) {
            String reply = null;
            if ("WIFI".equals(command)) {
                try { reply = read(context); } catch (Exception ignored) { }
                output.println(reply == null ? "WIFI1\tNONE" : reply);
            } else {
                output.println("ERROR");
            }
            output.flush();
        }
        System.exit(0);
    }
    @SuppressLint("MissingPermission")
    @SuppressWarnings("deprecation")
    private static String read(Context context) throws Exception {
        WifiManager wifi = context.getSystemService(WifiManager.class);
        ConnectivityManager connectivity = context.getSystemService(ConnectivityManager.class);
        if (wifi == null || connectivity == null || !wifi.isWifiEnabled()) return null;
        WifiInfo before = wifi.getConnectionInfo();
        if (!connected(before)) return null;
        String quoted = before.getSSID();
        if (quoted == null || quoted.length() < 3 || !quoted.startsWith("\"") || !quoted.endsWith("\"")) return null;
        String ssid = quoted.substring(1, quoted.length() - 1);
        int ip = before.getIpAddress();
        String address = InetAddress.getByAddress(new byte[]{(byte)ip,(byte)(ip >>> 8),(byte)(ip >>> 16),(byte)(ip >>> 24)}).getHostAddress();
        Network selected = null;
        LinkProperties selectedLinks = null;
        for (Network network : connectivity.getAllNetworks()) {
            NetworkCapabilities caps = connectivity.getNetworkCapabilities(network);
            // A split VPN can have enough routes to overflow Binder in getLinkProperties.
            // Only the physical Wi-Fi is relevant to this identity check.
            if (!physicalWifi(caps)) continue;
            LinkProperties links = connectivity.getLinkProperties(network);
            if (links == null || !hasAddress(links, address)) continue;
            if (selected != null) return null;
            selected = network; selectedLinks = links;
        }
        WifiInfo after = wifi.getConnectionInfo();
        if (selected == null || !sameConnection(before, after)) return null;
        if (!physicalWifi(connectivity.getNetworkCapabilities(selected))) return null;
        LinkProperties current = connectivity.getLinkProperties(selected);
        if (current == null || !Objects.equals(selectedLinks.getInterfaceName(), current.getInterfaceName())
            || !hasAddress(current, address)) return null;
        return RootWifiSnapshot.encode(selected.getNetworkHandle(), current.getInterfaceName(), address, ssid);
    }
    private static boolean physicalWifi(NetworkCapabilities caps) {
        return caps != null && caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
            && !caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)
            && caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)
            && caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET);
    }
    private static boolean hasAddress(LinkProperties links, String address) {
        for (LinkAddress link : links.getLinkAddresses())
            if (link.getAddress() instanceof Inet4Address && address.equals(link.getAddress().getHostAddress())) return true;
        return false;
    }
    private static boolean connected(WifiInfo info) {
        return info != null && info.getSupplicantState() == SupplicantState.COMPLETED;
    }
    @SuppressWarnings("deprecation")
    private static boolean sameConnection(WifiInfo before, WifiInfo after) {
        return connected(after) && before.getNetworkId() == after.getNetworkId()
            && before.getIpAddress() == after.getIpAddress() && Objects.equals(before.getSSID(), after.getSSID())
            && Objects.equals(before.getBSSID(), after.getBSSID());
    }
}
