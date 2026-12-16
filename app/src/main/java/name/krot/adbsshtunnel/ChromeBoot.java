package name.krot.adbsshtunnel;

/** Fixed activity names and commands. The output of package resolution is only compared, never executed. */
final class ChromeBoot {
    private ChromeBoot() {}

    /** Main-thread, single-use permission for the current boot. Never persisted. */
    static final class Window {
        private long deadline;

        void arm(long now) { deadline = now + 30_000L; }
        void cancel() { deadline = 0; }
        boolean ready(long now, String binding) {
            return now < deadline && "bound".equals(binding);
        }

        boolean take(long now, String binding) {
            if (!ready(now, binding)) return false;
            cancel();
            return true;
        }
    }

    // Unknown activity formats, work profiles and intervening apps must all fail closed.
    static final String COMMAND = """
            test "$(am get-current-user)" = 0 || exit 0
            grep -q ' @chrome_devtools_remote$' /proc/net/unix && exit 0
            top() {
                dumpsys activity activities | awk '/topResumedActivity=/{if(!done++ && $2=="u0")print $3}'
            }
            home=$(cmd package resolve-activity --brief --user 0 -a android.intent.action.MAIN -c android.intent.category.HOME | tail -1)
            case "$home" in android/*) exit 0 ;; */*) ;; *) exit 0 ;; esac
            test "$(top)" = "$home" || exit 0
            am start -W --user 0 --activity-no-animation -a android.intent.action.MAIN -c android.intent.category.LAUNCHER -n com.android.chrome/com.google.android.apps.chrome.Main >/dev/null || exit 0
            case "$(top)" in
                com.android.chrome/*)
                    am start --user 0 --activity-no-animation -a android.intent.action.MAIN -c android.intent.category.HOME >/dev/null ;;
            esac
            """;
}
