package xyz.nextalone.nagram.hgram;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class HgramSttRetryPolicyTest {

    @Test
    public void retriesOnlyBeforeAnyOutputAndOnlyOnce() {
        assertTrue(HgramSttRetryPolicy.canRetry(false, false, false));
        assertFalse(HgramSttRetryPolicy.canRetry(true, false, false));
        assertFalse(HgramSttRetryPolicy.canRetry(false, true, false));
        assertFalse(HgramSttRetryPolicy.canRetry(false, false, true));
    }
}
