package name.krot.adbsshtunnel;

import org.junit.Test;
import static org.junit.Assert.*;

public final class AgentStateReadbackTest {
    private static boolean forbidden() { throw new AssertionError("Unexpected access"); }

    @Test public void returnsCurrentSelectionOnly() {
        for (boolean enabled : new boolean[] {false, true}) {
            assertEquals(enabled, AgentStateReadback.read(2000, true, "get_enabled", null,
                () -> false, () -> enabled));
        }
    }

    @Test public void requiresExactShellUidAndDumpBeforeInspectingExtrasOrSettings() {
        for (int uid : new int[] {0, 1000, 10000, 102000, -1, 2000}) {
            assertThrows(SecurityException.class, () -> AgentStateReadback.read(uid, uid != 2000,
                "get_enabled", null, AgentStateReadbackTest::forbidden, AgentStateReadbackTest::forbidden));
        }
    }

    @Test public void rejectsOtherCallsAndArgumentsBeforeReading() {
        for (String method : new String[] {null, "", "set_enabled", "GET_ENABLED"}) {
            assertThrows(IllegalArgumentException.class, () -> AgentStateReadback.read(2000, true,
                method, null, () -> false, AgentStateReadbackTest::forbidden));
        }
        assertThrows(IllegalArgumentException.class, () -> AgentStateReadback.read(2000, true,
            "get_enabled", "", () -> false, AgentStateReadbackTest::forbidden));
        assertThrows(IllegalArgumentException.class, () -> AgentStateReadback.read(2000, true,
            "get_enabled", null, () -> true, AgentStateReadbackTest::forbidden));
    }

    @Test public void missingOrMalformedSelectionIsNotStop() {
        for (Object value : new Object[] {null, "false", 0}) {
            assertThrows(IllegalStateException.class, () -> AgentStateReadback.read(2000, true,
                "get_enabled", null, () -> false, () -> value));
        }
    }

    @Test public void savedModeIsAlsoRestrictedToTheShell() {
        assertTrue(AgentStateReadback.read(2000, true, "get_wireless", null, () -> false, () -> true));
        assertThrows(SecurityException.class, () -> AgentStateReadback.read(10000, true,
            "get_wireless", null, () -> false, AgentStateReadbackTest::forbidden));
    }

    @Test public void unavailableSettingsAreNotReportedAsDisabled() {
        assertThrows(IllegalStateException.class, () -> AgentStateReadback.read(2000, true,
            "get_enabled", null, () -> false, () -> { throw new IllegalStateException(); }));
    }
}
