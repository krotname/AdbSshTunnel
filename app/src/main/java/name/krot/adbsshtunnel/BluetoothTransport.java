package name.krot.adbsshtunnel;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.List;

/** Finds local Bluetooth PAN interfaces without touching Android state. */
public final class BluetoothTransport {
    public static final class RawIface {
        public final String name;
        public final boolean up;
        public final List<String> addresses;
        public RawIface(String name, boolean up, List<String> addresses) {
            this.name = name; this.up = up; this.addresses = addresses == null ? List.of() : addresses;
        }
    }
    public static final class Pan {
        public final String name;
        public final List<String> addresses;
        Pan(String name, List<String> addresses) { this.name = name; this.addresses = addresses; }
    }
    private BluetoothTransport() { }
    public static boolean isPanInterface(String name) { throw new UnsupportedOperationException("not implemented"); }
    public static List<Pan> discover(Collection<RawIface> interfaces) { throw new UnsupportedOperationException("not implemented"); }
}
