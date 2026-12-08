package tw.nekomimi.nekogram.settings;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Shader;
import android.os.Build;
import android.os.SystemClock;
import android.provider.Settings;
import android.view.View;

import androidx.core.graphics.ColorUtils;

import org.telegram.messenger.ApplicationLoader;
import org.telegram.messenger.SharedConfig;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Components.CubicBezierInterpolator;

import xyz.nextalone.nagram.hgram.HgramConfig;
import xyz.nextalone.nagram.hgram.HgramHapticProfile;
import xyz.nextalone.nagram.hgram.HgramHaptics;

import static org.telegram.messenger.AndroidUtilities.dp;

/** Canvas waveform shared by the studio, its character cards and the list sparkline. */
public final class HgramTactileWaveView extends View {
    private static final int SAMPLE_COUNT = 192;
    private static final int PLAY_TAIL_MS = 220;
    /** Compact rows are tiny, so half the samples are enough and keep the path cheap. */
    private static final int COMPACT_STRIDE = 2;
    /** Sparklines never touch the cell edges: the 0..1 amplitude maps into this share. */
    private static final float COMPACT_AMPLITUDE = .74f;
    private static final float COMPACT_FLOOR = .045f;
    private static final float SCOPE_TIMELINE_FRACTION = .8f;
    private static volatile float cachedAnimatorScale = -1f;

    private final float[] samples = new float[SAMPLE_COUNT];
    private final float[] previous = new float[SAMPLE_COUNT];
    private final float[] displayed = new float[SAMPLE_COUNT];
    private final Path outline = new Path();
    private final Path fill = new Path();
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final ValueAnimator morph = ValueAnimator.ofFloat(0f, 1f);

    private int accent;
    private int gridColor;
    private boolean scope;
    private boolean hasProfile;
    private Shader fillGradient;
    private int scopeTopInset = -1;
    private int scopeBottomInset = -1;
    private float timelineFraction = 1f;
    private float previousFraction = 1f;
    private float displayedFraction = 1f;
    private long playStart = -1;
    private int playDuration;

    public HgramTactileWaveView(Context context) {
        super(context);
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        setAccent(Theme.getColor(Theme.key_windowBackgroundWhiteBlueButton));
        morph.setInterpolator(CubicBezierInterpolator.EASE_OUT_QUINT);
        morph.addUpdateListener(animation -> {
            float blend = animation.getAnimatedFraction();
            for (int i = 0; i < SAMPLE_COUNT; i++) {
                displayed[i] = previous[i] + (samples[i] - previous[i]) * blend;
            }
            displayedFraction = previousFraction + (timelineFraction - previousFraction) * blend;
            invalidate();
        });
    }

    /** Honors the in-app animation switch and the system animator duration scale. */
    static boolean animationsEnabled() {
        if (!SharedConfig.animationsEnabled()) {
            return false;
        }
        if (Build.VERSION.SDK_INT >= 26 && !ValueAnimator.areAnimatorsEnabled()) {
            return false;
        }
        return animatorScale() > 0f;
    }

    /** Continuous per-frame effects are also dropped when Hgram frame throttling asks for it. */
    static boolean smoothFramesEnabled() {
        return animationsEnabled() && !HgramConfig.isSmartFrameThrottlingEnabled();
    }

    static int scaledDuration(int ms) {
        return Math.max(1, Math.round(ms * animatorScale()));
    }

    private static float animatorScale() {
        float scale = cachedAnimatorScale;
        if (scale < 0f) {
            scale = 1f;
            final Context context = ApplicationLoader.applicationContext;
            if (context != null) {
                try {
                    scale = Settings.Global.getFloat(context.getContentResolver(),
                            Settings.Global.ANIMATOR_DURATION_SCALE, 1f);
                } catch (Throwable ignore) {
                }
            }
            cachedAnimatorScale = scale = Math.max(0f, Math.min(1f, scale));
        }
        return scale;
    }

    public void setAccent(int color) {
        accent = color;
        gridColor = ColorUtils.setAlphaComponent(color, 36);
        updateGradient();
        invalidate();
    }

    public void setScope(boolean value) {
        scope = value;
        updateGradient();
        invalidate();
    }

    /** Keeps the scope curve clear of the pills drawn on top of the hero card. */
    public void setScopeInsets(int topPx, int bottomPx) {
        scopeTopInset = topPx;
        scopeBottomInset = bottomPx;
        updateGradient();
        invalidate();
    }

    @Override
    protected void onSizeChanged(int width, int height, int oldWidth, int oldHeight) {
        super.onSizeChanged(width, height, oldWidth, oldHeight);
        updateGradient();
    }

    private void updateGradient() {
        fillGradient = !scope || getHeight() == 0 ? null
                : new LinearGradient(0f, 0f, 0f, getHeight(),
                        ColorUtils.setAlphaComponent(accent, 132),
                        ColorUtils.setAlphaComponent(accent, 8), Shader.TileMode.CLAMP);
    }

    public void setProfile(String place, HgramHapticProfile profile, boolean animate) {
        HgramHaptics.samplePreview(place, profile, samples);
        // The engine samples the whole effect; the scope stretches that pattern over ~80% of the
        // card so a short pulse reads clearly at any duration instead of hugging the corner.
        timelineFraction = scope ? SCOPE_TIMELINE_FRACTION : 1f;
        morph.cancel();
        if (hasProfile && animate && isAttachedToWindow() && smoothFramesEnabled()) {
            System.arraycopy(displayed, 0, previous, 0, SAMPLE_COUNT);
            previousFraction = displayedFraction;
            morph.setDuration(scaledDuration(150));
            morph.start();
        } else {
            System.arraycopy(samples, 0, displayed, 0, SAMPLE_COUNT);
            displayedFraction = timelineFraction;
            playStart = -1;
            invalidate();
        }
        hasProfile = true;
    }

    public void play(int durationMs) {
        if (!smoothFramesEnabled() || !isAttachedToWindow() || durationMs <= 0) {
            return;
        }
        playDuration = durationMs;
        playStart = SystemClock.uptimeMillis();
        invalidate();
    }

    @Override
    protected void onAttachedToWindow() {
        // Re-read the system animation scale once per attach instead of every frame.
        cachedAnimatorScale = -1f;
        super.onAttachedToWindow();
    }

    @Override
    protected void onDetachedFromWindow() {
        morph.cancel();
        if (hasProfile) {
            System.arraycopy(samples, 0, displayed, 0, SAMPLE_COUNT);
            displayedFraction = timelineFraction;
        }
        playStart = -1;
        super.onDetachedFromWindow();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        if (!hasProfile || getWidth() <= dp(4) || getHeight() <= dp(4)) {
            return;
        }
        final float left = dp(scope ? 5 : 1);
        final float right = getWidth() - left;
        // Every mode keeps the same inner padding so a cell can never stretch the curve
        // over its full height: 3dp on the compact sparkline, configurable on the scope.
        final float top = scope && scopeTopInset >= 0 ? scopeTopInset : dp(3);
        final float bottomInset = scope && scopeBottomInset >= 0 ? scopeBottomInset : dp(3);
        final float baseline = getHeight() - bottomInset;
        if (baseline <= top || right <= left) {
            return;
        }
        final float height = baseline - top;
        // The sparkline always draws inside a fixed 22dp × 16dp viewport, vertically
        // centred, so a taller row cannot stretch it across the whole cell.
        final float curveHeight = scope ? height : Math.min(height, dp(22) - dp(6));
        final float curveTop = scope ? top : top + (height - curveHeight) * .5f;
        final float curveBaseline = curveTop + curveHeight;
        final float yScale = scope ? 1f : COMPACT_AMPLITUDE;
        final float waveWidth = (right - left) * displayedFraction;
        final int stride = scope ? 1 : COMPACT_STRIDE;
        final int lastIndex = (SAMPLE_COUNT - 1) / stride * stride;
        long elapsed = playStart < 0 ? -1 : SystemClock.uptimeMillis() - playStart;
        boolean playing = elapsed >= 0 && elapsed < playDuration + PLAY_TAIL_MS
                && smoothFramesEnabled();
        float progress = playing ? Math.min(1f, elapsed / (float) playDuration) : 0f;
        float tail = playing ? Math.max(0f, elapsed - playDuration) / PLAY_TAIL_MS : 0f;
        float pulse = playing && !scope ? 1f + .23f * (1f - tail) : 1f;
        if (scope) {
            drawGrid(canvas, left, top, right, baseline);
        }

        float previousX = left;
        float previousY = curveBaseline - amplitude(displayed[0], pulse, yScale) * curveHeight;
        outline.rewind();
        outline.moveTo(previousX, previousY);
        for (int i = stride; i <= lastIndex; i += stride) {
            float x = left + waveWidth * i / (SAMPLE_COUNT - 1);
            float y = curveBaseline - amplitude(displayed[i], pulse, yScale) * curveHeight;
            outline.quadTo(previousX, previousY, (previousX + x) * .5f, (previousY + y) * .5f);
            previousX = x;
            previousY = y;
        }
        outline.lineTo(previousX, previousY);
        if (scope) {
            fill.set(outline);
            fill.lineTo(left + waveWidth, baseline);
            fill.lineTo(left, baseline);
            fill.close();
            paint.setStyle(Paint.Style.FILL);
            paint.setShader(fillGradient);
            canvas.drawPath(fill, paint);
            paint.setShader(null);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(dp(5));
            paint.setColor(ColorUtils.setAlphaComponent(accent, 40));
            canvas.drawPath(outline, paint);
        }
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeCap(Paint.Cap.ROUND);
        paint.setStrokeJoin(Paint.Join.ROUND);
        paint.setStrokeWidth(dp(scope ? 2 : 1.25f));
        paint.setColor(accent);
        canvas.drawPath(outline, paint);

        if (playing) {
            drawPlayhead(canvas, left, curveTop, curveBaseline, waveWidth, curveHeight,
                    progress, tail, pulse, yScale);
            postInvalidateOnAnimation();
        } else {
            playStart = -1;
        }
    }

    private void drawGrid(Canvas canvas, float left, float top, float right, float baseline) {
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(1f);
        paint.setColor(gridColor);
        for (int i = 0; i <= 8; i++) {
            float x = left + (right - left) * i / 8f;
            canvas.drawLine(x, top, x, baseline, paint);
        }
        for (int i = 0; i <= 4; i++) {
            float y = top + (baseline - top) * i / 4f;
            canvas.drawLine(left, y, right, y, paint);
        }
    }

    private void drawPlayhead(Canvas canvas, float left, float top, float baseline,
                              float width, float height, float progress, float tail,
                              float pulse, float yScale) {
        float samplePosition = progress * (SAMPLE_COUNT - 1);
        int index = Math.min(SAMPLE_COUNT - 2, (int) samplePosition);
        float sample = displayed[index] + (displayed[index + 1] - displayed[index])
                * (samplePosition - index);
        float x = left + progress * width;
        float y = baseline - amplitude(sample, pulse, yScale) * height;
        float visibility = 1f - tail;
        if (scope) {
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(dp(1));
            paint.setColor(ColorUtils.setAlphaComponent(accent, (int) (152 * visibility)));
            canvas.drawLine(x, top, x, baseline, paint);
            paint.setColor(ColorUtils.setAlphaComponent(accent, (int) (104 * visibility)));
            canvas.drawCircle(x, y, dp(5) + dp(11) * tail, paint);
        }
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(ColorUtils.setAlphaComponent(scope ? Color.WHITE : accent,
                (int) (255 * visibility)));
        canvas.drawCircle(x, y, dp(scope ? 3 : 1.75f), paint);
    }

    private static float amplitude(float sample, float pulse, float yScale) {
        final float norm = Math.max(0f, Math.min(1f, sample * pulse));
        // Soft lift: weak pulses keep a readable height instead of flattening at the baseline.
        final float value = (norm > 0f ? .2f + .8f * norm : 0f) * yScale;
        // A flat stretch still sits just above the baseline instead of merging with it.
        return Math.max(COMPACT_FLOOR * (yScale < 1f ? 1f : 0f), value);
    }
}
