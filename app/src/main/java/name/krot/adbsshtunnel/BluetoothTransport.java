package name.krot.adbsshtunnel;

import java.util.*;

/** Finds local Bluetooth PAN interfaces without touching Android state. */
public final class BluetoothTransport {
    /** One enumerated kernel interface; Android supplies up state and IPv4 strings. */
    public static final class RawIface {
        public final String name;
        public final boolean up;
        public final List<String> addresses;
        public RawIface(String name, boolean up, List<String> addresses) {
            this.name = name;
            this.up = up;
            this.addresses = addresses == null ? List.of() : addresses;
        }
    }

    /** A usable PAN interface; addresses are sorted and unique. */
    public static final class Pan {
        public final String name;
        public final List<String> addresses;
        Pan(String name, List<String> addresses) { this.name = name; this.addresses = addresses; }
    }

    private BluetoothTransport() { }

    /** Linux Bluetooth PAN names look like bnep0 (NAP) or bt-pan (Android tethering). */
    public static boolean isPanInterface(String name) {
        return name != null && name.matches("(bnep[0-9]{1,2}|bt-pan[0-9]{0,2})");
    }

    /** Deterministic usable PAN list; down interfaces and interfaces without IPv4 are ignored. */
    public static List<Pan> discover(Collection<RawIface> interfaces) {
        if (interfaces == null || interfaces.isEmpty()) return List.of();
        List<Pan> pans = new ArrayList<>();
        for (RawIface raw : interfaces) {
            if (raw == null || !raw.up || !isPanInterface(raw.name)) continue;
            Set<String> unique = new TreeSet<>();
            for (String address : raw.addresses) {
                if (address == null) continue;
                String trimmed = address.trim();
                if (!trimmed.isEmpty()) unique.add(trimmed);
            }
            if (unique.isEmpty()) continue;
            pans.add(new Pan(raw.name, List.copyOf(unique)));
        }
        pans.sort(Comparator.comparing(pan -> pan.name));
        return List.copyOf(pans);
    }
}
