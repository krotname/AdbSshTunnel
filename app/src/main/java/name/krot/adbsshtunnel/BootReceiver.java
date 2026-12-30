package name.krot.adbsshtunnel;
import android.content.*;
public final class BootReceiver extends BroadcastReceiver {
    @Override public void onReceive(Context c, Intent intent) {
        StandbyTimer.restore(c);
        String action = intent.getAction();
        PendingResult pending = goAsync();
        Distribution.get().onBoot(c, intent, pending::finish);
        if (Intent.ACTION_BOOT_COMPLETED.equals(action) || Intent.ACTION_MY_PACKAGE_REPLACED.equals(action)) {
            // Starting the tunnel is an explicit user action. Never restart its foreground
            // service from a boot or package-replacement broadcast; clear any stale enabled
            // flag so the home screen shows the real stopped state until the user starts it.
            Settings.setEnabled(c, false);
        }
    }
}
