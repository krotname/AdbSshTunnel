package name.krot.adbsshtunnel;

import java.util.ArrayDeque;

/** Resource IDs only. No network identifiers, peer addresses, keys or persistent logs. */
public final class RecoveryEvents {
    private final ArrayDeque<Integer> history = new ArrayDeque<>();

    public void record(int event) {
        if (!history.isEmpty() && history.getFirst() == event) return;
        if (history.size() == 8) history.removeLast();
        history.addFirst(event);
    }

    public int[] snapshot() {
        int[] result = new int[history.size()];
        int index = 0;
        for (int event : history) result[index++] = event;
        return result;
    }
}
