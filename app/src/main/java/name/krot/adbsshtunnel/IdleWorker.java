package name.krot.adbsshtunnel;

import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/** Keep ordering, but do not keep a thread alive between infrequent probes. */
public final class IdleWorker {
    private IdleWorker() { }

    public static ThreadPoolExecutor serial(String name) {
        return serial(name, 15_000L);
    }

    static ThreadPoolExecutor serial(String name, long timeoutMillis) {
        ThreadPoolExecutor worker = new ThreadPoolExecutor(1, 1, timeoutMillis, TimeUnit.MILLISECONDS,
                new LinkedBlockingQueue<>(), task -> new Thread(task, name));
        worker.allowCoreThreadTimeOut(true);
        return worker;
    }
}
