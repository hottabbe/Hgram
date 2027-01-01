package tw.nekomimi.nekogram.settings;

import android.app.Application;
import android.os.Handler;
import android.os.Looper;

import androidx.test.core.app.ApplicationProvider;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.telegram.messenger.ApplicationLoader;

import tw.nekomimi.nekogram.helpers.PasscodeHelper;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

@RunWith(RobolectricTestRunner.class)
@Config(application = Application.class)
public class NekoSettingsNavigationTest {
    @Test
    public void oldLinksFollowTheirRowsAndHiddenPasscodeHasNoLink() {
        ApplicationLoader.applicationContext = ApplicationProvider.getApplicationContext();
        ApplicationLoader.applicationHandler = new Handler(Looper.getMainLooper());
        NekoSettingsActivity screen = new NekoSettingsActivity();
        assertEquals("about", screen.getKey());
        for (boolean hidden : new boolean[]{false, true, false}) {
            PasscodeHelper.setHideSettings(hidden);
            screen.updateRows();
            for (String key : new String[]{"categories", "general", "home_layout", "account", "chat",
                    "experiment", "debug", "hgram", "about", "channel", "channelTips", "sourceCode",
                    "translation", "datacenter", "networkLog", "settings", "importSettings",
                    "exportSettings", "resetSettings"}) {
                assertTrue(key, screen.rowMap.containsKey(key));
                assertEquals(key, screen.rowMapReverse.get(screen.rowMap.get(key)));
            }
            assertEquals(!hidden, screen.rowMap.containsKey("passcode"));
            if (hidden) assertFalse(screen.rowMapReverse.containsValue("passcode"));
            assertTrue(screen.rowMap.get("settings") < screen.rowMap.get("resetSettings"));
        }
    }
}
