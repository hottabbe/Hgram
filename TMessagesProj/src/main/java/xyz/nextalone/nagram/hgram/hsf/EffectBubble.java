package xyz.nextalone.nagram.hgram.hsf;

import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.text.Layout;
import android.text.StaticLayout;
import android.text.TextPaint;
import android.text.TextUtils;

import org.telegram.messenger.Emoji;
import org.telegram.messenger.LocaleController;
import org.telegram.messenger.MessageObject;
import org.telegram.messenger.R;
import org.telegram.ui.ActionBar.MessageDrawable;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Components.StaticLayoutEx;

import static org.telegram.messenger.AndroidUtilities.dp;
import static org.telegram.messenger.AndroidUtilities.dpf2;
import static xyz.nextalone.nagram.hgram.hsf.TextEffects.Effect;

/** The chat and the picker paint the same text and decoration. The host still draws Telegram's
 * actual bubble (including theme gradients, tail, pinned corners and selection) and metadata. */
final class EffectBubble {
    final RectF bounds = new RectF();
    final boolean wrapped;
    final Effect effect;
    final String text;
    private final Paint brush = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path = new Path();
    private StaticLayout layout;
    private float opacity;
    int width, height;
    float progress = -1;

    EffectBubble(Effect effect, String draft, boolean open) {
        this.effect = effect;
        wrapped = effect == Effect.GIFT && !open;
        // A closed gift never shapes, measures, draws or exposes the hidden text to accessibility.
        text = wrapped || draft == null ? "" : draft;
    }

    String description() {
        return wrapped ? LocaleController.getString(R.string.HsfOpenGift) : text;
    }

    void measure(int maxWidth, TextPaint paint, boolean preview) {
        bounds.setEmpty();
        maxWidth = Math.max(1, maxWidth);
        if (wrapped) {
            width = Math.min(maxWidth, dp(136));
            height = dp(50);
            return;
        }
        CharSequence body = Emoji.replaceEmoji(text, paint.getFontMetricsInt(), true);
        width = Math.min(maxWidth, text.isEmpty() ? dp(84) : Math.max(1, (int) Math.ceil(Layout.getDesiredWidth(body, paint))));
        layout = preview
                ? StaticLayoutEx.createStaticLayout2(body, paint, width, Layout.Alignment.ALIGN_NORMAL,
                        1f, 0, true, TextUtils.TruncateAt.END, width, 3)
                : MessageObject.makeStaticLayout(body, paint, width, 1f, 0, false);
        height = layout.getHeight();
    }

    int lastLineWidth() {
        return layout == null ? width : (int) Math.ceil(layout.getLineRight(layout.getLineCount() - 1));
    }

    boolean hasRtl() {
        return layout != null && layout.getParagraphDirection(layout.getLineCount() - 1) < 0;
    }

    void drawText(Canvas canvas, int x, int y, boolean out, Theme.ResourcesProvider theme) {
        if (wrapped) {
            // Compact incoming rows have no MessageDrawable.
            if (bounds.isEmpty()) {
                int save = canvas.save();
                canvas.clipRect(x, y, x + width, y + height);
                opacity = 1;
                ribbon(canvas, x, y, width, height);
                canvas.restoreToCount(save);
            }
            return;
        }
        layout.getPaint().setColor(Theme.getColor(out ? Theme.key_chat_messageTextOut : Theme.key_chat_messageTextIn, theme));
        int save = canvas.save();
        canvas.translate(x, y);
        layout.draw(canvas);
        canvas.restoreToCount(save);
    }

    private Paint fill(int color, float alpha) {
        brush.setStyle(Paint.Style.FILL);
        brush.setColor(color);
        brush.setAlpha(Math.min(255, Math.max(0, Math.round(alpha * opacity))));
        return brush;
    }

    private Paint line(int color, float alpha, float thickness) {
        fill(color, alpha);
        brush.setStyle(Paint.Style.STROKE);
        brush.setStrokeWidth(dpf2(thickness));
        brush.setStrokeCap(Paint.Cap.ROUND);
        return brush;
    }

    void drawBackground(Canvas canvas, MessageDrawable background, float alpha) {
        bounds.set(background.getBounds());
        if (bounds.isEmpty() || alpha <= 0) return;
        Path contour = background.makePath();
        int save = canvas.save();
        canvas.clipPath(contour);
        opacity = alpha;
        float p = Math.max(0, progress);
        float pulse = (float) Math.sin(Math.PI * p);
        int color = effect.color;
        canvas.drawPath(contour, fill(color, wrapped ? 53 : 12 + 19 * pulse));
        canvas.drawPath(contour, line(color, 122 + 72 * pulse, 2.4f + 2.6f * pulse));
        float x = bounds.left, y = bounds.top, w = bounds.width(), h = bounds.height();
        if (wrapped) {
            ribbon(canvas, x, y, w, h);
        } else {
            canvas.translate(x, y);
            // Ornament stays near the rim, under the unmodified text, names, time and checks.
            decorate(canvas, w, h, p, pulse);
        }
        canvas.restoreToCount(save);
    }

    private void ribbon(Canvas canvas, float left, float top, float w, float h) {
        int save = canvas.save();
        canvas.translate(left, top);
        float x = w * .39f, y = h * .49f, r = Math.min(dp(16), Math.min(w, h) * .24f);
        for (int i = 0; i < 12; i++) {
            float start = (i - 1) * w / 10;
            canvas.drawLine(start, h, start + h * .45f, 0, line(0xffffb92e, 61, 6));
        }
        canvas.drawRect(0, y - dp(5), w, y + dp(5), fill(0xffed385d, 170));
        canvas.drawRect(x - dp(6), 0, x + dp(6), h, fill(0xffd62155, 190));
        canvas.drawLine(x - dp(3), 0, x - dp(3), h, line(0xffffcf7d, 218, 1.5f));
        canvas.translate(x, y);
        for (int i = 0; i < 2; i++) {
            canvas.scale(-1, 1);
            path.rewind();
            path.moveTo(0, 0);
            path.cubicTo(r, -r * 1.85f, r * 2.2f, r * .28f, 0, 0);
            canvas.drawPath(path, fill(0xffef3657, 245));
            canvas.drawPath(path, line(0xffffd477, 255, 2.5f));
            canvas.drawLine(0, 0, r * .7f, r * .67f, line(0xffcb1746, 248, 5));
        }
        canvas.drawCircle(0, 0, r * .33f, fill(0xffffd86a, 255));
        canvas.restoreToCount(save);
    }

    private void decorate(Canvas c, float w, float h, float p, float pulse) {
        int color = effect.color;
        float d = dpf2(1);
        float wave = (float) Math.sin(6 * Math.PI * p);
        switch (effect) {
            case HEARTS:
                // Two beats ripple in from both ends.
                for (int i = 0; i < 4; i++) {
                    float radius = d * (5 + i * 6) + w * .32f * pulse * (.72f + .28f * wave);
                    c.drawCircle(0, h * .56f, radius, line(color, 85 - i * 15, 2));
                    c.drawCircle(w, h * .44f, radius, line(color, 85 - i * 15, 2));
                }
                break;
            case GIFT:
            case METEORS:
                for (int i = 0; i < 7; i++) {
                    float start = w * ((i * .17f + p) % 1f);
                    float length = d * (6 + i % 3 * 3);
                    c.drawLine(start, h, start + length, h - length, line(color, 68, 1.5f));
                    c.drawCircle(w - start, d * (4 + i % 4), d * 1.4f, fill(0xffffbb45, 205));
                }
                if (effect == Effect.GIFT) {
                    float x = (w + h) * p - h;
                    c.drawLine(x, h, x + h, 0, line(0xffffd15b, 82 * pulse, 12));
                }
                break;
            case FIRE:
            case ICE:
                boolean ice = effect == Effect.ICE;
                int count = Math.max(6, Math.min(42, Math.round(w / (10 * d))));
                float step = w / count;
                for (int i = 0; i < count; i++) {
                    float x = i * step;
                    float reach = (6 + i * 7 % 6 + pulse * (6 + 4 * (float) Math.sin(i + p * 21))) * d;
                    path.rewind();
                    path.moveTo(x, ice ? 0 : h);
                    if (ice) {
                        path.lineTo(x + step * .34f, reach);
                        path.lineTo(x + step, 0);
                    } else {
                        path.quadTo(x, h - reach * .65f, x + step * .72f, h - reach);
                        path.quadTo(x + step * .48f, h - reach * .52f, x + step, h);
                    }
                    c.drawPath(path, fill(i % 2 == 0 ? color : ice ? 0xff9aeeff : 0xffffc12e, 109));
                }
                break;
            case INK:
            case SKULL:
                for (int i = 0; i < 14; i++) {
                    float radius = d * (5 + i % 5 + pulse * (8 + 4 * wave));
                    c.drawCircle(w * ((i * 13 % 15) / 15f), i % 2 == 0 ? 0 : h, radius,
                            fill(i % 3 == 0 ? 0xff29203b : color, effect == Effect.INK ? 77 : 45));
                }
                break;
            case CONFETTI:
            case CLOWN:
            case POPCORN:
                for (int i = 0; i < 24; i++) {
                    float x = (i + .5f) * w / 24;
                    float y = i % 2 == 0 ? 0 : h;
                    int tint = effect == Effect.POPCORN ? (i % 3 == 0 ? 0xffea2939 : 0xffffcc39)
                            : EffectAnimation.palette(i);
                    float reach = d * (7 + pulse * (2 + 2 * wave));
                    if (effect == Effect.CLOWN) c.drawCircle(x, y, reach, fill(tint, 118));
                    else c.drawLine(x, y, x + d * (i % 3 - 1) * 3, y == 0 ? reach : y - reach, line(tint, 177, 2.8f));
                }
                break;
            case LAUGH:
            case HUG:
                float span = w * (.12f + pulse * .32f);
                for (int i = 0; i < 2; i++) {
                    int save = c.save();
                    if (i == 1) c.scale(-1, 1, w / 2, h / 2);
                    path.rewind();
                    path.moveTo(0, h * .1f);
                    path.quadTo(0, h, span, h - d * (5 + wave * 2));
                    c.drawPath(path, line(i == 1 && effect == Effect.LAUGH ? 0xff29bdff : color, 121, 5));
                    c.restoreToCount(save);
                }
                break;
            case PEEK:
                float center = w * (.5f + .38f * wave * pulse);
                c.drawCircle(center, 0, d * 9, fill(color, 95));
                c.drawCircle(center, h, d * 9, fill(color, 95));
                c.drawLine(center, 0, center, h, line(color, 50 * pulse, 15));
                break;
            case STONE:
                for (int i = 0; i < 5; i++) {
                    float x = w * (i + .5f) / 5;
                    float depth = d * (7 + 7 * pulse);
                    path.rewind();
                    path.moveTo(x, 0);
                    path.lineTo(x - d * 4, depth);
                    path.lineTo(x + d, depth * .7f);
                    path.lineTo(x + d * 3, depth * 1.35f);
                    c.drawPath(path, line(0xff657482, 100, 1.3f));
                }
                break;
        }
    }
}
