package name.krot.adbsshtunnel;

import org.junit.Test;
import static org.junit.Assert.*;

public final class DiagnosticsTextTest {
    private static DiagnosticsText render(LinkDiagnostics.Facts facts) {
        return new DiagnosticsText(LinkDiagnostics.describe(facts), facts.enabled,
            (id, args) -> id + (args.length == 0 ? "" : ":" + args[0]));
    }

    @Test public void offDoesNotPresentUnobservedCountsOrAnOldPort() {
        LinkDiagnostics.Facts facts = new LinkDiagnostics.Facts();
        facts.port = 5555;
        facts.networks = 2;
        DiagnosticsText text = render(facts);
        assertEquals(String.valueOf(R.string.state_off), text.tunnel);
        assertEquals(String.valueOf(R.string.link_unknown), text.adb);
        assertEquals(String.valueOf(R.string.link_unknown), text.network);
    }

    @Test public void switchAndLocalAdbDoNotImplySshReadiness() {
        LinkDiagnostics.Facts facts = new LinkDiagnostics.Facts();
        facts.enabled = true;
        facts.port = 37217;
        facts.networks = 2;
        facts.localCheckFailed = true;
        DiagnosticsText text = render(facts);
        assertEquals(String.valueOf(R.string.state_on), text.tunnel);
        assertEquals(String.valueOf(R.string.link_check_failed), text.ssh);
        assertEquals(R.string.link_adb_verified + "\n" + R.string.diagnostics_port + ":37217", text.adb);
        assertEquals(R.string.link_allowed + "\n" + R.string.diagnostics_networks + ":2", text.network);
    }

    @Test public void vpnAndModeWarningKeepTheirOwnMessages() {
        LinkDiagnostics.Facts facts = new LinkDiagnostics.Facts();
        facts.enabled = facts.vpnOnly = true;
        facts.modeError = R.string.adb_unavailable;
        facts.modeAdvice = R.string.link_keep_path;
        DiagnosticsText text = render(facts);
        assertEquals(String.valueOf(R.string.link_vpn_allowed), text.network);
        assertEquals(String.valueOf(facts.modeError), text.adb);
        assertEquals(String.valueOf(facts.modeAdvice), text.advice);
        facts.modeAdvice = facts.modeError;
        assertEquals("", render(facts).advice);
    }
}
