package xyz.nextalone.nagram.hgram.hsf;

import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffColorFilter;
import android.graphics.RectF;

import org.telegram.messenger.Emoji;
import org.telegram.messenger.NativeLoader;
import org.telegram.messenger.R;
import org.telegram.messenger.ResLottieMeta;
import org.telegram.ui.Components.CubicBezierInterpolator;
import org.telegram.ui.Components.RLottieDrawable;

import static org.telegram.messenger.AndroidUtilities.dp;
import static org.telegram.messenger.AndroidUtilities.dpf2;
import static xyz.nextalone.nagram.hgram.hsf.TextEffects.Effect;

/** One local animation per tap or preview. Only the host schedules frames. */
final class EffectAnimation implements HsfModule.Painter {
    private static final int[] COLORS = {0xffff5364, 0xffffc648, 0xff27c8ab, 0xff5daaff, 0xffb875ff, 0xffff76ac};
    private static final float PI = (float) Math.PI;
    final RectF bounds = new RectF();
    private final Paint brush = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path = new Path();
    private final Effect effect;
    private final Emoji.EmojiDrawable emoji, accent;
    private RLottieDrawable lottie;
    private float opacity;

    EffectAnimation(Effect effect) {
        this.effect = effect;
        brush.setStrokeCap(Paint.Cap.ROUND);
        emoji = localEmoji(effect.emoji);
        accent = switch (effect) {
            case SKULL -> localEmoji("👻");
            case HUG -> localEmoji(Effect.HEARTS.emoji);
            default -> null;
        };
        int resource = switch (effect) {
            case GIFT -> R.raw.premium_gift;
            case FIRE -> R.raw.fire_once;
            case METEORS -> R.raw.star_reaction_effect1;
            default -> 0;
        };
        if (resource != 0 && NativeLoader.loaded() && ResLottieMeta.find(resource) != ResLottieMeta.NOT_FOUND) {
            // Single frames decode asynchronously into RLottie's own buffers. No separate clock,
            // ImageLocation, disk cache, view callback or network-backed document.
            lottie = new RLottieDrawable(resource, dp(68), dp(68));
            if (effect == Effect.FIRE) {
                // Telegram ships fire_once as a white mask for the voice-message timer.
                lottie.setColorFilter(new PorterDuffColorFilter(effect.color, PorterDuff.Mode.SRC_IN));
            }
        }
    }

    private static Emoji.EmojiDrawable localEmoji(String code) {
        Emoji.EmojiDrawable result = Emoji.getEmojiDrawable(code);
        if (result != null) result.preload();
        return result;
    }

    int durationMs() {
        return effect.durationMs;
    }

    void release() {
        if (lottie != null) {
            lottie.recycle(true);
            lottie = null;
        }
    }

    static int palette(int i) { return COLORS[i % COLORS.length]; }
    private static float sin(float turns) { return (float) Math.sin(turns * 2 * PI); }
    private static float clamp(float p) { return Math.min(1, Math.max(0, p)); }
    private static float ease(float p) { return CubicBezierInterpolator.EASE_OUT.getInterpolation(clamp(p)); }

    private Paint fill(int color, float alpha) {
        brush.setColor(color);
        brush.setAlpha(Math.round(255 * clamp(opacity * alpha)));
        brush.setStyle(Paint.Style.FILL);
        return brush;
    }

    private Paint line(int color, float alpha, float size) {
        fill(color, alpha);
        brush.setStrokeWidth(size);
        brush.setStyle(Paint.Style.STROKE);
        return brush;
    }

    private void icon(Canvas c, Emoji.EmojiDrawable drawable, float x, float y, float size, float angle, float alpha) {
        if (drawable == null || size < 1 || alpha <= 0) return;
        int save = c.save();
        c.translate(x, y);
        c.rotate(angle);
        int radius = Math.max(1, Math.round(size / 2));
        drawable.setBounds(-radius, -radius, radius, radius);
        drawable.setAlpha(Math.round(255 * clamp(opacity * alpha)));
        try {
            drawable.draw(c);
        } finally {
            // Telegram's SimpleEmojiDrawable shares its Paint with normal message emoji.
            drawable.setAlpha(255);
            c.restoreToCount(save);
        }
    }

    private void animatedIcon(Canvas c, float y, float p) {
        if (lottie != null) {
            lottie.setProgress(p, true);
            lottie.setAlpha(Math.round(255 * opacity));
            lottie.setBounds(-35, Math.round(y) - 35, 35, Math.round(y) + 35);
            lottie.draw(c);
            if (lottie.hasBitmap()) return;
        }
        icon(c, emoji, 0, y, 45, 0, 1);
    }

    @Override public void draw(Canvas c, int width, int height, float p) {
        opacity = effect.visibility(p);
        if (bounds.isEmpty() || opacity <= 0) return;
        // Emit from the visible rim, keeping text, attribution and timestamp clear.
        float top = Math.max(0, bounds.top), bottom = Math.max(0, height - bounds.bottom);
        boolean above = top >= Math.min(dp(88), bottom);
        float room = above ? top : bottom;
        boolean left = bounds.left > width - bounds.right;
        float space = Math.max(0, left ? bounds.left : width - bounds.right);
        if (room < dp(8) && space < dp(12)) return;
        int save = c.save();
        if (space >= dp(120) || (room < dp(20) && space >= dp(12))) {
            // Prefer a roomy side gutter, where the effect will not cross neighboring text.
            float scale = Math.min(dpf2(1), Math.min(space / 190, height / 100f));
            float y = (Math.max(0, bounds.top) + Math.min(height, bounds.bottom)) / 2;
            y = Math.max(46 * scale, Math.min(height - 46 * scale, y));
            if (left) c.clipRect(0, 0, bounds.left, height);
            else c.clipRect(bounds.right, 0, width, height);
            c.translate(left ? bounds.left - 95 * scale : bounds.right + 95 * scale, y + 38 * scale);
            c.scale(scale, scale);
        } else {
            float scale = Math.min(dpf2(1), Math.min(room / 92f, width / 190f));
            float x = Math.max(95 * scale, Math.min(width - 95 * scale, bounds.centerX()));
            if (above) c.clipRect(0, 0, width, bounds.top);
            else c.clipRect(0, bounds.bottom, width, height);
            c.translate(x, above ? bounds.top : bounds.bottom + scale * 92);
            c.scale(scale, scale);
        }
        float pop = CubicBezierInterpolator.EASE_OUT_BACK.getInterpolation(clamp(p * durationMs() / 460));
        switch (effect) {
            case HEARTS:
                for (int i = 0; i < 10; i++) {
                    float t = (p * 1.65f + i * .29f) % 1;
                    float side = i % 2 == 0 ? -1 : 1;
                    icon(c, emoji, side * (14 + (24 + i * 7 % 43) * ease(t)), -9 - 67 * t,
                            12 + i % 4 * 3, side * (10 + 22 * t), sin(t * .5f));
                }
                icon(c, emoji, 4 * sin(p), -31 * pop, pop * (41 + 5 * sin(3 * p)), 8 * sin(2 * p), 1);
                break;
            case GIFT:
                confetti(c, p, 20, false);
                if (p < .65f) animatedIcon(c, -34 * pop, p / .65f);
                for (int i = 0; i < 7; i++) {
                    float t = (p * 1.8f + i * .23f) % 1;
                    float x = i * 47 % 119 - 59, y = -16 - (27 + i % 4 * 8) * t;
                    float light = clamp((p - .38f) * 5) * sin(t * .5f);
                    c.drawLine(x - 5, y, x + 5, y, line(0xffffb92e, light, 2.8f));
                    c.drawLine(x, y - 6, x, y + 6, line(0xffffde83, light, 2.8f));
                }
                break;
            case CONFETTI:
                confetti(c, p, 32, true);
                icon(c, emoji, -19, -25 * pop, 39 * pop, -20 + 20 * sin(2 * p), 1);
                break;
            case FIRE:
                for (int i = 0; i < 19; i++) {
                    float t = (i * .23f + 1.8f * p) % 1;
                    float dx = i * 31 % 91 - 45 + 5 * sin(i + t);
                    c.drawCircle(dx, -t * 79, 3.8f - t * 2.2f, fill(i % 2 == 0 ? 0xfffe5615 : 0xffffc22a, sin(t * .5f)));
                }
                animatedIcon(c, -26, p);
                break;
            case METEORS:
                animatedIcon(c, -30, p);
                for (int i = 0; i < 11; i++) {
                    float t = (i * .37f + p * 1.65f) % 1;
                    float dx = i * 41 % 170 - 42 - 84 * t, y = 81 * t - 77;
                    float light = sin(t * .5f);
                    c.drawLine(dx + 37, y - 29, dx, y, line(effect.color, .85f * light, 5));
                    c.drawLine(dx + 21, y - 17, dx, y, line(0xffffcc83, light, 2.6f));
                    c.drawCircle(dx, y, 3.5f, fill(0xfffff1ae, light));
                }
                break;
            case ICE:
                for (int i = 0; i < 13; i++) {
                    float t = (p * 1.1f + i * .29f) % 1;
                    float x = i * 37 % 155 - 77 + 6 * sin(t), y = -79 + t * 72;
                    float light = sin(t * .5f);
                    c.drawCircle(x, y, 5 + i % 4, fill(effect.color, .52f * light));
                    icon(c, emoji, x, y, 16 + i % 4 * 3, 240 * t, light);
                }
                break;
            case INK:
                float end = ease(p * 1.45f);
                path.rewind();
                for (int i = 0; i <= 36; i++) {
                    float t = end * i / 36;
                    float dx = -54 + 108 * t, y = -17 - 7 * sin(t * 2);
                    if (i == 0) path.moveTo(dx, y);
                    else path.lineTo(dx, y);
                }
                c.drawPath(path, line(effect.color, .95f, 6));
                c.drawPath(path, line(0xffcfbaff, .75f, 2));
                for (int i = 0; i < 8; i++) {
                    float t = clamp((p - .47f) * 2.4f);
                    c.drawCircle(54 + (i * 13 % 41 - 20) * t, -17 - (20 + i * 3) * t,
                            (1 + i % 4) * t, fill(effect.color, .95f));
                }
                icon(c, emoji, -42 + 108 * end, -35 - 7 * sin(end * 2), 42, sin(p) * 18, 1);
                break;
            case LAUGH:
                float bounce = Math.abs(sin(p * 2.4f)) * (1 - .5f * p);
                float faceY = -17 - 27 * bounce;
                icon(c, emoji, 0, faceY, pop * (41 + bounce * 8), 13 * sin(p * 4.8f), 1);
                for (int i = 0; i < 8; i++) {
                    float t = (i * .23f + p * 3.4f) % 1;
                    float side = i % 2 == 0 ? 1 : -1;
                    float dx = side * (13 + t * 39), y = faceY + t * (48 * t - 20);
                    c.drawLine(dx, y, dx + side * 3, y + 4 * t, line(0xff26bfff, 1 - t, 3.8f));
                }
                break;
            case SKULL:
                for (int i = 0; i < 4; i++) {
                    float t = (p * 1.1f + .24f * i) % 1;
                    icon(c, accent, (i % 2 == 0 ? -1 : 1) * (23 + t * 37), -t * 64,
                             24 + i * 2, sin(t) * 18, sin(t * .5f) * .9f);
                }
                icon(c, emoji, 0, -32 * pop + 6 * sin(2 * p), 45 * pop, 13 * sin(p), 1);
                break;
            case CLOWN:
                for (int i = 0; i < 5; i++) {
                    float t = p * 2.1f + i * .2f;
                    float x = 56 * sin(t), y = -38 + 28 * sin(t + .25f);
                    c.drawCircle(x, y, 6, fill(palette(i), 1));
                    c.drawCircle(x - 2, y - 2, 1.8f, fill(0xfffff5e1, .9f));
                }
                icon(c, emoji, 0, -29 * pop, 44 * pop, 24 * sin(3 * p), 1);
                break;
            case POPCORN:
                for (int i = 0; i < 15; i++) {
                    float t = (p * 1.9f + i * .13f) % 1;
                    float dx = (i % 2 == 0 ? 1 : -1) * (26 + i * 17 % 49) * t;
                    float y = -13 - (28 + i * 19 % 28) * sin(t * .5f) + 22 * t;
                    float light = sin(t * .5f);
                    c.drawCircle(dx, y, 5, fill(0xffe99422, light));
                    c.drawCircle(dx - 2, y - 2, 4.4f, fill(0xfffff3b2, light));
                    c.drawCircle(dx + 2, y - 1, 3.6f, fill(0xffffd964, light));
                }
                icon(c, emoji, 0, -23 * pop, 44 * pop, sin(5 * p) * 7, 1);
                break;
            case PEEK:
                float peek = ease(p * 4) * ease((1 - p) * 4);
                float look = sin(p * 1.7f) * 34;
                float eyeY = 9 - 38 * peek;
                float blink = Math.max(clamp(1 - Math.abs(p - .39f) * 24), clamp(1 - Math.abs(p - .72f) * 24));
                c.scale(1, 1 - .86f * blink, look, eyeY);
                icon(c, emoji, look, eyeY, 59, 9 * sin(p), 1);
                break;
            case STONE:
                float impact = clamp((p - .23f) * 1.7f);
                float drop = CubicBezierInterpolator.EASE_IN.getInterpolation(clamp(p / .23f));
                icon(c, emoji, 0, -74 + 50 * drop - Math.abs(sin(impact * 2)) * (1 - impact) * 9, 48, 0, 1);
                for (int i = 0; i < 12; i++) {
                    float dx = (i % 2 == 0 ? 1 : -1) * (10 + (29 + i * 13 % 49) * impact);
                    float y = -sin(impact * .5f) * (11 + i * 7 % 38);
                    float light = sin(impact * .5f);
                    c.drawRect(dx - 3, y - 3, dx + 4, y + 3, fill(effect.color, light));
                    c.drawLine(dx - 2, y - 2, dx + 1, y - 2, line(0xffd0dbe5, light, 1.6f));
                }
                break;
            case HUG:
                float close = ease(p * 2.5f);
                for (int i = 0; i < 6; i++) {
                    float t = clamp((p - i * .085f) * 1.8f);
                    float dx = (i % 2 == 0 ? -1 : 1) * (14 + 61 * (1 - ease(t)));
                    icon(c, accent, dx, -12 - 48 * sin(t * .5f), 18, 20 * sin(t), sin(t));
                }
                icon(c, emoji, 0, -29 * pop, (34 + 14 * close) * pop, sin(2 * p) * 7, 1);
                break;
        }
        c.restoreToCount(save);
    }

    private void confetti(Canvas c, float p, int count, boolean secondWave) {
        for (int i = 0; i < count; i++) {
            float delay = .027f * (i % 6) + (secondWave ? .29f * (i % 2) : 0);
            float t = (p - delay) * 1.52f;
            if (t <= 0 || t >= 1) continue;
            float dx = (i * 37 % 181 - 90) * ease(t);
            float y = -7 - (37 + i * 13 % 46) * sin(t * .5f) + t * 19;
            float turn = t * 2 + i * .37f;
            c.drawLine(dx, y, dx + 7 * sin(turn), y + 8 * sin(turn + .25f), line(palette(i), 1 - t * t, 3.8f));
        }
    }
}
