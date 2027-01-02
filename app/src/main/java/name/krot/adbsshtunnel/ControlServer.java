package name.krot.adbsshtunnel;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/** Loopback HTTP server; reachable only through the restricted SSH forwarding target. */
public final class ControlServer implements AutoCloseable {
    private static final int MAX_HEADER = 8192;
    static final int MAX_QUEUED = 8;
    private final long idleMillis;

    private final AtomicBoolean closed = new AtomicBoolean();
    private ServerSocket socket;
    private ThreadPoolExecutor workers;
    private final java.util.Set<Socket> clients = java.util.concurrent.ConcurrentHashMap.newKeySet();

    public ControlServer() { this(30_000); }

    ControlServer(long idleMillis) {
        if (idleMillis <= 0) throw new IllegalArgumentException("Invalid worker timeout");
        this.idleMillis = idleMillis;
    }

    public synchronized void start(int port, String token, ControlApi.Backend backend) throws IOException {
        if (closed.get()) throw new IOException("Control API is closed");
        if (socket != null) throw new IOException("Control API is already running");
        ServerSocket server = new ServerSocket();
        server.setReuseAddress(true);
        try {
            server.bind(new InetSocketAddress(InetAddress.getByName("127.0.0.1"), port), 8);
        } catch (IOException failure) {
            server.close();
            throw failure;
        }
        ThreadPoolExecutor pool = new ThreadPoolExecutor(2, 2, idleMillis, TimeUnit.MILLISECONDS,
            new ArrayBlockingQueue<>(MAX_QUEUED), runnable -> {
                Thread thread = new Thread(runnable, "control-api");
                thread.setDaemon(true);
                return thread;
            });
        pool.allowCoreThreadTimeOut(true);
        socket = server;
        workers = pool;
        Thread accept = new Thread(() -> accept(server, token, backend), "control-api-accept");
        accept.setDaemon(true);
        accept.start();
    }

    private void accept(ServerSocket server, String token, ControlApi.Backend backend) {
        while (!closed.get()) {
            try {
                Socket client = server.accept();
                synchronized (this) {
                    if (closed.get()) { client.close(); return; }
                    clients.add(client);
                    try {
                        workers.execute(() -> {
                            try { handle(client, token, backend); }
                            finally { clients.remove(client); }
                        });
                    } catch (RejectedExecutionException full) {
                        // Never wait for space or run a slow request on the accept thread.
                        clients.remove(client);
                        client.close();
                    }
                }
            } catch (IOException error) {
                if (closed.get()) return;
            }
        }
    }

    private void handle(Socket client, String token, ControlApi.Backend backend) {
        try (Socket socket = client) {
            socket.setSoTimeout(10000);
            InputStream input = socket.getInputStream();
            String head = readHead(input);
            if (head == null) { write(client, rawError(400, "bad_request", "Malformed HTTP request")); return; }
            String[] lines = head.split("\\r?\\n");
            String[] request = lines.length == 0 ? new String[0] : lines[0].split(" ");
            if (request.length < 2) { write(client, rawError(400, "bad_request", "Malformed request line")); return; }
            String method = request[0];
            String target = request[1];
            Map<String,String> headers = new HashMap<>();
            for (int i = 1; i < lines.length; i++) {
                int colon = lines[i].indexOf(':');
                if (colon <= 0) continue;
                headers.put(lines[i].substring(0, colon).trim(), lines[i].substring(colon + 1).trim());
            }
            int length = 0;
            String declared = headers.get("Content-Length");
            if (declared != null) {
                try { length = Integer.parseInt(declared.trim()); }
                catch (NumberFormatException error) { length = -1; }
                if (length < 0) { write(client, rawError(400, "bad_request", "Invalid Content-Length")); return; }
            }
            int toRead = Math.min(length, ControlApi.MAX_BODY + 1);
            byte[] body = new byte[toRead];
            int offset = 0;
            while (offset < toRead) {
                int read = input.read(body, offset, toRead - offset);
                if (read < 0) {
                    write(client, rawError(400, "bad_request", "Incomplete request body"));
                    return;
                }
                offset += read;
            }
            if (closed.get()) return;
            ControlApi.Response response = ControlApi.handle(method, target, headers, body, backend, token);
            write(client, response);
        } catch (IOException ignored) {
            /* A client that disconnects before the response needs no reply. */
        }
    }

    /** Reads request line and headers up to the empty line; null for a malformed request. */
    static String readHead(InputStream input) throws IOException {
        byte[] data = new byte[512];
        for (int i = 0; i < MAX_HEADER; i++) {
            if (i == data.length) data = java.util.Arrays.copyOf(data, MAX_HEADER);
            // Do not read past the terminator: the body is read separately on the same stream.
            if (input.read(data, i, 1) != 1) return null;
            if (i >= 3 && data[i - 3] == '\r' && data[i - 2] == '\n'
                    && data[i - 1] == '\r' && data[i] == '\n')
                return new String(data, 0, i + 1, StandardCharsets.US_ASCII);
        }
        return null;
    }

    private static void write(Socket client, ControlApi.Response response) throws IOException {
        byte[] body = response.body.getBytes(StandardCharsets.UTF_8);
        String reason = response.status == 200 ? "OK" : response.status == 201 ? "Created"
            : response.status == 400 ? "Bad Request" : response.status == 401 ? "Unauthorized"
            : response.status == 403 ? "Forbidden" : response.status == 404 ? "Not Found" : response.status == 405 ? "Method Not Allowed"
            : response.status == 409 ? "Conflict" : response.status == 413 ? "Payload Too Large"
            : response.status == 500 ? "Internal Server Error" : "Error";
        String head = "HTTP/1.1 " + response.status + " " + reason + "\r\n"
            + "Content-Type: application/json; charset=utf-8\r\n"
            + "Content-Length: " + body.length + "\r\n"
            + "Connection: close\r\n\r\n";
        OutputStream output = client.getOutputStream();
        output.write(head.getBytes(StandardCharsets.US_ASCII));
        output.write(body);
        output.flush();
    }

    private static ControlApi.Response rawError(int status, String code, String message) {
        return new ControlApi.Response(status, "{\"ok\":false,\"error\":\"" + code
            + "\",\"message\":\"" + message + "\"}");
    }

    @Override public synchronized void close() {
        if (!closed.compareAndSet(false, true)) return;
        if (socket != null) {
            try { socket.close(); } catch (IOException ignored) { }
            socket = null;
        }
        for (Socket client : clients) {
            try { client.close(); } catch (IOException ignored) { }
        }
        clients.clear();
        if (workers != null) {
            workers.shutdownNow();
            workers = null;
        }
    }

    synchronized int localPort() { return socket.getLocalPort(); }
    int clientCount() { return clients.size(); }

    /** Exposed for diagnostics and tests. */
    public synchronized boolean running() { return socket != null && !closed.get(); }

}
