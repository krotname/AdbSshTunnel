package name.krot.adbsshtunnel;

import static org.junit.Assert.*;
import java.util.concurrent.*;
import org.junit.Test;

public class IdleWorkerTest {
    @Test public void idleProbeThreadExitsAndNextProbeWorks() throws Exception {
        ThreadPoolExecutor service = IdleWorker.serial("probe-idle-test", 40L);
        try {
            Thread before = service.submit(Thread::currentThread).get(5, TimeUnit.SECONDS);
            before.join(5000);
            assertFalse(before.isAlive());
            assertFalse(service.isShutdown());
            assertNotSame(before, service.submit(Thread::currentThread).get(5, TimeUnit.SECONDS));
        } finally { service.shutdownNow(); }
    }

    @Test public void runningProbeIsNotInterruptedOrOvertaken() throws Exception {
        ThreadPoolExecutor service = IdleWorker.serial("probe-order-test", 40L);
        CountDownLatch started = new CountDownLatch(1), release = new CountDownLatch(1);
        try {
            Future<Boolean> active = service.submit(() -> {
                started.countDown();
                return release.await(10, TimeUnit.SECONDS);
            });
            assertTrue(started.await(5, TimeUnit.SECONDS));
            Future<Integer> following = service.submit(() -> 42);
            try {
                following.get(150, TimeUnit.MILLISECONDS);
                fail("Second command ran concurrently");
            } catch (TimeoutException expected) { /* still queued */ }
            release.countDown();
            assertTrue(active.get(5, TimeUnit.SECONDS));
            assertEquals(42, following.get(5, TimeUnit.SECONDS).intValue());
        } finally { release.countDown(); service.shutdownNow(); }
    }
}
