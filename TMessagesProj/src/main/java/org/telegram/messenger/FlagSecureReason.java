package org.telegram.messenger;

import android.view.Window;
import android.view.WindowManager;

import org.telegram.messenger.hgram.privacy.HgramContentPolicy;

import java.util.HashMap;

public class FlagSecureReason {

    private static HashMap<Window, SecureCounts> currentSecureReasons;

    private final Window window;
    private final boolean contentReason;
    private final FlagSecureCondition condition;

    public FlagSecureReason(Window window, FlagSecureCondition condition) {
        this(window, true, condition);
    }

    /**
     * @param contentReason {@code true} for chat/media/content restrictions that the screenshot
     *                      preference may relax; {@code false} for passcode/payment/security
     *                      reasons that must never be cleared by that preference.
     */
    public FlagSecureReason(Window window, boolean contentReason, FlagSecureCondition condition) {
        this.window = window;
        this.contentReason = contentReason;
        this.condition = condition;
    }

    private boolean attached = false;
    private boolean value = false;

    public void invalidate() {
        boolean newValue = attached && condition != null && condition.run();
        if (newValue != value) {
            update((value = newValue) ? +1 : -1);
        }
    }

    public void attach() {
        if (attached) {
            return;
        }
        attached = true;
        invalidate();
    }

    public void detach() {
        if (!attached) {
            return;
        }
        attached = false;
        invalidate();
    }

    private void update(int add) {
        if (currentSecureReasons == null) {
            currentSecureReasons = new HashMap<>();
        }

        SecureCounts counts = currentSecureReasons.get(window);
        if (counts == null) {
            counts = new SecureCounts();
        }
        counts.total = Math.max(0, counts.total + add);
        if (!contentReason) {
            counts.security = Math.max(0, counts.security + add);
        }
        if (counts.total <= 0) {
            currentSecureReasons.remove(window);
        } else {
            currentSecureReasons.put(window, counts);
        }

        updateWindowSecure(window);
    }

    private static void updateWindowSecure(Window window) {
        if (window == null) {
            return;
        }

        if (isSecuredNow(window)) {
            window.addFlags(WindowManager.LayoutParams.FLAG_SECURE);
            AndroidUtilities.logFlagSecure();
        } else {
            window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE);
            AndroidUtilities.logFlagSecure();
        }
    }

    public static boolean isSecuredNow(Window window) {
        final SecureCounts counts = currentSecureReasons == null ? null : currentSecureReasons.get(window);
        if (counts == null) {
            return false;
        }
        if (counts.security > 0) {
            return true;
        }
        return counts.total > 0
                && !HgramContentPolicy.allowScreenshots()
                && !HgramContentPolicy.legacyGlobalFlagSecureDisabled();
    }

    public static void refresh(Window window) {
        updateWindowSecure(window);
    }

    public interface FlagSecureCondition {
        boolean run();
    }

    private static final class SecureCounts {
        int total;
        int security;
    }
}
