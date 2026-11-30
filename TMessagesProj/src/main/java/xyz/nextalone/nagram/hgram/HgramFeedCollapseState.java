package xyz.nextalone.nagram.hgram;

/**
 * Pure presentation gate for posts already classified or matched by the Hgram feed engines.
 * This does not inspect or score post text.
 */
public final class HgramFeedCollapseState {

    private HgramFeedCollapseState() {
    }

    public static boolean isCollapsed(
            HgramContentHeuristics.Reason reason,
            HgramPostDeduplicator.Match duplicate,
            boolean cleanFeedEnabled,
            boolean similarPostDeduplicationEnabled,
            boolean expanded
    ) {
        if (expanded) {
            return false;
        }
        return duplicate != null && similarPostDeduplicationEnabled
                || reason != null && reason != HgramContentHeuristics.Reason.NONE && cleanFeedEnabled;
    }
}
