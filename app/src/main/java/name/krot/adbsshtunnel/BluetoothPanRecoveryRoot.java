package name.krot.adbsshtunnel;

import java.lang.reflect.*;
import java.io.*;
import java.net.NetworkInterface;
import java.util.*;
import java.util.concurrent.*;

/** One bounded root request, loaded from the installed APK by app_process. */
public final class BluetoothPanRecoveryRoot {
    private BluetoothPanRecoveryRoot() { }
    public static void main(String[] args) throws Exception {
        if (Class.forName("android.os.Process").getMethod("myUid").invoke(null).equals(0) == false)
            throw new SecurityException("Root required");
        Set<String> allowed = new HashSet<>();
        for (String arg : args) {
            if (!arg.matches("(bnep[0-9]{1,2}|bt-pan[0-9]{0,2})")) throw new IllegalArgumentException("PAN identity");
            allowed.add(arg);
        }
        if (allowed.isEmpty()) { System.out.println("OFF"); return; }
        Class<?> looper = Class.forName("android.os.Looper");
        looper.getMethod("prepareMainLooper").invoke(null);
        Class<?> activity = Class.forName("android.app.ActivityThread");
        Object thread = activity.getMethod("systemMain").invoke(null);
        Object context = activity.getMethod("getSystemContext").invoke(thread);
        Object manager = Class.forName("android.content.Context").getMethod("getSystemService", String.class).invoke(context, "tethering");
        new Thread(() -> {
            int result = 1;
            try { repair(context, manager, allowed); result = 0; }
            catch (Throwable error) { error.printStackTrace(); }
            finally { System.exit(result); }
        }, "pan-repair").start();
        looper.getMethod("loop").invoke(null);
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
    private static void repair(Object context, Object manager, Set<String> allowed) throws Exception {
        Set<String> stale = missing(manager, allowed);
        if (stale.isEmpty() || !tetheringOn()) { System.out.println("OFF_OR_HEALTHY"); return; }
        Thread.sleep(750);
        stale.retainAll(missing(manager, allowed));
        if (stale.isEmpty() || !tetheringOn()) { System.out.println("OFF_OR_HEALTHY"); return; }
        manager.getClass().getMethod("stopTethering", int.class).invoke(manager, 2);
        Thread.sleep(1500);
        Class<?> builder = Class.forName("android.net.TetheringManager$TetheringRequest$Builder");
        Object request = builder.getMethod("build").invoke(builder.getConstructor(int.class).newInstance(2));
        Class<?> callback = Class.forName("android.net.TetheringManager$StartTetheringCallback");
        PanStartRetry.run(() -> start(manager, request, callback), () -> Thread.sleep(500));
        // API success is not proof of DHCP or client reachability.
        System.out.println("RESTARTED " + String.join(",", stale));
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
