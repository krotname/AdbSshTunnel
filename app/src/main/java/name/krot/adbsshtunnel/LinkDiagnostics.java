package name.krot.adbsshtunnel;

/** Builds a read-only UI snapshot from events already observed by the service. */
public final class LinkDiagnostics {
    private LinkDiagnostics() { }

    public static final class Snapshot {
        public final int network, adb, ssh, advice, port, networks;
        public final boolean vpnOnly;

        private Snapshot(int network, int adb, int ssh, int advice, int port, int networks, boolean vpnOnly) {
            this.network = network; this.adb = adb; this.ssh = ssh; this.advice = advice;
            this.port = port; this.networks = networks; this.vpnOnly = vpnOnly;
        }
    }

    public static final class Facts {
        public boolean enabled, startFailed, vpnOnly, vpnFailed, pending, listening, localCheckFailed, recovering, paused;
        public boolean wirelessOff, discovery, adbFailed, checkingMode, noKeys, noNetworks;
        public int networks, port, vpnReason, networkReason, modeError, modeAdvice;
    }

    public static Snapshot describe(Facts f) {
        if (!f.enabled) {
            int off = f.startFailed ? R.string.problem_ssh_title : R.string.state_off;
            return new Snapshot(R.string.link_unknown, R.string.link_unknown, off,
                f.noKeys ? R.string.problem_keys_title : f.startFailed ? R.string.link_check_path : R.string.link_stopped, 0, 0, f.vpnOnly);
        }
        int network = f.vpnOnly ? (f.vpnReason != 0 ? f.vpnReason : R.string.link_vpn_allowed)
            : f.networks > 0 ? R.string.link_allowed : f.networkReason != 0 ? f.networkReason
            : f.noNetworks ? R.string.no_network : R.string.ssh_closed;
        int adb = f.modeError != 0 ? f.modeError : f.checkingMode ? R.string.link_checking
            : f.wirelessOff ? R.string.waiting_wireless : f.adbFailed ? R.string.adb_unavailable
            : f.port > 0 ? R.string.link_adb_verified : f.discovery ? R.string.link_discovery : R.string.link_unknown;
        int ssh = f.paused ? R.string.recovery_paused : f.recovering ? R.string.recovery_retry
            : f.vpnFailed ? R.string.vpn_unsupported : f.localCheckFailed ? R.string.link_check_failed
            : f.listening ? R.string.link_listening : f.pending ? R.string.starting : R.string.link_waiting;
        int advice = f.paused ? R.string.recovery_paused : f.modeError != 0 ? f.modeAdvice : f.noKeys ? R.string.problem_keys_title
            : f.vpnFailed ? R.string.vpn_unsupported : f.vpnOnly && f.vpnReason != 0 ? f.vpnReason
            : !f.vpnOnly && f.networks == 0 ? network
            : f.wirelessOff ? R.string.problem_wireless_title
            : f.adbFailed || f.discovery ? R.string.link_keep_path
            : f.localCheckFailed ? R.string.link_check_path
            : f.listening && f.port > 0 ? R.string.link_remote : R.string.link_waiting;
        return new Snapshot(network, adb, ssh, advice, f.port, f.networks, f.vpnOnly);
    }
}
