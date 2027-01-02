package name.krot.adbsshtunnel;

import android.Manifest;
import android.content.Context;
import android.content.pm.PackageManager;
import android.location.LocationManager;
import android.text.TextUtils;
import androidx.core.content.ContextCompat;
import java.util.List;

/** Presentation of backend states; never changes tunnel or network decisions. */
public final class UiText {
    private UiText() { }
    public static boolean granted(Context context, String permission) {
        return ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED;
    }
    public static boolean locationOn(Context context) {
        LocationManager manager = context.getSystemService(LocationManager.class);
        return manager != null && manager.isLocationEnabled();
    }
    /** Why Android hides the name of the current network of this kind, worded as what restores it. */
    public static String hiddenReason(Context context, NetworkSettings.Kind kind) {
        if (kind == NetworkSettings.Kind.WIFI) {
            String privileged = Distribution.get().rootWifiHiddenReason(context);
            if (privileged != null) return privileged;
            if (!granted(context, Manifest.permission.ACCESS_FINE_LOCATION))
                return context.getString(R.string.hidden_wifi_permission);
            return context.getString(locationOn(context) ? R.string.hidden_wifi : R.string.hidden_wifi_location);
        }
        return context.getString(granted(context, Manifest.permission.READ_PHONE_STATE)
            ? R.string.hidden_mobile : R.string.hidden_mobile_permission);
    }
    /** One line under a current network: open with its addresses, the rule that closes it, or why it is unnamed. */
    public static String accessState(Context context, NetworkPolicy policy, NetworkMonitor.Entry entry) {
        if (policy.mode != NetworkPolicy.Mode.DISABLED && !NetworkAccess.known(entry.identity))
            return hiddenReason(context, entry.kind);
        NetworkPolicy.Decision decision = policy.decide(entry.identity);
        if (!decision.allowed) return reason(context, decision.reason);
        return entry.addresses.isEmpty() ? context.getString(R.string.access_open_no_address)
            : context.getString(R.string.access_open, TextUtils.join(", ", entry.addresses));
    }
    /** Name of a current network as people know it: the SSID, or the operator name with its code. */
    public static String networkName(Context context, NetworkMonitor.Entry entry) {
        if (entry.kind == NetworkSettings.Kind.WIFI)
            return NetworkAccess.known(entry.identity) ? entry.identity : context.getString(R.string.access_wifi);
        if (entry.kind == NetworkSettings.Kind.BLUETOOTH)
            return context.getString(R.string.bluetooth_pan_named, entry.identity);
        String label = entry.label.startsWith("Mobile · ") ? entry.label.substring("Mobile · ".length()) : "";
        if (label.isEmpty()) return NetworkAccess.known(entry.identity) ? entry.identity : context.getString(R.string.access_mobile);
        return NetworkAccess.known(entry.identity) ? label + " (" + entry.identity + ")" : label;
    }
    /** Simple traffic-light state for the main screen; derived only from existing backend states. */
    public enum Tone { OFF, WORKING, READY, ATTENTION }
    public static Tone tone(boolean enabled, String state) {
        if (!enabled) return Tone.OFF;
        if ("Guest Wi-Fi connected".equals(state)) return Tone.READY;
        if (state != null && state.startsWith("Guest Wi-Fi ")) return Tone.WORKING;
        if (state == null || state.equals("Starting") || state.equals("Stopped")
            || state.equals("Recovering SSH") || state.startsWith("Checking "))
            return Tone.WORKING;
        if (state.startsWith("SSH :" + BuildConfig.SSH_PORT + " → ADB :")) return Tone.READY;
        return Tone.ATTENTION;
    }
    public static int mode(NetworkPolicy.Mode mode) {
        switch (mode) {
            case ALLOWLIST: return R.string.mode_allow;
            case BLOCKLIST: return R.string.mode_deny;
            default: return R.string.mode_disabled;
        }
    }
    public static String reason(Context context, NetworkPolicy.Reason reason) {
        int id;
        switch (reason) {
            case DENIED: id = R.string.reason_denied; break;
            case DISABLED: id = R.string.reason_disabled; break;
            case UNKNOWN: id = R.string.reason_unknown; break;
            case NOT_LISTED: id = R.string.reason_not_listed; break;
            case ALLOWED: id = R.string.reason_allowed; break;
            default: id = R.string.reason_not_blocked;
        }
        return context.getString(id);
    }
    public static int networkReason(String state) {
        if (state == null) return 0;
        switch (state) {
            case NetworkReadiness.BACKGROUND: return R.string.wifi_background_title;
            case NetworkReadiness.NO_ADDRESS: return R.string.network_address_title;
            case NetworkReadiness.STALE: return R.string.service_pending_title;
            case NetworkReadiness.UNKNOWN: return R.string.identity_hidden_title;
            case "Open the app to identify Wi-Fi": return R.string.problem_wifi_title;
            default: return 0;
        }
    }

    public static String status(Context context, String state) {
        if (state == null) return "";
        int network = networkReason(state);
        if (network != 0) return context.getString(network);
        String external = Distribution.get().localizeStatus(context, state);
        if (external != null) return external;
        int id = 0;
        switch (state) {
            case "Stopped": id = R.string.stopped; break;
            case "Guest Wi-Fi requesting mobile": id = R.string.guest_request; break;
            case "Guest Wi-Fi key exchange": id = R.string.guest_mobile; break;
            case "Guest Wi-Fi switching": id = R.string.guest_switch; break;
            case "Guest Wi-Fi connected": id = R.string.guest_active; break;
            case "Starting": id = R.string.starting; break;
            case "SSH status only": id = R.string.recovery_waiting_adb; break;
            case "Recovering SSH": id = R.string.recovery_retry; break;
            case "SSH retries paused": id = R.string.recovery_paused; break;
            case "Waiting for Wireless Debugging": id = R.string.waiting_wireless; break;
            case "Open the app to identify Wi-Fi": id = R.string.open_wifi; break;
            case "No available Wi-Fi, mobile or Bluetooth network": id = R.string.no_internet_network; break;
            case "SSH closed: no allowed network. Check lists and Android permissions": id = R.string.ssh_closed; break;
            case "Waiting for local ADB: configure the selected mode": id = R.string.waiting_adb; break;
            case "Local ADB unavailable; configure debugging first": id = R.string.adb_unavailable; break;
            case "ADB discovery unavailable": id = R.string.discovery_unavailable; break;
            case "Wireless Debugging stopped; enable it in Developer options": id = R.string.discovery_stopped; break;
            case "SSH listener failed": id = R.string.listener_failed; break;
            case "SSH exited; enable the tunnel to retry": id = R.string.ssh_exited; break;
            case "Import between 1 and 32 public keys": id = R.string.key_range; break;
            case "Use ssh-ed25519 or ssh-rsa public keys without options": id = R.string.key_format; break;
            case "Invalid Base64 public key": id = R.string.key_base64; break;
            case "Enter the exact network identity": id = R.string.network_exact; break;
            case "Operator PLMN: 5 or 6 digits (MCC + MNC)": id = R.string.plmn_invalid; break;
            case "Bluetooth PAN interface: bnep0 or bt-pan[0-9]": id = R.string.pan_invalid; break;
            case "Key input too large": id = R.string.key_too_large; break;
            case "RSA key must be at least 2048 bits": id = R.string.key_rsa_short; break;
            case "Invalid WireGuard interface": id = R.string.wireguard_invalid; break;
            case "SSID must contain at most 32 UTF-8 bytes": id = R.string.ssid_too_long; break;
            default: break;
        }
        if (id == 0 && KEY_DAMAGE.contains(state)) id = R.string.key_damaged;
        if (id == 0 && (state.startsWith("Cannot save ") || state.equals("Cannot create SSH configuration")))
            id = R.string.save_failed;
        if (id != 0) return context.getString(id);
        String prefix = "Checking local ADB ";
        if (state.startsWith(prefix)) return context.getString(R.string.checking_adb, state.substring(prefix.length()));
        prefix = "ADB discovery unavailable: ";
        if (state.startsWith(prefix)) return context.getString(R.string.discovery_error, state.substring(prefix.length()));
        prefix = "SSH :" + BuildConfig.SSH_PORT + " → ADB :";
        int end = state.indexOf(" · client target 127.0.0.1:5555");
        if (state.startsWith(prefix) && end > prefix.length())
            return context.getString(R.string.ssh_ready, BuildConfig.SSH_PORT, state.substring(prefix.length(), end));
        return state;
    }
    /** Key parser messages that mean the pasted text is not a usable public key. */
    private static final java.util.Set<String> KEY_DAMAGE = new java.util.HashSet<>(java.util.Arrays.asList(
        "Key type mismatch", "Trailing key data", "Invalid key field", "Invalid Ed25519 key length",
        "Noncanonical Ed25519 key", "Invalid Ed25519 point", "Small-order Ed25519 key",
        "RSA fields must be positive canonical mpints", "RSA fields must be positive"));
    private static final java.util.Set<String> KEY_ERRORS = new java.util.HashSet<>(java.util.Arrays.asList(
        "Key input too large", "RSA key must be at least 2048 bits", "Import between 1 and 32 public keys",
        "Use ssh-ed25519 or ssh-rsa public keys without options", "Invalid Base64 public key"));

    /** The screen that fixes a problem. */
    public enum Fix { KEYS, PERMISSIONS, APP_LOCATION, INTERNET, ACCESS, DEVELOPER, ADB, RETRY }

    /** A backend state explained in plain words: what happened, what to do, and where. */
    public static final class Problem {
        public static final Problem NONE = new Problem("NONE", 0, 0, 0, 0, Fix.RETRY, false);
        public static final Problem KEYS = new Problem("KEYS", R.drawable.ic_key, R.string.problem_keys_title,
            R.string.problem_keys_what, R.string.problem_keys_todo, Fix.KEYS, false);
        public static final Problem WIFI_IDENTITY = new Problem("WIFI_IDENTITY", R.drawable.ic_lock,
            R.string.problem_wifi_title, R.string.problem_wifi_what, R.string.problem_wifi_todo, Fix.PERMISSIONS, false);
        public static final Problem NO_NETWORK = new Problem("NO_NETWORK", R.drawable.ic_network,
            R.string.problem_offline_title, R.string.problem_offline_what, R.string.problem_offline_todo, Fix.INTERNET, false);
        public static final Problem BACKGROUND_NETWORK = new Problem("BACKGROUND_NETWORK", R.drawable.ic_network,
            R.string.wifi_background_title, R.string.wifi_background_what, R.string.wifi_background_todo, Fix.APP_LOCATION, true);
        public static final Problem NO_ADDRESS_NETWORK = new Problem("NO_ADDRESS_NETWORK", R.drawable.ic_network,
            R.string.network_address_title, R.string.network_address_what, R.string.network_address_todo, Fix.INTERNET, true);
        public static final Problem STALE_NETWORK = new Problem("STALE_NETWORK", R.drawable.ic_network,
            R.string.service_pending_title, R.string.service_pending_what, R.string.service_pending_todo, Fix.RETRY, true);
        public static final Problem UNKNOWN_NETWORK = new Problem("UNKNOWN_NETWORK", R.drawable.ic_network,
            R.string.identity_hidden_title, R.string.identity_hidden_what, R.string.identity_hidden_todo, Fix.PERMISSIONS, true);
        public static final Problem NETWORK_BLOCKED = new Problem("NETWORK_BLOCKED", R.drawable.ic_network,
            R.string.problem_blocked_title, R.string.problem_blocked_what, R.string.problem_blocked_todo, Fix.ACCESS, false);
        public static final Problem WIRELESS = new Problem("WIRELESS", R.drawable.ic_adb,
            R.string.problem_wireless_title, R.string.problem_wireless_what, R.string.problem_wireless_todo, Fix.DEVELOPER, false);
        public static final Problem ADB_NOT_READY = new Problem("ADB_NOT_READY", R.drawable.ic_adb,
            R.string.problem_adb_title, R.string.problem_adb_what, R.string.problem_adb_todo, Fix.ADB, true);
        public static final Problem DISCOVERY = new Problem("DISCOVERY", R.drawable.ic_adb,
            R.string.problem_discovery_title, R.string.problem_discovery_what,
            R.string.problem_discovery_todo, Fix.DEVELOPER, true);
        public static final Problem SSH_FAILED = new Problem("SSH_FAILED", R.drawable.ic_warning,
            R.string.problem_ssh_title, R.string.problem_ssh_what, R.string.problem_ssh_todo, Fix.RETRY, false);
        public static final Problem UNKNOWN = new Problem("UNKNOWN", R.drawable.ic_warning,
            R.string.problem_unknown_title, R.string.problem_unknown_what,
            R.string.problem_unknown_todo, Fix.RETRY, false);
        private static final List<Problem> ALL = List.of(NONE, KEYS, WIFI_IDENTITY, NO_NETWORK,
            BACKGROUND_NETWORK, NO_ADDRESS_NETWORK, STALE_NETWORK, UNKNOWN_NETWORK,
            NETWORK_BLOCKED, WIRELESS, ADB_NOT_READY, DISCOVERY, SSH_FAILED, UNKNOWN,
            new Problem(ListenerFailure.POLICY, R.string.ssh_policy_title,
                R.string.ssh_policy_what, R.string.ssh_policy_todo),
            new Problem(ListenerFailure.NETWORK, R.string.ssh_network_title,
                R.string.ssh_network_what, R.string.ssh_network_todo),
            new Problem(ListenerFailure.ADDRESS, R.string.ssh_address_title,
                R.string.ssh_address_what, R.string.ssh_network_todo),
            new Problem(ListenerFailure.BUSY, R.string.ssh_busy_title,
                R.string.ssh_busy_what, R.string.ssh_busy_todo),
            new Problem(ListenerFailure.BIND, R.string.ssh_bind_title,
                R.string.ssh_bind_what, R.string.ssh_network_todo),
            new Problem(ListenerFailure.CONFIG, R.string.ssh_config_title,
                R.string.ssh_config_what, R.string.ssh_retry_todo),
            new Problem(ListenerFailure.PROCESS, R.string.ssh_process_title,
                R.string.ssh_process_what, R.string.ssh_retry_todo),
            new Problem(ListenerFailure.TIMEOUT, R.string.ssh_timeout_title,
                R.string.ssh_timeout_what, R.string.ssh_retry_todo),
            new Problem(ListenerFailure.CONTROL, R.string.ssh_control_title,
                R.string.ssh_control_what, R.string.ssh_retry_todo),
            new Problem(ListenerFailure.LAUNCH, R.string.ssh_launch_title,
                R.string.ssh_launch_what, R.string.ssh_retry_todo),
            new Problem(ListenerFailure.EXIT, R.string.ssh_exit_title,
                R.string.ssh_exit_what, R.string.ssh_retry_todo));

        public final String name;
        final ListenerFailure failure;
        public final int icon, title, what, todo;
        public final Fix fix;
        /** Also offer "Try again" next to the main button. */
        public final boolean retry;

        public Problem(String name, int icon, int title, int what, int todo, Fix fix, boolean retry) {
            this(name, icon, title, what, todo, fix, retry, ListenerFailure.NONE);
        }

        private Problem(ListenerFailure failure, int title, int what, int todo) {
            this("SSH_" + failure.name(), R.drawable.ic_warning, title, what, todo, Fix.RETRY, false, failure);
        }

        private Problem(String name, int icon, int title, int what, int todo, Fix fix, boolean retry,
                ListenerFailure failure) {
            this.failure = failure;
            this.name = name;
            this.icon = icon; this.title = title; this.what = what; this.todo = todo;
            this.fix = fix; this.retry = retry;
        }
    }

    public static List<Problem> allProblems() { return Problem.ALL; }

    /** A retained failure is not the current status during a retry or after a mode change. */
    static Problem visibleProblem(boolean enabled, boolean vpnOnly, String state, ListenerFailure failure) {
        if (enabled && vpnOnly) return Problem.NONE;
        if (enabled && "SSH retries paused".equals(state) && failure != ListenerFailure.NONE) {
            for (Problem problem : Problem.ALL) if (problem.failure == failure) return problem;
        }
        return visibleProblem(enabled, state);
    }

    /** Explains every state that {@link #tone} marks as needing attention; NONE for normal progress. */
    public static Problem problem(String state) {
        Problem external = Distribution.get().classifyProblem(state);
        if (external != null) return external;
        if (state != null && state.startsWith("Guest Wi-Fi ")) return Problem.NONE;
        if (state == null || state.equals("Starting") || state.equals("Stopped")
            || state.startsWith("Checking ")
            || state.startsWith("SSH :" + BuildConfig.SSH_PORT + " → ADB :")) return Problem.NONE;
        switch (state) {
            case NetworkReadiness.BACKGROUND: return Problem.BACKGROUND_NETWORK;
            case NetworkReadiness.NO_ADDRESS: return Problem.NO_ADDRESS_NETWORK;
            case NetworkReadiness.STALE: return Problem.STALE_NETWORK;
            case NetworkReadiness.UNKNOWN: return Problem.UNKNOWN_NETWORK;
            case "Open the app to identify Wi-Fi": return Problem.WIFI_IDENTITY;
            case "No available Wi-Fi, mobile or Bluetooth network": return Problem.NO_NETWORK;
            case "SSH closed: no allowed network. Check lists and Android permissions": return Problem.NETWORK_BLOCKED;
            case "Recovering SSH": return Problem.NONE;
            case "SSH retries paused": return Problem.SSH_FAILED;
            case "SSH status only": return Problem.ADB_NOT_READY;
            case "Waiting for Wireless Debugging":
            case "Wireless Debugging stopped; enable it in Developer options": return Problem.WIRELESS;
            case "Waiting for local ADB: configure the selected mode":
            case "Local ADB unavailable; configure debugging first": return Problem.ADB_NOT_READY;
            case "SSH listener failed":
            case "SSH exited; enable the tunnel to retry": return Problem.SSH_FAILED;
            default: break;
        }
        if (state.equals("ADB discovery unavailable") || state.startsWith("ADB discovery unavailable: "))
            return Problem.DISCOVERY;
        if (KEY_ERRORS.contains(state) || KEY_DAMAGE.contains(state)) return Problem.KEYS;
        return Problem.UNKNOWN;
    }

    /**
     * The problem to show on the main screen. While the tunnel is on, every attention state is
     * explained. When it is off, only start failures stay visible (a rejected key, a stopped SSH
     * server or an unexpected error), because waiting states describe a tunnel that is no longer running.
     */
    public static Problem visibleProblem(boolean enabled, String state) {
        Problem problem = problem(state);
        if (enabled) return problem;
        return problem == Problem.KEYS || problem == Problem.SSH_FAILED || problem == Problem.UNKNOWN
            ? problem : Problem.NONE;
    }
    /** A rejected saved-key state left after an off attempt; valid saved keys resolve it. */
    public static boolean keyRejectedWhileOff(boolean enabled, String state) {
        return !enabled && problem(state) == Problem.KEYS;
    }

    public static String diagnostics(Context context, String value) {
        value = value.replace("External IP: ", context.getString(R.string.diag_external));
        value = value.replace("Active interface IP: ", context.getString(R.string.diag_interface));
        value = value.replace("none", context.getString(R.string.diag_none));
        value = value.replace("VPN is active. The external address may identify its exit; incoming access to this phone requires a separate route.", context.getString(R.string.diag_vpn));
        value = value.replace("The interface uses carrier NAT space (100.64.0.0/10). Direct incoming access needs a public IPv4 from the operator or another tunnel.", context.getString(R.string.diag_cgnat));
        value = value.replace("External and interface addresses match. Operator filtering or a firewall may still block incoming SSH.", context.getString(R.string.diag_match));
        value = value.replace("The external address differs from Wi-Fi. Incoming WAN access may require router port forwarding; this app does not change the router.", context.getString(R.string.diag_wifi));
        value = value.replace("External and interface addresses differ. NAT is present; a public address alone does not provide an incoming mapping.", context.getString(R.string.diag_nat));
        value = value.replace("Incoming SSH reachability must be tested from another network.", context.getString(R.string.diag_test));
        return value;
    }
}
