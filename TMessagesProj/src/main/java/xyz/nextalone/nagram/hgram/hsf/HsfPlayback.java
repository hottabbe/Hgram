package xyz.nextalone.nagram.hgram.hsf;

import android.animation.ValueAnimator;
import android.graphics.Canvas;
import android.graphics.RectF;
import android.os.Build;

import org.telegram.messenger.LiteMode;
import org.telegram.messenger.SharedConfig;

import java.util.function.BooleanSupplier;

/** One finite, tap-initiated overlay per ChatActivity. The host owns the frame clock and clip. */
public final class HsfPlayback {
    static final long DURATION_MS = 1800;
    private HsfModule.Painter painter;
    private BooleanSupplier visible;
    private HsfMessage source;
    private long started;
    private Bubble bubble;

    /** Update the native bubble and report its current location in list coordinates. */
    public interface Bubble {
        void frame(HsfMessage source, float progress, RectF bounds);
    }

    public static boolean motionEnabled() {
        return SharedConfig.animationsEnabled() && LiteMode.isEnabled(LiteMode.FLAG_ANIMATED_STICKERS_CHAT)
                && (Build.VERSION.SDK_INT < 26 || ValueAnimator.areAnimatorsEnabled());
    }

    public boolean active() {
        return painter != null;
    }

    public boolean start(HsfMessage message, BooleanSupplier visible, long now) {
        return start(message, visible, null, now);
    }

    public boolean start(HsfMessage message, BooleanSupplier visible, Bubble bubble, long now) {
        if (!message.canPlay() || !visible.getAsBoolean()) return false;
        stop();
        try {
            painter = message.frame.dialogOverlay();
        } catch (RuntimeException invalid) {
            return false;
        }
        if (painter == null) return false;
        this.visible = visible;
        this.bubble = bubble;
        source = message;
        started = now;
        return true;
    }

    public void stop(HsfMessage message) {
        if (source == message) stop();
    }

    public void stop() {
        if (painter instanceof EffectAnimation animation) {
            if (bubble != null) bubble.frame(source, -1, animation.bounds);
            animation.release();
        }
        bubble = null;
        source = null;
        painter = null;
        visible = null;
    }

    HsfModule.Painter current(long now) {
        if (painter != null && (now < started || now - started >= durationMs() || !visible.getAsBoolean())) stop();
        return painter;
    }

    private long durationMs() {
        return painter instanceof EffectAnimation animation ? animation.durationMs() : DURATION_MS;
    }

    /** True requests one more frame. Nothing remains scheduled when the source goes away. */
    public boolean draw(Canvas canvas, int width, int top, int bottom, long now) {
        if (current(now) == null) return false;
        float progress = (now - started) / (float) durationMs();
        if (bubble != null && painter instanceof EffectAnimation animation) {
            animation.bounds.setEmpty();
            bubble.frame(source, progress, animation.bounds);
            animation.bounds.offset(0, -top);
            if (animation.bounds.isEmpty() || animation.bounds.bottom <= 0 || animation.bounds.top >= bottom - top) {
                stop();
                return false;
            }
        }
        if (!paint(painter, canvas, 0, top, width, bottom, progress)) stop();
        return painter != null;
    }

    static boolean paint(HsfModule.Painter painter, Canvas canvas, int left, int top, int right, int bottom, float progress) {
        if (painter == null || right <= left || bottom <= top) return false;
        int save = canvas.save();
        try {
            if (canvas.clipRect(left, top, right, bottom)) {
                canvas.translate(left, top);
                painter.draw(canvas, right - left, bottom - top, progress);
            }
            return true;
        } catch (RuntimeException invalid) {
            return false;
        } finally {
            canvas.restoreToCount(save);
        }
    }
}
