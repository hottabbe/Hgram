package xyz.nextalone.nagram.hgram;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class HgramAdsFilterTest {

    @Test
    public void ownerHideAlwaysWins() {
        assertTrue(HgramAdsFilter.shouldHide(true, false, false));
        assertTrue(HgramAdsFilter.shouldHide(true, true, false));
    }

    @Test
    public void sponsoredHonorsSetting() {
        assertTrue(HgramAdsFilter.shouldHide(false, true, true));
        assertFalse(HgramAdsFilter.shouldHide(false, true, false));
    }

    @Test
    public void ordinaryPostsAreNotHidden() {
        assertFalse(HgramAdsFilter.shouldHide(false, false, true));
        assertFalse(HgramAdsFilter.shouldHide(false, false, false));
    }
}
