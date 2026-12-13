package com.hardbacknutter.sshd;

import android.content.Context;
import android.os.FileObserver;
import android.os.Handler;
import android.os.PowerManager;
import android.os.SystemClock;

import name.krot.adbsshtunnel.ForwardUsage;

import java.io.File;
import java.io.IOException;

/** Each burst gets a bounded CPU lease. No timer or polling runs when idle. */
final class ForwardPower implements AutoCloseable {
    static final long IDLE_MS = 8_000L;
    private final Context context;
    private final Handler main;
    private final Runnable expire = this::release;
    private long deadline;
    private final PowerManager.WakeLock cpu;
    private final FileObserver observer;
    private boolean closed;

    ForwardPower(Context context, Handler main, ProcessBuilder builder) throws IOException {
        this.context = context.getApplicationContext();
        this.main = main;
        cpu = context.getSystemService(PowerManager.class).newWakeLock(
            PowerManager.PARTIAL_WAKE_LOCK, "AdbSshTunnel:forward");
        cpu.setReferenceCounted(false);
        File file = new File(context.getNoBackupFilesDir(), "adb-forward.activity");
        if (!file.createNewFile() && !file.isFile()) throw new IOException("Invalid activity marker");
        observer = new FileObserver(file, FileObserver.OPEN) {
            @Override public void onEvent(int event, String path) {
                if ((event & OPEN) != 0) {
                    long at = SystemClock.elapsedRealtime();
                    main.post(() -> activity(at));
                }
            }
        };
        observer.startWatching();
        builder.environment().put("ADB_FORWARD_MARKER", file.getPath());
    }

    // Events, expiry and service shutdown are serialized on the main thread.
    // The OS timeout is a backstop if the main looper is stalled.
    private void activity(long at) {
        long remaining = at + IDLE_MS - SystemClock.elapsedRealtime();
        if (closed || remaining <= 0) return;
        if (deadline != 0 && at >= deadline) release();
        deadline = at + IDLE_MS;
        cpu.acquire(remaining + 2_000L);
        main.removeCallbacks(expire);
        main.postDelayed(expire, remaining);
        ForwardUsage.begin();
    }

    boolean held() { return cpu.isHeld(); }

    private void release() {
        main.removeCallbacks(expire);
        if (held()) cpu.release();
        if (deadline != 0) ForwardUsage.end(context, deadline);
        deadline = 0;
    }

    @Override public void close() {
        closed = true;
        observer.stopWatching();
        release();
    }
}
