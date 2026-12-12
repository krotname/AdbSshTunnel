package com.hardbacknutter.sshd;

import android.content.Context;
import android.os.FileObserver;
import android.os.Handler;
import android.os.PowerManager;

import java.io.File;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.channels.FileLock;

/** Only the SSH worker that accepted an ADB destination can mark a session active. */
final class ForwardPower implements AutoCloseable {
    private final Handler main;
    private final RandomAccessFile marker;
    private final PowerManager.WakeLock cpu;
    private final FileObserver observer;
    private final Runnable check = this::refresh;
    private boolean closed;

    ForwardPower(Context context, Handler main, ProcessBuilder builder) throws IOException {
        this.main = main;
        cpu = context.getSystemService(PowerManager.class).newWakeLock(
            PowerManager.PARTIAL_WAKE_LOCK, "AdbSshTunnel:forward");
        cpu.setReferenceCounted(false);
        File file = new File(context.getNoBackupFilesDir(), "adb-forward.lock");
        marker = new RandomAccessFile(file, "rw");
        observer = new FileObserver(file, FileObserver.MODIFY | FileObserver.CLOSE_WRITE) {
            @Override public void onEvent(int event, String path) {
                main.post(check);
            }
        };
        observer.startWatching();
        builder.environment().put("ADB_FORWARD_MARKER", file.getPath());
    }

    // Each native worker holds a shared POSIX lock from its first ADB request
    // until exit. A stale byte, a login or the listener alone cannot hold CPU.
    private boolean forwarding() throws IOException {
        try (FileLock exclusive = marker.getChannel().tryLock(0, 1, false)) {
            return exclusive == null;
        }
    }

    private void refresh() {
        if (closed) return;
        main.removeCallbacks(check);
        try {
            if (forwarding()) {
                cpu.acquire(15_000L);
                main.postDelayed(check, 5_000L);
                return;
            }
        } catch (IOException ignored) {
            // A broken marker must not leave the CPU awake.
        }
        release();
    }

    boolean held() { return cpu.isHeld(); }

    private void release() {
        if (held()) cpu.release();
    }

    @Override public void close() {
        closed = true;
        main.removeCallbacks(check);
        observer.stopWatching();
        release();
        try { marker.close(); } catch (IOException ignored) { }
    }
}
