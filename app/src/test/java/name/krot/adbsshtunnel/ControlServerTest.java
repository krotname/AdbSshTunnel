package name.krot.adbsshtunnel;

import static org.junit.Assert.*;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.lang.reflect.Proxy;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.SocketException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.Test;

public final class ControlServerTest {
    private static final String TOKEN = "0123456789abcdef".repeat(4);
    private static final String AUTH = " HTTP/1.1\r\nAuthorization: Bearer " + TOKEN + "\r\n";
    private static final String GET = "GET /v1/status" + AUTH + "\r\n";
    private final AtomicReference<Thread> worker = new AtomicReference<>();
    private final java.util.concurrent.atomic.AtomicBoolean tunnelCalled = new java.util.concurrent.atomic.AtomicBoolean();

    private final ControlApi.Backend backend = (ControlApi.Backend) Proxy.newProxyInstance(
        ControlApi.Backend.class.getClassLoader(), new Class<?>[]{ControlApi.Backend.class}, (proxy, method, args) -> {
            switch (method.getName()) {
                case "statusOnly": case "recoveryOnly": return false;
                case "status":
                    worker.set(Thread.currentThread());
                    return Map.of();
                case "setTunnel":
                    tunnelCalled.set(true);
                    return Map.of("enabled", args[0]);
                default: throw new AssertionError(method.getName());
            }
        });

    private static ByteArrayInputStream stream(String data) {
        return new ByteArrayInputStream(data.getBytes(StandardCharsets.US_ASCII));
    }

    @Test public void headerLimitIncludesTheTerminatorAndNeverConsumesBody() throws IOException {
        for (int length : new int[]{4, 80, 511, 512, 513, 514, 515, 516, 8191, 8192}) {
            String head = "x".repeat(length - 4) + "\r\n\r\n";
            ByteArrayInputStream input = stream(head + "body");
            assertEquals(head, ControlServer.readHead(input));
            assertEquals(4, input.available());
        }
        ByteArrayInputStream oversized = stream("x".repeat(8189) + "\r\n\r\n");
        assertNull(ControlServer.readHead(oversized));
        assertEquals(1, oversized.available());
        assertNull(ControlServer.readHead(stream("GET / HTTP/1.1\r\n\r")));
        assertNull(ControlServer.readHead(stream("\n\n")));
    }

    private static Socket connect(ControlServer server) throws IOException {
        Socket socket = new Socket();
        socket.connect(new InetSocketAddress("127.0.0.1", server.localPort()), 3000);
        socket.setSoTimeout(3000);
        return socket;
    }

    private static String request(Socket socket, String text) throws IOException {
        socket.getOutputStream().write(text.getBytes(StandardCharsets.US_ASCII));
        String reply = new String(socket.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        assertTrue(reply, reply.startsWith("HTTP/1.1 200 "));
        return reply;
    }

    private static void assertClosed(Socket socket) throws IOException {
        try {
            assertEquals(-1, socket.getInputStream().read());
        } catch (SocketException reset) {
            // The peer may reset instead of sending EOF. A read timeout must still fail.
        }
    }

    @Test public void slowPartialBodyCannotStarveAnotherRequestOrReachBackend() throws IOException {
        try (ControlServer server = new ControlServer()) {
            server.start(0, TOKEN, backend);
            try (Socket slow = connect(server)) {
                String partial = "PUT /v1/tunnel" + AUTH + "Content-Length: 25\r\n\r\n{\"enabled\":true}";
                slow.getOutputStream().write(partial.getBytes(StandardCharsets.US_ASCII));
                try (Socket fast = connect(server)) { request(fast, GET); }
                slow.shutdownOutput();
                String reply = new String(slow.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
                assertTrue(reply, reply.startsWith("HTTP/1.1 400 "));
                assertFalse(tunnelCalled.get());
                try (Socket next = connect(server)) { request(next, GET); }
            }
        }
    }

    @Test public void headerAndBodyMayArriveTogether() throws IOException {
        try (ControlServer server = new ControlServer()) {
            server.start(0, TOKEN, backend);
            try (Socket client = connect(server)) {
                String body = "{\"enabled\":true}";
                String put = "PUT /v1/tunnel" + AUTH + "Content-Length: " + body.length() + "\r\n\r\n";
                assertTrue(request(client, put + body).contains("\"enabled\":true"));
            }
        }
    }

    @Test public void overloadDropsOnlyExcessClientsAndRecovers() throws IOException {
        List<Socket> accepted = new ArrayList<>();
        try (ControlServer server = new ControlServer()) {
            server.start(0, TOKEN, backend);
            // Keep both workers in readHead, then fill the entire waiting queue.
            for (int i = 0; i < 2 + ControlServer.MAX_QUEUED; i++) accepted.add(connect(server));
            for (int i = 0; i < 3; i++) {
                try (Socket excess = connect(server)) { assertClosed(excess); }
                assertEquals(accepted.size(), server.clientCount());
            }
            for (Socket client : accepted) request(client, GET);
            try (Socket next = connect(server)) { request(next, GET); }
        } finally {
            for (Socket client : accepted) client.close();
        }
    }

    @Test public void closeUnblocksActiveAndQueuedClientsAndCannotReopenTheSameGeneration() throws IOException {
        List<Socket> pending = new ArrayList<>();
        try (ControlServer server = new ControlServer()) {
            server.start(0, TOKEN, backend);
            for (int i = 0; i < 2 + ControlServer.MAX_QUEUED; i++) pending.add(connect(server));
            try (Socket excess = connect(server)) { assertClosed(excess); }
            server.close();
            server.close();
            assertFalse(server.running());
            assertEquals(0, server.clientCount());
            for (Socket client : pending) assertClosed(client);
            assertThrows(IOException.class, () -> server.start(0, TOKEN, backend));
        } finally {
            for (Socket client : pending) client.close();
        }
    }

    @Test public void idleWorkerExitsAndNextRequestStartsANewOne() throws Exception {
        try (ControlServer server = new ControlServer(50)) {
            server.start(0, TOKEN, backend);
            try (Socket first = connect(server)) { request(first, GET); }
            Thread idle = worker.get();
            assertNotNull(idle);
            idle.join(3000);
            assertFalse(idle.isAlive());
            assertTrue(server.running());
            try (Socket next = connect(server)) { request(next, GET); }
            assertNotSame(idle, worker.get());
        }
    }
}
