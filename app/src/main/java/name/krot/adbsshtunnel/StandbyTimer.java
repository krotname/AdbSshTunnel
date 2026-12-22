package name.krot.adbsshtunnel;

import android.app.AlarmManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;

import com.hardbacknutter.sshd.SshdService;

/** All changes and expirations run on the main looper. No activity is retained. */
public final class StandbyTimer extends BroadcastReceiver {
    private static final String KEY = "mobile_standby";
    private static final String UNTIL = "mobile_standby_until";
    private static final String BOOT = "mobile_standby_boot";
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static Runnable pending;

    private static int boot(Context c) {
        return android.provider.Settings.Global.getInt(c.getContentResolver(),
                android.provider.Settings.Global.BOOT_COUNT, -1);
    }

    static long current(Context c) {
        SharedPreferences prefs = Settings.prefs(c);
        long deadline = prefs.getLong(UNTIL, StandbyWindow.MANUAL);
        return StandbyWindow.current(prefs.getBoolean(KEY, false), deadline, prefs.getInt(BOOT, -1),
                deadline > 0 ? boot(c) : -1, SystemClock.elapsedRealtime());
    }

    static void select(Context c, long modeOrDeadline) {
        SharedPreferences.Editor editor = Settings.prefs(c).edit()
                .putBoolean(KEY, modeOrDeadline != StandbyWindow.OFF);
        if (modeOrDeadline > 0) editor.putLong(UNTIL, modeOrDeadline).putInt(BOOT, boot(c));
        else editor.remove(UNTIL).remove(BOOT);
        editor.apply();
        schedule(c.getApplicationContext(), modeOrDeadline);
        SshdService.refreshMobileStandby();
    }

    private static void schedule(Context app, long deadline) {
        if (pending != null) {
            MAIN.removeCallbacks(pending);
            pending = null;
        }
        AlarmManager alarms = app.getSystemService(AlarmManager.class);
        PendingIntent alarm = PendingIntent.getBroadcast(app, 0, new Intent(app, StandbyTimer.class),
                PendingIntent.FLAG_IMMUTABLE);
        if (deadline <= 0) {
            alarms.cancel(alarm);
            return;
        }
        // One idle-compatible alarm for sleep, one prompt callback while awake. Neither holds a lock.
        alarms.setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, deadline, alarm);
        pending = () -> restore(app);
        MAIN.postDelayed(pending, Math.max(0, deadline - SystemClock.elapsedRealtime()));
    }

    public static void restore(Context c) {
        // An old alarm may already be in flight after an edit. Only the current preference matters.
        long deadline = current(c);
        if (deadline > 0) schedule(c.getApplicationContext(), deadline);
        else if (deadline == StandbyWindow.OFF && Settings.prefs(c).getBoolean(KEY, false)) {
            select(c, StandbyWindow.OFF);
            c.sendBroadcast(new Intent("name.krot.adbsshtunnel.STATE").setPackage(c.getPackageName()));
        }
    }

    @Override public void onReceive(Context context, Intent intent) {
        restore(context);
    }
}
