package tw.nekomimi.nekogram.settings;

import android.animation.ValueAnimator;
import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.RadioButton;
import android.widget.TextView;

import androidx.recyclerview.widget.RecyclerView;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.LocaleController;
import org.telegram.messenger.R;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.ActionBar.ThemeBind;
import org.telegram.ui.Cells.TextCheckCell;
import org.telegram.ui.Components.CubicBezierInterpolator;
import org.telegram.ui.Components.RecyclerListView;

import java.util.function.IntConsumer;

import xyz.nextalone.nagram.hgram.HgramConfig;
import xyz.nextalone.nagram.hgram.HgramHapticProfile;
import xyz.nextalone.nagram.hgram.HgramHaptics;

import static org.telegram.messenger.AndroidUtilities.dp;

final class HgramHapticSettingsCells {
    /** Android animation scale + the app's animation toggle; frame throttling also trims motion. */
    static boolean animationsEnabled() {
        return HgramTactileWaveView.animationsEnabled()
                && !HgramConfig.isSmartFrameThrottlingEnabled();
    }

    private static final int ACCENT = Theme.key_windowBackgroundWhiteBlueText;
    private static final int[] PRESET_LABELS = {
            R.string.HgramTactilePresetGentle, R.string.HgramTactilePresetBalanced,
            R.string.HgramTactilePresetSharp, R.string.HgramTactilePresetCustom
    };

    static int presetLabel(int preset) {
        return PRESET_LABELS[preset];
    }

    private static GradientDrawable roundedFill(int radius) {
        GradientDrawable drawable = new GradientDrawable();
        drawable.setCornerRadius(dp(radius));
        return drawable;
    }

    private static RippleDrawable ripple(int radius, GradientDrawable fill) {
        return new RippleDrawable(ColorStateList.valueOf(Color.TRANSPARENT), fill,
                Theme.createRoundRectDrawable(dp(radius), Color.WHITE));
    }

    private static void bindRipple(View view, RippleDrawable drawable,
                                   Theme.ResourcesProvider resourcesProvider, float alpha) {
        int color = Theme.multAlpha(Theme.getColor(ACCENT, resourcesProvider), alpha);
        drawable.setColor(ColorStateList.valueOf(color));
        ThemeBind.selectorBackground(view, drawable, null, ThemeBind.multAlpha(ACCENT, alpha),
                resourcesProvider);
    }

    static final class Master extends FrameLayout {
        private final TextCheckCell toggle;
        private final PresetPill[] pills = new PresetPill[PRESET_LABELS.length];

        Master(Context context, Theme.ResourcesProvider resourcesProvider, OnClickListener onToggle,
               OnLongClickListener onToggleHint, IntConsumer onPreset) {
            super(context);
            setTag(RecyclerListView.TAG_NOT_SECTION);
            setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
            setLayoutParams(new RecyclerView.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));
            setPadding(dp(12), 0, dp(12), dp(8));

            LinearLayout card = new LinearLayout(context);
            card.setLayoutDirection(LocaleController.isRTL ? LAYOUT_DIRECTION_RTL : LAYOUT_DIRECTION_LTR);
            card.setOrientation(LinearLayout.VERTICAL);
            // RecyclerListView hands touches to children only when the direct child is clickable.
            card.setClickable(true);
            card.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
            int cardColor = Theme.getColor(Theme.key_windowBackgroundWhite, resourcesProvider);
            ThemeBind.fillBackground(card, Theme.createRoundRectDrawable(dp(18), cardColor),
                    ThemeBind.of(Theme.key_windowBackgroundWhite), resourcesProvider);
            addView(card, new FrameLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));

            toggle = new TextCheckCell(context, 16, false, resourcesProvider);
            toggle.setMinimumHeight(dp(64));
            toggle.setFocusable(true);
            toggle.setOnClickListener(onToggle);
            toggle.setOnLongClickListener(onToggleHint);
            bindRipple(toggle, ripple(18, null), resourcesProvider, .12f);
            card.addView(toggle, new LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));

            LinearLayout profiles = new LinearLayout(context);
            profiles.setGravity(Gravity.CENTER_VERTICAL);
            profiles.setPadding(dp(12), dp(2), dp(12), dp(12));
            card.addView(profiles, new LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));
            for (int i = 0; i < pills.length; i++) {
                final int preset = i;
                PresetPill pill = pills[i] = new PresetPill(context, resourcesProvider);
                pill.setText(LocaleController.getString(presetLabel(i)));
                pill.setOnClickListener(view -> onPreset.accept(preset));
                LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f);
                if (i > 0) params.setMarginStart(dp(4));
                profiles.addView(pill, params);
            }
        }

        void bind(boolean enabled, int selected, String subtitle) {
            toggle.setTextAndValueAndCheck(LocaleController.getString(R.string.HgramHapticEnabled),
                    subtitle, enabled, true, false);
            for (int i = 0; i < pills.length; i++) {
                pills[i].setSelected(i == selected);
            }
        }

        void setChecked(boolean checked) {
            toggle.getCheckBox().setChecked(checked, animationsEnabled());
        }
    }

    private static final class PresetPill extends TextView {
        private static final int[][] STATES = {{android.R.attr.state_selected}, {}};
        private final GradientDrawable fill = roundedFill(24);
        private int accent;
        private int neutralFill;
        private int neutralText;

        PresetPill(Context context, Theme.ResourcesProvider resourcesProvider) {
            super(context);
            setTypeface(AndroidUtilities.bold());
            setTextSize(13);
            setMaxLines(2);
            setGravity(Gravity.CENTER);
            setMinHeight(dp(44));
            setPadding(dp(3), dp(4), dp(3), dp(4));
            setFocusable(true);

            bindRipple(this, ripple(24, fill), resourcesProvider, .16f);
            ThemeBind.custom(this, 2, ACCENT, resourcesProvider, () -> accent, color -> {
                accent = color;
                updateColors();
            });
            ThemeBind.custom(this, 3, Theme.key_windowBackgroundGray, resourcesProvider, () -> neutralFill, color -> {
                neutralFill = color;
                updateColors();
            });
            ThemeBind.custom(this, 4, Theme.key_windowBackgroundWhiteBlackText, resourcesProvider, () -> neutralText, color -> {
                neutralText = color;
                updateColors();
            });
        }

        private void updateColors() {
            fill.setColor(new ColorStateList(STATES, new int[] {Theme.multAlpha(accent, .16f), neutralFill}));
            setTextColor(new ColorStateList(STATES, new int[] {accent, neutralText}));
        }

        @Override
        public CharSequence getAccessibilityClassName() {
            return RadioButton.class.getName();
        }

        @Override
        public void onInitializeAccessibilityNodeInfo(AccessibilityNodeInfo info) {
            super.onInitializeAccessibilityNodeInfo(info);
            info.setCheckable(true);
            info.setChecked(isSelected());
            info.setSelected(false);
        }

        @Override
        public void setPressed(boolean pressed) {
            if (isPressed() == pressed) return;
            super.setPressed(pressed);
            if (!animationsEnabled()) {
                animate().cancel();
                setScaleX(1f);
                setScaleY(1f);
                return;
            }
            float scale = pressed ? .95f : 1f;
            animate().scaleX(scale).scaleY(scale).setDuration(pressed ? 85 : 190)
                    .setInterpolator(CubicBezierInterpolator.EASE_OUT_QUINT).start();
        }
    }

    static final class Event extends LinearLayout {
        private final LinearLayout details;
        private final TextView title;
        private final TextView summary;
        private final HgramTactileWaveView wave;
        private final PlayButton play;
        private final Paint dividerPaint = new Paint();
        private final Paint flashPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint cardPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path cardPath = new Path();
        private final float[] cardRadii = new float[8];
        private final ValueAnimator flash = ValueAnimator.ofFloat(1f, 0f);
        private boolean first;
        private boolean last = true;
        private boolean divider;
        private float flashAmount;
        private int accent;
        private int cardColor;
        private String place;
        private HgramHapticProfile profile;

        Event(Context context, Theme.ResourcesProvider resourcesProvider) {
            super(context);
            setLayoutDirection(LocaleController.isRTL ? LAYOUT_DIRECTION_RTL : LAYOUT_DIRECTION_LTR);
            setOrientation(HORIZONTAL);
            setGravity(Gravity.CENTER_VERTICAL);
            setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
            // Draw and inset the card ourselves: the row then keeps the same width and
            // alignment as the master card regardless of the section decoration state.
            setTag(RecyclerListView.TAG_NOT_SECTION);
            // Full-width row: a wrap-content child would shrink to its text and leave the play
            // buttons ragged. The vertical padding is the gap between neighbouring cards.
            setLayoutParams(new RecyclerView.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));
            setPadding(dp(12), dp(4), dp(12), dp(4));
            // Keeps RecyclerListView from treating taps between the row's children as row clicks.
            setClickable(true);
            setWillNotDraw(false);

            details = new LinearLayout(context);
            details.setGravity(Gravity.CENTER_VERTICAL);
            details.setPaddingRelative(dp(16), dp(9), dp(8), dp(9));
            details.setMinimumHeight(dp(64));
            details.setFocusable(true);
            bindRipple(details, ripple(12, null), resourcesProvider, .12f);
            addView(details, new LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f));

            LinearLayout text = new LinearLayout(context);
            text.setOrientation(VERTICAL);
            title = eventLabel(context, 16, Theme.key_windowBackgroundWhiteBlackText, resourcesProvider);
            summary = eventLabel(context, 13, Theme.key_windowBackgroundWhiteGrayText2, resourcesProvider);
            // One line each: the fixed 64dp row always keeps the subtitle readable.
            title.setMaxLines(1);
            summary.setMaxLines(1);
            text.addView(title);
            text.addView(summary);
            details.addView(text, new LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f));

            wave = new HgramTactileWaveView(context);
            LinearLayout.LayoutParams waveParams = new LinearLayout.LayoutParams(dp(44), dp(22));
            waveParams.setMarginStart(dp(8));
            waveParams.gravity = Gravity.CENTER_VERTICAL;
            details.addView(wave, waveParams);

            play = new PlayButton(context, resourcesProvider);
            play.setOnClickListener(view -> preview());
            LinearLayout.LayoutParams playParams = new LinearLayout.LayoutParams(dp(34), dp(34));
            playParams.setMarginEnd(dp(12));
            playParams.gravity = Gravity.CENTER_VERTICAL;
            addView(play, playParams);

            ThemeBind.custom(this, 1, Theme.key_divider, resourcesProvider, dividerPaint::getColor, color -> {
                dividerPaint.setColor(color);
                invalidate();
            });
            ThemeBind.custom(this, 2, ACCENT, resourcesProvider, () -> accent, color -> {
                accent = color;
                wave.setAccent(color);
                invalidate();
            });
            ThemeBind.custom(this, 3, Theme.key_windowBackgroundWhite, resourcesProvider, () -> cardColor, color -> {
                cardColor = color;
                invalidate();
            });
            flash.setInterpolator(CubicBezierInterpolator.EASE_OUT_QUINT);
            flash.addUpdateListener(animation -> {
                flashAmount = (float) animation.getAnimatedValue();
                invalidate();
            });
        }

        void bind(String place, String label, HgramHapticProfile profile, CharSequence value,
                  boolean canEdit, boolean canPlay, boolean first, boolean last, OnClickListener edit,
                  OnLongClickListener hint) {
            boolean sameSlot = place.equals(this.place);
            stopFlash();
            this.place = place;
            this.profile = profile;
            this.first = first;
            this.last = last;
            this.divider = false;
            title.setText(label);
            summary.setText(value);
            details.setContentDescription(label + ", " + value);
            details.setOnClickListener(edit);
            details.setOnLongClickListener(hint);
            details.setEnabled(canEdit);
            wave.setProfile(place, profile, sameSlot && animationsEnabled());
            wave.setAlpha(canPlay ? 1f : .45f);
            play.setContentDescription(LocaleController.formatString(R.string.HgramTactilePlaySlot, label));
            play.setEnabled(canPlay);
            updateCardPath();
            invalidate();
        }

        @Override
        protected void onSizeChanged(int width, int height, int oldWidth, int oldHeight) {
            super.onSizeChanged(width, height, oldWidth, oldHeight);
            updateCardPath();
        }

        private void updateCardPath() {
            final float radius = dp(18);
            for (int i = 0; i < cardRadii.length; i++) {
                cardRadii[i] = radius;
            }
            cardPath.rewind();
            cardPath.addRoundRect(getPaddingLeft(), getPaddingTop(), getWidth() - getPaddingRight(),
                    getHeight() - getPaddingBottom(), cardRadii, Path.Direction.CW);
        }

        private void preview() {
            if (profile == null) return;
            int duration = HgramHaptics.previewDurationMs(getContext(), place, profile);
            HgramHaptics.preview(getContext(), place, profile);
            if (animationsEnabled()) {
                wave.play(duration);
                flash.cancel();
                flash.setDuration(380);
                flash.start();
            }
        }

        @Override
        protected void dispatchDraw(Canvas canvas) {
            cardPaint.setColor(cardColor);
            canvas.drawPath(cardPath, cardPaint);
            super.dispatchDraw(canvas);
            if (flashAmount > 0f) {
                flashPaint.setColor(Theme.multAlpha(accent, .18f * flashAmount));
                canvas.drawRoundRect(getPaddingLeft(), getPaddingTop(), getWidth() - getPaddingRight(),
                        getHeight() - getPaddingBottom(), dp(18), dp(18), flashPaint);
            }
            if (divider) {
                boolean rtl = getLayoutDirection() == LAYOUT_DIRECTION_RTL;
                canvas.drawRect(rtl ? getPaddingLeft() : getPaddingLeft() + dp(16), getHeight() - 1,
                        rtl ? getWidth() - getPaddingRight() - dp(16) : getWidth() - getPaddingRight(),
                        getHeight(), dividerPaint);
            }
        }

        @Override
        protected void onDetachedFromWindow() {
            stopFlash();
            super.onDetachedFromWindow();
        }

        private void stopFlash() {
            flash.cancel();
            flashAmount = 0f;
            invalidate();
        }
    }

    private static TextView eventLabel(Context context, int size, int color, Theme.ResourcesProvider resourcesProvider) {
        TextView label = new TextView(context);
        label.setTextSize(size);
        label.setMaxLines(2);
        label.setEllipsize(TextUtils.TruncateAt.END);
        label.setGravity(Gravity.START);
        label.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        ThemeBind.textColor(label, color, resourcesProvider);
        return label;
    }

    private static final class PlayButton extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path triangle = new Path();
        private int accent;

        PlayButton(Context context, Theme.ResourcesProvider resourcesProvider) {
            super(context);
            setFocusable(true);
            bindRipple(this, ripple(17, null), resourcesProvider, .20f);
            ThemeBind.custom(this, 2, ACCENT, resourcesProvider, () -> accent, color -> {
                accent = color;
                invalidate();
            });
        }

        @Override
        public CharSequence getAccessibilityClassName() {
            return Button.class.getName();
        }

        @Override
        protected void onSizeChanged(int width, int height, int oldWidth, int oldHeight) {
            float x = width / 2f, y = height / 2f;
            triangle.rewind();
            triangle.moveTo(x - dp(3), y - dp(6));
            triangle.lineTo(x + dp(6), y);
            triangle.lineTo(x - dp(3), y + dp(6));
            triangle.close();
        }

        @Override
        protected void onDraw(Canvas canvas) {
            paint.setColor(Theme.multAlpha(accent, isEnabled() ? .12f : .06f));
            canvas.drawCircle(getWidth() / 2f, getHeight() / 2f, dp(15), paint);
            paint.setColor(Theme.multAlpha(accent, isEnabled() ? 1f : .38f));
            canvas.drawPath(triangle, paint);
        }
    }
}
