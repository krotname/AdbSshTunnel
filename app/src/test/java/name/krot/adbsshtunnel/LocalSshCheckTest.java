package name.krot.adbsshtunnel;

import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.*;
import org.junit.Test;
import static org.junit.Assert.*;

public class LocalSshCheckTest {
    private boolean probe(String banner) throws Exception {
        try (ServerSocket server = new ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))) {
            server.setSoTimeout(3000);
            FutureTask<Void> sender = new FutureTask<>(() -> {
                try (Socket peer = server.accept()) {
                    if (banner != null) peer.getOutputStream().write(banner.getBytes(StandardCharsets.US_ASCII));
                    else assertEquals(-1, peer.getInputStream().read());
                }
                return null;
            });
            new Thread(sender, "test-local-ssh").start();
            boolean ok = LocalSshCheck.ready(server.getLocalPort());
            sender.get(4, TimeUnit.SECONDS);
            return ok;
        }
    }

    @Test public void recognizesOnlyExpectedListener() throws Exception {
        assertTrue(probe("SSH-2.0-dropbear_2026\r\n"));
        assertFalse(probe("SSH-2.0-OpenSSH_10\r\n"));
        assertFalse(probe("HTTP/1.1 200 OK\r\n"));
        assertFalse(probe("SSH-2.0-dr"));
    }

    @Test public void silentPeerTimesOutWithoutSendingCredentials() throws Exception {
        assertFalse(probe(null));
    }
}
