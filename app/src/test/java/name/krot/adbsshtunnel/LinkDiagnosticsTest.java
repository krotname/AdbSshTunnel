package name.krot.adbsshtunnel;

import org.junit.Test;
import static org.junit.Assert.*;

public class LinkDiagnosticsTest {
    @Test public void recoveryDoesNotReportHealthyAdbOnARestrictedListener() {
        LinkDiagnostics.Facts f = new LinkDiagnostics.Facts();
        f.enabled = f.listening = f.adbFailed = true;
        f.networks = 1;
        LinkDiagnostics.Snapshot snapshot = LinkDiagnostics.describe(f);
        assertEquals(R.string.link_listening, snapshot.ssh);
        assertEquals(R.string.adb_unavailable, snapshot.adb);
        assertEquals(0, snapshot.port);
        f.listening = false;
        f.recovering = true;
        assertEquals(R.string.recovery_retry, LinkDiagnostics.describe(f).ssh);
        f.paused = true;
        assertEquals(R.string.recovery_paused, LinkDiagnostics.describe(f).ssh);
    }

    @Test public void offDoesNotExposeOldReadiness() {
        LinkDiagnostics.Facts f = new LinkDiagnostics.Facts();
        f.listening = true; f.port = 5555; f.networks = 2;
        LinkDiagnostics.Snapshot s = LinkDiagnostics.describe(f);
        assertEquals(R.string.state_off, s.ssh);
        assertEquals(R.string.link_unknown, s.adb);
        assertEquals(0, s.port);
        assertEquals(0, s.networks);
        f.startFailed = true;
        assertEquals(R.string.problem_ssh_title, LinkDiagnostics.describe(f).ssh);
    }

    @Test public void completingModeCheckDoesNotRequireANetworkTransition() {
        LinkDiagnostics.Facts f = new LinkDiagnostics.Facts();
        f.enabled = f.noNetworks = f.checkingMode = true;
        LinkDiagnostics.Snapshot checking = LinkDiagnostics.describe(f);
        assertEquals(R.string.link_checking, checking.adb);
        f.checkingMode = false;
        LinkDiagnostics.Snapshot done = LinkDiagnostics.describe(f);
        assertEquals(checking.network, done.network);
        assertEquals(R.string.link_unknown, done.adb);
        assertEquals(0, done.port);
    }

    @Test public void noNetworkDoesNotHideModeFailure() {
        LinkDiagnostics.Facts f = new LinkDiagnostics.Facts();
        f.enabled = f.noNetworks = true;
        f.modeError = 72; f.modeAdvice = 73;
        LinkDiagnostics.Snapshot s = LinkDiagnostics.describe(f);
        assertEquals(R.string.no_network, s.network);
        assertEquals(72, s.adb);
        assertEquals(73, s.advice);
        assertEquals(R.string.link_waiting, s.ssh);
    }

    @Test public void limitedVpnDoesNotClaimAdbReadiness() {
        LinkDiagnostics.Facts f = new LinkDiagnostics.Facts();
        f.enabled = f.vpnOnly = f.listening = f.wirelessOff = true;
        LinkDiagnostics.Snapshot s = LinkDiagnostics.describe(f);
        assertEquals(R.string.link_vpn_allowed, s.network);
        assertEquals(R.string.link_listening, s.ssh);
        assertEquals(R.string.waiting_wireless, s.adb);
        f.vpnReason = R.string.vpn_confirm;
        assertEquals(R.string.vpn_confirm, LinkDiagnostics.describe(f).advice);
    }

    @Test public void discoveryIsNotEquivalentToOffOrToALiveEndpoint() {
        LinkDiagnostics.Facts f = new LinkDiagnostics.Facts();
        f.networks = 1; f.enabled = f.discovery = true;
        assertEquals(R.string.link_discovery, LinkDiagnostics.describe(f).adb);
        f.discovery = false; f.adbFailed = true;
        assertEquals(R.string.adb_unavailable, LinkDiagnostics.describe(f).adb);
        f.adbFailed = false; f.port = 32123; f.listening = true;
        LinkDiagnostics.Snapshot ok = LinkDiagnostics.describe(f);
        assertEquals(R.string.link_adb_verified, ok.adb);
        assertEquals(R.string.link_remote, ok.advice);
        f.localCheckFailed = true;
        LinkDiagnostics.Snapshot warning = LinkDiagnostics.describe(f);
        assertEquals(ok.adb, warning.adb);
        assertEquals(R.string.link_check_failed, warning.ssh);
        assertTrue(f.listening);
    }
}
