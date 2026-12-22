package name.krot.adbsshtunnel;

/** Values are milliseconds of elapsed realtime, except for the two sentinel modes. */
final class StandbyWindow {
    static final long OFF = -1, MANUAL = 0;
    static final int DEFAULT_MINUTES = 120, MAX_MINUTES = 99 * 60 + 59;

    private StandbyWindow() {}

    static int minutes(String hours, String minutes) {
        if (!hours.matches("[0-9]{1,2}") || !minutes.matches("[0-9]{1,2}")) return -1;
        int m = Integer.parseInt(minutes);
        int total = Integer.parseInt(hours) * 60 + m;
        return m < 60 && total > 0 ? total : -1;
    }

    static long current(boolean enabled, long deadline, int boot, int currentBoot, long now) {
        if (!enabled) return OFF;
        if (deadline == MANUAL) return MANUAL; // Includes pre-timer preferences.
        if (boot < 0 || currentBoot != boot || deadline <= now || deadline - now > MAX_MINUTES * 60_000L)
            return OFF;
        return deadline;
    }

    static int editorMinutes(long deadline, long now) {
        if (deadline <= now) return DEFAULT_MINUTES;
        return (int) ((deadline - now + 59_999) / 60_000);
    }
}
