package name.krot.adbsshtunnel;

import java.lang.reflect.*;
import java.io.*;
import java.net.NetworkInterface;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.*;

/** One bounded root request, loaded from the installed APK by app_process. */
public final class BluetoothPanRecoveryRoot {
    private static final int PAN_MAX = 256;
    private BluetoothPanRecoveryRoot() { }
    public static void main(String[] args) throws Exception {
        if (android.os.Process.myUid() != 0) throw new SecurityException("Root required");
        if (args.length == 1 && "--stream".equals(args[0])) {
            stream();
            return;
        }
        runOnce(parseAllowed(args));
    }
    private static Set<String> parseAllowed(String[] args) {
        if (args.length > PAN_MAX) throw new IllegalArgumentException("Too many PAN interfaces");
        Set<String> allowed = new HashSet<>();
        for (String arg : args) {
            if (!BluetoothTransport.isPanInterface(arg)) throw new IllegalArgumentException("PAN identity");
            allowed.add(arg);
        }
        return allowed;
    }
    private static Object systemContext() throws Exception {
        Class<?> activity = Class.forName("android.app.ActivityThread");
        Object thread = activity.getMethod("systemMain").invoke(null);
        return activity.getMethod("getSystemContext").invoke(thread);
    }
    private static Object tetheringManager(Object context) throws Exception {
        return Class.forName("android.content.Context").getMethod("getSystemService", String.class).invoke(context, "tethering");
    }
    private static void runOnce(Set<String> allowed) throws Exception {
        if (allowed.isEmpty()) { System.out.println("OFF"); return; }
        Class<?> looper = Class.forName("android.os.Looper");
        looper.getMethod("prepareMainLooper").invoke(null);
        Object context = systemContext();
        Object manager = tetheringManager(context);
        new Thread(() -> {
            int result = 1;
            try { System.out.println(repair(context, manager, allowed)); result = 0; }
            catch (Throwable error) { error.printStackTrace(); }
            finally { System.exit(result); }
        }, "pan-repair").start();
        looper.getMethod("loop").invoke(null);
    }
    private static void stream() throws Exception {
        Class<?> looper = Class.forName("android.os.Looper");
        looper.getMethod("prepareMainLooper").invoke(null);
        Object context = systemContext();
        Object manager = tetheringManager(context);
        Thread reader = new Thread(() -> streamCommands(context, manager), "pan-stream");
        reader.start();
        looper.getMethod("loop").invoke(null);
    }
    private static void streamCommands(Object context, Object manager) {
        try (BufferedReader input = new BufferedReader(new InputStreamReader(System.in, StandardCharsets.UTF_8));
             PrintWriter output = new PrintWriter(new OutputStreamWriter(System.out, StandardCharsets.UTF_8), true)) {
            String line;
            while ((line = input.readLine()) != null) {
                String result = "ERROR";
                try {
                    String[] fields = line.split(" ", -1);
                    if (fields.length >= 1 && "PAN".equals(fields[0])) {
                        Set<String> allowed = parseAllowed(Arrays.copyOfRange(fields, 1, fields.length));
                        result = allowed.isEmpty() ? "OFF" : repair(context, manager, allowed);
                    }
                } catch (Exception ignored) { }
                output.println(result);
                output.flush();
            }
        } catch (IOException ignored) { }
        System.exit(0);
    }
    private static Set<String> missing(Object manager, Set<String> allowed) throws Exception {
        Set<String> stale = new HashSet<>();
        for (String iface : (String[])manager.getClass().getMethod("getTetheredIfaces").invoke(manager))
            if (allowed.contains(iface) && NetworkInterface.getByName(iface) == null) stale.add(iface);
        return stale;
    }
    static boolean panEnabled(String dump) {
        boolean pan = false;
        for (String line : dump.split("\\r?\\n")) {
            String value = line.trim();
            if (value.startsWith("Profile:")) pan = value.equals("Profile: PanService");
            if (pan && value.startsWith("mTetherOn:")) return value.equals("mTetherOn: true");
        }
        return false;
    }
    private static boolean tetheringOn() throws Exception {
        // A fresh app_process BluetoothPan proxy can report false while PanService is on.
        // Read the root-only native state instead; unknown/vendor formats fail closed.
        Process process = new ProcessBuilder("/system/bin/dumpsys", "-t", "3", "bluetooth_manager")
            .redirectErrorStream(true).start();
        try {
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            byte[] buffer = new byte[4096];
            int count;
            while ((count = process.getInputStream().read(buffer)) != -1) {
                if (bytes.size() + count > 1024 * 1024) throw new IOException("Bluetooth state too large");
                bytes.write(buffer, 0, count);
            }
            return process.waitFor(1, TimeUnit.SECONDS) && process.exitValue() == 0
                && panEnabled(bytes.toString("UTF-8"));
        } finally { process.destroy(); }
    }
    private static String repair(Object context, Object manager, Set<String> allowed) throws Exception {
        Set<String> stale = missing(manager, allowed);
        if (stale.isEmpty() || !tetheringOn()) return "OFF_OR_HEALTHY";
        Thread.sleep(750);
        stale.retainAll(missing(manager, allowed));
        if (stale.isEmpty() || !tetheringOn()) return "OFF_OR_HEALTHY";
        manager.getClass().getMethod("stopTethering", int.class).invoke(manager, 2);
        Thread.sleep(1500);
        Class<?> builder = Class.forName("android.net.TetheringManager$TetheringRequest$Builder");
        Object request = builder.getMethod("build").invoke(builder.getConstructor(int.class).newInstance(2));
        Class<?> callback = Class.forName("android.net.TetheringManager$StartTetheringCallback");
        PanStartRetry.run(() -> start(manager, request, callback), () -> Thread.sleep(500));
        // API success is not proof of DHCP or client reachability.
        return "RESTARTED " + String.join(",", stale);
    }
    private static int start(Object manager, Object request, Class<?> callback) throws Exception {
        CountDownLatch done = new CountDownLatch(1);
        int[] result = {-1};
        Object cb = Proxy.newProxyInstance(callback.getClassLoader(), new Class<?>[]{callback}, (proxy, method, values) -> {
            switch (method.getName()) {
                case "onTetheringStarted": result[0] = 0; done.countDown(); return null;
                case "onTetheringFailed": result[0] = (Integer)values[0]; done.countDown(); return null;
                case "hashCode": return System.identityHashCode(proxy);
                case "equals": return proxy == values[0];
                case "toString": return "BluetoothPanRecovery";
                default: return null;
            }
        });
        manager.getClass().getMethod("startTethering", Class.forName("android.net.TetheringManager$TetheringRequest"), Executor.class, callback)
            .invoke(manager, request, (Executor)Runnable::run, cb);
        return done.await(4, TimeUnit.SECONDS) ? result[0] : -1;
    }
}
