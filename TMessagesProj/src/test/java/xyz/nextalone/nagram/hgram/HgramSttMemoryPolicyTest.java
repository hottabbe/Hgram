package xyz.nextalone.nagram.hgram;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class HgramSttMemoryPolicyTest {

    @Test
    public void requiresAvailableMemoryAndHealthyDevice() {
        assertTrue(HgramSttMemoryPolicy.hasEnough(600L, 500L, false, false));
        assertFalse(HgramSttMemoryPolicy.hasEnough(499L, 500L, false, false));
        assertFalse(HgramSttMemoryPolicy.hasEnough(600L, 500L, true, false));
        assertFalse(HgramSttMemoryPolicy.hasEnough(600L, 500L, false, true));
    }
}
