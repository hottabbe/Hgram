package xyz.nextalone.nagram.hgram;

/** Pure display rules for the Hgram wordmark in compact headers. */
public final class HgramBrandLabel {

    private HgramBrandLabel() {
    }

    /**
     * The header mark itself renders the leading "H", so the brand label starts at "gram".
     * Only the normalized brand value is shortened; user-defined titles are returned as-is.
     */
    public static String displayText(String title) {
        if (title == null) {
            return null;
        }
        return title.equalsIgnoreCase("Hgram") ? "gram" : title;
    }

    /**
     * Side-bearing gap between the "g" and "r" ink, matching normal inter-letter spacing.
     * Values come from the actual TextView paint, not a hard-coded dp.
     */
    public static int markGapPx(float advanceG, float inkRightG, float inkLeftR) {
        if (!Float.isFinite(advanceG) || !Float.isFinite(inkRightG) || !Float.isFinite(inkLeftR)) {
            return 0;
        }
        return Math.max(0, Math.round(advanceG - inkRightG + inkLeftR));
    }

    /** Shift the rendered mark so its right ink column touches the drawable's right edge. */
    public static int markRightShiftPx(int size, int inkRight) {
        if (size <= 0 || inkRight < 0) {
            return 0;
        }
        return Math.max(0, size - 1 - inkRight);
    }
}
