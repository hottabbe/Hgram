package xyz.nextalone.nagram.hgram.hsf;

import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.text.Layout;
import android.text.StaticLayout;
import android.text.TextPaint;
import android.text.TextUtils;

import androidx.core.graphics.ColorUtils;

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
    private int bubbleColor, rimColor;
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
        if (bounds.isEmpty()) {
            // Bubbleless compact rows still get a stationary accent in the text gutter.
            opacity = 1;
            float activity = effect.visibility(progress);
            float edge = x - dpf2(5);
            canvas.drawLine(edge, y + dpf2(3), edge, y + Math.min(height - dpf2(3), dpf2(25)),
                    line(effect.color, 196 + 54 * activity, 2.4f + activity));
        }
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
        float activity = effect.visibility(progress);
        boolean material = switch (effect) {
            case ICE, INK, PEEK, STONE -> true;
            default -> false;
        };
        // Bias the rim toward contrast on both light and dark bubbles, leaving the theme's
        // message text, gradient and contrast through the center substantially unchanged.
        int base = background.getPaint().getColor() | 0xff000000;
        if (bubbleColor != base) {
            bubbleColor = base;
            boolean light = ColorUtils.calculateLuminance(base) > .42;
            rimColor = ColorUtils.blendARGB(effect.color, light ? 0xff241930 : 0xfff0f3ff, .23f);
        }
        canvas.drawPath(contour, fill(effect.color, wrapped ? 58 : 9 + 12 * activity));
        canvas.drawPath(contour, line(rimColor, (material || wrapped ? 223 : 139) + 32 * activity,
                (material || wrapped ? 4.3f : 2.5f) + 2 * activity));
        float x = bounds.left, y = bounds.top, w = bounds.width(), h = bounds.height();
        if (wrapped) {
            ribbon(canvas, x, y, w, h);
        } else {
            canvas.translate(x, y);
            // Ornament stays near the rim, under the unmodified text, names, time and checks.
            if (effect == Effect.FIRE) canvas.clipRect(0, h - dpf2(9), w, h);
            else canvas.clipRect(0, 0, w, dpf2(9));
            decorate(canvas, w, h, activity, rimColor);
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

    private void decorate(Canvas c, float w, float h, float activity, int rim) {
        int color = effect.color;
        float d = dpf2(1);
        // Keep the artwork in shallow edge bands, including on short/one-line messages.
        float depth = Math.min(h * .22f, d * (7.5f + 2 * activity));
        float wave = activity * (float) Math.sin(6 * Math.PI * Math.max(0, progress));
        switch (effect) {
            case HEARTS:
                for (int i = 0; i < 3; i++) {
                    float x = w * (.34f + .16f * i), y = d * 3.5f;
                    float r = d * (2.6f + .65f * wave);
                    path.rewind();
                    path.moveTo(x, y + r * 1.65f);
                    path.cubicTo(x - r * 2.3f, y, x - r * .8f, y - r, x, y);
                    path.cubicTo(x + r * .8f, y - r, x + r * 2.3f, y, x, y + r * 1.65f);
                    c.drawPath(path, fill(rim, 155 + 87 * activity));
                }
                break;
            case GIFT:
                // Gold foil remains on the edge after the paper has opened.
                for (int i = 0; i < 7; i++) {
                    float x = w * (i + 1) / 8;
                    c.drawLine(x - d * 2, depth, x + d * 2, d * 2, line(rim, 135 + 80 * activity, 2));
                    c.drawCircle(x + d * 2, d * 4, d * 1.5f, fill(0xffffbb45, 229));
                }
                break;
            case METEORS:
                for (int i = 0; i < 7; i++) {
                    float x = w * ((i * .135f + .09f + wave * .07f) % 1f);
                    c.drawLine(x + d * 8, d * 2, x, depth, line(rim, 153 + 75 * activity, 2.8f));
                    c.drawCircle(x, depth * .78f, d * 1.35f, fill(0xffffbf64, 224));
                }
                break;
            case FIRE:
            case ICE:
                boolean ice = effect == Effect.ICE;
                int count = Math.max(4, Math.min(28, Math.round(w / (12 * d))));
                float step = w / count;
                for (int i = 0; i < count; i++) {
                    float x = i * step;
                    float reach = depth * (.63f + (i * 3 % 5) * .075f + wave * .06f * (i % 2 == 0 ? 1 : -1));
                    path.rewind();
                    path.moveTo(x, ice ? 0 : h);
                    if (ice) {
                        path.lineTo(x + step * .38f, reach);
                        path.lineTo(x + step, 0);
                    } else {
                        path.quadTo(x, h - reach * .65f, x + step * .72f, h - reach);
                        path.quadTo(x + step * .48f, h - reach * .52f, x + step, h);
                    }
                    c.drawPath(path, fill(i % 2 == 0 ? rim : ice ? 0xff79deff : 0xffffaf30, 182 + activity * 47));
                    if (ice) {
                        c.drawLine(x + step * .38f, reach, x + step * .57f, d,
                                line(0xffe6faff, 220, 1));
                    }
                }
                break;
            case INK:
                for (int i = 0; i < 8; i++) {
                    float x = w * (i + 1) / 9;
                    float y = d * 2.5f;
                    float r = depth * (.36f + (i % 3) * .12f);
                    c.drawOval(x - r * 1.6f, y - r, x + r * 1.6f, y + r, fill(rim, 194 + activity * 53));
                    c.drawCircle(x + r * 1.35f, y + r * .8f, d * 1.2f, fill(color, 218));
                }
                break;
            case SKULL:
                for (int i = 0; i < 4; i++) {
                    float x = w * (2 * i + 1) / 8;
                    c.drawOval(x - d * 9, d * 1.5f, x + d * 9, depth, fill(rim, 87 + 66 * activity));
                    c.drawOval(x - d * 5 + wave * d, d * 1.5f, x + d * 5 + wave * d, depth * .77f,
                            fill(0xffe0cfff, 154));
                }
                break;
            case CONFETTI:
            case CLOWN:
            case POPCORN:
                int marks = Math.max(5, Math.min(16, Math.round(w / (11 * d))));
                for (int i = 0; i < marks; i++) {
                    float x = (i + .5f) * w / marks;
                    int tint = EffectAnimation.palette(i);
                    if (effect == Effect.CLOWN) {
                        float y = depth * .58f + d * wave;
                        c.drawCircle(x, y, d * (2.4f + .8f * (i % 2)), fill(tint, 179 + 58 * activity));
                        c.drawCircle(x - d, y - d, d * .8f, fill(0xfffff2e7, 199));
                    } else if (effect == Effect.POPCORN) {
                        c.drawRect(x - d * 2, d * 2, x + d * 2, depth, fill(i % 2 == 0 ? rim : 0xffea3744, 179));
                        c.drawCircle(x, depth * .72f, d * 2.4f, fill(0xffffd858, 166 + 68 * activity));
                    } else {
                        c.drawLine(x, depth * .44f, x + d * (i % 3 - 1) * 3, depth * .83f,
                                line(tint, 188 + 45 * activity, 2.9f));
                    }
                }
                break;
            case LAUGH:
                for (int i = 0; i < 5; i++) {
                    float x = w * (i + 1) / 6;
                    c.drawLine(x + d, d * 3, x - d, depth * (.82f + wave * .1f), line(0xff28acdf, 226, 2.8f));
                    c.drawCircle(x + d * 3.5f, d * 3.5f, d * 1.25f, fill(rim, 184));
                }
                break;
            case HUG:
                for (int i = 0; i < 2; i++) {
                    float start = w * (i == 0 ? .15f : .85f);
                    float end = w * (i == 0 ? .48f : .52f);
                    path.rewind();
                    path.moveTo(start, d * 2);
                    path.quadTo((start + end) / 2, depth * 1.45f, end, depth * .54f);
                    c.drawPath(path, line(i == 0 ? rim : 0xffa581f2, 179 + 61 * activity, 3.2f));
                }
                break;
            case PEEK:
                float center = w * (.5f + .21f * wave);
                for (int i = -1; i <= 1; i += 2) {
                    float x = center + i * d * 5.2f;
                    c.drawOval(x - d * 4.9f, d * 2, x + d * 4.9f, depth, fill(rim, 226));
                    c.drawOval(x - d * 3.8f, d * 2.7f, x + d * 3.8f, depth - d * .7f,
                            fill(0xfff3f8ff, 245));
                    c.drawCircle(x + d * (1 + 1.75f * wave), (depth + d * 2) / 2, d * 1.35f, fill(0xff253d59, 246));
                }
                break;
            case STONE:
                for (int i = 0; i < 5; i++) {
                    float x = w * (i + .5f) / 5;
                    path.rewind();
                    path.moveTo(x, d * 2);
                    path.lineTo(x - d * 4, depth * .77f);
                    path.lineTo(x + d, depth * .57f);
                    path.lineTo(x + d * 5, depth);
                    c.drawPath(path, line(0xffc7d2de, 209, 3.2f));
                    c.drawPath(path, line(rim, 238, 1.5f));
                }
                break;
        }
    }
}
