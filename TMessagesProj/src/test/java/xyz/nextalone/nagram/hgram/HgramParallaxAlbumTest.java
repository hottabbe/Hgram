package xyz.nextalone.nagram.hgram;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public class HgramParallaxAlbumTest {
    @Test
    public void settlesInEitherDirectionWithoutWrapping() {
        assertEquals(2, HgramParallaxAlbum.flingTarget(1.2f, 4f, 4));
        assertEquals(0, HgramParallaxAlbum.flingTarget(.8f, -4f, 4));
        assertEquals(1, HgramParallaxAlbum.flingTarget(1.2f, 0, 4));
        assertEquals(0, HgramParallaxAlbum.flingTarget(0, -100f, 4));
        assertEquals(3, HgramParallaxAlbum.flingTarget(3, 100f, 4));
    }

    @Test
    public void rubberBandOnlyResistsBeyondTheFirstAndLastPage() {
        assertEquals(1.25f, HgramParallaxAlbum.rubberBand(1.25f, 4), 0f);
        assertEquals(0f, HgramParallaxAlbum.rubberBand(0f, 4), 0f);
        assertEquals(3f, HgramParallaxAlbum.rubberBand(3f, 4), 0f);
        float startPull = HgramParallaxAlbum.rubberBand(-1f, 4);
        float endPull = HgramParallaxAlbum.rubberBand(4f, 4);
        assertTrue(startPull < 0 && startPull > -.25f);
        assertTrue(endPull > 3 && endPull < 3.25f);
        assertEquals(-startPull, endPull - 3f, .0001f);
    }
}
