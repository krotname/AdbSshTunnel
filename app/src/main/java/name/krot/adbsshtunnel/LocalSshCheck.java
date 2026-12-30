package name.krot.adbsshtunnel;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;

/** Listener readiness only, never an authentication or remote reachability claim. */
public final class LocalSshCheck {
    private LocalSshCheck() { }
    private static final byte[] PREFIX = "SSH-2.0-dropbear".getBytes(StandardCharsets.US_ASCII);

    public static boolean ready(int port) {
        try (Socket socket = new Socket()) {
            socket.connect(new InetSocketAddress("127.0.0.1", port), 300);
            socket.setSoTimeout(300);
            byte[] bytes = new byte[PREFIX.length];
            new java.io.DataInputStream(socket.getInputStream()).readFully(bytes);
            return java.util.Arrays.equals(bytes, PREFIX);
        } catch (IOException | SecurityException unavailable) {
            return false;
        }
    }
}
