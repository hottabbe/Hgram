package org.telegram.messenger.hgram.privacy;

import android.content.Context;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.TextView;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.ui.ActionBar.Theme;

/**
 * Zero-noise placeholder for a message hidden by a local Hgram filter. The cell is deliberately
 * small and reusable; {@code ChatActivity} decides whether to show it (collapse mode) or clear it
 * (hide mode / short-merge row / ad row).
 */
public final class HgramChatFilterCollapsedCell extends FrameLayout {

    private final TextView textView;
    private Runnable onReveal;

    public HgramChatFilterCollapsedCell(Context context, Theme.ResourcesProvider resourcesProvider) {
        super(context);
        setVisibility(GONE);
        setMinimumHeight(AndroidUtilities.dp(40));
        setPadding(0, AndroidUtilities.dp(4), 0, AndroidUtilities.dp(4));
        setFocusable(true);
        setClickable(true);
        setOnClickListener(view -> {
            final Runnable reveal = onReveal;
            if (reveal != null) {
                reveal.run();
            }
        });

        textView = new TextView(context);
        textView.setTextSize(14);
        textView.setGravity(Gravity.CENTER);
        textView.setClickable(false);
        textView.setFocusable(false);
        textView.setTextColor(Theme.getColor(Theme.key_chat_serviceText, resourcesProvider));
        textView.setBackground(Theme.createRoundRectDrawable(
                AndroidUtilities.dp(12),
                Theme.getColor(Theme.key_chat_serviceBackground, resourcesProvider)));
        textView.setPadding(AndroidUtilities.dp(14), AndroidUtilities.dp(8),
                AndroidUtilities.dp(14), AndroidUtilities.dp(8));
        addView(textView, new FrameLayout.LayoutParams(
                LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT, Gravity.CENTER));
    }

    public void bind(CharSequence label, Runnable onReveal) {
        this.onReveal = onReveal;
        textView.setText(label);
        setContentDescription(label);
        setAlpha(1f);
        setTranslationX(0f);
        setTranslationY(0f);
        setVisibility(VISIBLE);
    }

    public void clear() {
        onReveal = null;
        textView.setText(null);
        setContentDescription(null);
        setAlpha(1f);
        setTranslationX(0f);
        setTranslationY(0f);
        setVisibility(GONE);
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        // RecyclerView measures GONE rows directly; without this the reused cell keeps
        // its 40dp minimum height and hidden short-chain rows still reserve vertical space.
        if (getVisibility() == View.GONE) {
            setMeasuredDimension(MeasureSpec.getSize(widthMeasureSpec), 0);
            return;
        }
        super.onMeasure(widthMeasureSpec, heightMeasureSpec);
    }
}
