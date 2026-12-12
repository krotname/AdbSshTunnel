package name.krot.adbsshtunnel;

import java.util.HashSet;
import org.junit.Test;
import static org.junit.Assert.*;

public class LanguageOptionTest {
    @Test public void flagsAreUniqueAndRoundTrip() {
        HashSet<String> symbols = new HashSet<>();
        assertEquals(6, LanguageOption.values().length);
        for (LanguageOption option : LanguageOption.values()) {
            assertTrue(symbols.add(option.flag));
            assertSame(option, LanguageOption.current(option.tag));
        }
    }

    @Test public void languageTagsFromAndroidSettings() {
        assertSame(LanguageOption.EN, LanguageOption.current("en-GB,ru"));
        assertSame(LanguageOption.RU, LanguageOption.current("ru-RU"));
        assertSame(LanguageOption.ZH, LanguageOption.current("zh-Hans-CN"));
        assertSame(LanguageOption.SYSTEM, LanguageOption.current(""));
        assertSame(LanguageOption.SYSTEM, LanguageOption.current("fr"));
    }
}
