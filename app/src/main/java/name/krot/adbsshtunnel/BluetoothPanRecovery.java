package name.krot.adbsshtunnel;

import android.content.Context;
import android.os.SystemClock;
import java.net.NetworkInterface;
import java.util.*;
import java.util.concurrent.*;

/** Foreground-service-owned, bounded repair of Android's stale PAN IpServer. */
public final class BluetoothPanRecovery implements AutoCloseable {
    private final Context context;
    private final ScheduledExecutorService worker = Executors.newSingleThreadScheduledExecutor();
    private static final Object REPAIR_LOCK = new Object();
    private static final PanRecoveryBudget budget = new PanRecoveryBudget();
    private Set<String> previous = Collections.emptySet();
    private volatile boolean closed;
    private volatile String state = "waiting";
    private final ScheduledFuture<?> task;
    public BluetoothPanRecovery(Context context) {
        this.context = context.getApplicationContext();
        task = worker.scheduleWithFixedDelay(this::tick, 0, 3, TimeUnit.SECONDS);
    }
    private void tick() {
        synchronized (REPAIR_LOCK) { tickLocked(); }
    }
    private void tickLocked() {
        try {
            if (closed || !Settings.enabled(context) || !Settings.prefs(context).getBoolean("root_mode", false)) { state = "inactive"; return; }
            NetworkPolicy policy = NetworkSettings.read(context, NetworkSettings.Kind.BLUETOOTH);
            ArrayList<String> allowed = new ArrayList<>();
            if (policy.decide("bt-pan").allowed) allowed.add("bt-pan");
            for (int i = 0; i < 100; i++) for (String prefix : new String[]{"bt-pan", "bnep"})
                if (policy.decide(prefix + i).allowed) allowed.add(prefix + i);
            if (allowed.isEmpty()) { state = "policy_disabled"; return; }
            Set<String> present = new HashSet<>();
            for (String iface : allowed) if (NetworkInterface.getByName(iface) != null) present.add(iface);
            if (!present.equals(previous)) budget.interfacesChanged();
            previous = present;
            // An existing PAN must not hide another stale PAN. Periodic root probes
            // also cover stale interfaces already missing when this service starts.
            long now = SystemClock.elapsedRealtime();
            if (!budget.mayProbe(now)) return;
            if (closed || Thread.currentThread().isInterrupted()) return;
            String result = RootHelper.repairBluetoothPan(context, allowed);
            state = result;
            budget.completed(SystemClock.elapsedRealtime(), result.startsWith("RESTARTED "));
        } catch (InterruptedException error) {
            Thread.currentThread().interrupt(); state = "cancelled";
        } catch (Exception error) {
            state = "unavailable: " + error.getClass().getSimpleName();
            budget.failed(SystemClock.elapsedRealtime());
            android.util.Log.w("AdbSshTunnel", "Bluetooth PAN recovery unavailable", error);
        }
    }
    public String state() { return state; }
    @Override public void close() {
        closed = true;
        // Do not kill a bounded stop/start request between its two API calls.
        task.cancel(false);
        worker.shutdown();
    }
}
