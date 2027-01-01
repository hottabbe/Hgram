package xyz.nextalone.nagram.hgram.hsf;

import android.content.Context;
import android.graphics.Canvas;
import android.os.SystemClock;
import android.text.TextPaint;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.telegram.messenger.Emoji;
import org.telegram.messenger.LocaleController;
import org.telegram.messenger.NotificationCenter;
import org.telegram.messenger.R;
import org.telegram.ui.ActionBar.AlertDialog;
import org.telegram.ui.ActionBar.MessageDrawable;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Components.LayoutHelper;

import java.util.ArrayList;
import java.util.function.Consumer;

import xyz.nextalone.nagram.hgram.HgramConfig;

import static org.telegram.messenger.AndroidUtilities.dp;
import static org.telegram.messenger.LocaleController.getString;
import static xyz.nextalone.nagram.hgram.hsf.TextEffects.Effect;

/** The preview stays above AlertDialog's scrollable choices. Only Apply changes the composer. */
final class EffectPicker {
    static AlertDialog show(Context context, Theme.ResourcesProvider theme, CharSequence draft, Consumer<Effect> accept) {
        Preview preview = new Preview(context, theme, draft);
        LinearLayout grid = new LinearLayout(context);
        grid.setOrientation(LinearLayout.VERTICAL);
        grid.setPadding(dp(12), 0, dp(12), dp(6));
        ArrayList<TextView> buttons = new ArrayList<>();
        LinearLayout row = null;
        for (Effect effect : Effect.values()) {
            if (buttons.size() % 2 == 0) {
                row = new LinearLayout(context);
                grid.addView(row, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));
            }
            TextView button = new TextView(context);
            button.setTag(effect);
            button.setText(getString(effect.label));
            button.setGravity(Gravity.CENTER_VERTICAL | Gravity.START);
            button.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 14);
            button.setMaxLines(2);
            button.setEllipsize(TextUtils.TruncateAt.END);
            button.setPadding(dp(9), dp(4), dp(9), dp(4));
            button.setMinHeight(dp(52));
            Emoji.EmojiDrawable icon = Emoji.getEmojiDrawable(effect.emoji);
            if (icon != null) {
                icon.setBounds(0, 0, dp(25), dp(25));
                button.setCompoundDrawablesRelative(icon, null, null, null);
                button.setCompoundDrawablePadding(dp(8));
                NotificationCenter.listenEmojiLoading(button);
            }
            button.setOnClickListener(v -> {
                preview.choose(effect);
                updateSelection(buttons, effect, theme);
            });
            buttons.add(button);
            row.addView(button, LayoutHelper.createLinear(0, LayoutHelper.WRAP_CONTENT, 1f, 2, 2, 2, 2));
        }
        updateSelection(buttons, preview.choice, theme);
        AlertDialog.Builder builder = new AlertDialog.Builder(context, theme).asSettingsSheet()
                .setTitle(getString(R.string.HsfTextEffects))
                .setTopView(preview)
                .setView(grid)
                .setNegativeButton(getString(R.string.Cancel), null)
                .setPositiveButton(getString(R.string.HsfApplyEffect), (dialog, which) -> {
                    if (!dialog.isDismissed()) accept.accept(preview.choice);
                });
        builder.setTopViewAspectRatio(-1);
        preview.dialog = builder.create();
        return builder.show();
    }

    private static void updateSelection(ArrayList<TextView> buttons, Effect choice, Theme.ResourcesProvider theme) {
        int accent = Theme.getColor(Theme.key_dialogTextBlue, theme);
        for (TextView button : buttons) {
            boolean selected = choice == button.getTag();
            if (button.getBackground() != null && button.isSelected() == selected) continue;
            button.setSelected(selected);
            button.setTextColor(selected ? accent : Theme.getColor(Theme.key_dialogTextBlack, theme));
            button.setBackground(Theme.createSimpleSelectorRoundRectDrawable(dp(13),
                    selected ? Theme.multAlpha(accent, .14f) : 0, Theme.multAlpha(accent, .22f)));
        }
    }

    static final class Preview extends View {
        private final Theme.ResourcesProvider theme;
        private final MessageDrawable background;
        private final String draft;
        private AlertDialog dialog;
        private Effect choice;
        private EffectBubble body, wrapping;
        private EffectAnimation animation;
        private boolean requested, closed;
        private int layoutWidth;
        private long started;

        Preview(Context context, Theme.ResourcesProvider theme, CharSequence draft) {
            super(context);
            this.theme = theme;
            this.draft = TextUtils.isEmpty(draft) ? getString(R.string.HsfEffectExample) : draft.toString();
            background = new MessageDrawable(MessageDrawable.TYPE_TEXT, true, false, theme);
            background.themePreview = true; // use Telegram's preview slot for animated gradients
            NotificationCenter.listenEmojiLoading(this);
            NotificationCenter.getGlobalInstance().listen(this, NotificationCenter.updateInterfaces, ignored -> {
                if (HgramConfig.isAntiPeekActive()) stop();
                invalidate();
            });
            setOnClickListener(v -> {
                if (wrapping != null && !HsfPlayback.motionEnabled()) {
                    closed = !closed;
                    invalidate();
                } else {
                    choose(choice);
                }
            });
            select(Effect.HEARTS);
        }

        private void choose(Effect effect) {
            stop();
            select(effect);
            closed = wrapping != null;
            requested = true;
            invalidate();
        }

        private void select(Effect effect) {
            if (choice != effect) {
                choice = effect;
                body = new EffectBubble(choice, draft, true);
                wrapping = effect == Effect.GIFT ? new EffectBubble(effect, null, false) : null;
                measureBubble(getWidth());
                setContentDescription(LocaleController.formatString(R.string.HsfReplayPreview, getString(effect.label)));
            }
        }

        @Override protected void onMeasure(int widthSpec, int heightSpec) {
            int width = MeasureSpec.getSize(widthSpec);
            int maxHeight = MeasureSpec.getSize(heightSpec);
            int height = maxHeight == 0 ? dp(160) : Math.min(dp(160), maxHeight / 3);
            setMeasuredDimension(width, height);
            if (layoutWidth != width) measureBubble(width);
        }

        private void measureBubble(int width) {
            layoutWidth = width;
            if (width <= 0) return;
            TextPaint paint = new TextPaint(Theme.chat_msgTextPaint);
            body.measure(width - dp(80), paint, true);
            if (wrapping != null) wrapping.measure(width - dp(80), paint, true);
        }

        @Override protected void onDraw(Canvas canvas) {
            if (!isAttachedToWindow() || !isShown() || getWindowVisibility() != VISIBLE || HgramConfig.isAntiPeekActive()) {
                stop();
                return;
            }
            // AlertDialog keeps its window attached during the exit animation.
            if (dialog.isDismissed()) stop();
            long now = SystemClock.uptimeMillis();
            if (requested) {
                requested = false;
                if (HsfPlayback.motionEnabled()) {
                    animation = new EffectAnimation(choice);
                    started = now + (wrapping == null ? 0 : 450);
                }
            }
            if (animation != null && (now - started >= animation.durationMs() || !HsfPlayback.motionEnabled())) stop();
            if (animation != null && now >= started) closed = false;
            EffectBubble bubble = closed ? wrapping : body;
            float p = animation == null || closed ? -1 : (now - started) / (float) animation.durationMs();
            int w = getWidth(), h = getHeight();
            int bubbleWidth = bubble.width + dp(34), bubbleHeight = bubble.height + dp(20);
            int x = (w - bubbleWidth) / 2, y = Math.max(0, (h - bubbleHeight) * 3 / 4);
            background.setBounds(x, y, x + bubbleWidth, y + bubbleHeight);
            background.setTop(0, w, h, 0, 0, 0, false, false);
            background.draw(canvas);
            bubble.progress = p;
            bubble.drawBackground(canvas, background, 1);
            bubble.drawText(canvas, x + dp(13), y + dp(10), true, theme);
            if (animation != null) {
                animation.bounds.set(bubble.bounds);
                if (!closed && !HsfPlayback.paint(animation, canvas, 0, 0, w, h, p)) stop();
                if (animation != null) postInvalidateOnAnimation();
            }
        }

        private void stop() {
            requested = false;
            if (animation != null) animation.release();
            animation = null;
        }

        @Override protected void onVisibilityChanged(View changed, int visibility) {
            super.onVisibilityChanged(changed, visibility);
            if (visibility != VISIBLE) stop();
        }

        @Override protected void onWindowVisibilityChanged(int visibility) {
            super.onWindowVisibilityChanged(visibility);
            if (visibility != VISIBLE) stop();
        }

        @Override protected void onDetachedFromWindow() {
            stop();
            super.onDetachedFromWindow();
        }
    }
}
