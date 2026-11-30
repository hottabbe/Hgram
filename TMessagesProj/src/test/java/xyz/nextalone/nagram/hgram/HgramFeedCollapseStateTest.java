package xyz.nextalone.nagram.hgram;

import org.junit.Test;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

public class HgramFeedCollapseStateTest {

    private static final String POST = "Сегодня городская комиссия представила подробный доклад о развитии общественного транспорта и новых маршрутах, которые начнут работать в следующем месяце.";

    @Test
    public void classifiedAdvertisementCollapsesOnlyWhenCleanFeedIsEnabled() {
        HgramContentHeuristics.Reason reason = HgramContentHeuristics.classify(
                "#реклама Подробности акции и условия размещены в публикации для наших читателей.");

        assertTrue(HgramFeedCollapseState.isCollapsed(reason, null, true, false, false));
        assertFalse(HgramFeedCollapseState.isCollapsed(reason, null, false, false, false));
    }

    @Test
    public void classifiedClickbaitUsesTheSameCleanFeedGate() {
        HgramContentHeuristics.Reason reason = HgramContentHeuristics.classify(
                "Вы не поверите, что произошло на этой неделе. Подробный разбор событий и вся важная информация внутри.");

        assertTrue(HgramFeedCollapseState.isCollapsed(reason, null, true, false, false));
        assertFalse(HgramFeedCollapseState.isCollapsed(reason, null, false, false, false));
    }

    @Test
    public void ordinaryPostStaysVisible() {
        HgramContentHeuristics.Reason reason = HgramContentHeuristics.classify(POST);

        assertFalse(HgramFeedCollapseState.isCollapsed(reason, null, true, true, false));
    }

    @Test
    public void dedupMatchCollapsesOnlyWhenDeduplicationIsEnabled() {
        HgramPostDeduplicator deduplicator = new HgramPostDeduplicator();
        deduplicator.rememberSeen(POST, -100, 10, "@first_channel", 1_000);
        HgramPostDeduplicator.Match duplicate = deduplicator.findSimilar(
                POST.replace(',', '!'), -200, 2_000);
        assertNotNull(duplicate);

        assertTrue(HgramFeedCollapseState.isCollapsed(
                HgramContentHeuristics.Reason.NONE, duplicate, false, true, false));
        assertFalse(HgramFeedCollapseState.isCollapsed(
                HgramContentHeuristics.Reason.NONE, duplicate, false, false, false));
    }

    @Test
    public void expansionRestoresPostEvenWhenBothFeaturesMatched() {
        HgramPostDeduplicator deduplicator = new HgramPostDeduplicator();
        deduplicator.rememberSeen(POST, -100, 10, "@first_channel", 1_000);
        HgramPostDeduplicator.Match duplicate = deduplicator.findSimilar(
                POST.replace(',', '!'), -200, 2_000);
        assertNotNull(duplicate);
        HgramContentHeuristics.Reason reason = HgramContentHeuristics.classify(
                "#реклама Подробности акции и условия размещены в публикации для наших читателей.");

        assertFalse(HgramFeedCollapseState.isCollapsed(reason, duplicate, true, true, true));
    }

    @Test
    public void disabledFeaturesSkipClassifiedAndMatchedPosts() {
        HgramPostDeduplicator deduplicator = new HgramPostDeduplicator();
        deduplicator.rememberSeen(POST, -100, 10, "@first_channel", 1_000);
        HgramPostDeduplicator.Match duplicate = deduplicator.findSimilar(
                POST.replace(',', '!'), -200, 2_000);
        assertNotNull(duplicate);
        HgramContentHeuristics.Reason reason = HgramContentHeuristics.classify(
                "#реклама Подробности акции и условия размещены в публикации для наших читателей.");

        assertFalse(HgramFeedCollapseState.isCollapsed(reason, duplicate, false, false, false));
    }
}
