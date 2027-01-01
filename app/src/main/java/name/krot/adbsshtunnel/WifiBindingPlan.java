package name.krot.adbsshtunnel;

import java.io.IOException;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.SortedSet;
import java.util.StringJoiner;

/** Numeric Android network handles follow the same ordered physical -p arguments. */
public final class WifiBindingPlan {
    private WifiBindingPlan() { }

    public static String encode(List<NetworkMonitor.Entry> entries, SortedSet<String> addresses)
            throws IOException {
        Map<String, Long> byAddress = new HashMap<>();
        for (NetworkMonitor.Entry entry : entries) {
            if (!entry.decision.allowed) throw new IOException("Disallowed SSH binding");
            boolean wifi = entry.kind == NetworkSettings.Kind.WIFI;
            if (wifi && entry.handle == 0) throw new IOException("Missing Wi-Fi binding");
            long handle = wifi ? entry.handle : 0L;
            for (String ip : entry.addresses) {
                Long other = byAddress.put(ip, handle);
                if (other != null && other.longValue() != handle)
                    throw new IOException("Ambiguous Wi-Fi binding");
            }
        }
        if (addresses.isEmpty() || !addresses.equals(byAddress.keySet()))
            throw new IOException("Changed SSH address set");
        StringJoiner csv = new StringJoiner(",");
        for (String ip : addresses) csv.add(Long.toUnsignedString(byAddress.get(ip)));
        return csv.toString();
    }
}
