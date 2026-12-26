package name.krot.adbsshtunnel;

import java.io.BufferedReader;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.io.PipedInputStream;
import java.io.PipedOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.Test;
import static org.junit.Assert.*;

public final class RootSessionTest {
    @Test public void reusesOneProcessForSequentialFixedCommands() throws Exception {
        FakeProcess process = new FakeProcess(true);
        try (RootSession session = new RootSession(process)) {
            assertEquals("WIFI1\tNONE", session.request("WIFI", 2_000));
            assertEquals("OFF_OR_HEALTHY", session.request("PAN bt-pan", 2_000));
            assertEquals("OFF_OR_HEALTHY", session.request("PAN bt-pan bnep0", 2_000));
            assertEquals(3, process.requests.get());
            assertEquals(1, process.destroyed.getCount());
        }
        assertEquals(0, process.destroyed.getCount());
    }

    @Test public void timeoutFailsTheRequestAndCloseDestroysTheProcess() throws Exception {
        FakeProcess process = new FakeProcess(false);
        RootSession session = new RootSession(process);
        try {
            IOException error = assertThrows(IOException.class, () -> session.request("WIFI", 100));
            assertTrue(error.getMessage().contains("timed out"));
            assertEquals(1, process.requests.get());
            assertEquals(1, process.destroyed.getCount());
        } finally {
            session.close();
        }
        assertEquals(0, process.destroyed.getCount());
    }

    @Test public void closedOutputFailsWithoutWaitingForTheTimeout() throws Exception {
        FakeProcess process = new FakeProcess(true);
        RootSession session = new RootSession(process);
        try {
            process.destroyForcibly();
            long started = System.nanoTime();
            assertThrows(IOException.class, () -> session.request("WIFI", 2_000));
            assertTrue(TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started) < 1_500);
        } finally {
            session.close();
        }
    }

    private static final class FakeProcess extends Process {
        final AtomicInteger requests = new AtomicInteger();
        final CountDownLatch destroyed = new CountDownLatch(1);
        private final PipedOutputStream clientWriter = new PipedOutputStream();
        private final PipedInputStream childReader = new PipedInputStream(clientWriter);
        private final PipedOutputStream childWriter = new PipedOutputStream();
        private final PipedInputStream clientReader = new PipedInputStream(childWriter);

        FakeProcess(boolean answer) throws IOException {
            Thread responder = new Thread(() -> {
                try (BufferedReader input = new BufferedReader(new InputStreamReader(childReader, StandardCharsets.UTF_8))) {
                    String line;
                    while ((line = input.readLine()) != null) {
                        requests.incrementAndGet();
                        if (!answer) continue;
                        String reply = "WIFI".equals(line) ? "WIFI1\tNONE" : "OFF_OR_HEALTHY";
                        childWriter.write((reply + "\n").getBytes(StandardCharsets.UTF_8));
                        childWriter.flush();
                    }
                } catch (IOException ignored) { }
            }, "fake-root-helper");
            responder.setDaemon(true);
            responder.start();
        }

        @Override public OutputStream getOutputStream() { return clientWriter; }
        @Override public InputStream getInputStream() { return clientReader; }
        @Override public InputStream getErrorStream() { return new ByteArrayInputStream(new byte[0]); }
        @Override public int waitFor() throws InterruptedException { destroyed.await(); return 0; }
        @Override public boolean waitFor(long timeout, TimeUnit unit) throws InterruptedException { return destroyed.await(timeout, unit); }
        @Override public int exitValue() {
            if (destroyed.getCount() != 0) throw new IllegalThreadStateException();
            return 0;
        }
        @Override public boolean isAlive() { return destroyed.getCount() != 0; }
        @Override public void destroy() {
            closePipes();
            destroyed.countDown();
        }
        @Override public Process destroyForcibly() { destroy(); return this; }
        private void closePipes() {
            try { clientWriter.close(); } catch (IOException ignored) { }
            try { childReader.close(); } catch (IOException ignored) { }
            try { childWriter.close(); } catch (IOException ignored) { }
            try { clientReader.close(); } catch (IOException ignored) { }
        }
    }
}
