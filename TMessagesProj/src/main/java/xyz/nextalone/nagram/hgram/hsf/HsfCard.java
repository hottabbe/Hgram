package xyz.nextalone.nagram.hgram.hsf;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.text.Layout;
import android.text.StaticLayout;
import android.text.TextPaint;
import android.text.TextUtils;
import android.view.MotionEvent;
import android.view.ViewConfiguration;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.LocaleController;
import org.telegram.messenger.R;
import org.telegram.ui.ActionBar.MessageDrawable;
import org.telegram.ui.ActionBar.Theme;

import static org.telegram.messenger.AndroidUtilities.dp;

/** Cell-local replacement for the message text layout. The shared MessageObject stays intact. */
public final class HsfCard {
    public final HsfMessage source;
    private final EffectBubble effect;
    private final TextPaint paint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final String description, header;
    private HsfModule.Painter inline, overlay;
    private StaticLayout body;
    private int maxWidth, width, left, top, height, headerHeight;
    private float density;
    private String title;
    private boolean drawn, pressed;
    private long downTime;
    private float downX, downY;

    public HsfCard(HsfMessage source) {
        this(source, false);
    }

    public HsfCard(HsfMessage source, boolean giftOpen) {
        this.source = source;
        TextEffects.Effect choice = source.frame.effect();
        if (choice != null) {
            effect = new EffectBubble(choice, source.frame.text, giftOpen);
            description = effect.description();
            header = null;
            return;
        }
        effect = null;
        String label = LocaleController.getString(source.frame.module.label);
        description = TextUtils.isEmpty(source.frame.text) ? label : label + "\n" + source.frame.text;
        header = interactive() ? LocaleController.formatString(R.string.HsfPlay, label) : label;
        try {
            inline = source.frame.inline();
            overlay = source.frame.messageOverlay();
        } catch (RuntimeException invalid) {
            inline = overlay = null;
        }
    }

    public boolean interactive() {
        return source.canPlay();
    }

    public boolean wrapped() {
        return effect != null && effect.wrapped;
    }

    public boolean hasRtl() {
        return effect != null && effect.hasRtl();
    }

    public void drawBackground(Canvas canvas, MessageDrawable background, float alpha) {
        if (effect != null) effect.drawBackground(canvas, background, alpha);
    }

    public void frame(float progress, RectF bounds, float x, float y) {
        if (effect == null) return;
        effect.progress = progress;
        bounds.set(effect.bounds);
        if (bounds.isEmpty()) bounds.set(left, top, left + width, top + height);
        else bounds.offset(0, top - textTop);
        bounds.offset(x, y);
    }

    public String description() {
        return description;
    }

    public int width() {
        return width;
    }

    public int height() {
        return height;
    }

    public int lastLineWidth() {
        if (effect != null) return effect.lastLineWidth();
        return body == null ? width : (int) Math.ceil(body.getLineRight(body.getLineCount() - 1));
    }

    public boolean needsLayout() {
        return height == 0 || density != AndroidUtilities.density
                || paint.getTextSize() != Theme.chat_msgTextPaint.getTextSize()
                || paint.getTypeface() != Theme.chat_msgTextPaint.getTypeface();
    }

    public int measure(int availableWidth) {
        if (maxWidth == availableWidth && !needsLayout()) return height;
        drawn = pressed = false;
        maxWidth = availableWidth;
        density = AndroidUtilities.density;
        paint.set(Theme.chat_msgTextPaint);
        if (effect != null) {
            effect.measure(maxWidth, paint, false);
            width = effect.width;
            headerHeight = height = effect.height;
            return height;
        }
        String text = source.frame.text;
        int icon = inline == null ? 0 : dp(48);
        float desired = Math.max(dp(120), paint.measureText(header) + icon);
        if (!TextUtils.isEmpty(text)) desired = Math.max(desired, Layout.getDesiredWidth(text, paint));
        width = Math.max(1, Math.min(maxWidth, (int) Math.ceil(desired)));
        title = TextUtils.ellipsize(header, paint, Math.max(1, width - icon), TextUtils.TruncateAt.END).toString();
        headerHeight = Math.max(dp(48), (int) Math.ceil(paint.descent() - paint.ascent()));
        if (!TextUtils.isEmpty(text)) {
            body = new StaticLayout(text, paint, width, Layout.Alignment.ALIGN_NORMAL, 1f, 0, false);
        }
        height = headerHeight + (body == null ? 0 : body.getHeight() + dp(4));
        return height;
    }

    private int textTop;

    /** The cell already translated the canvas by its top padding. Touch coordinates include it. */
    public void draw(Canvas canvas, int textX, int textY, int paddingTop, boolean out, Theme.ResourcesProvider theme) {
        if (height == 0) return;
        left = textX;
        textTop = textY;
        top = textY + paddingTop;
        drawn = true;
        if (effect != null) {
            effect.drawText(canvas, textX, textY, out, theme);
            return;
        }
        int save = canvas.save();
        canvas.translate(textX, textY);
        canvas.clipRect(0, 0, width, height);
        HsfPlayback.paint(overlay, canvas, 0, 0, width, height, 1);
        int iconTop = (headerHeight - dp(40)) / 2;
        HsfPlayback.paint(inline, canvas, 0, iconTop, dp(40), iconTop + dp(40), 1);
        paint.setColor(Theme.getColor(out ? Theme.key_chat_outPreviewInstantText : Theme.key_chat_inPreviewInstantText, theme));
        canvas.drawText(title, inline == null ? 0 : dp(48), (headerHeight - paint.ascent() - paint.descent()) / 2, paint);
        if (body != null) {
            paint.setColor(Theme.getColor(out ? Theme.key_chat_messageTextOut : Theme.key_chat_messageTextIn, theme));
            canvas.translate(0, headerHeight + dp(4));
            body.draw(canvas);
        }
        canvas.restoreToCount(save);
    }

    public void cancelTouch() {
        pressed = false;
    }

    public boolean isPressed() {
        return pressed;
    }

    /** Text effects use the bubble; other cards expose only the header. */
    public boolean touch(MotionEvent event, Context context, Runnable onTap) {
        int action = event.getActionMasked();
        float x = event.getX(), y = event.getY();
        boolean hit = interactive() && drawn && x >= left && x < left + width && y >= top && y < top + headerHeight;
        if (effect != null && interactive() && drawn) {
            hit = effect.bounds.isEmpty()
                    ? x >= left - dp(6) && x < left + width + dp(6) && y >= top - dp(6) && y < top + height + dp(6)
                    : effect.bounds.contains(x, y - (top - textTop)) && y >= top - dp(8) && y < top + height + dp(8);
        }
        if (action == MotionEvent.ACTION_DOWN) {
            downTime = event.getDownTime();
            downX = x;
            downY = y;
            return pressed = hit;
        }
        if (!pressed) return false;
        int slop = ViewConfiguration.get(context).getScaledTouchSlop();
        if (action == MotionEvent.ACTION_CANCEL || event.getDownTime() != downTime || event.getPointerCount() != 1 || !hit
                || Math.abs(x - downX) > slop || Math.abs(y - downY) > slop) {
            pressed = false;
        } else if (action == MotionEvent.ACTION_UP) {
            pressed = false;
            if (event.getEventTime() - event.getDownTime() < ViewConfiguration.getLongPressTimeout()) onTap.run();
        }
        return true;
    }
}
