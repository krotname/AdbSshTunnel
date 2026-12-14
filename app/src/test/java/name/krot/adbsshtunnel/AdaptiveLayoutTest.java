package name.krot.adbsshtunnel;

import org.junit.Test;
import static org.junit.Assert.*;

public final class AdaptiveLayoutTest {
    @Test public void phonesAndBothFoldPanelsUseTheCompactHome() {
        assertTrue(new AdaptiveLayout(412, 915, 412, 1f).compact);
        assertTrue(new AdaptiveLayout(673, 841, 673, 1f).compact);
        assertFalse(new AdaptiveLayout(412, 915, 412, 1f).wide);
        assertFalse(new AdaptiveLayout(673, 841, 673, 1f).wide);
    }

    @Test public void shortLandscapeUsesTwoColumnsOnlyWithEnoughWidth() {
        AdaptiveLayout landscape = new AdaptiveLayout(915, 412, 412, 1f);
        assertTrue(landscape.wide);
        assertFalse(landscape.narrow);
        AdaptiveLayout narrow = new AdaptiveLayout(340, 300, 340, 1f);
        assertTrue(narrow.narrow);
        assertTrue(narrow.compact);
        assertFalse(narrow.wide);
        AdaptiveLayout small = new AdaptiveLayout(500, 300, 500, 1f);
        assertFalse(small.wide);
        assertTrue(small.compact);
    }

    @Test public void largeFontsAndLargeTabletsKeepTheirExistingClasses() {
        assertTrue(new AdaptiveLayout(800, 1280, 800, 1.3f).compact);
        AdaptiveLayout tablet = new AdaptiveLayout(800, 1280, 800, 1f);
        assertFalse(tablet.compact);
        assertFalse(tablet.wide);
        assertFalse(tablet.narrow);
    }

    @Test public void splitScreenWindowStacksHomeActions() {
        AdaptiveLayout split = new AdaptiveLayout(205, 850, 205, 1f);
        assertTrue(split.narrow);
        assertTrue(split.compact);
        assertFalse(split.wide);
    }
}
