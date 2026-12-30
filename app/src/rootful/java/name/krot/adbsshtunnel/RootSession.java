package name.krot.adbsshtunnel;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.nio.charset.StandardCharsets;
import java.util.Objects;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.TimeUnit;

/** One long-lived root helper; only fixed commands cross the private pipe. */
final class RootSession implements AutoCloseable {
    private static final String EOF = new String("<eof>");
    private static final int ERROR_LIMIT = 512;
    private final Process process;
    private final BufferedWriter input;
    private final BlockingQueue<String> replies = new ArrayBlockingQueue<>(16);
    private final StringBuilder error = new StringBuilder();
    private volatile boolean closed;

    RootSession(Process process) {
        this.process = Objects.requireNonNull(process);
        input = new BufferedWriter(new OutputStreamWriter(process.getOutputStream(), StandardCharsets.UTF_8));
        Thread reader = new Thread(this::readReplies, "root-helper-output");
        reader.setDaemon(true);
        reader.start();
        Thread errors = new Thread(this::drainErrors, "root-helper-error");
        errors.setDaemon(true);
        errors.start();
    }

    private void readReplies() {
        try (BufferedReader source = new BufferedReader(new InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8))) {
            String line;
            while ((line = source.readLine()) != null) replies.put(line);
        } catch (IOException ignored) {
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        } finally {
            try { replies.put(EOF); } catch (InterruptedException interrupted) { Thread.currentThread().interrupt(); }
        }
    }

    private void drainErrors() {
        try (BufferedReader source = new BufferedReader(new InputStreamReader(process.getErrorStream(), StandardCharsets.UTF_8))) {
            String line;
            while ((line = source.readLine()) != null) {
                synchronized (error) {
                    if (error.length() >= ERROR_LIMIT) continue;
                    if (error.length() > 0) error.append(' ');
                    error.append(line, 0, Math.min(line.length(), ERROR_LIMIT - error.length()));
                }
            }
        } catch (IOException ignored) { }
    }

    synchronized String request(String command, long timeoutMs) throws IOException, InterruptedException {
        if (closed) throw new IOException("Root helper is closed");
        if (!process.isAlive()) throw new IOException("Root helper exited" + detail());
        try {
            input.write(command);
            input.newLine();
            input.flush();
        } catch (IOException failure) {
            throw new IOException("Root helper write failed" + detail(), failure);
        }
        boolean interrupted = false;
        try {
            long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMs);
            String reply;
            for (;;) {
                long remaining = deadline - System.nanoTime();
                if (remaining <= 0) throw new IOException("Root helper timed out" + detail());
                try {
                    reply = replies.poll(remaining, TimeUnit.NANOSECONDS);
                    break;
                } catch (InterruptedException ignored) {
                    // A closing monitor interrupts only its own worker. Drain the fixed
                    // command's reply so the shared root session stays synchronized.
                    interrupted = true;
                }
            }
            if (reply == null) throw new IOException("Root helper timed out" + detail());
            if (reply == EOF) throw new IOException("Root helper closed its output" + detail());
            return reply;
        } finally {
            if (interrupted) Thread.currentThread().interrupt();
        }
    }

    private String detail() {
        synchronized (error) {
            return error.length() == 0 ? "" : ": " + error;
        }
    }

    @Override public void close() {
        if (closed) return;
        closed = true;
        try { input.close(); } catch (IOException ignored) { }
        process.destroyForcibly();
        try { process.getInputStream().close(); } catch (IOException ignored) { }
        try { process.getErrorStream().close(); } catch (IOException ignored) { }
    }
}
