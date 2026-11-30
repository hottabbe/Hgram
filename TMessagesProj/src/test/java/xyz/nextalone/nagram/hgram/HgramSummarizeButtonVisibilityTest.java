package xyz.nextalone.nagram.hgram;

import org.junit.Test;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class HgramSummarizeButtonVisibilityTest {

    @Test
    public void compactMergedAndSecretContextsStaySuppressed() {
        assertTrue(HgramSummaryButtonState.isContextVisible(false, false, false));
        assertFalse(HgramSummaryButtonState.isContextVisible(true, false, false));
        assertFalse(HgramSummaryButtonState.isContextVisible(false, true, false));
        assertFalse(HgramSummaryButtonState.isContextVisible(false, false, true));
    }

    @Test
    public void eligiblePrivateTextUsesHgramBindGate() {
        assertTrue(HgramSummaryButtonState.isVisible(true, false, false, true, false));
        assertFalse(HgramSummaryButtonState.isVisible(false, false, false, true, false));
        // Disabled summarizer/setting or a message below the word threshold arrives as false.
        assertFalse(HgramSummaryButtonState.isVisible(true, false, false, false, false));
    }

    @Test
    public void existingSummaryKeepsCloseButtonOnlyInAllowedContext() {
        assertTrue(HgramSummaryButtonState.isVisible(true, false, true, false, false));
        assertFalse(HgramSummaryButtonState.isVisible(false, false, true, false, false));
    }

    @Test
    public void voiceSummaryVisibilitySurvivesTextThresholdChanges() {
        assertTrue(HgramSummaryButtonState.isVisible(true, true, false, false, false));
        assertTrue(HgramSummaryButtonState.isVisible(false, true, false, false, false));
    }

    @Test
    public void upstreamTranslationFallbackDoesNotRequireHgramGate() {
        assertTrue(HgramSummaryButtonState.isVisible(false, false, false, false, true));
        assertTrue(HgramSummaryButtonState.isVisible(true, false, false, false, true));
        assertFalse(HgramSummaryButtonState.isVisible(false, false, false, false, false));
    }
}
