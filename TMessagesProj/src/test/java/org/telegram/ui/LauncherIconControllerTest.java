package org.telegram.ui;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class LauncherIconControllerTest {

    private static final String[] LEGACY_ALIASES = {
            "OutlineIcon", "BlockGoogleIcon", "GlassDefaultIcon", "GlassBlurBlueIcon",
            "GlassGoogleIcon", "GlassNielloIcon", "GlassBlueIcon", "GlassDarkBlueIcon",
            "BlackIcon", "BlockBlackIcon", "BlockPurpleIcon", "TurboIcon", "NoxIcon"
    };

    @Test
    public void removedIconKeysExcludeSelectableIcons() {
        for (LauncherIconController.LauncherIcon icon : LauncherIconController.LauncherIcon.values()) {
            assertFalse(icon.name() + " must stay selectable",
                    LauncherIconController.isRemovedIconKey(icon.name()));
        }
    }

    @Test
    public void migrationDisablesEveryLegacyAlias() {
        for (String key : LEGACY_ALIASES) {
            assertTrue(key + " must be migrated", LauncherIconController.isRemovedIconKey(key));
        }
        assertFalse(LauncherIconController.isRemovedIconKey("NeonIcon"));
        assertFalse(LauncherIconController.isRemovedIconKey("PremiumIcon"));
    }
}
