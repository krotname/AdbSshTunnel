package name.krot.adbsshtunnel;

import org.junit.Test;
import static org.junit.Assert.*;

public class GlowTransitionTest {
    @Test public void firstDrawAndDisabledAnimationsHaveNoFollowUpFrames() {
        for (UiText.Tone tone : UiText.Tone.values()) {
            GlowTransition glow = new GlowTransition();
            glow.show(tone, false);
            assertFalse(glow.advance(0.5f));
            assertEquals(0f, glow.burst, 0f);
            assertEquals(tone == UiText.Tone.OFF, glow.glow == 0f);
        }
    }

    @Test public void allTransitionsSettleIncludingReadyAndWaiting() {
        GlowTransition glow = new GlowTransition();
        for (UiText.Tone tone : UiText.Tone.values()) {
            glow.show(tone, true);
            assertTrue(glow.advance(0.5f));
            assertEquals(tone == UiText.Tone.READY, glow.burst > 0f);
            assertTrue(glow.advance(1f));
            float angle = glow.angle;
            assertFalse(glow.advance(1.1f));
            assertEquals(angle, glow.angle, 0f);
            assertEquals(0f, glow.burst, 0f);
        }
    }

    @Test public void interruptedTransitionStartsFromCurrentFrameAndStopsOnHide() {
        GlowTransition glow = new GlowTransition();
        glow.show(UiText.Tone.WORKING, true);
        glow.advance(0.4f);
        float light = glow.glow, angle = glow.angle;
        glow.show(UiText.Tone.READY, true);
        glow.advance(0f);
        assertEquals(light, glow.glow, 0f);
        assertEquals(angle, glow.angle, 0f);
        glow.finish();
        assertFalse(glow.advance(0.6f));
        assertEquals(0.83f, glow.glow, 0f);
        assertEquals(0f, glow.burst, 0f);
    }
}
