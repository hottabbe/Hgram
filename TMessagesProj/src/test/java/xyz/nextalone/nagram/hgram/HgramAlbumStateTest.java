package xyz.nextalone.nagram.hgram;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class HgramAlbumStateTest {

    @Test
    public void visualIndexMapsToReversedStorageOrder() {
        assertEquals(0, HgramAlbumState.messageIndex(0, 4, false));
        assertEquals(3, HgramAlbumState.messageIndex(0, 4, true));
        assertEquals(1, HgramAlbumState.messageIndex(2, 4, true));
        assertEquals(-1, HgramAlbumState.messageIndex(4, 4, true));
        assertEquals(-1, HgramAlbumState.messageIndex(0, 0, false));
    }

    @Test
    public void selectionWrapsInBothDirections() {
        assertEquals(2, HgramAlbumState.advance(-1, 0, 3));
        assertEquals(2, HgramAlbumState.advance(0, -1, 3));
        assertEquals(1, HgramAlbumState.advance(2, 2, 3));
        assertEquals(0, HgramAlbumState.advance(7, -7, 3));
        assertEquals(1, HgramAlbumState.wrap(Integer.MIN_VALUE, 3));
    }

    @Test
    public void thresholdDirectionAndCancellationArePure() {
        assertTrue(HgramAlbumState.shouldAdvance(true, -80f, 300f, 40f, false));
        assertFalse(HgramAlbumState.shouldAdvance(true, 80f, 300f, 40f, false));
        assertFalse(HgramAlbumState.shouldAdvance(true, 80f, 300f, 40f, true));
        assertTrue(HgramAlbumState.shouldAdvance(true, -80f, 300f, 40f, true));
        assertFalse(HgramAlbumState.shouldAdvance(true, -75f, 300f, 40f, false));
        assertFalse(HgramAlbumState.shouldAdvance(false, -80f, 300f, 40f, false));
        assertEquals(300f, HgramAlbumState.settleTarget(-80f, true, 300f), 0.01f);
        assertEquals(-300f, HgramAlbumState.settleTarget(80f, true, 300f), 0.01f);
        assertEquals(0f, HgramAlbumState.settleTarget(-80f, false, 300f), 0.01f);
        assertEquals(300f, HgramAlbumState.clampOffset(500f, 300f), 0.01f);
        assertEquals(-300f, HgramAlbumState.clampOffset(-500f, 300f), 0.01f);
    }

    @Test
    public void headTailAndFooterMatchGroupedPositionFlags() {
        assertTrue(HgramAlbumState.isHead(0, 0));
        assertFalse(HgramAlbumState.isTail(0, 0));
        assertFalse(HgramAlbumState.isFooter(false, true, true, true));
        assertTrue(HgramAlbumState.isFooter(true, false, true, true));
        assertTrue(HgramAlbumState.isFooter(true, true, false, false));
        assertFalse(HgramAlbumState.isFooter(true, false, true, false));
    }

    @Test
    public void gestureResolvesForwardAndBackwardInBothDirections() {
        HgramAlbumState.GestureDecision d =
                HgramAlbumState.resolveGesture(true, -80f, 300f, 40f, false);
        assertEquals(HgramAlbumState.Gesture.FORWARD, d.gesture);
        assertEquals(1, d.indexDelta);
        assertEquals(300f, d.targetOffset, 0.01f);

        d = HgramAlbumState.resolveGesture(true, 80f, 300f, 40f, false);
        assertEquals(HgramAlbumState.Gesture.BACKWARD, d.gesture);
        assertEquals(-1, d.indexDelta);
        assertEquals(-300f, d.targetOffset, 0.01f);

        d = HgramAlbumState.resolveGesture(true, 80f, 300f, 40f, true);
        assertEquals(HgramAlbumState.Gesture.BACKWARD, d.gesture);
        assertEquals(-1, d.indexDelta);
        assertEquals(-300f, d.targetOffset, 0.01f);

        d = HgramAlbumState.resolveGesture(true, -80f, 300f, 40f, true);
        assertEquals(HgramAlbumState.Gesture.FORWARD, d.gesture);
        assertEquals(1, d.indexDelta);
        assertEquals(300f, d.targetOffset, 0.01f);
    }

    @Test
    public void rtlCommittedCardMatchesAnimatedIncoming() {
        for (float offset : new float[]{-80f, 80f}) {
            for (boolean rtl : new boolean[]{false, true}) {
                HgramAlbumState.GestureDecision d =
                        HgramAlbumState.resolveGesture(true, offset, 300f, 40f, rtl);
                assertEquals(HgramAlbumState.direction(offset), d.indexDelta);
                assertEquals(Math.signum(d.indexDelta), Math.signum(d.targetOffset), 0.0f);
            }
        }
        assertEquals(5, HgramAlbumState.advance(0, -1, 6));
        assertEquals(HgramAlbumState.Gesture.NONE,
                HgramAlbumState.resolveGesture(false, -80f, 300f, 40f, false).gesture);
    }

    @Test
    public void gestureIsCancelledAtThresholdAndZeroWidth() {
        assertEquals(HgramAlbumState.Gesture.NONE,
                HgramAlbumState.resolveGesture(false, -80f, 300f, 40f, false).gesture);
        assertEquals(HgramAlbumState.Gesture.NONE,
                HgramAlbumState.resolveGesture(true, -75f, 300f, 40f, false).gesture);
        assertEquals(HgramAlbumState.Gesture.FORWARD,
                HgramAlbumState.resolveGesture(true, -75.1f, 300f, 40f, false).gesture);
        assertEquals(HgramAlbumState.Gesture.NONE,
                HgramAlbumState.resolveGesture(true, -80f, 0f, 40f, false).gesture);
    }

    @Test
    public void oneItemAlbumAlwaysStaysOnItsOnlyCard() {
        assertEquals(0, HgramAlbumState.advance(0, 1, 1));
        assertEquals(0, HgramAlbumState.advance(0, -100, 1));
        assertEquals(0, HgramAlbumState.messageIndex(0, 1, true));
        assertTrue(HgramAlbumState.isHead(0, 0));
        assertFalse(HgramAlbumState.isTail(0, 0));
    }
}
