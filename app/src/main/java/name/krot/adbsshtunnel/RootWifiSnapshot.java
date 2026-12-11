package name.krot.adbsshtunnel;

import java.nio.ByteBuffer;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.List;

/** An untrusted root reply is useful only for the exact, still-live physical network. */
final class RootWifiSnapshot {
    static final long MAX_AGE_MS = 7000;
    final long handle, readAt;
    final String iface, address, ssid;

    private RootWifiSnapshot(long handle, String iface, String address, String ssid, long readAt) {
        this.handle = handle; this.iface = iface; this.address = address; this.ssid = ssid; this.readAt = readAt;
    }
    static RootWifiSnapshot parse(String reply, long readAt) {
        if (reply == null || reply.length() > 1024) return null;
        String[] fields = reply.split("\t", -1);
        if (fields.length != 5 || !fields[0].equals("WIFI1") || !fields[1].matches("[1-9][0-9]{0,18}")
            || !fields[2].matches("[a-zA-Z0-9_.-]{1,64}") || !ipv4(fields[3])) return null;
        try {
            long handle = Long.parseLong(fields[1]);
            byte[] bytes = Base64.getDecoder().decode(fields[4]);
            if (bytes.length == 0 || bytes.length > 32) return null;
            String ssid = StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(bytes)).toString();
            if (ssid.indexOf('\0') >= 0 || ssid.equals("<unknown ssid>")) return null;
            return new RootWifiSnapshot(handle, fields[2], fields[3], ssid, readAt);
        } catch (IllegalArgumentException | java.nio.charset.CharacterCodingException error) { return null; }
    }
    static String encode(long handle, String iface, String address, String ssid) {
        String reply = "WIFI1\t" + handle + "\t" + iface + "\t" + address + "\t"
            + Base64.getEncoder().encodeToString(ssid.getBytes(StandardCharsets.UTF_8));
        if (parse(reply, 0) == null) throw new IllegalArgumentException("Invalid Wi-Fi snapshot");
        return reply;
    }
    String identity(long currentHandle, String currentIface, List<String> addresses, long now) {
        long age = now - readAt;
        return age >= 0 && age <= MAX_AGE_MS && handle == currentHandle && iface.equals(currentIface)
            && addresses.contains(address) ? ssid : null;
    }
    private static boolean ipv4(String value) {
        String[] parts = value.split("\\.", -1);
        if (parts.length != 4) return false;
        for (String part : parts) {
            if (!part.matches("0|[1-9][0-9]{0,2}") || Integer.parseInt(part) > 255) return false;
        }
        int first = Integer.parseInt(parts[0]);
        return first != 0 && first != 127 && first < 224;
    }
}
