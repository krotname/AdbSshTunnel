package name.krot.adbsshtunnel;

import android.app.Activity;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothManager;
import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Build;
import android.provider.Settings;
import java.util.Set;

/** Bluetooth adapter pairing only: never changes tunnel, networks, keys or USB debugging. */
public final class BluetoothPairing {
    private BluetoothPairing() { }
    public static BluetoothAdapter adapter(Context context) {
        try {
            BluetoothManager manager = context.getSystemService(BluetoothManager.class);
            return manager == null ? null : manager.getAdapter();
        } catch (RuntimeException e) { return null; }
    }
    public static boolean hasPermission(Context context) {
        if (Build.VERSION.SDK_INT < 31) return true;
        try {
            return context.checkSelfPermission(android.Manifest.permission.BLUETOOTH_CONNECT)
                == PackageManager.PERMISSION_GRANTED;
        } catch (RuntimeException e) { return false; }
    }
    /** BluetoothAdapter state, or -1 when the adapter or permission is unavailable. */
    @android.annotation.SuppressLint("MissingPermission")
    public static int stateInt(Context context) {
        BluetoothAdapter adapter = adapter(context);
        if (adapter == null || !hasPermission(context)) return -1;
        try { return adapter.getState(); }
        catch (SecurityException | RuntimeException e) { return -1; }
    }
    /** Bonded devices count, or -1 when unknown. Never throws. */
    @android.annotation.SuppressLint("MissingPermission")
    public static int pairedCount(Context context) {
        BluetoothAdapter adapter = adapter(context);
        if (adapter == null || !hasPermission(context)) return -1;
        try {
            Set<android.bluetooth.BluetoothDevice> bonded = adapter.getBondedDevices();
            return bonded == null ? -1 : bonded.size();
        } catch (SecurityException | RuntimeException e) { return -1; }
    }
    public static BluetoothPolicy.Action action(Context context) {
        return BluetoothPolicy.action(adapter(context) != null, hasPermission(context), stateInt(context));
    }
    public static BluetoothPolicy.Status status(Context context) {
        return BluetoothPolicy.status(adapter(context) != null, hasPermission(context), stateInt(context));
    }
    /** Asks Android to enable Bluetooth with its system dialog; the broadcast confirms the result. */
    public static boolean requestEnable(Activity activity) {
        try {
            activity.startActivity(new Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE));
            return true;
        } catch (ActivityNotFoundException | RuntimeException e) { return false; }
    }
    @SuppressWarnings("deprecation")
    @android.annotation.SuppressLint("MissingPermission")
    public static boolean disable(Context context) {
        BluetoothAdapter adapter = adapter(context);
        if (adapter == null || !hasPermission(context)) return false;
        try { return adapter.disable(); }
        catch (SecurityException | RuntimeException e) { return false; }
    }
    /** Opens system Bluetooth settings for pairing; never changes the tunnel. */
    public static boolean openPairing(Context context) {
        try {
            context.startActivity(new Intent(Settings.ACTION_BLUETOOTH_SETTINGS)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            return true;
        } catch (ActivityNotFoundException e) {
            try {
                context.startActivity(new Intent(Settings.ACTION_SETTINGS)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
                return true;
            } catch (ActivityNotFoundException | RuntimeException ignored) { return false; }
        } catch (RuntimeException e) { return false; }
    }
}
