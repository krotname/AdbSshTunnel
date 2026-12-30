package name.krot.adbsshtunnel;

import android.os.Build;
import android.widget.LinearLayout;
import android.widget.TextView;

/** The only ADB mode in the Huawei build is Android's manual Wireless Debugging. */
final class HuaweiAdbPanel implements AdbPanel {
    private final MainActivity activity;
    private TextView status;

    HuaweiAdbPanel(MainActivity activity) { this.activity = activity; }

    @Override public void build(LinearLayout body) {
        activity.text(body, activity.s(Build.VERSION.SDK_INT < 30
            ? R.string.android10_legacy_setup : R.string.wireless_short), 15);
        status = activity.text(body, activity.s(Build.VERSION.SDK_INT < 30
            ? R.string.android10_legacy_setup : R.string.wireless_manual), 14);
        activity.action(body, R.string.developer_options, activity::developerOptions);
        activity.action(body, R.string.adb_help, () -> activity.info(R.drawable.ic_adb, MainActivity.Look.VIOLET,
            activity.s(Build.VERSION.SDK_INT < 30 ? R.string.legacy_adb_mode : R.string.wireless_title),
            activity.s(Build.VERSION.SDK_INT < 30 ? R.string.android10_legacy_setup : R.string.wireless_manual_help)));
    }

    @Override public void refresh() {
        if (status != null) status.setText(Build.VERSION.SDK_INT < 30
            ? R.string.android10_legacy_setup : R.string.wireless_manual);
    }
}
