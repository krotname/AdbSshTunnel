package name.krot.adbsshtunnel;

/** Text for a single read-only diagnostics snapshot. */
final class DiagnosticsText {
    interface Strings { String get(int id, Object... args); }

    final String tunnel, ssh, adb, network, advice;

    DiagnosticsText(LinkDiagnostics.Snapshot state, boolean enabled, Strings strings) {
        tunnel = strings.get(enabled ? R.string.state_on : R.string.state_off);
        ssh = strings.get(state.ssh);
        adb = strings.get(state.adb) + (state.port > 0
            ? "\n" + strings.get(R.string.diagnostics_port, state.port) : "");
        // A stopped service has not counted networks. VPN policy does not use the physical count.
        network = strings.get(state.network) + (enabled && !state.vpnOnly
            ? "\n" + strings.get(R.string.diagnostics_networks, state.networks) : "");
        advice = state.advice == 0 || state.advice == state.ssh || state.advice == state.adb
            || state.advice == state.network ? "" : strings.get(state.advice);
    }
}
