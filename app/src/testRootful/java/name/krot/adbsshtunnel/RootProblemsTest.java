package name.krot.adbsshtunnel;

import org.junit.Test;
import static org.junit.Assert.*;

/** Root UI classification stays available in full and RuStore builds only. */
public final class RootProblemsTest {
    @Test public void identifiesMissingSuIncludingPreviouslySavedErrors() {
        assertTrue(RootProblems.isSuMissing("Cannot run program \"su\": error=2, No such file or directory"));
        assertTrue(RootProblems.isSuMissing("Cannot run program \"su\": error=2"));
    }

    @Test public void doesNotMislabelDeniedRootOrMissingControllerAsMissingSu() {
        assertFalse(RootProblems.isSuMissing("Cannot run program \"su\": error=13, Permission denied"));
        assertFalse(RootProblems.isSuMissing("Cannot run program \"su\": error=20, Not a directory"));
        assertFalse(RootProblems.isSuMissing("Root controller request failed (exit 127): No such file or directory"));
        assertFalse(RootProblems.isSuMissing("Cannot run program \"sh\": error=2, No such file or directory"));
        assertFalse(RootProblems.isSuMissing(null));
    }

    @Test public void mapsRootStatesAndKeepsRootProblemValues() {
        assertEquals(RootProblems.MISSING,
            UiText.problem("Cannot run program \"su\": error=2, No such file or directory"));
        assertEquals(RootProblems.FAILED, UiText.problem("Cannot run program \"su\": error=13, Permission denied"));
        assertEquals(RootProblems.FAILED, UiText.problem("Root controller request failed (exit 1)"));
        assertEquals(RootProblems.FAILED, UiText.problem("Unsupported controller ABI"));
        assertEquals(RootProblems.FAILED, UiText.problem("Cannot prepare root controller"));
        assertEquals(UiText.Problem.NONE, UiText.problem("Checking root ADB protection"));
        assertNotEquals(0, RootProblems.MISSING.title);
        assertNotEquals(0, RootProblems.MISSING.what);
        assertNotEquals(0, RootProblems.MISSING.todo);
        assertNotEquals(0, RootProblems.FAILED.title);
        assertNotEquals(0, RootProblems.FAILED.what);
        assertNotEquals(0, RootProblems.FAILED.todo);
    }
}
