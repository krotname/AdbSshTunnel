package name.krot.adbsshtunnel;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.SystemClock;
import android.text.format.DateUtils;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;

/** Main-thread only. Record one interval per burst, never packets or commands. */
public final class ForwardUsage {
    private static final int RECENT = 8;
    private static long started = -1;
    private static Runnable listener;

    private ForwardUsage() {}

    static void observe(Runnable callback) { listener = callback; }
    static void remove(Runnable callback) { if (listener == callback) listener = null; }
    static boolean active() { return started >= 0; }

    public static void begin() {
        if (active()) return;
        started = SystemClock.elapsedRealtime();
        if (listener != null) listener.run();
    }

    private static SharedPreferences prefs(Context context) {
        return context.getSharedPreferences("forward-usage", Context.MODE_PRIVATE);
    }

    private static long midnight(long now) {
        ZoneId zone = ZoneId.systemDefault();
        return Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
                .atStartOfDay(zone).toInstant().toEpochMilli();
    }

    private static long previous(SharedPreferences data, long day) {
        return data.getLong("day", 0) == day ? data.getLong("total", 0) : 0;
    }

    public static void end(Context context, long deadline) {
        if (!active()) return;
        long elapsed = SystemClock.elapsedRealtime();
        long now = System.currentTimeMillis();
        long day = midnight(now);
        long end = now - Math.max(0, elapsed - deadline);
        long start = Math.max(day, now - (elapsed - started));
        started = -1;
        SharedPreferences data = prefs(context);
        SharedPreferences.Editor edit = data.edit().clear().putLong("day", day)
                .putLong("total", previous(data, day) + Math.max(0, end - start));
        if (end > start) {
            edit.putLong("from0", start).putLong("to0", end);
            for (int i = 1; i < RECENT; i++) {
                long from = data.getLong("from" + (i - 1), 0);
                if (from < day || from > start) break;
                edit.putLong("from" + i, from).putLong("to" + i, data.getLong("to" + (i - 1), 0));
            }
        }
        edit.apply();
        if (listener != null) listener.run();
    }

    static String details(Context context) {
        long now = System.currentTimeMillis();
        long day = midnight(now);
        SharedPreferences data = prefs(context);
        long current = active() ? Math.min(now - day, SystemClock.elapsedRealtime() - started) : 0;
        StringBuilder out = new StringBuilder(context.getString(R.string.forward_today,
                DateUtils.formatElapsedTime((previous(data, day) + current) / 1000)));
        out.append("\n\n").append(context.getString(active() ? R.string.forward_active : R.string.forward_idle));
        DateTimeFormatter clock = DateTimeFormatter.ofPattern("HH:mm:ss").withZone(ZoneId.systemDefault());
        if (active()) out.append(" · ").append(DateUtils.formatElapsedTime(current / 1000));
        if (data.getLong("day", 0) == day) {
            for (int i = 0; i < RECENT; i++) {
                long from = data.getLong("from" + i, 0);
                long to = data.getLong("to" + i, 0);
                if (from < day || to > now) break;
                out.append(i == 0 ? "\n\n" : "\n").append(clock.format(Instant.ofEpochMilli(from)))
                        .append(" – ").append(clock.format(Instant.ofEpochMilli(to)))
                        .append("  ·  ").append(DateUtils.formatElapsedTime((to - from) / 1000));
            }
        }
        return out.toString();
    }
}
