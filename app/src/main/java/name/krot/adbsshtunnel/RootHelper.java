package name.krot.adbsshtunnel;
import java.io.*;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.os.SystemClock;
import com.hardbacknutter.sshd.SshdService;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.TimeUnit;

/** Installs the APK's controller; fixed root operations never start SSH as root. */
public final class RootHelper {
    private static final String CONTROLLER = "/data/adb/adb-ssh-tunnel/root-controller";
    private static final Object WIFI_LOCK = new Object();
    private static final RootRetryBackoff WIFI_BACKOFF = new RootRetryBackoff();
    private static RootSession wifiSession;
    private static Context wifiContext;
    private static int wifiUsers;
    private enum Operation { INSTALL, APPLY, MAINTAIN, CHECK, ENABLE, DISABLE, STATUS, USB_ON, USB_OFF }
    private RootHelper() { }
    public static synchronized String configure(Context context, RootPolicy policy) throws IOException, InterruptedException {
        File binary = extract(context);
        try {
            run(binary.getAbsolutePath(), Operation.INSTALL, policy.encode());
            String result = run(CONTROLLER, policy.enabled ? Operation.ENABLE : Operation.DISABLE, null);
            run(CONTROLLER, Operation.CHECK, null);
            RootSettings.save(context, policy);
            RootMaintenanceJob.schedule(context);
            String state = result + "\n" + status();
            notifySsh(context);
            return state;
        } finally {
            if (!binary.delete() && binary.exists()) binary.deleteOnExit();
        }
    }
    public static synchronized String apply(Context context, RootPolicy policy) throws IOException, InterruptedException {
        run(CONTROLLER, Operation.APPLY, policy.encode());
        RootSettings.save(context, policy);
        String state = status();
        notifySsh(context);
        return state;
    }
    public static synchronized String setUsbDebugging(Context context, boolean enabled) throws IOException, InterruptedException {
        RootPolicy policy = RootSettings.read(context);
        if (!status().contains("supports_usb_toggle=1")) configure(context, policy);
        if (!enabled && policy.usbEnabled) apply(context, policy.withUsbEnabled(false));
        String result = run(CONTROLLER, enabled ? Operation.USB_ON : Operation.USB_OFF, null);
        notifySsh(context);
        return result;
    }
    public static String status() throws IOException, InterruptedException { return run(CONTROLLER, Operation.STATUS, null); }
    public static synchronized void maintain(Context context) throws IOException, InterruptedException {
        run(CONTROLLER, Operation.MAINTAIN, RootSettings.read(context).encode());
        notifySsh(context);
    }
    private static void notifySsh(Context context) {
        // Root maintenance and controller updates run in the background. They may reload an
        // already user-started tunnel, but must never start the foreground service when it is off.
        if (SshdService.isActive() && Settings.enabled(context) && Settings.prefs(context).getBoolean("root_mode", false))
            context.startForegroundService(new Intent(context, SshdService.class).putExtra("root_guard_ready", true));
    }
    public static void verifyGuard() throws IOException, InterruptedException {
        RootGuardCheck.verify(() -> run(CONTROLLER, Operation.CHECK, null), Thread::sleep);
    }
    /** One opt-in launcher action after boot. Fixed commands only, no URL or user-supplied input. */
    static void openChromeFromHome() throws IOException, InterruptedException {
        Process process = new ProcessBuilder("su", "-c", ChromeBoot.COMMAND).redirectErrorStream(true).start();
        process.getOutputStream().close();
        awaitResult(process, 12);
    }
    static void acquireWifiSession(Context context) {
        synchronized (WIFI_LOCK) {
            wifiUsers++;
            wifiContext = context.getApplicationContext();
            if (wifiUsers == 1) WIFI_BACKOFF.reset();
        }
    }
    static void releaseWifiSession() {
        RootSession closing = null;
        synchronized (WIFI_LOCK) {
            if (wifiUsers > 0) wifiUsers--;
            if (wifiUsers == 0) {
                closing = wifiSession;
                wifiSession = null;
                wifiContext = null;
                WIFI_BACKOFF.reset();
            }
        }
        if (closing != null) closing.close();
    }
    static String readWifiIdentity(Context context) throws IOException, InterruptedException {
        RootSession session = null;
        synchronized (WIFI_LOCK) {
            if (!WIFI_BACKOFF.ready(SystemClock.elapsedRealtime())) throw new IOException("Root helper retry is delayed");
            if (wifiSession == null) {
                if (wifiUsers == 0 || wifiContext == null) throw new IOException("Root Wi-Fi session is not active");
                try {
                    wifiSession = startRootSession(wifiContext, "name.krot.adbsshtunnel.RootWifiIdentityRoot", "--stream");
                } catch (IOException failure) {
                    WIFI_BACKOFF.failed(SystemClock.elapsedRealtime());
                    throw failure;
                }
            }
            session = wifiSession;
        }
        try {
            String reply = session.request("WIFI", 4_000);
            if (!reply.startsWith("WIFI1\t")) throw new IOException("Invalid root Wi-Fi reply");
            synchronized (WIFI_LOCK) { if (wifiSession == session) WIFI_BACKOFF.succeeded(); }
            return reply;
        } catch (InterruptedException interrupted) {
            // Cancellation of one monitor must not tear down the shared root session.
            Thread.currentThread().interrupt();
            throw interrupted;
        } catch (IOException failure) {
            RootSession failed = null;
            synchronized (WIFI_LOCK) {
                if (wifiSession == session) {
                    wifiSession = null;
                    failed = session;
                    WIFI_BACKOFF.failed(SystemClock.elapsedRealtime());
                }
            }
            if (failed != null) failed.close();
            throw failure;
        }
    }
    static RootSession openBluetoothPanSession(Context context) throws IOException {
        return startRootSession(context, "name.krot.adbsshtunnel.BluetoothPanRecoveryRoot", "--stream");
    }
    static String repairBluetoothPan(RootSession session, java.util.List<String> allowed) throws IOException, InterruptedException {
        StringBuilder command = new StringBuilder("PAN");
        for (String iface : allowed) {
            if (!BluetoothTransport.isPanInterface(iface)) throw new IOException("Invalid PAN identity");
            command.append(' ').append(iface);
        }
        String reply = session.request(command.toString(), 25_000);
        if ("ERROR".equals(reply)) throw new IOException("Bluetooth PAN helper failed");
        if (!"OFF".equals(reply) && !"OFF_OR_HEALTHY".equals(reply) && !reply.startsWith("RESTARTED "))
            throw new IOException("Invalid Bluetooth PAN reply");
        return reply;
    }
    private static RootSession startRootSession(Context context, String className, String argument) throws IOException {
        String apk = new File(context.getApplicationInfo().sourceDir).getCanonicalPath();
        String command = "CLASSPATH='" + apk.replace("'", "'\\''") + "' /system/bin/app_process /system/bin "
            + className + " " + argument;
        try {
            return new RootSession(new ProcessBuilder("su", "-c", command).start());
        } catch (IOException failure) {
            throw new IOException("Cannot start root helper", failure);
        }
    }
    private static File extract(Context context) throws IOException {
        String abi = controllerAbi(Build.SUPPORTED_ABIS);
        File binary = File.createTempFile("root-controller-", ".bin", context.getCacheDir());
        try (InputStream source = context.getAssets().open(abi + "/root-controller");
             FileOutputStream output = new FileOutputStream(binary)) {
            byte[] buffer = new byte[8192]; int count; long size = 0;
            while ((count = source.read(buffer)) != -1) { output.write(buffer, 0, count); size += count; }
            output.getFD().sync();
            if (size == 0 || !binary.setExecutable(true, true)) throw new IOException("Cannot prepare root controller");
            return binary;
        } catch (IOException e) { binary.delete(); throw e; }
    }
    static String controllerAbi(String[] supported) throws IOException {
        for (String candidate : supported)
            if (candidate.equals("arm64-v8a") || candidate.equals("armeabi-v7a") || candidate.equals("x86_64")) return candidate;
        throw new IOException("Unsupported controller ABI");
    }
    private static String run(String binary, Operation operation, String policy) throws IOException, InterruptedException {
        // Both binary paths originate in this class, not in user input.
        String command = "'" + binary.replace("'", "'\\''") + "' " + operation.name().toLowerCase(java.util.Locale.ROOT);
        Process process = new ProcessBuilder("su", "-c", command).redirectErrorStream(true).start();
        try (OutputStream input = process.getOutputStream()) {
            if (policy != null) input.write(policy.getBytes(StandardCharsets.UTF_8));
        } catch (IOException e) { process.destroyForcibly(); throw e; }
        return awaitResult(process);
    }
    static String awaitResult(Process process) throws IOException, InterruptedException {
        return awaitResult(process, 25);
    }
    private static String awaitResult(Process process, int seconds) throws IOException, InterruptedException {
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        Thread reader = new Thread(() -> {
            try (InputStream input = process.getInputStream()) {
                byte[] chunk = new byte[1024]; int count;
                while ((count = input.read(chunk)) != -1) {
                    synchronized (buffer) {
                        buffer.write(chunk, 0, Math.min(count, Math.max(0, 8192 - buffer.size())));
                    }
                }
            } catch (IOException ignored) { /* The owning request closes the stream on cancellation. */ }
        }, "root-result");
        reader.setDaemon(true); reader.start();
        try {
            if (!process.waitFor(seconds, TimeUnit.SECONDS)) throw new IOException("Root request timed out");
            reader.join(1000);
            if (reader.isAlive()) throw new IOException("Root controller left its output pipe open");
            String output;
            synchronized (buffer) { output = new String(buffer.toByteArray(), StandardCharsets.UTF_8).trim(); }
            int exitCode = process.exitValue();
            if (exitCode != 0) throw new RootGuardCheck.ControllerFailure(exitCode, output);
            return output;
        } finally {
            process.destroyForcibly();
            try { process.getInputStream().close(); } catch (IOException ignored) { }
            reader.interrupt();
        }
    }
}
