package name.krot.adbsshtunnel;
import android.content.*;
import com.hardbacknutter.sshd.SshdService;

public final class BootReceiver extends BroadcastReceiver {
    @Override public void onReceive(Context c, Intent intent) {
        String action = intent == null ? null : intent.getAction();
        if (Intent.ACTION_MY_PACKAGE_REPLACED.equals(action)) {
            // Request synchronously inside the system FGS exemption, never from a worker.
            PackageRestore.Result result = PackageRestore.request(
                () -> Settings.enabled(c), () -> Distribution.get().policyAccepted(c),
                SshdService::isActive, () -> Settings.keys(c),
                () -> c.startForegroundService(new Intent(c, SshdService.class)
                    .setAction(Intent.ACTION_MY_PACKAGE_REPLACED)) != null);
            if (result != PackageRestore.Result.REQUESTED && result != PackageRestore.Result.SKIPPED)
                android.util.Log.w("AdbSshTunnel", "Package restore refused: " + result);
        } else if (Intent.ACTION_BOOT_COMPLETED.equals(action)) {
            Settings.setEnabled(c, false);
        } else return;

        // Keep the existing timer and distribution-specific controller maintenance.
        StandbyTimer.restore(c);
        PendingResult pending = goAsync();
        Distribution.get().onBoot(c, intent, pending::finish);
    }
}
