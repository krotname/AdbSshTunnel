package name.krot.adbsshtunnel;

import java.util.List;
import java.util.Set;
import org.junit.Test;
import static org.junit.Assert.*;

public class NetworkReadinessTest {
    private static final NetworkPolicy RULE = new NetworkPolicy(NetworkPolicy.Mode.ALLOWLIST,
            Set.of("home"), Set.of("blocked"));

    private static NetworkMonitor.Entry wifi(String name, boolean usable) {
        return new NetworkMonitor.Entry(NetworkSettings.Kind.WIFI, name, "Wi-Fi", "wlan0", 8L,
                usable ? List.of("192.0.2.9") : List.of(), RULE.decide(name));
    }

    @Test public void redmiAllowsNameButServiceCannotReadItInBackground() {
        var hidden = List.of(wifi(null, true));
        var screen = List.of(wifi("home", true));
        String reason = NetworkReadiness.closed(hidden, true);
        assertEquals(NetworkReadiness.BACKGROUND, reason);
        assertEquals(reason, NetworkReadiness.display(reason, screen));
        assertTrue(NetworkMonitor.listenerNetworks(hidden).isEmpty());
        assertTrue(screen.get(0).decision.allowed);
        assertEquals(UiText.Fix.APP_LOCATION, UiText.problem(reason).fix);
        assertEquals(UiText.Problem.NONE, UiText.visibleProblem(false, reason));
    }

    @Test public void addressIsNotAnAuthorizationRule() {
        var missing = List.of(wifi("home", false));
        assertEquals(NetworkReadiness.NO_ADDRESS, NetworkReadiness.closed(missing, false));
        assertEquals(NetworkReadiness.NO_ADDRESS, NetworkReadiness.display(NetworkReadiness.DENIED, missing));
        assertTrue(NetworkMonitor.listenerNetworks(missing).isEmpty());
    }

    @Test public void explicitDenyAndMissingNetworkRemainDistinct() {
        for (String name : List.of("blocked", "not-listed")) {
            var denied = List.of(wifi(name, true));
            assertEquals(NetworkReadiness.DENIED, NetworkReadiness.closed(denied, true));
            assertEquals(NetworkReadiness.DENIED, NetworkReadiness.display(NetworkReadiness.DENIED, denied));
        }
        assertEquals(NetworkReadiness.EMPTY, NetworkReadiness.closed(List.of(), true));
        assertEquals(UiText.Problem.WIFI_IDENTITY,
                UiText.problem(NetworkReadiness.closed(List.of(wifi(null, true)), false)));
    }

    @Test public void staleDenialDoesNotOverrideVisibleRuleOrInventReadiness() {
        var visible = List.of(wifi("home", true));
        for (String state : List.of(NetworkReadiness.EMPTY, NetworkReadiness.DENIED)) {
            String display = NetworkReadiness.display(state, visible);
            assertEquals(UiText.Problem.STALE_NETWORK, UiText.problem(display));
            assertEquals(UiText.Tone.ATTENTION, UiText.tone(true, display));
        }
        assertEquals("SSH listener failed", NetworkReadiness.display("SSH listener failed", visible));
    }

    @Test public void staleServiceObservationIsConsistentInBothPanels() {
        var names = List.of(wifi("home", true));
        for (String raw : List.of(NetworkReadiness.EMPTY, NetworkReadiness.DENIED)) {
            LinkDiagnostics.Facts facts = new LinkDiagnostics.Facts();
            facts.enabled = true;
            facts.noNetworks = NetworkReadiness.EMPTY.equals(raw);
            facts.networkReason = NetworkReadiness.diagnosticReason(raw, names);
            assertEquals(UiText.problem(NetworkReadiness.display(raw, names)).title,
                    LinkDiagnostics.describe(facts).network);
            assertEquals(R.string.service_pending_title, LinkDiagnostics.describe(facts).advice);
        }
    }

    @Test public void deniedOrCancelledPermissionIsNotAChange() {
        assertFalse(NetworkReadiness.permissionGranted(new int[0]));
        assertFalse(NetworkReadiness.permissionGranted(new int[]{-1, -1}));
        assertTrue(NetworkReadiness.permissionGranted(new int[]{-1, 0}));
    }

    @Test public void neverRefreshAHealthyOrSpecialListener() {
        for (int mask = 0; mask < 16; mask++) {
            var networks = List.of(wifi((mask & 8) == 0 ? null : "home", true));
            assertEquals(mask == 0, NetworkReadiness.canReobserve((mask & 1) != 0,
                (mask & 2) != 0, (mask & 4) != 0, networks));
        }
    }

    @Test public void diagnosticExplainsBackgroundAccessInsteadOfDenyList() {
        LinkDiagnostics.Facts f = new LinkDiagnostics.Facts();
        f.enabled = true;
        f.networkReason = UiText.networkReason(NetworkReadiness.BACKGROUND);
        assertEquals(R.string.wifi_background_title, LinkDiagnostics.describe(f).network);
        assertEquals(R.string.wifi_background_title, LinkDiagnostics.describe(f).advice);
        f.networks = 1;
        assertEquals(R.string.link_allowed, LinkDiagnostics.describe(f).network);
        f.networks = 0; f.vpnOnly = true;
        assertEquals(R.string.link_vpn_allowed, LinkDiagnostics.describe(f).network);
    }
}
