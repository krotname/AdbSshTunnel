package name.krot.adbsshtunnel;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.*;
import org.junit.Test;
import static org.junit.Assert.*;

public final class RootHelperTest {
    @Test public void rootGuardResumesOnlyAfterProtectionIsReady() throws Exception {
        int[] checks = {0};
        java.util.List<Long> waits = new java.util.ArrayList<>();
        RootGuardCheck.verify(() -> {
            if (++checks[0] == 1) throw new RootGuardCheck.ControllerFailure(7, "busy");
            if (checks[0] < 5) throw new RootGuardCheck.ControllerFailure(5, "pending");
        }, waits::add);
        assertEquals(5, checks[0]);
        assertEquals(java.util.Arrays.asList(1000L, 2000L, 4000L, 8000L), waits);
        RootGuardCheck.verify(() -> { }, delay -> fail("healthy guard must not poll"));
    }

    @Test public void rootGuardStopsAfterOneWatcherCycle() {
        java.util.List<Long> waits = new java.util.ArrayList<>();
        IOException pending = new RootGuardCheck.ControllerFailure(5, "pending");
        assertSame(pending, assertThrows(IOException.class, () ->
            RootGuardCheck.verify(() -> { throw pending; }, waits::add)));
        assertEquals(java.util.Arrays.asList(1000L, 2000L, 4000L, 8000L, 16000L), waits);
    }

    @Test public void rootGuardDoesNotRepeatDenialOrIgnoreCancellation() {
        for (int rc : new int[]{1, 2, 3, 4, 6, 8, 127}) {
            IOException denied = new RootGuardCheck.ControllerFailure(rc, "denied");
            assertSame(denied, assertThrows(IOException.class, () ->
                RootGuardCheck.verify(() -> { throw denied; }, delay -> fail("unexpected retry"))));
        }
        int[] checks = {0};
        assertThrows(InterruptedException.class, () -> RootGuardCheck.verify(() -> {
            checks[0]++;
            throw new RootGuardCheck.ControllerFailure(5, "pending");
        }, delay -> { throw new InterruptedException(); }));
        assertEquals(1, checks[0]);
    }

    @Test public void controllerMatchesSupportedDeviceArchitecture() throws Exception {
        assertEquals("armeabi-v7a", RootHelper.controllerAbi(new String[]{"armeabi-v7a", "armeabi"}));
        assertEquals("arm64-v8a", RootHelper.controllerAbi(new String[]{"arm64-v8a", "armeabi-v7a"}));
        assertEquals("x86_64", RootHelper.controllerAbi(new String[]{"x86_64", "x86"}));
        assertThrows(IOException.class, () -> RootHelper.controllerAbi(new String[]{"x86"}));
    }

    @Test public void cancelledGuardLeavesConfigurationRunning() throws Exception {
        WaitingProcess guard = new WaitingProcess("checked");
        WaitingProcess configuration = new WaitingProcess("configured");
        ExecutorService workers = Executors.newFixedThreadPool(2);
        try {
            Future<String> check = workers.submit(() -> RootHelper.awaitResult(guard));
            Future<String> configure = workers.submit(() -> RootHelper.awaitResult(configuration));
            assertTrue(guard.waiting.await(2, TimeUnit.SECONDS));
            assertTrue(configuration.waiting.await(2, TimeUnit.SECONDS));
            check.cancel(true);
            assertTrue(guard.destroyed.await(2, TimeUnit.SECONDS));
            assertFalse(configure.isDone());
            assertEquals(1, configuration.destroyed.getCount());
            configuration.finished.countDown();
            assertEquals("configured", configure.get(2, TimeUnit.SECONDS));
            assertEquals(0, configuration.destroyed.getCount());
        } finally {
            workers.shutdownNow();
            assertTrue(workers.awaitTermination(2, TimeUnit.SECONDS));
        }
    }

    private static final class WaitingProcess extends Process {
        final CountDownLatch waiting = new CountDownLatch(1);
        final CountDownLatch finished = new CountDownLatch(1);
        final CountDownLatch destroyed = new CountDownLatch(1);
        private final byte[] output;
        WaitingProcess(String output) { this.output = output.getBytes(StandardCharsets.UTF_8); }
        @Override public OutputStream getOutputStream() { return new ByteArrayOutputStream(); }
        @Override public InputStream getInputStream() { return new ByteArrayInputStream(output); }
        @Override public InputStream getErrorStream() { return new ByteArrayInputStream(new byte[0]); }
        @Override public int waitFor() throws InterruptedException {
            waiting.countDown(); finished.await(); return 0;
        }
        @Override public boolean waitFor(long timeout, TimeUnit unit) throws InterruptedException {
            waiting.countDown(); return finished.await(timeout, unit);
        }
        @Override public int exitValue() {
            if (finished.getCount() != 0) throw new IllegalThreadStateException();
            return 0;
        }
        @Override public void destroy() { destroyed.countDown(); finished.countDown(); }
        @Override public Process destroyForcibly() { destroy(); return this; }
    }
}
