package name.krot.adbsshtunnel;

import org.junit.Test;
import java.io.File;
import java.nio.charset.StandardCharsets;
import static org.junit.Assert.assertEquals;
import static org.junit.Assume.assumeTrue;

public final class ChromeBootTest {
    /** Exercise the same immutable command on Linux with simulated Android commands. */
    private String run(String user, String before, String after, boolean ready) throws Exception {
        assumeTrue(new File("/bin/sh").canExecute());
        String mocks = """
                am() {
                    if [ "$1" = get-current-user ]; then echo "$user"; return; fi
                    case "$*" in
                        *category.LAUNCHER*) echo chrome >&2; foreground="$after" ;;
                        *category.HOME*) echo home >&2 ;;
                        *) exit 9 ;;
                    esac
                }
                dumpsys() { echo "topResumedActivity=ActivityRecord{0 u0 $foreground t2}"; }
                cmd() { echo "launcher/.Home"; }
                grep() { test "$ready" = true; }
                """;
        ProcessBuilder builder = new ProcessBuilder("/bin/sh", "-c", mocks + ChromeBoot.COMMAND);
        builder.environment().put("user", user);
        builder.environment().put("foreground", before);
        builder.environment().put("after", after);
        builder.environment().put("ready", Boolean.toString(ready));
        Process process = builder.redirectErrorStream(true).start();
        String events = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        assertEquals(events, 0, process.waitFor());
        return events.trim();
    }

    @Test public void launchOnlyFromOwnersHomeAndRestoreIt() throws Exception {
        assertEquals("chrome\nhome", run("0", "launcher/.Home", "com.android.chrome/.Main", false));
        assertEquals("", run("0", "another/.Activity", "com.android.chrome/.Main", false));
        assertEquals("", run("10", "launcher/.Home", "com.android.chrome/.Main", false));
        assertEquals("", run("0", "launcher/.Home", "com.android.chrome/.Main", true));
    }

    @Test public void neverDismissAnInterveningApp() throws Exception {
        assertEquals("chrome", run("0", "launcher/.Home", "another/.Activity", false));
    }
}
