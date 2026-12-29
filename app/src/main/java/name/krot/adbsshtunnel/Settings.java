package name.krot.adbsshtunnel;

import android.content.*;
import android.util.AtomicFile;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.SecureRandom;
import java.util.List;

public final class Settings {
    private Settings() { }
    public static android.content.SharedPreferences prefs(Context c) { return c.getSharedPreferences("tunnel", Context.MODE_PRIVATE); }
    public static boolean vpnOnly(Context c) { return prefs(c).getBoolean("vpn_only", VpnPolicy.DEFAULT_ONLY); }
    public static boolean enabled(Context c) { return prefs(c).getBoolean("enabled", false); }
    public static String keys(Context c) { return prefs(c).getString("keys", ""); }
    public static int port(Context c) { return prefs(c).getInt("adb_port", 0); }
    /** The control API bearer token; created on first use and never shown outside the app. */
    public static synchronized String apiToken(Context c) {
        String token = prefs(c).getString("api_token", "");
        if (!token.isEmpty()) return token;
        token = ApiToken.create(new SecureRandom());
        prefs(c).edit().putString("api_token", token).commit();
        return token;
    }
    // In-memory only: dialogs and pending unlock callbacks cannot outlive this process.
    private static volatile long tunnelRevision;
    static long tunnelRevision() { return tunnelRevision; }
    public static synchronized void setEnabled(Context c, boolean enabled) {
        if (!prefs(c).edit().putBoolean("enabled", enabled).commit()) throw new IllegalStateException("Cannot save SSH state");
        tunnelRevision++;
    }
    public static void saveKeys(Context c, String text) throws IOException {
        List<String> parsed = KeyPolicy.parse(text);
        if (!prefs(c).edit().putString("keys", String.join("\n", parsed)).commit()) throw new IOException("Cannot save keys");
    }
    public static File config(Context c) throws IOException {
        File dir = new File(c.getFilesDir(), ".dropbear");
        if (!dir.isDirectory() && !dir.mkdir()) throw new IOException("Cannot create SSH configuration");
        return dir;
    }
    public static void writePolicy(Context c, int port) throws IOException {
        AtomicFile file = new AtomicFile(new File(config(c), "authorized_keys"));
        FileOutputStream output = file.startWrite();
        try {
            output.write(KeyPolicy.restricted(KeyPolicy.parse(keys(c)), port).getBytes(StandardCharsets.UTF_8));
            file.finishWrite(output);
        } catch (Exception e) { file.failWrite(output); throw new IOException("Cannot save SSH policy", e); }
    }
}
