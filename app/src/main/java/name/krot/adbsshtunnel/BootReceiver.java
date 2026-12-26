package name.krot.adbsshtunnel;
import android.content.*;
public final class BootReceiver extends BroadcastReceiver {
    @Override public void onReceive(Context c, Intent intent) {
        StandbyTimer.restore(c);
        String action = intent.getAction();
        if (RootSettings.configured(c)) RootMaintenanceJob.schedule(c);
        if (Intent.ACTION_BOOT_COMPLETED.equals(action) || Intent.ACTION_MY_PACKAGE_REPLACED.equals(action)) {
            // Starting the tunnel is an explicit user action. Never restart its foreground
            // service from a boot or package-replacement broadcast; clear any stale enabled
            // flag so the home screen shows the real stopped state until the user starts it.
            Settings.setEnabled(c, false);
        }
        if (Intent.ACTION_MY_PACKAGE_REPLACED.equals(action) && RootSettings.configured(c)) {
            PendingResult pending = goAsync();
            new Thread(() -> {
                try { RootHelper.configure(c, RootSettings.read(c)); }
                catch (Exception e) {
                    Settings.prefs(c).edit().putString("root_controller_error", e.getMessage()).apply();
                } finally { pending.finish(); }
            }, "controller-update").start();
        }
    }
}
