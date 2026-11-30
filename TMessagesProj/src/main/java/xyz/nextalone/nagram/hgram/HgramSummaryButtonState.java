package xyz.nextalone.nagram.hgram;

/**
 * Pure state of the ✨ summarize button. Kept outside the view so visibility and loading can be
 * asserted without a recycled cell; bubble geometry stays in {@link HgramSummarizer}.
 */
public final class HgramSummaryButtonState {

    private HgramSummaryButtonState() {
    }

    /**
     * The loading look replaces the icon only inside an already visible button and never over an
     * open summary: a threshold-hidden button must not become visible because a request is running.
     *
     * @param drawSummarizeButton the button is visible under the unchanged decision in the cell
     * @param inFlight            the message has a request in {@code HgramSummarizer.isInFlight}
     * @param summaryOpen         the message currently shows an existing summary
     */
    public static boolean isLoading(boolean drawSummarizeButton, boolean inFlight, boolean summaryOpen) {
        return drawSummarizeButton && inFlight && !summaryOpen;
    }

    /** Compact cells, merged chains and secret chats never expose the local summarize button. */
    public static boolean isContextVisible(boolean compactMode, boolean hasMergeChain,
                                           boolean secretChat) {
        return !compactMode && !hasMergeChain && !secretChat;
    }

    /**
     * Visibility after the cell has checked its bind context. Voice summaries carry their own
     * private-chat eligibility; text and persisted summaries require the Hgram bind gate. The
     * upstream translation fallback remains available independently of that gate.
     */
    public static boolean isVisible(boolean hgramSummaryAllowed, boolean voiceButtonVisible,
                                    boolean existingSummaryOpen, boolean textEligible,
                                    boolean translationSummarizable) {
        if (voiceButtonVisible) return true;
        if (hgramSummaryAllowed && (existingSummaryOpen || textEligible)) return true;
        return translationSummarizable;
    }
}
