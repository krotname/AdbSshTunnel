package name.krot.adbsshtunnel;

/** Driven exclusively by the existing, finite power-button tint transition. */
final class GlowTransition {
    float sweep, glow, track = 0.35f, scale = 0.92f, angle = -90f, burst;
    private float fromSweep, fromGlow, fromTrack, fromScale, fromAngle;
    private float toSweep, toGlow, toTrack, toScale, turn;
    private boolean moving, flash;

    void show(UiText.Tone tone, boolean animate) {
        fromSweep = sweep; fromGlow = glow; fromTrack = track;
        fromScale = scale; fromAngle = angle;
        flash = animate && tone == UiText.Tone.READY;
        toScale = tone == UiText.Tone.OFF ? 0.92f : 1f;
        switch (tone) {
            case WORKING:
                toSweep = 1f; toGlow = 0.60f; toTrack = 0.3f; turn = 150f; break;
            case READY:
                toSweep = 0.35f; toGlow = 0.83f; toTrack = 0.9f; turn = 25f; break;
            case ATTENTION:
                toSweep = 0f; toGlow = 0.8f; toTrack = 0.9f; turn = 0f; break;
            default:
                toSweep = 0f; toGlow = 0f; toTrack = 0.35f; turn = 0f;
        }
        moving = animate;
        if (!animate) finish();
    }

    boolean advance(float fraction) {
        if (!moving) return false;
        if (fraction >= 1f) { finish(); return true; }
        sweep = fromSweep + (toSweep - fromSweep) * fraction;
        glow = fromGlow + (toGlow - fromGlow) * fraction;
        track = fromTrack + (toTrack - fromTrack) * fraction;
        scale = fromScale + (toScale - fromScale) * fraction;
        angle = fromAngle + turn * fraction;
        burst = flash ? 4f * fraction * (1f - fraction) : 0f;
        return true;
    }

    void finish() {
        angle = (fromAngle + (moving ? turn : 0f)) % 360f;
        sweep = toSweep; glow = toGlow; track = toTrack; scale = toScale;
        fromAngle = angle; burst = 0f; moving = false;
    }
}
