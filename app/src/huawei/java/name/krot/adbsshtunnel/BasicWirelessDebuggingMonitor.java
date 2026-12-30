package name.krot.adbsshtunnel;

import android.content.Context;
import android.database.ContentObserver;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import java.io.PrintWriter;
import java.util.List;
import java.util.function.Consumer;

/** Watches the user-controlled Wireless Debugging switch without changing any system setting. */
final class BasicWirelessDebuggingMonitor implements DistributionApi.WirelessMonitor {
    private static final String ADB_WIFI = "adb_wifi_enabled";
    private final Context context;
    private final Consumer<Boolean> listener;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ContentObserver observer = new ContentObserver(main) {
        @Override public void onChange(boolean selfChange) { evaluate(); }
    };
    private Boolean lastEnabled;
    private boolean closed;

    BasicWirelessDebuggingMonitor(Context context, Consumer<Boolean> listener) {
        this.context = context.getApplicationContext();
        this.listener = listener;
    }

    @Override public void start() {
        context.getContentResolver().registerContentObserver(
            Settings.Global.getUriFor(ADB_WIFI), false, observer);
        evaluate();
    }

    private void evaluate() {
        if (closed) return;
        boolean enabled = Settings.Global.getInt(context.getContentResolver(), ADB_WIFI, 0) == 1;
        if (!Boolean.valueOf(enabled).equals(lastEnabled)) {
            lastEnabled = enabled;
            listener.accept(enabled);
        }
    }

    @Override public void networksChanged(List<NetworkMonitor.Entry> entries) { }

    @Override public void dump(PrintWriter writer) {
        writer.println("adb_mode=wireless enabled="
            + Settings.Global.getInt(context.getContentResolver(), ADB_WIFI, 0));
    }

    @Override public void close() {
        if (closed) return;
        closed = true;
        main.removeCallbacksAndMessages(null);
        context.getContentResolver().unregisterContentObserver(observer);
    }
}
