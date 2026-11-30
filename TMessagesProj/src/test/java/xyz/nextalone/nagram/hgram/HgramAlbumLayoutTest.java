package xyz.nextalone.nagram.hgram;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class HgramAlbumLayoutTest {

    private static final int LEFT = 1;
    private static final int RIGHT = 2;
    private static final int TOP = 4;
    private static final int BOTTOM = 8;

    @Test
    public void heroAndRemainingThumbnailsFillTheAlbumWidth() {
        HgramAlbumLayout.Layout layout = HgramAlbumLayout.createIfEligible(
                true, 4, false, false, false, false, false,
                800, 200, false, false, new boolean[4]);
        assertNotNull(layout);
        assertEquals(2, layout.maxX);
        assertEquals(4, layout.slots.length);

        HgramAlbumLayout.Slot hero = layout.slots[0];
        assertEquals(0, hero.minX);
        assertEquals(2, hero.maxX);
        assertEquals(0, hero.minY);
        assertEquals(800, hero.width);
        assertEquals(1f, hero.height, 0.001f);
        assertEquals(LEFT | RIGHT | TOP, hero.flags);

        int thumbnailWidth = 0;
        for (int i = 1; i < layout.slots.length; i++) {
            HgramAlbumLayout.Slot slot = layout.slots[i];
            assertEquals(i - 1, slot.minX);
            assertEquals(1, slot.minY);
            assertEquals(0.01f, slot.height, 0.001f);
            assertEquals(BOTTOM, slot.flags & BOTTOM);
            thumbnailWidth += slot.width;
        }
        assertEquals(800, thumbnailWidth);
        assertEquals(266, layout.slots[1].width);
        assertEquals(268, layout.slots[3].width);
        assertTrue((layout.slots[1].flags & LEFT) != 0);
        assertTrue((layout.slots[3].flags & RIGHT) != 0);
    }

    @Test
    public void outgoingAndIncomingEdgesAvatarsAndShareOffsetsMatchTelegram() {
        HgramAlbumLayout.Layout outgoing = HgramAlbumLayout.create(
                3, 800, 200, true, false, new boolean[]{true, true, true});
        assertEquals(1000, outgoing.slots[0].spanSize);
        assertTrue(outgoing.slots[0].edge);
        assertEquals(600, outgoing.slots[1].spanSize);
        assertEquals(400, outgoing.slots[1].width);
        assertTrue(outgoing.slots[2].edge);
        assertEquals(400, outgoing.slots[2].width);

        HgramAlbumLayout.Layout incoming = HgramAlbumLayout.create(
                3, 800, 200, false, false, new boolean[]{true, true, true});
        assertEquals(1000, incoming.slots[0].spanSize);
        assertEquals(908, incoming.slots[0].width);
        assertTrue(incoming.slots[0].edge);
        assertEquals(508, incoming.slots[1].spanSize);
        assertEquals(508, incoming.slots[1].width);
        assertTrue(incoming.slots[1].edge);
        assertEquals(492, incoming.slots[2].spanSize);
        assertEquals(400, incoming.slots[2].width);
        assertFalse(incoming.slots[2].edge);

        HgramAlbumLayout.Layout shared = HgramAlbumLayout.create(
                3, 750, 250, true, false, null);
        assertEquals(1000, shared.slots[0].spanSize);
        assertEquals(625, shared.slots[1].spanSize);
        assertEquals(375, shared.slots[1].width);
    }

    @Test
    public void reversedGroupMapsAvatarFlagsFromStorageToVisualSlots() {
        boolean[] avatars = {false, true, false, true};
        HgramAlbumLayout.Layout layout = HgramAlbumLayout.create(
                4, 800, 200, false, true, avatars);
        // Visual slots use storage indexes 3, 2, 1, 0.
        assertEquals(908, layout.slots[0].width);
        assertEquals(266, layout.slots[1].width);
        assertEquals(266, layout.slots[2].spanSize);
        assertEquals(266, layout.slots[2].width);
        assertEquals(468, layout.slots[3].spanSize);
        assertEquals(268, layout.slots[3].width);

        HgramAlbumLayout.Layout straight = HgramAlbumLayout.create(
                4, 800, 200, false, false, avatars);
        assertEquals(800, straight.slots[0].width);
        assertEquals(374, straight.slots[1].width);
        assertEquals(360, straight.slots[3].spanSize);
    }

    @Test
    public void disabledSmallDocumentCompactPaidGroupMediaAndSiblingPassThrough() {
        assertNull(HgramAlbumLayout.createIfEligible(
                false, 4, false, false, false, false, false, 800, 200, false, false, null));
        assertNull(HgramAlbumLayout.createIfEligible(
                true, 2, false, false, false, false, false, 800, 200, false, false, null));
        assertNull(HgramAlbumLayout.createIfEligible(
                true, 4, true, false, false, false, false, 800, 200, false, false, null));
        assertNull(HgramAlbumLayout.createIfEligible(
                true, 4, false, true, false, false, false, 800, 200, false, false, null));
        assertNull(HgramAlbumLayout.createIfEligible(
                true, 4, false, false, true, false, false, 800, 200, false, false, null));
        assertNull(HgramAlbumLayout.createIfEligible(
                true, 4, false, false, false, true, false, 800, 200, false, false, null));
        assertNull(HgramAlbumLayout.createIfEligible(
                true, 4, false, false, false, false, true, 800, 200, false, false, null));
        assertFalse(HgramAlbumLayout.isEligible(
                true, 1, false, false, false, false, false));
    }

    @Test
    public void nativeSiblingCandidatesStayOnTheNativeGrid() {
        assertTrue(HgramAlbumLayout.isNativeSibling(3, 0.7f, false));
        assertFalse(HgramAlbumLayout.isNativeSibling(3, 0.7f, true));
        assertFalse(HgramAlbumLayout.isNativeSibling(3, 1f, false));
        assertTrue(HgramAlbumLayout.isNativeSibling(4, 1f, false));
        assertTrue(HgramAlbumLayout.isNativeSibling(4, 0.7f, false));
        assertFalse(HgramAlbumLayout.isNativeSibling(4, 1.3f, false));
        assertFalse(HgramAlbumLayout.isNativeSibling(2, 0.7f, false));
    }

    @Test
    public void incomingAvatarRowsStayWithinTheAlbumGrid() {
        for (int count = 3; count <= 5; count++) {
            final boolean[] avatars = new boolean[count];
            for (int i = 0; i < count; i++) avatars[i] = true;
            final HgramAlbumLayout.Layout layout = HgramAlbumLayout.create(
                    count, 800, 200, false, false, avatars);
            assertNotNull(layout);
            assertEquals(1000, layout.slots[0].spanSize);
            int rowSpan = 0;
            for (int i = 1; i < layout.slots.length; i++) {
                assertTrue(layout.slots[i].width > 0);
                rowSpan += layout.slots[i].spanSize;
            }
            assertTrue(rowSpan <= 1000);
        }
    }
}
