package name.krot.adbsshtunnel;

import static org.junit.Assert.*;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public class ListenerFailureTest {
    @Rule public TemporaryFolder tmp = new TemporaryFolder();

    private File receipt(String bytes) throws IOException {
        File f = tmp.newFile();
        Files.write(f.toPath(), bytes.getBytes(StandardCharsets.US_ASCII));
        return f;
    }

    @Test public void staleExitCannotConsumeTheNewListenersBudget() {
        Object old = new Object(), current = new Object();
        ListenerFailure error = ListenerFailure.POLICY;
        assertEquals(ListenerFailure.NONE, ListenerFailure.onExit(null, 4, old, 4, true, error));
        assertEquals(ListenerFailure.NONE, ListenerFailure.onExit(current, 4, old, 4, false, error));
        assertEquals(ListenerFailure.NONE, ListenerFailure.onExit(old, 5, old, 4, true, error));
        assertEquals(ListenerFailure.POLICY, ListenerFailure.onExit(old, 4, old, 4, false, error));
        assertEquals(ListenerFailure.EXIT, ListenerFailure.onExit(old, 4, old, 4, true, error));
    }

    @Test public void onlyExactMarkerIsReady() throws Exception {
        assertTrue(ListenerFailure.ready(null)); // guest
        assertTrue(ListenerFailure.ready(receipt("1")));
        for (String bad : new String[]{"", "!", "0", "11", "1\n", "P", "!P", "!B", "!Z", "!Pextra"})
            assertFalse(bad, ListenerFailure.ready(receipt(bad)));
    }

    @Test public void recognizeOnlyValidNativeCategories() throws Exception {
        ListenerFailure[] expected = {ListenerFailure.POLICY, ListenerFailure.NETWORK, ListenerFailure.ADDRESS,
                ListenerFailure.BUSY, ListenerFailure.BIND, ListenerFailure.CONFIG};
        String tags = "PNABFC";
        for (int i = 0; i < tags.length(); i++)
            assertEquals(expected[i], ListenerFailure.read(receipt("!" + tags.charAt(i)), ListenerFailure.PROCESS));
        for (String bad : new String[]{"", "!", "0", "1", "PP", "!Z", "!PM", "!P\n", "private log text"})
            assertEquals(ListenerFailure.TIMEOUT, ListenerFailure.read(receipt(bad), ListenerFailure.TIMEOUT));
        assertEquals(ListenerFailure.PROCESS, ListenerFailure.read(null, ListenerFailure.PROCESS));
        assertFalse(ListenerFailure.ready(new File(tmp.getRoot(),"missing")));
    }

    private static RecoveryBudget paused() {
        RecoveryBudget b = new RecoveryBudget();
        for (int i = 0; i < 4; i++) {
            assertEquals(1000L << i, b.failed(0));
            assertFalse(b.retryOnRoute(ListenerFailure.POLICY, true, false));
            assertTrue(b.consume());
        }
        assertEquals(0L, b.failed(16000));
        assertTrue(b.paused());
        return b;
    }

    @Test public void physicalDenialThenDefaultRouteReplacementWhileWifiStayed() {
        RouteCheck routes = new RouteCheck();
        assertTrue(routes.changed(7));
        RecoveryBudget b = paused();
        assertFalse(routes.changed(7));
        assertTrue(b.paused());
        assertTrue(routes.changed(8));
        assertTrue(b.retryOnRoute(ListenerFailure.POLICY, true, false));
        assertFalse(b.blocked());
        assertFalse(b.retryOnRoute(ListenerFailure.POLICY, true, false));
        assertEquals(0L, b.failed(20000));
        assertTrue(b.paused());
        assertFalse(routes.changed(8));
    }

    @Test public void sameRouteAfterLossAndStableRestart() {
        RouteCheck routes = new RouteCheck();
        assertTrue(routes.changed(27));
        routes.lost(27);
        assertTrue(routes.changed(27));
        RecoveryBudget b = paused();
        assertTrue(b.retryOnRoute(ListenerFailure.NETWORK, true, false));
        b.ready(60000);
        assertEquals(1000L, b.failed(120000));
    }

    @Test public void noNewStartForActiveSpecialOrUnrelatedFailures() {
        RecoveryBudget b = paused();
        assertFalse(b.retryOnRoute(ListenerFailure.POLICY, true, true));
        assertFalse(b.retryOnRoute(ListenerFailure.POLICY, false, false));
        for (ListenerFailure other : new ListenerFailure[]{ListenerFailure.NONE, ListenerFailure.BUSY,
                ListenerFailure.CONFIG, ListenerFailure.LAUNCH, ListenerFailure.CONTROL, ListenerFailure.EXIT})
            assertFalse(b.retryOnRoute(other, true, false));
        assertTrue(b.paused());
        assertTrue(b.retryOnRoute(ListenerFailure.ADDRESS, true, false));
    }
}
