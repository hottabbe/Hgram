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
import org.telegram.messenger.UserConfig;
import org.telegram.ui.Components.AnimatedEmojiDrawable;
import org.telegram.ui.Components.CubicBezierInterpolator;
import org.telegram.ui.Components.RLottieDrawable;
import org.telegram.ui.Components.Reactions.AnimatedEmojiEffect;

import static org.telegram.messenger.AndroidUtilities.dp;
import static org.telegram.messenger.AndroidUtilities.dpf2;
import static xyz.nextalone.nagram.hgram.hsf.TextEffects.Effect;

/** One short, local animation per tap or preview. Only the host schedules frames. */
final class EffectAnimation implements HsfModule.Painter {
    private static final int[] COLORS = {0xffff5364, 0xffffc648, 0xff27c8ab, 0xff5daaff, 0xffb875ff, 0xffff76ac};
    private static final float PI = (float) Math.PI;
    final RectF bounds = new RectF();
    private final Paint brush = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path = new Path();
    private final Effect effect;
    private final Emoji.EmojiDrawable emoji, accent;
    private final AnimatedEmojiEffect burst;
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
        burst = effect == Effect.HEARTS ? heartBurst() : null;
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

    @SuppressWarnings("deprecation") // The document-less constructor is intentional.
    private static AnimatedEmojiEffect heartBurst() {
        AnimatedEmojiDrawable heart = new AnimatedEmojiDrawable(
                AnimatedEmojiDrawable.CACHE_TYPE_ALERT_STANDARD_EMOJI, UserConfig.selectedAccount);
        heart.setupEmojiThumb(Effect.HEARTS.emoji);
        // Use Telegram's short particle burst only. showGeneric would resolve a reaction pack.
        return AnimatedEmojiEffect.createFrom(heart, false, false);
    }

    void release() {
        if (lottie != null) {
            lottie.recycle(true);
            lottie = null;
        }
        // The burst is driven directly by draw(); it never attaches to a View.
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
            lottie.setBounds(-34, (int) y - 34, 34, (int) y + 34);
            lottie.draw(c);
            if (lottie.hasBitmap()) return;
        }
        icon(c, emoji, 0, y, 34, 0, 1);
    }

    @Override public void draw(Canvas c, int width, int height, float p) {
        if (bounds.isEmpty() || p <= 0 || p >= 1) return;
        // Emit from the visible rim, keeping text, attribution and timestamp clear.
        boolean above = bounds.top >= Math.min(dp(58), height - bounds.bottom);
        float room = above ? bounds.top : height - bounds.bottom;
        int save = c.save();
        if (room < dp(20)) {
            // A long message can span the viewport. Use the wider side margin in that case.
            boolean left = bounds.left > width - bounds.right;
            float space = Math.max(0, left ? bounds.left : width - bounds.right);
            float scale = Math.min(dpf2(1), Math.min(space / 156, height / 90f));
            if (left) c.clipRect(0, 0, bounds.left, height);
            else c.clipRect(bounds.right, 0, width, height);
            c.translate(left ? space / 2 : width - space / 2, height * .5f + 33 * scale);
            c.scale(scale, scale);
        } else {
            float scale = Math.min(dpf2(1), Math.min(room / 66f, width / 190f));
            float x = Math.max(64 * scale, Math.min(width - 64 * scale, bounds.centerX()));
            if (above) c.clipRect(0, 0, width, bounds.top + dp(3));
            else c.clipRect(0, bounds.bottom - dp(3), width, height);
            c.translate(x, above ? bounds.top : bounds.bottom + scale * 66);
            c.scale(scale, scale);
        }
        opacity = clamp(p * 9) * clamp((1 - p) * 5);
        float pop = CubicBezierInterpolator.EASE_OUT_BACK.getInterpolation(clamp(p * 4));
        switch (effect) {
            case HEARTS:
                burst.setBounds(-74, -80, 74, 14);
                burst.draw(c);
                icon(c, emoji, 4 * sin(p), -31 * pop, pop * (29 + 4 * sin(3 * p)), 8 * sin(2 * p), 1);
                break;
            case GIFT:
                confetti(c, p, 16);
                animatedIcon(c, -31 * pop, p);
                break;
            case CONFETTI:
                icon(c, emoji, -16, -16 * pop, 28 * pop, -20 + 20 * sin(2 * p), 1);
                confetti(c, p, 34);
                break;
            case FIRE:
                for (int i = 0; i < 19; i++) {
                    float t = (i * .23f + 1.8f * p) % 1;
                    float dx = i * 31 % 91 - 45 + 5 * sin(i + t);
                    c.drawCircle(dx, -t * 74, 2.4f - t * 1.5f, fill(i % 2 == 0 ? 0xfffe5615 : 0xffffc22a, 1 - t));
                }
                animatedIcon(c, -26, p);
                break;
            case METEORS:
                animatedIcon(c, -30, p);
                for (int i = 0; i < 11; i++) {
                    float t = (i * .37f + p * 1.65f) % 1;
                    float dx = i * 41 % 170 - 42 - 84 * t, y = 81 * t - 77;
                    c.drawLine(dx + 29, y - 23, dx, y, line(effect.color, .55f, 4));
                    c.drawLine(dx + 15, y - 12, dx, y, line(0xffffcc83, .96f, 1.8f));
                    c.drawCircle(dx, y, 2.3f, fill(0xfffff1ae, 1));
                }
                break;
            case ICE:
                for (int i = 0; i < 13; i++) {
                    float t = (p * 1.1f + i * .29f) % 1;
                    icon(c, emoji, i * 37 % 155 - 77 + 6 * sin(t), -76 + t * 80,
                            12 + i % 4 * 3, 240 * t, clamp((1 - t) * 4));
                }
                break;
            case INK:
                float end = ease(p * 1.65f);
                path.rewind();
                for (int i = 0; i <= 36; i++) {
                    float t = end * i / 36;
                    float dx = -54 + 108 * t, y = -17 - 7 * sin(t * 2);
                    if (i == 0) path.moveTo(dx, y);
                    else path.lineTo(dx, y);
                }
                c.drawPath(path, line(effect.color, .9f, 4));
                for (int i = 0; i < 8; i++) {
                    float t = clamp((p - .47f) * 2.4f);
                    c.drawCircle(54 + (i * 13 % 41 - 20) * t, -17 - (20 + i * 3) * t,
                            (1 + i % 4) * t, fill(effect.color, .95f));
                }
                icon(c, emoji, -42 + 108 * end, -31 - 7 * sin(end * 2), 36, sin(p) * 18, 1);
                break;
            case LAUGH:
                float bounce = Math.abs(sin(p * 1.7f)) * (1 - .5f * p);
                float faceY = -17 - 27 * bounce;
                icon(c, emoji, 0, faceY, pop * (34 + bounce * 8), 13 * sin(p * 3.4f), 1);
                for (int i = 0; i < 8; i++) {
                    float t = (i * .23f + p * 3.4f) % 1;
                    float side = i % 2 == 0 ? 1 : -1;
                    float dx = side * (13 + t * 39), y = faceY + t * (48 * t - 20);
                    c.drawLine(dx, y, dx + side * 3, y + 4 * t, line(0xff26bfff, 1 - t, 3.8f));
                }
                break;
            case SKULL:
                for (int i = 0; i < 4; i++) {
                    float t = clamp(p * 1.35f - .11f * i);
                    icon(c, accent, (i % 2 == 0 ? -1 : 1) * (23 + t * 37), -t * 64,
                            21 + i * 2, sin(t) * 18, (1 - t) * .8f);
                }
                icon(c, emoji, 0, -27 * pop + 6 * sin(2 * p), 36 * pop, 13 * sin(p), 1);
                break;
            case CLOWN:
                for (int i = 0; i < 5; i++) {
                    float t = p * 1.6f + i * .2f;
                    c.drawCircle(40 * sin(t), -30 + 24 * sin(t + .25f), 4, fill(palette(i), 1));
                }
                icon(c, emoji, 0, -29 * pop, 36 * pop, 24 * sin(3 * p), 1);
                break;
            case POPCORN:
                for (int i = 0; i < 15; i++) {
                    float t = (p * 1.9f + i * .13f) % 1;
                    float dx = (i % 2 == 0 ? 1 : -1) * (26 + i * 17 % 49) * t;
                    float y = -13 - (28 + i * 19 % 28) * sin(t * .5f) + 22 * t;
                    c.drawCircle(dx, y, 4, fill(0xffe99422, 1));
                    c.drawCircle(dx - 2, y - 2, 3.4f, fill(0xfffff3b2, 1));
                    c.drawCircle(dx + 2, y - 1, 2.6f, fill(0xffffd964, 1));
                }
                icon(c, emoji, 0, -16 * pop, 35 * pop, sin(5 * p) * 7, 1);
                break;
            case PEEK:
                float peek = ease(p * 4) * ease((1 - p) * 4);
                float look = sin(p * 1.5f) * 31;
                c.scale(1, 1 - .86f * clamp(1 - Math.abs(p - .52f) * 20), look, -16);
                icon(c, emoji, look, 16 - 34 * peek, 48, 9 * sin(p), 1);
                break;
            case STONE:
                float impact = clamp((p - .31f) * 1.9f);
                float drop = CubicBezierInterpolator.EASE_IN.getInterpolation(clamp(p / .31f));
                icon(c, emoji, 0, -66 + 47 * drop - Math.abs(sin(impact * 2)) * (1 - impact) * 4, 39, 0, 1);
                for (int i = 0; i < 12; i++) {
                    float dx = (i % 2 == 0 ? 1 : -1) * (10 + (29 + i * 13 % 49) * impact);
                    float y = -sin(impact * .5f) * (11 + i * 7 % 21);
                    c.drawRect(dx - 2, y - 2, dx + 3, y + 2, fill(effect.color, sin(impact * .5f)));
                }
                break;
            case HUG:
                float close = ease(p * 2.5f);
                for (int i = 0; i < 6; i++) {
                    float t = clamp((p - i * .042f) * 1.7f);
                    float dx = (i % 2 == 0 ? -1 : 1) * (14 + 61 * (1 - ease(t)));
                    icon(c, accent, dx, -9 - 39 * sin(t * .5f), 15, 20 * sin(t), 1 - t);
                }
                icon(c, emoji, 0, -26 * pop, (28 + 12 * close) * pop, sin(2 * p) * 7, 1);
                break;
        }
        c.restoreToCount(save);
    }

    private void confetti(Canvas c, float p, int count) {
        for (int i = 0; i < count; i++) {
            float t = clamp((p - .037f * (i % 6)) * 1.25f);
            float dx = (i * 37 % 181 - 90) * ease(t);
            float y = -4 - (32 + i * 13 % 45) * sin(t * .5f) + t * 14;
            float turn = t * 2 + i * .37f;
            c.drawLine(dx, y, dx + 5 * sin(turn), y + 6 * sin(turn + .25f), line(palette(i), 1 - t * t, 3));
        }
    }
}
