package org.telegram.ui.ActionBar;

import static android.view.ViewGroup.LayoutParams.MATCH_PARENT;
import static android.view.ViewGroup.LayoutParams.WRAP_CONTENT;
import static org.telegram.messenger.AndroidUtilities.dp;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.VelocityTracker;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.Window;
import android.view.WindowManager;
import android.widget.FrameLayout;

import androidx.core.graphics.ColorUtils;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.core.view.WindowInsetsControllerCompat;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.SharedConfig;
import org.telegram.ui.Components.CubicBezierInterpolator;
import xyz.nextalone.nagram.hgram.HgramConfig;

/** Presentation only: AlertDialog owns the window, content, and dialog lifecycle. */
final class SettingsAlertSheet extends FrameLayout {

    /** Lets the alert report whether its own scroller can still consume a downward drag. */
    interface ScrollAtTop {
        boolean atTop();
    }

    private static final int HANDLE_STRIP_HEIGHT = 24;
    private static final float DRAG_CLOSE_FRACTION = 0.28f;

    private final SheetPanel panel;
    private final View scrim;
    private final GradientDrawable panelBackground = new GradientDrawable();
    private final GradientDrawable handleBackground = new GradientDrawable();
    private final float dimAmount;
    private final Runnable cancelDialog;
    private final int touchSlop;
    private Window window;
    private ScrollAtTop scrollAtTop;
    private int panelWidth;
    private int backgroundColor;
    private boolean cancelable;
    private boolean cancelOnTouchOutside;
    private boolean opening;
    private boolean closing;

    private boolean tracking;
    private boolean dragging;
    private float downX;
    private float downY;
    private float dragBase;
    private float dragThresholdPx;
    private int activePointerId = MotionEvent.INVALID_POINTER_ID;
    private VelocityTracker velocityTracker;

    SettingsAlertSheet(Context context, float dimAmount, Runnable cancelDialog) {
        super(context);
        this.dimAmount = dimAmount;
        this.cancelDialog = cancelDialog;
        touchSlop = ViewConfiguration.get(context).getScaledTouchSlop();

        scrim = new View(context);
        scrim.setBackgroundColor(Color.BLACK);
        scrim.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        scrim.setClickable(true);
        scrim.setOnClickListener(v -> {
            // The window is full-screen, so Dialog's own outside-touch handling never fires:
            // the backdrop has to dismiss the sheet itself.
            if (cancelable && cancelOnTouchOutside) {
                cancelWithAnimation();
            }
        });
        addView(scrim, new LayoutParams(MATCH_PARENT, MATCH_PARENT));

        panel = new SheetPanel(context);
        panel.setClickable(true);
        final int radius = dp(26);
        panelBackground.setCornerRadii(new float[]{radius, radius, radius, radius, 0, 0, 0, 0});
        panel.setBackground(panelBackground);
        panel.setClipToPadding(false);
        addView(panel, new LayoutParams(MATCH_PARENT, WRAP_CONTENT, Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL));

        // A dedicated grab strip above the alert content; the content itself is pushed below it
        // in setAlertContent(), otherwise both views would sit on top of each other.
        final FrameLayout handleArea = new FrameLayout(context);
        handleArea.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
        panel.addView(handleArea, new LayoutParams(MATCH_PARENT, dp(HANDLE_STRIP_HEIGHT), Gravity.TOP));
        final View handle = new View(context);
        handleBackground.setCornerRadius(dp(2));
        handle.setBackground(handleBackground);
        handleArea.addView(handle, new LayoutParams(dp(38), dp(4), Gravity.CENTER));
    }

    void setAlertContent(View content, int width) {
        panelWidth = width;
        final FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT);
        lp.topMargin = dp(HANDLE_STRIP_HEIGHT);
        panel.addView(content, lp);
    }

    void setScrollAtTop(ScrollAtTop provider) {
        scrollAtTop = provider;
    }

    void updateColors(int background, int handleColor) {
        backgroundColor = background;
        panelBackground.setColor(background);
        handleBackground.setColor(ColorUtils.setAlphaComponent(handleColor, 100));
        updateSystemBars();
    }

    void setCancelable(boolean cancelable, boolean outside) {
        this.cancelable = cancelable;
        cancelOnTouchOutside = outside;
    }

    void configureInsets(Window window) {
        this.window = window;

        // The sheet must own the whole display: the backdrop dims every pixel and the panel
        // background runs under the navigation bar. A dialog created from a floating theme is
        // inset by the system bars unless the window frame explicitly stops fitting them.
        final WindowManager.LayoutParams params = window.getAttributes();
        params.width = MATCH_PARENT;
        params.height = MATCH_PARENT;
        params.gravity = Gravity.TOP | Gravity.LEFT;
        params.dimAmount = 0f;
        params.flags &= ~WindowManager.LayoutParams.FLAG_DIM_BEHIND;
        params.flags |= WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                | WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS;
        if (Build.VERSION.SDK_INT >= 30) {
            // Insets are delivered to the root view below, so the window frame must not be
            // reduced by them; otherwise the status/navigation bar strips stay undimmed.
            params.setFitInsetsTypes(0);
            params.setFitInsetsSides(0);
            params.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS;
        } else {
            // Legacy equivalent: lay out in the screen and receive the decor insets.
            params.flags |= WindowManager.LayoutParams.FLAG_LAYOUT_INSET_DECOR;
            if (Build.VERSION.SDK_INT >= 28) {
                params.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
            }
        }
        window.setAttributes(params);
        AndroidUtilities.enableEdgeToEdge(window);
        if (Build.VERSION.SDK_INT >= 28) {
            final WindowManager.LayoutParams edgeParams = window.getAttributes();
            edgeParams.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
            window.setAttributes(edgeParams);
        }
        if (Build.VERSION.SDK_INT < 30) {
            // Required below R so the window really extends behind both system bars.
            setSystemUiVisibility(View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                    | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                    | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION);
        }
        updateSystemBars();
        ViewCompat.setOnApplyWindowInsetsListener(this, (view, insets) -> {
            applyInsets(insets);
            return WindowInsetsCompat.CONSUMED;
        });
        ViewCompat.requestApplyInsets(this);
    }

    private void applyInsets(WindowInsetsCompat insets) {
        final int barsType = WindowInsetsCompat.Type.systemBars() | WindowInsetsCompat.Type.displayCutout();
        final Insets bars = insets.getInsets(barsType);
        final Insets gestures = insets.getInsets(WindowInsetsCompat.Type.systemGestures());
        // Gesture navigation reports the handle either as a navigation bar inset or as a
        // system gesture inset depending on the OEM; the larger one keeps buttons clear.
        final int navigationBottom = Math.max(bars.bottom, gestures.bottom);
        // Below R the window is resized by the IME (ADJUST_RESIZE), so only R+ pads for it.
        final int keyboard = Build.VERSION.SDK_INT >= 30
                ? insets.getInsets(WindowInsetsCompat.Type.ime()).bottom : 0;
        final boolean imeVisible = keyboard > navigationBottom;

        // The backdrop covers the whole window from y = 0; the top inset only limits the panel.
        setPadding(bars.left, 0, bars.right, imeVisible ? keyboard : 0);
        final LayoutParams panelParams = (LayoutParams) panel.getLayoutParams();
        final int panelTop = bars.top + dp(48);
        if (panelParams.topMargin != panelTop) {
            panelParams.topMargin = panelTop;
            panel.setLayoutParams(panelParams);
        }
        // The navigation inset is padding *inside* the panel, so its background still reaches
        // the bottom edge while the content stays above the gesture handle.
        panel.setPadding(0, 0, 0, imeVisible ? 0 : navigationBottom);
    }

    private void updateSystemBars() {
        if (window == null) {
            return;
        }
        final WindowInsetsControllerCompat controller = WindowCompat.getInsetsController(window, this);
        final boolean lightSurface = AndroidUtilities.computePerceivedBrightness(backgroundColor) >= 0.721f;
        controller.setAppearanceLightNavigationBars(lightSurface);
        // The status bar icons are drawn over the dimmed activity, not over the panel: follow the
        // theme instead of forcing light icons, which turned invisible on light themes.
        controller.setAppearanceLightStatusBars(!Theme.isCurrentThemeDark());
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        final int available = MeasureSpec.getSize(widthMeasureSpec) - getPaddingLeft() - getPaddingRight();
        final int maxWidth = panelWidth > 0 ? panelWidth : dp(560);
        panel.getLayoutParams().width = Math.max(0, Math.min(available, maxWidth));
        super.onMeasure(widthMeasureSpec, heightMeasureSpec);
        // Root padding keeps the panel clear of the bars/IME; the scrim covers the whole window.
        scrim.measure(MeasureSpec.makeMeasureSpec(getMeasuredWidth(), MeasureSpec.EXACTLY),
                MeasureSpec.makeMeasureSpec(getMeasuredHeight(), MeasureSpec.EXACTLY));
    }

    @Override
    protected void onDetachedFromWindow() {
        panel.animate().cancel();
        scrim.animate().cancel();
        releaseVelocityTracker();
        super.onDetachedFromWindow();
    }

    @Override
    protected void onLayout(boolean changed, int left, int top, int right, int bottom) {
        super.onLayout(changed, left, top, right, bottom);
        scrim.layout(0, 0, right - left, bottom - top);
        if (opening) {
            opening = false;
            panel.setTranslationY(panel.getHeight());
            animateTo(0f, dimAmount, 270, null);
        }
    }

    void open() {
        reset();
        if (!animationsEnabled()) {
            scrim.setAlpha(dimAmount);
            return;
        }
        scrim.setAlpha(0f);
        panel.setTranslationY(getHeight() > 0 ? getHeight() : AndroidUtilities.displaySize.y);
        opening = true;
        requestLayout();
    }

    void reset() {
        opening = closing = false;
        tracking = dragging = false;
        releaseVelocityTracker();
        panel.animate().cancel();
        scrim.animate().cancel();
        panel.setTranslationY(0f);
        scrim.setAlpha(dimAmount);
    }

    boolean canAnimateCancel() {
        return cancelable && !closing;
    }

    /**
     * User-driven exit only (scrim, drag, Back). Programmatic dismiss and button actions stay immediate
     * so BaseFragment.visibleDialog and successor callbacks are never deferred behind an animation.
     */
    boolean animateCancel(Runnable after) {
        if (!canAnimateCancel()) {
            return false;
        }
        opening = false;
        closing = true;
        // Robust while the IME is hiding: shift until the panel top is below the root bottom.
        animateTo(Math.max(dp(40), getHeight() - panel.getTop()), 0f, 190, after);
        return true;
    }

    private void cancelWithAnimation() {
        animateCancel(cancelDialog);
    }

    private void animateTo(float translation, float dim, int duration, Runnable end) {
        panel.animate().cancel();
        scrim.animate().cancel();
        if (!animationsEnabled()) {
            panel.setTranslationY(translation);
            scrim.setAlpha(dim);
            if (end != null) {
                end.run();
            }
            return;
        }
        panel.animate().translationY(translation).setDuration(duration)
                .setInterpolator(CubicBezierInterpolator.EASE_OUT_QUINT).withEndAction(end).start();
        scrim.animate().alpha(dim).setDuration(duration)
                .setInterpolator(CubicBezierInterpolator.EASE_OUT_QUINT).start();
    }

    private boolean canStartDrag() {
        // Never hijack gestures while the sheet is exiting or when the body still scrolls up.
        return cancelable && !closing && (scrollAtTop == null || scrollAtTop.atTop());
    }

    /**
     * Shared drag state machine for the panel. Returns true once the sheet owns the gesture.
     *
     * A drag only starts after a mostly vertical move, so horizontal sliders and taps on the
     * controls inside the sheet keep working. Interception also stops as soon as the body
     * scroller reports that it is not at the top.
     */
    private boolean handleDrag(MotionEvent event) {
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN: {
                downX = event.getX();
                downY = event.getY();
                dragBase = panel.getTranslationY();
                dragging = false;
                tracking = true;
                activePointerId = event.getPointerId(0);
                releaseVelocityTracker();
                velocityTracker = VelocityTracker.obtain();
                velocityTracker.addMovement(event);
                return false;
            }
            case MotionEvent.ACTION_MOVE: {
                if (!tracking) {
                    return false;
                }
                if (activePointerId != MotionEvent.INVALID_POINTER_ID) {
                    velocityTracker.addMovement(event);
                    final float dy = event.getY() - downY;
                    final float dx = Math.abs(event.getX() - downX);
                    if (!dragging) {
                        final boolean allowed = canStartDrag();
                        if (dy <= touchSlop || dy <= dx * 1.5f || !allowed) {
                            if (!allowed) {
                                // The body still consumes this gesture: rebase so that a sheet
                                // drag starting at the top does not jump by the scrolled distance.
                                dragBase = panel.getTranslationY();
                                downX = event.getX();
                                downY = event.getY();
                            }
                            return false;
                        }
                        // Take over a running entrance/settle animation at its current offset.
                        dragging = true;
                        dragBase -= touchSlop;
                        panel.animate().cancel();
                        scrim.animate().cancel();
                        dragThresholdPx = Math.min(dp(96),
                                Math.max(dp(64), panel.getHeight() * DRAG_CLOSE_FRACTION));
                    }
                    final float offset = Math.max(0f, dragBase + dy);
                    panel.setTranslationY(offset);
                    scrim.setAlpha(dimAmount * (1f - Math.min(1f,
                            offset / Math.max(1f, panel.getHeight() * 0.9f))));
                    return true;
                }
                return false;
            }
            case MotionEvent.ACTION_UP: {
                if (!dragging) {
                    endDrag();
                    return false;
                }
                final float velocity;
                if (velocityTracker != null && activePointerId != MotionEvent.INVALID_POINTER_ID) {
                    velocityTracker.addMovement(event);
                    velocityTracker.computeCurrentVelocity(1000);
                    velocity = velocityTracker.getYVelocity(activePointerId);
                } else {
                    velocity = 0f;
                }
                final boolean close = panel.getTranslationY() > dragThresholdPx || velocity > dp(900);
                endDrag();
                if (close) {
                    cancelWithAnimation();
                } else {
                    animateTo(0f, dimAmount, 180, null);
                }
                return true;
            }
            case MotionEvent.ACTION_POINTER_DOWN:
            case MotionEvent.ACTION_CANCEL: {
                if (!dragging) {
                    endDrag();
                    return false;
                }
                // A second finger means the user is not dismissing; spring back.
                endDrag();
                animateTo(0f, dimAmount, 180, null);
                return true;
            }
            default:
                return false;
        }
    }

    private void endDrag() {
        tracking = false;
        dragging = false;
        activePointerId = MotionEvent.INVALID_POINTER_ID;
        releaseVelocityTracker();
    }

    private void releaseVelocityTracker() {
        if (velocityTracker != null) {
            velocityTracker.recycle();
            velocityTracker = null;
        }
    }

    private static boolean animationsEnabled() {
        // Smart Frame Throttling is the Hgram-wide "less motion" switch; keep the system one too.
        return SharedConfig.animationsEnabled() && !HgramConfig.isSmartFrameThrottlingEnabled()
                && (Build.VERSION.SDK_INT < 26 || ValueAnimator.areAnimatorsEnabled());
    }

    private final class SheetPanel extends FrameLayout {
        SheetPanel(Context context) {
            super(context);
        }

        @Override
        public boolean onInterceptTouchEvent(MotionEvent event) {
            return handleDrag(event) || super.onInterceptTouchEvent(event);
        }

        @Override
        public boolean onTouchEvent(MotionEvent event) {
            return handleDrag(event) || super.onTouchEvent(event);
        }
    }
}
