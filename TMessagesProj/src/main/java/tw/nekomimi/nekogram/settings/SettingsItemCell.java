package tw.nekomimi.nekogram.settings;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.PorterDuff;
import android.os.Bundle;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.core.graphics.ColorUtils;
import androidx.recyclerview.widget.RecyclerView;

import org.telegram.messenger.LocaleController;
import org.telegram.messenger.R;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Components.RecyclerListView;
import org.telegram.ui.Components.Switch;

import static android.view.ViewGroup.LayoutParams.MATCH_PARENT;
import static android.view.ViewGroup.LayoutParams.WRAP_CONTENT;
import static org.telegram.messenger.AndroidUtilities.dp;

/** Wrapping label and value share one accessibility target and one RecyclerListView action. */
final class SettingsItemCell extends LinearLayout implements Theme.Colorable {
    private final Theme.ResourcesProvider provider;
    private final ImageView icon;
    private final TextView label;
    private final TextView detail;
    private final ImageView arrow;
    private final Switch toggle;
    private int tintKey;
    private boolean destructive;
    private boolean tabPreview;
    private boolean hasLongAction;

    SettingsItemCell(Context context, Theme.ResourcesProvider provider, boolean checkable) {
        super(context);
        this.provider = provider;
        setLayoutParams(new RecyclerView.LayoutParams(MATCH_PARENT, WRAP_CONTENT));
        setLayoutDirection(LocaleController.isRTL ? LAYOUT_DIRECTION_RTL : LAYOUT_DIRECTION_LTR);
        setGravity(Gravity.CENTER_VERTICAL);
        setPaddingRelative(dp(15), dp(10), dp(15), dp(10));
        setMinimumHeight(dp(56));
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_YES);
        icon = new ImageView(context);
        icon.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        icon.setPadding(dp(6), dp(6), dp(6), dp(6));
        addView(icon, new LayoutParams(dp(34), dp(34)));

        LinearLayout text = new LinearLayout(context);
        text.setOrientation(VERTICAL);
        text.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
        LayoutParams labels = new LayoutParams(0, WRAP_CONTENT, 1);
        labels.setMarginStart(dp(13));
        labels.setMarginEnd(dp(10));
        addView(text, labels);
        label = new TextView(context);
        label.setTextSize(16);
        label.setGravity(Gravity.START);
        text.addView(label, new LayoutParams(MATCH_PARENT, WRAP_CONTENT));
        detail = new TextView(context);
        detail.setTextSize(13);
        detail.setPadding(0, dp(2), 0, 0);
        detail.setGravity(Gravity.START);
        detail.setEllipsize(TextUtils.TruncateAt.END);
        text.addView(detail, new LayoutParams(MATCH_PARENT, WRAP_CONTENT));

        if (checkable) {
            toggle = new Switch(context, provider);
            toggle.setColors(Theme.key_switchTrack, Theme.key_switchTrackChecked,
                    Theme.key_windowBackgroundWhite, Theme.key_windowBackgroundWhite);
            toggle.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
            addView(toggle, new LayoutParams(dp(37), dp(20)));
            arrow = null;
        } else {
            arrow = new ImageView(context);
            arrow.setImageResource(R.drawable.round_keyboard_arrow_right_24);
            arrow.setScaleX(LocaleController.isRTL ? -1 : 1);
            arrow.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
            addView(arrow, new LayoutParams(dp(20), dp(20)));
            toggle = null;
        }
    }

    void bind(String title, CharSequence subtitle, int drawable, int colorKey, boolean divider) {
        destructive = colorKey == Theme.key_text_RedRegular;
        tabPreview = false;
        tintKey = colorKey;
        icon.setImageResource(drawable);
        label.setText(title);
        detail.setText(subtitle);
        detail.setMaxLines(toggle == null ? 3 : Integer.MAX_VALUE);
        detail.setVisibility(TextUtils.isEmpty(subtitle) ? GONE : VISIBLE);
        if (arrow != null) arrow.setVisibility(destructive ? GONE : VISIBLE);
        setContentDescription(TextUtils.isEmpty(subtitle) ? title : title + ", " + subtitle);
        setWillNotDraw(!divider);
        updateColors();
    }

    void showTabPreview() {
        tabPreview = true;
        updateColors();
    }

    void setChecked(boolean checked) {
        toggle.setChecked(checked, true);
        sendAccessibilityEvent(android.view.accessibility.AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED);
    }

    void bindChecked(boolean checked) {
        toggle.setChecked(checked, false);
    }

    void setLongActionAvailable(boolean available) {
        hasLongAction = available;
    }

    @Override
    public void updateColors() {
        int background = Theme.getColor(Theme.key_windowBackgroundWhite, provider);
        int primary = Theme.getColor(Theme.key_windowBackgroundWhiteBlackText, provider);
        int tint = Theme.getColor(tintKey, provider);
        int secondary = ColorUtils.blendARGB(background, primary, .67f);
        label.setTextColor(destructive ? tint : primary);
        detail.setTextColor(secondary);
        detail.setBackground(tabPreview ? Theme.createRoundRectDrawable(dp(15),
                ColorUtils.blendARGB(background, tint, .10f)) : null);
        detail.setPadding(tabPreview ? dp(9) : 0, dp(tabPreview ? 6 : 2),
                tabPreview ? dp(9) : 0, tabPreview ? dp(6) : 0);
        detail.setGravity(tabPreview ? Gravity.CENTER : Gravity.START);
        ((LayoutParams) detail.getLayoutParams()).topMargin = tabPreview ? dp(5) : 0;
        icon.setBackground(Theme.createRoundRectDrawable(dp(10), ColorUtils.blendARGB(background, tint, .14f)));
        icon.setColorFilter(ColorUtils.blendARGB(tint, primary, .18f), PorterDuff.Mode.SRC_IN);
        if (arrow != null) arrow.setColorFilter(secondary, PorterDuff.Mode.SRC_IN);
    }

    @Override
    public void onInitializeAccessibilityNodeInfo(AccessibilityNodeInfo info) {
        super.onInitializeAccessibilityNodeInfo(info);
        info.setClassName(toggle == null ? "android.widget.Button" : "android.widget.Switch");
        info.setClickable(isEnabled());
        info.setLongClickable(isEnabled() && hasLongAction);
        if (info.isLongClickable()) info.addAction(AccessibilityNodeInfo.ACTION_LONG_CLICK);
        if (toggle != null) {
            info.setCheckable(true);
            info.setChecked(toggle.isChecked());
        }
    }

    @Override
    public boolean performAccessibilityAction(int action, Bundle arguments) {
        // RecyclerListView handles touches itself. Forward assistive clicks through the
        // same callbacks without making this child consume normal touches.
        if (isEnabled() && getParent() instanceof RecyclerListView list
                && (action == AccessibilityNodeInfo.ACTION_CLICK
                || (hasLongAction && action == AccessibilityNodeInfo.ACTION_LONG_CLICK))) {
            int position = list.getChildAdapterPosition(this);
            if (position == RecyclerView.NO_POSITION) return false;
            if (action == AccessibilityNodeInfo.ACTION_LONG_CLICK) return list.longClickItem(this, position);
            list.clickItem(this, position);
            return true;
        }
        return super.performAccessibilityAction(action, arguments);
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        int inset = dp(62);
        canvas.drawLine(LocaleController.isRTL ? 0 : inset, getHeight() - 1,
                getWidth() - (LocaleController.isRTL ? inset : 0), getHeight() - 1, Theme.dividerPaint);
    }
}
