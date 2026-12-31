package name.krot.adbsshtunnel;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.SweepGradient;
import android.view.View;

/** A decorative frame. Only MainActivity owns the transition clock. */
final class PowerGlow extends View {
    private final Paint glowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint trackPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint sweepPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint headPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF ring = new RectF();
    private final GlowTransition frame = new GlowTransition();
    private int startColor = Color.LTGRAY, endColor = Color.GRAY;

    PowerGlow(Context context) {
        super(context);
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        trackPaint.setStyle(Paint.Style.STROKE);
        sweepPaint.setStyle(Paint.Style.STROKE);
    }

    void show(UiText.Tone next, boolean animate) {
        frame.show(next, animate);
        invalidate();
    }

    void advance(float fraction) {
        if (frame.advance(fraction)) invalidate();
    }

    /** Colours of the current state; the activity cross-fades them. */
    void setColors(int start, int end) {
        if (start == startColor && end == endColor) return;
        startColor = start; endColor = end;
        rebuild();
        invalidate();
    }

    void stop() {
        frame.finish();
        invalidate();
    }

    @Override protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        rebuild();
    }

    @Override protected void onDraw(Canvas canvas) {
        float w = getWidth(), h = getHeight();
        if (w <= 0 || h <= 0) return;
        float size = Math.min(w, h), cx = w / 2f, cy = h / 2f, radius = size * 0.455f;
        canvas.save();
        float grow = frame.scale + 0.035f * frame.burst;
        canvas.scale(grow, grow, cx, cy);
        float light = frame.glow + 0.6f * frame.burst;
        if (light > 0.004f) {
            glowPaint.setAlpha(alpha(light));
            canvas.drawCircle(cx, cy, size * 0.5f, glowPaint);
        }
        float ringLevel = frame.track + 0.5f * frame.burst;
        if (ringLevel > 0.004f) {
            trackPaint.setColor(startColor);
            trackPaint.setAlpha(alpha(ringLevel));
            canvas.drawCircle(cx, cy, radius, trackPaint);
        }
        if (frame.sweep > 0.004f) {
            canvas.rotate(frame.angle, cx, cy);
            sweepPaint.setAlpha(alpha(frame.sweep));
            canvas.drawArc(ring, 180f, 180f, false, sweepPaint);
            headPaint.setAlpha(alpha(frame.sweep));
            canvas.drawCircle(cx + radius, cy, size * 0.044f, headPaint);
        }
        canvas.restore();
    }

    private void rebuild() {
        float w = getWidth(), h = getHeight();
        if (w <= 0 || h <= 0) return;
        float size = Math.min(w, h), cx = w / 2f, cy = h / 2f, radius = size * 0.455f;
        ring.set(cx - radius, cy - radius, cx + radius, cy + radius);
        int glint = blend(startColor, Color.WHITE, 0.45f);
        glowPaint.setShader(new RadialGradient(cx, cy, size * 0.5f,
            new int[]{fade(startColor, 0.6f), fade(startColor, 0.6f), fade(endColor, 0f)},
            new float[]{0f, 0.76f, 1f}, Shader.TileMode.CLAMP));
        trackPaint.setStrokeWidth(size * 0.026f);
        sweepPaint.setStrokeWidth(size * 0.04f);
        sweepPaint.setShader(new SweepGradient(cx, cy,
            new int[]{fade(startColor, 0f), fade(startColor, 0f), startColor, glint},
            new float[]{0f, 0.55f, 0.9f, 1f}));
        headPaint.setShader(new RadialGradient(cx + radius, cy, size * 0.044f,
            new int[]{Color.WHITE, fade(glint, 0.7f), fade(glint, 0f)},
            new float[]{0f, 0.45f, 1f}, Shader.TileMode.CLAMP));
    }

    private static int alpha(float level) {
        return Math.round(255f * Math.max(0f, Math.min(1f, level)));
    }

    private static int fade(int color, float level) {
        return (color & 0x00FFFFFF) | (alpha(level * Color.alpha(color) / 255f) << 24);
    }

    private static int blend(int from, int to, float amount) {
        float keep = 1f - amount;
        return Color.argb(Color.alpha(from),
            Math.round(Color.red(from) * keep + Color.red(to) * amount),
            Math.round(Color.green(from) * keep + Color.green(to) * amount),
            Math.round(Color.blue(from) * keep + Color.blue(to) * amount));
    }
}
