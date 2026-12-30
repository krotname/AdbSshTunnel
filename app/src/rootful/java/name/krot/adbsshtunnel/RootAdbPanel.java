package name.krot.adbsshtunnel;

import android.os.Build;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.Switch;
import android.widget.TextView;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.button.MaterialButtonToggleGroup;
import com.google.android.material.switchmaterial.SwitchMaterial;
import com.google.android.material.textfield.TextInputEditText;
import com.hardbacknutter.sshd.SshdService;

/** Full and RuStore ADB-mode sheet, including their existing optional root features. */
final class RootAdbPanel implements AdbPanel {
    private final MainActivity activity;
    private TextView rootStatus, wirelessHoldStatus;
    private SwitchMaterial persistentAdb, persistentUsb;

    RootAdbPanel(MainActivity activity) { this.activity = activity; }

    @Override public void build(LinearLayout adb) {
        MaterialButtonToggleGroup mode = new MaterialButtonToggleGroup(activity);
        mode.setOrientation(LinearLayout.VERTICAL);
        mode.setSingleSelection(true); mode.setSelectionRequired(true);
        mode.setContentDescription(activity.s(R.string.adb_mode));
        MaterialButton wirelessChoice = activity.modeChoice(mode,
            Build.VERSION.SDK_INT < 30 ? R.string.legacy_adb_mode : R.string.wireless_mode);
        MaterialButton rootChoice = activity.modeChoice(mode, R.string.root_adb);
        mode.check(rootMode() ? rootChoice.getId() : wirelessChoice.getId());
        LinearLayout.LayoutParams modeParams = new LinearLayout.LayoutParams(-1, -2);
        modeParams.bottomMargin = activity.dp(12);
        adb.addView(mode, modeParams);
        LinearLayout root = new LinearLayout(activity);
        root.setOrientation(LinearLayout.VERTICAL);
        adb.addView(root);
        LinearLayout wireless = new LinearLayout(activity);
        wireless.setOrientation(LinearLayout.VERTICAL);
        adb.addView(wireless);
        Runnable displayMode = () -> {
            root.setVisibility(rootMode() ? View.VISIBLE : View.GONE);
            wireless.setVisibility(rootMode() ? View.GONE : View.VISIBLE);
        };
        mode.addOnButtonCheckedListener((group, checkedId, checked) -> {
            if (!checked) return;
            boolean selected = checkedId == rootChoice.getId();
            if (selected == rootMode()) return;
            group.check(rootMode() ? rootChoice.getId() : wirelessChoice.getId());
            activity.confirmAccessChange(R.string.guard_adb, R.string.guard_apply, () -> {
                if (selected == rootMode() || activity.rootOperationPending()) return;
                Settings.prefs(activity).edit().putBoolean("root_mode", selected).commit();
                group.check(rootMode() ? rootChoice.getId() : wirelessChoice.getId());
                displayMode.run();
                activity.refreshNetworkMonitorPolicies();
                if (Settings.enabled(activity)) SshdService.select(activity, true);
                activity.refresh();
            });
        });
        displayMode.run();
        persistentAdb = new SwitchMaterial(activity);
        persistentAdb.setText(R.string.persistent_adb);
        persistentAdb.setChecked(RootSettings.read(activity).enabled);
        persistentAdb.setEnabled(!activity.rootOperationPending());
        root.addView(persistentAdb);
        persistentAdb.setOnCheckedChangeListener((v, enabled) -> {
            if (enabled == RootSettings.read(activity).enabled || activity.rootOperationPending()) return;
            v.setChecked(!enabled);
            configureRoot(RootSettings.read(activity).withEnabled(enabled));
        });
        persistentUsb = new SwitchMaterial(activity);
        persistentUsb.setText(R.string.persistent_usb);
        persistentUsb.setChecked(RootSettings.read(activity).usbEnabled);
        persistentUsb.setEnabled(!activity.rootOperationPending());
        root.addView(persistentUsb);
        persistentUsb.setOnCheckedChangeListener((v, enabled) -> {
            if (enabled == RootSettings.read(activity).usbEnabled || activity.rootOperationPending()) return;
            v.setChecked(!enabled);
            configureRoot(RootSettings.read(activity).withUsbEnabled(enabled));
        });
        activity.text(root, activity.s(R.string.persistent_usb_help), 14);
        rootStatus = activity.text(root, activity.s(activity.rootOperationPending()
            ? R.string.checking_root : R.string.root_unconfigured), 14);
        activity.action(root, R.string.root_helper, () -> configureRoot(RootSettings.read(activity)));
        activity.action(root, R.string.direct_adb_rules, this::editDirectAdb);
        activity.action(root, R.string.root_status, this::showRootStatus);
        activity.action(root, R.string.adb_help, () -> activity.info(R.drawable.ic_shield, MainActivity.Look.VIOLET,
            activity.s(R.string.root_adb), activity.s(R.string.root_help)));
        activity.text(wireless, activity.s(Build.VERSION.SDK_INT < 30
            ? R.string.android10_legacy_setup : R.string.wireless_short), 15);
        if (Build.VERSION.SDK_INT >= 30 && BuildConfig.WIRELESS_HOLD_SUPPORTED) {
            SwitchMaterial hold = new SwitchMaterial(activity);
            hold.setText(R.string.wireless_hold);
            hold.setChecked(WirelessDebuggingHold.selected(activity));
            wireless.addView(hold);
            hold.setOnCheckedChangeListener((v, selected) -> {
                if (selected == WirelessDebuggingHold.selected(activity)) return;
                hold.setChecked(!selected);
                if (selected && !WirelessDebuggingHold.permitted(activity)) {
                    activity.info(R.drawable.ic_adb, MainActivity.Look.VIOLET,
                        activity.s(R.string.wireless_hold), activity.s(R.string.wireless_hold_setup));
                    return;
                }
                activity.confirmAccessChange(R.string.guard_adb, R.string.guard_apply, () -> {
                    android.content.SharedPreferences.Editor edit = Settings.prefs(activity)
                        .edit().putBoolean("wireless_hold", selected);
                    if (!selected) edit.putBoolean("wireless_hold_armed", false);
                    edit.commit();
                    hold.setChecked(WirelessDebuggingHold.selected(activity));
                    if (Settings.enabled(activity)) SshdService.select(activity, true);
                    activity.refresh();
                });
            });
        }
        wirelessHoldStatus = activity.text(wireless, activity.s(WirelessDebuggingHold.status(activity)), 14);
        activity.action(wireless, R.string.developer_options, activity::developerOptions);
        activity.action(wireless, R.string.adb_help, () -> activity.info(R.drawable.ic_adb, MainActivity.Look.VIOLET,
            activity.s(Build.VERSION.SDK_INT < 30 ? R.string.legacy_adb_mode : R.string.wireless_title),
            Build.VERSION.SDK_INT < 30 ? activity.s(R.string.android10_legacy_setup) : BuildConfig.WIRELESS_HOLD_SUPPORTED
                ? activity.s(R.string.wireless_help) + "\n\n" + activity.s(R.string.wireless_hold_setup)
                : activity.s(R.string.wireless_manual_help)));
    }

    private boolean rootMode() {
        return Settings.prefs(activity).getBoolean("root_mode", false);
    }

    private void configureRoot(RootPolicy policy) {
        if (activity.rootOperationPending()) return;
        activity.confirmAccessChange(R.string.guard_adb, R.string.guard_apply, () -> applyRoot(policy));
    }

    private void applyRoot(RootPolicy policy) {
        if (activity.rootOperationPending()) return;
        activity.setRootOperationPending(true);
        if (persistentAdb != null) persistentAdb.setEnabled(false);
        if (persistentUsb != null) persistentUsb.setEnabled(false);
        if (rootStatus != null) rootStatus.setText(R.string.checking_root);
        new Thread(() -> {
            String result; boolean success;
            try {
                result = RootHelper.configure(activity, policy);
                Settings.prefs(activity).edit().remove("root_controller_error").apply();
                success = true;
            } catch (Exception e) {
                result = e.getMessage(); success = false;
                Settings.prefs(activity).edit().putString("root_controller_error", result).apply();
            }
            final String raw = result, value = RootProblems.error(activity, result); final boolean configured = success;
            activity.runOnUiThread(() -> {
                activity.setRootOperationPending(false);
                if (activity.isFinishing() || activity.isDestroyed()) return;
                if (persistentAdb != null) {
                    persistentAdb.setChecked(RootSettings.read(activity).enabled);
                    persistentAdb.setEnabled(true);
                }
                if (persistentUsb != null) {
                    persistentUsb.setChecked(RootSettings.read(activity).usbEnabled);
                    persistentUsb.setEnabled(true);
                }
                if (rootStatus != null)
                    rootStatus.setText(configured ? activity.s(R.string.root_guard_verified) : value);
                if (configured) activity.info(R.drawable.ic_shield, MainActivity.Look.GREEN,
                    activity.s(R.string.root_status), value);
                else rootProblem(raw, policy);
                activity.refresh();
            });
        }, "root-controller").start();
    }

    private void rootProblem(String raw, RootPolicy policy) {
        boolean missing = RootProblems.isSuMissing(raw);
        MainActivity.Pane pane = activity.problemPane(missing ? RootProblems.MISSING : RootProblems.FAILED);
        if (missing) activity.primary(pane.body, MainActivity.Look.ROSE, activity.s(R.string.close), pane::close);
        else {
            activity.primary(pane.body, MainActivity.Look.ROSE, activity.s(R.string.try_again),
                    () -> { pane.close(); configureRoot(policy); })
                .setIconResource(R.drawable.ic_refresh);
            activity.secondary(pane.body, MainActivity.Look.ROSE, activity.s(R.string.close), pane::close);
        }
        activity.details(pane.body, raw);
        pane.show();
    }

    private void showRootStatus() {
        if (!RootSettings.configured(activity)) {
            activity.info(R.drawable.ic_shield, MainActivity.Look.VIOLET,
                activity.s(R.string.root_status), activity.s(R.string.root_unconfigured));
            return;
        }
        new Thread(() -> {
            String result;
            try { result = RootHelper.status(); }
            catch (Exception e) { result = e.getMessage(); }
            final String value = RootProblems.error(activity, result);
            activity.runOnUiThread(() -> {
                if (!activity.isFinishing() && !activity.isDestroyed())
                    activity.info(R.drawable.ic_shield, MainActivity.Look.VIOLET,
                        activity.s(R.string.root_status), value);
            });
        }, "root-status").start();
    }

    private void editDirectAdb() {
        RootPolicy policy = RootSettings.read(activity);
        MainActivity.Pane pane = activity.newPane(R.drawable.ic_adb, MainActivity.Look.VIOLET,
            activity.s(R.string.direct_adb_rules));
        activity.para(pane.body, activity.s(R.string.direct_adb_help));
        TextInputEditText wifi = activity.singleLineField(pane.body, R.string.adb_wifi_prefix, policy.wifiPrefix);
        TextInputEditText hotspot = activity.singleLineField(pane.body, R.string.adb_hotspot_ssid, policy.hotspotSsid);
        TextInputEditText wireguard = activity.singleLineField(pane.body, R.string.adb_wireguard_iface,
            policy.wireguardInterface);
        TextView problem = activity.errorLine(pane.body);
        activity.primary(pane.body, MainActivity.Look.VIOLET, activity.s(R.string.save), () -> {
            try {
                RootPolicy updated = new RootPolicy(policy.enabled, String.valueOf(wifi.getText()),
                    String.valueOf(hotspot.getText()), String.valueOf(wireguard.getText()), policy.usbEnabled);
                if (activity.rootOperationPending()) return;
                activity.confirmAccessChange(R.string.guard_adb, R.string.save, () -> {
                    if (activity.rootOperationPending()) return;
                    pane.close();
                    applyRoot(updated);
                });
            } catch (IllegalArgumentException e) {
                problem.setText(UiText.status(activity, e.getMessage()));
                problem.setVisibility(View.VISIBLE);
            }
        });
        activity.secondary(pane.body, MainActivity.Look.VIOLET, activity.s(R.string.cancel), pane::close);
        pane.show();
    }

    @Override public void refresh() {
        if (wirelessHoldStatus != null)
            wirelessHoldStatus.setText(WirelessDebuggingHold.status(activity));
        boolean pending = activity.rootOperationPending();
        if (persistentAdb != null) {
            persistentAdb.setEnabled(!pending);
            if (!pending) persistentAdb.setChecked(RootSettings.read(activity).enabled);
        }
        if (persistentUsb != null) {
            persistentUsb.setEnabled(!pending);
            if (!pending) persistentUsb.setChecked(RootSettings.read(activity).usbEnabled);
        }
        if (rootStatus != null && pending) {
            rootStatus.setText(R.string.checking_root);
        } else if (rootStatus != null) {
            String error = Settings.prefs(activity).getString("root_controller_error", "");
            rootStatus.setText(!error.isEmpty() ? RootProblems.error(activity, error)
                : activity.s(RootSettings.configured(activity)
                    ? R.string.root_configured : R.string.root_unconfigured));
        }
    }
}
