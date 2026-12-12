package name.krot.adbsshtunnel;

import java.io.*;
import java.net.*;
import java.security.*;
import java.security.cert.CertificateException;
import java.security.cert.X509Certificate;
import java.util.*;
import java.util.concurrent.*;
import java.util.regex.*;
import javax.net.ssl.*;

/** Moves a single SSH stream at the first NEWKEYS boundary, never an ADB socket. */
public final class HandoffTransport implements AutoCloseable {
    private static final Pattern ADDRESS = Pattern.compile(
        "([a-zA-Z0-9.-]{1,253}):([0-9]{1,5})#([0-9a-fA-F]{64})");
    private static final int TIMEOUT_MS = 15000;
    private static final int NEWKEYS = 21;
    private final String host;
    private final int port;
    private final byte[] pin = new byte[32];
    private final List<Socket> sockets = new ArrayList<>();
    private volatile boolean closed;

    public HandoffTransport(String address) {
        Matcher match = ADDRESS.matcher(address.trim());
        if (!match.matches()) throw new IllegalArgumentException();
        host = Objects.requireNonNull(match.group(1));
        port = Integer.parseInt(Objects.requireNonNull(match.group(2)));
        if (port < 1 || port > 65535) throw new IllegalArgumentException();
        String hex = Objects.requireNonNull(match.group(3));
        for (int i = 0; i < pin.length; ++i)
            pin[i] = (byte) Integer.parseInt(hex.substring(i * 2, i * 2 + 2), 16);
    }

    interface Path {
        Socket create() throws IOException;
        InetAddress resolve(String name) throws IOException;
    }

    private synchronized Socket track(Socket socket) throws IOException {
        if (closed) {
            socket.close();
            throw new SocketException("Cancelled");
        }
        sockets.add(socket);
        return socket;
    }

    @Override public void close() {
        List<Socket> active;
        synchronized (this) {
            if (closed) return;
            closed = true;
            active = new ArrayList<>(sockets);
            sockets.clear();
        }
        // Close the underlying sockets first to interrupt blocked reads and writes.
        for (Socket socket : active) {
            try { socket.close(); } catch (IOException ignored) { }
        }
    }

    private SSLSocket connect(Path path) throws IOException, GeneralSecurityException {
        Socket raw = track(path.create());
        raw.connect(new InetSocketAddress(path.resolve(host), port), TIMEOUT_MS);
        raw.setTcpNoDelay(true);
        raw.setSoTimeout(TIMEOUT_MS);
        // A fresh context on each leg. Only the explicitly paired leaf is trusted.
        MessageDigest sha = MessageDigest.getInstance("SHA-256");
        X509TrustManager trust = new X509TrustManager() {
            @Override public X509Certificate[] getAcceptedIssuers() { return new X509Certificate[0]; }
            @Override public void checkClientTrusted(X509Certificate[] chain, String type)
                    throws CertificateException {
                throw new CertificateException("Client certificates are not accepted");
            }
            @Override public void checkServerTrusted(X509Certificate[] chain, String type)
                    throws CertificateException {
                if (chain == null || chain.length == 0 ||
                        !MessageDigest.isEqual(pin, sha.digest(chain[0].getEncoded())))
                    throw new CertificateException("Computer certificate mismatch");
                chain[0].checkValidity();
            }
        };
        SSLContext context = SSLContext.getInstance("TLS");
        context.init(null, new TrustManager[]{trust}, null);
        SSLSocket tls = (SSLSocket) track(context.getSocketFactory().createSocket(raw, host, port, true));
        tls.setEnabledProtocols(new String[]{"TLSv1.3"});
        tls.setSoTimeout(TIMEOUT_MS);
        tls.startHandshake();
        return tls;
    }

    // RFC 4253 sections 4.2, 6 and 7.3. Read exactly one packet at a time:
    // even when the first encrypted packet arrives in the same TCP segment.
    static void exchange(InputStream source, OutputStream target) throws IOException {
        DataInputStream in = new DataInputStream(source);
        DataOutputStream out = new DataOutputStream(target);
        byte[] banner = new byte[255];
        int n = 0;
        while (n < banner.length) {
            banner[n++] = in.readByte();
            if (banner[n - 1] == '\n') break;
        }
        if (banner[n - 1] != '\n' || !new String(banner, 0, n,
                java.nio.charset.StandardCharsets.US_ASCII).startsWith("SSH-2.0-"))
            throw new IOException("Invalid SSH identification");
        out.write(banner, 0, n);
        out.flush();
        int remaining = 512 * 1024;
        boolean init = false;
        for (int i = 0; i < 64; ++i) {
            int size = in.readInt();
            if (size < 12 || size > 65536 || (size + 4) % 8 != 0 || size > remaining)
                throw new IOException("Invalid SSH packet length");
            remaining -= size;
            byte[] packet = new byte[size];
            in.readFully(packet);
            int padding = packet[0] & 255;
            if (padding < 4 || padding > size - 2) throw new IOException("Invalid SSH padding");
            int type = packet[1] & 255;
            if (type == 20) init = true;
            if (type == NEWKEYS && (!init || padding != size - 2))
                throw new IOException("Unexpected NEWKEYS");
            out.writeInt(size);
            out.write(packet);
            out.flush();
            if (type == NEWKEYS) return;
        }
        throw new IOException("SSH exchange limit");
    }

    private static void transfer(Socket from, Socket to, boolean initial) throws IOException {
        InputStream in = from.getInputStream();
        OutputStream out = to.getOutputStream();
        if (initial) {
            exchange(in, out);
            return;
        }
        byte[] buffer = new byte[32768];
        for (int n; (n = in.read(buffer)) != -1;) out.write(buffer, 0, n);
    }

    private void pair(Socket local, Socket link, boolean initial) throws IOException {
        FutureTask<Void> send = new FutureTask<>(() -> {
            try {
                transfer(local, link, initial);
                return null;
            } catch (IOException | RuntimeException e) {
                close();
                throw e;
            } finally {
                if (!initial) close();
            }
        });
        new Thread(send, "handoff-send").start();
        try {
            transfer(link, local, initial);
            if (initial) send.get(TIMEOUT_MS, TimeUnit.MILLISECONDS);
        } catch (ExecutionException | TimeoutException e) {
            throw new IOException(e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new InterruptedIOException();
        }
    }

    void run(Path mobile, Path wifi, int sshPort, Runnable switching, Runnable ready)
            throws IOException, GeneralSecurityException {
        try {
            SSLSocket cell = connect(mobile);
            Socket ssh = track(new Socket());
            ssh.connect(new InetSocketAddress("127.0.0.1", sshPort), 2000);
            ssh.setSoTimeout(TIMEOUT_MS);
            ssh.setTcpNoDelay(true);
            pair(ssh, cell, true);
            byte[] ticket = new byte[32];
            SSLSocket next;
            try {
                new DataInputStream(cell.getInputStream()).readFully(ticket);
                switching.run();
                next = connect(wifi);
                next.getOutputStream().write(ticket);
                if (next.getInputStream().read() != 1) throw new IOException("Handoff rejected");
            } finally {
                Arrays.fill(ticket, (byte) 0);
            }
            cell.close();
            ssh.setSoTimeout(0);
            next.setSoTimeout(0);
            ready.run();
            pair(ssh, next, false);
        } finally {
            close();
        }
    }
}
