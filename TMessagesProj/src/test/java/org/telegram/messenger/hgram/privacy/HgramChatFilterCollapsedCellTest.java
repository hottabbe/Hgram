package org.telegram.messenger.hgram.privacy;

import android.app.Application;
import android.view.View.MeasureSpec;

import androidx.test.core.app.ApplicationProvider;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.telegram.messenger.ApplicationLoader;
import tw.nekomimi.nekogram.NekoConfig;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

@RunWith(RobolectricTestRunner.class)
@Config(application = Application.class, sdk = 34,
        shadows = {HgramChatFilterCollapsedCellTest.NoJni.class})
public class HgramChatFilterCollapsedCellTest {
    @org.robolectric.annotation.Implements(org.telegram.tgnet.ConnectionsManager.class)
    public static class NoJni {
        @org.robolectric.annotation.Implementation
        protected static int native_isTestBackend(int instance) {
            return 0;
        }
    }

    @Test
    public void recycledPlaceholderOnlyTakesSpaceWhenVisible() {
        ApplicationLoader.applicationContext = ApplicationProvider.getApplicationContext();
        // Robolectric exposes only two root directories; pin the media cache before Theme loads.
        NekoConfig.cachePath.setConfigString(
                ApplicationLoader.applicationContext.getCacheDir().getAbsolutePath());
        HgramChatFilterCollapsedCell cell =
                new HgramChatFilterCollapsedCell(ApplicationLoader.applicationContext, null);
        int width = MeasureSpec.makeMeasureSpec(320, MeasureSpec.EXACTLY);
        int height = MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED);

        cell.bind("Filtered message", () -> {});
        cell.measure(width, height);
        assertTrue(cell.getMeasuredHeight() > 0);

        cell.clear();
        cell.measure(width, height);
        assertEquals(0, cell.getMeasuredHeight());

        cell.bind("Filtered message", () -> {});
        cell.measure(width, height);
        assertTrue(cell.getMeasuredHeight() > 0);
    }
}
