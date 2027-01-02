package name.krot.adbsshtunnel;

import android.Manifest;
import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.Context;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.net.Uri;
import android.os.Binder;
import android.os.Bundle;

/** Shell readback is independent of the tunnel process lifecycle and UI. */
public final class AgentStateProvider extends ContentProvider {
    @Override public boolean onCreate() { return true; }

    @Override public Bundle call(String method, String arg, Bundle extras) {
        Context context = java.util.Objects.requireNonNull(getContext());
        // ContentProvider.call does not automatically enforce the read permission.
        boolean wireless = "get_wireless".equals(method);
        boolean value = AgentStateReadback.read(Binder.getCallingUid(),
            context.checkCallingPermission(Manifest.permission.DUMP) == PackageManager.PERMISSION_GRANTED,
            method, arg, () -> extras != null && !extras.isEmpty(),
            () -> wireless ? !Distribution.get().rootMode(context) : Settings.prefs(context).getAll().get("enabled"));
        Bundle result = new Bundle(1);
        result.putBoolean(wireless ? "wireless" : "enabled", value);
        return result;
    }

    @Override public String getType(Uri uri) { return null; }
    @Override public Cursor query(Uri uri, String[] columns, String selection, String[] args, String order) {
        throw new UnsupportedOperationException();
    }
    @Override public Uri insert(Uri uri, ContentValues values) { throw new UnsupportedOperationException(); }
    @Override public int delete(Uri uri, String selection, String[] args) { throw new UnsupportedOperationException(); }
    @Override public int update(Uri uri, ContentValues values, String selection, String[] args) {
        throw new UnsupportedOperationException();
    }
}
