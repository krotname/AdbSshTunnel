package name.krot.adbsshtunnel;

import org.junit.Test;
import static org.junit.Assert.*;

public class PanRecoveryBudgetTest {
    @Test public void repeatedFailureBacksOffForOneMinute() {
        PanRecoveryBudget budget = new PanRecoveryBudget();
        assertTrue(budget.mayProbe(0));
        budget.failed(100);
        assertFalse(budget.mayProbe(60_099));
        assertTrue(budget.mayProbe(60_100));
    }
    @Test public void disabledModemDoesNotCauseFrequentRootProbes() {
        PanRecoveryBudget budget = new PanRecoveryBudget();
        budget.completed(0, false);
        assertFalse(budget.mayProbe(29_999));
        assertTrue(budget.mayProbe(30_000));
    }
    @Test public void changedInterfacesAllowPromptDetectionOfNextLoss() {
        PanRecoveryBudget budget = new PanRecoveryBudget();
        budget.completed(0, false);
        budget.interfacesChanged();
        assertTrue(budget.mayProbe(1));
    }
    @Test public void changedInterfacesDoNotResetBurstLimit() {
        PanRecoveryBudget budget = new PanRecoveryBudget();
        for (long now : new long[]{0, 4000, 8000}) {
            assertTrue(budget.mayProbe(now));
            budget.completed(now, true);
            budget.interfacesChanged();
        }
        assertFalse(budget.mayProbe(59_999));
        assertTrue(budget.mayProbe(60_000));
        budget.completed(60_000, true);
        budget.interfacesChanged();
        assertFalse(budget.mayProbe(63_999));
        assertTrue(budget.mayProbe(64_000));
    }
    @Test public void interfaceChurnDoesNotBypassFailedApiBackoff() {
        PanRecoveryBudget budget = new PanRecoveryBudget();
        budget.failed(100);
        budget.interfacesChanged();
        assertFalse(budget.mayProbe(60_099));
        assertTrue(budget.mayProbe(60_100));
    }
}
