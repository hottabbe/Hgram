package xyz.nextalone.nagram.hgram;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class HgramSttResultPolicyTest {

    @Test
    public void failedRequestIsNotFollowedByDone() {
        assertFalse(HgramSttResultPolicy.shouldSendDone(true));
    }

    @Test
    public void successfulOrCancelledRequestStillSendsDone() {
        assertTrue(HgramSttResultPolicy.shouldSendDone(false));
    }
}
