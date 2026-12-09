package name.krot.adbsshtunnel;

import static org.junit.Assert.*;
import java.io.IOException;
import org.junit.Test;

public final class NetworkSettingsTest {
    @Test public void acceptsValidIdentitiesPerTransport() throws Exception {
        NetworkSettings.validate(NetworkSettings.Kind.WIFI, "Anya");
        NetworkSettings.validate(NetworkSettings.Kind.WIFI, "Home network");
        NetworkSettings.validate(NetworkSettings.Kind.MOBILE, "25099");
        NetworkSettings.validate(NetworkSettings.Kind.MOBILE, "25001");
        for (String name : new String[]{"bnep0", "bnep12", "bt-pan", "bt-pan0"})
            NetworkSettings.validate(NetworkSettings.Kind.BLUETOOTH, name);
    }
    @Test public void rejectsInvalidIdentities() {
        String withNul = "bad" + (char) 0 + "id";
        for (String bad : new String[]{null, "", "<unknown ssid>", withNul}) {
            assertThrows(IOException.class, () -> NetworkSettings.validate(NetworkSettings.Kind.WIFI, bad));
            assertThrows(IOException.class, () -> NetworkSettings.validate(NetworkSettings.Kind.MOBILE, bad));
            assertThrows(IOException.class, () -> NetworkSettings.validate(NetworkSettings.Kind.BLUETOOTH, bad));
        }
        assertThrows(IOException.class, () -> NetworkSettings.validate(NetworkSettings.Kind.MOBILE, "Beeline"));
        assertThrows(IOException.class, () -> NetworkSettings.validate(NetworkSettings.Kind.MOBILE, "2509"));
        for (String bad : new String[]{"wlan0", "bnep", "bnep123", "bt-pan123", "bt-panx"})
            assertThrows(bad, IOException.class, () -> NetworkSettings.validate(NetworkSettings.Kind.BLUETOOTH, bad));
    }
}
