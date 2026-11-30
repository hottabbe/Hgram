package xyz.nextalone.nagram.hgram;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class HgramUploadGateTest {

    @Test
    public void fastUploadStartsAtMostConfiguredRequests() {
        int maxRequests = 4;
        int started = 0;
        for (int attempt = 0; attempt < 8; attempt++) {
            if (HgramUploadGate.hasCapacity(started, maxRequests)) {
                started++;
            }
        }
        assertEquals(4, started);
        assertEquals(0, maxRequests - started);
    }

    @Test
    public void encryptedIvPoolNeverDrains() {
        int maxRequests = 4;
        int freeRequestIvs = maxRequests;
        int started = 0;
        for (int attempt = 0; attempt < 8; attempt++) {
            if (HgramUploadGate.hasCapacity(started, maxRequests)) {
                started++;
                freeRequestIvs--;
            }
        }
        assertTrue(freeRequestIvs >= 0);
        assertEquals(0, freeRequestIvs);
    }

    @Test
    public void slowNetworkKeepsSingleInitialRequest() {
        int maxRequests = 1;
        int started = 0;
        for (int attempt = 0; attempt < 8; attempt++) {
            if (HgramUploadGate.hasCapacity(started, maxRequests)) {
                started++;
            }
        }
        assertEquals(1, started);
    }
}
