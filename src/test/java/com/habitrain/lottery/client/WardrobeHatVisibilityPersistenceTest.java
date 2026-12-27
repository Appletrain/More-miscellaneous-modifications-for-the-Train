package com.habitrain.lottery.client;

import com.habitrain.lottery.client.asset.SkinAssetConfig;
import com.habitrain.lottery.client.asset.SkinAssetConfig.HatVisibility;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

class WardrobeHatVisibilityPersistenceTest {

    @TempDir
    Path tempDir;

    private static final class FakeHatFlags implements WardrobeExtras.HatFlags {
        boolean hideAllHats;
        boolean showOwnHatOnly;

        FakeHatFlags(boolean hideAllHats, boolean showOwnHatOnly) {
            this.hideAllHats = hideAllHats;
            this.showOwnHatOnly = showOwnHatOnly;
        }

        @Override
        public boolean hideAllHats() {
            return hideAllHats;
        }

        @Override
        public boolean showOwnHatOnly() {
            return showOwnHatOnly;
        }

        @Override
        public void set(boolean hideAllHats, boolean showOwnHatOnly) {
            this.hideAllHats = hideAllHats;
            this.showOwnHatOnly = showOwnHatOnly;
        }
    }

    @AfterEach
    void tearDown() {
        SkinAssetConfig.resetForTest(null);
        WardrobeExtras.resetHatVisibilityStateForTest();
    }

    @Test
    void cycleHatModePersistsAcrossRestartAndOverwrittenUpstreamDefaults() throws Exception {
        Path configFile = tempDir.resolve("habitrain_lottery-client.json");
        SkinAssetConfig.resetForTest(configFile);
        WardrobeExtras.resetHatVisibilityStateForTest();

        FakeHatFlags session1 = new FakeHatFlags(false, false);
        assertEquals(0, WardrobeExtras.hatMode(session1));
        assertNull(SkinAssetConfig.hatVisibility());

        // 0 (show all) -> 1 (own only)
        WardrobeExtras.cycleHatMode(session1);
        assertEquals(1, WardrobeExtras.hatMode(session1));
        assertFalse(session1.hideAllHats);
        assertTrue(session1.showOwnHatOnly);
        assertTrue(Files.isRegularFile(configFile));

        // Simulate client restart where AutoModpack reset starrailexpress-client.json back to false/false
        SkinAssetConfig.resetForTest(configFile);
        WardrobeExtras.resetHatVisibilityStateForTest();
        FakeHatFlags session2 = new FakeHatFlags(false, false);
        WardrobeExtras.restoreSavedHatMode(session2);
        assertEquals(1, WardrobeExtras.hatMode(session2));
        assertFalse(session2.hideAllHats);
        assertTrue(session2.showOwnHatOnly);

        // 1 (own only) -> 2 (hide all)
        WardrobeExtras.cycleHatMode(session2);
        assertEquals(2, WardrobeExtras.hatMode(session2));
        assertTrue(session2.hideAllHats);
        assertFalse(session2.showOwnHatOnly);

        // Simulate another restart and world join with default upstream config
        SkinAssetConfig.resetForTest(configFile);
        WardrobeExtras.resetHatVisibilityStateForTest();
        FakeHatFlags session3 = new FakeHatFlags(false, false);
        assertEquals(2, WardrobeExtras.hatMode(session3));
        assertTrue(session3.hideAllHats);
        assertFalse(session3.showOwnHatOnly);

        // 2 (hide all) -> 0 (show all) explicitly persisted
        WardrobeExtras.cycleHatMode(session3);
        assertEquals(0, WardrobeExtras.hatMode(session3));
        assertFalse(session3.hideAllHats);
        assertFalse(session3.showOwnHatOnly);

        SkinAssetConfig.resetForTest(configFile);
        WardrobeExtras.resetHatVisibilityStateForTest();
        FakeHatFlags session4 = new FakeHatFlags(true, false);
        WardrobeExtras.restoreSavedHatMode(session4);
        assertEquals(0, WardrobeExtras.hatMode(session4));
        assertFalse(session4.hideAllHats);
        assertFalse(session4.showOwnHatOnly);
    }

    @Test
    void preservesExistingSkinAssetPreferencesWhenUpdatingHatVisibilityAndViceVersa() throws Exception {
        Path configFile = tempDir.resolve("habitrain_lottery-client.json");
        Files.writeString(configFile, """
                {
                  "onDemandSkinAssets": false,
                  "memoryTier": "LOW",
                  "skinTextureQuality": "COMPACT_1024"
                }
                """, StandardCharsets.UTF_8);

        SkinAssetConfig.resetForTest(configFile);
        WardrobeExtras.resetHatVisibilityStateForTest();

        assertFalse(SkinAssetConfig.isOnDemandEnabled());
        assertEquals(SkinAssetConfig.MemoryTier.LOW, SkinAssetConfig.memoryTier());
        assertEquals(SkinAssetConfig.TextureQuality.COMPACT_1024, SkinAssetConfig.textureQuality());
        assertNull(SkinAssetConfig.hatVisibility());

        // Unset hatVisibility must not overwrite a pre-existing upstream SREClientConfig choice
        FakeHatFlags existingUpstream = new FakeHatFlags(true, false);
        WardrobeExtras.restoreSavedHatMode(existingUpstream);
        assertEquals(2, WardrobeExtras.hatMode(existingUpstream));

        // Saving hatVisibility keeps all other settings intact
        SkinAssetConfig.setHatVisibility(HatVisibility.OWN_ONLY);
        SkinAssetConfig.resetForTest(configFile);
        assertFalse(SkinAssetConfig.isOnDemandEnabled());
        assertEquals(SkinAssetConfig.MemoryTier.LOW, SkinAssetConfig.memoryTier());
        assertEquals(SkinAssetConfig.TextureQuality.COMPACT_1024, SkinAssetConfig.textureQuality());
        assertEquals(HatVisibility.OWN_ONLY, SkinAssetConfig.hatVisibility());

        // Saving memoryTier keeps hatVisibility intact
        SkinAssetConfig.setMemoryTier(SkinAssetConfig.MemoryTier.HIGH);
        SkinAssetConfig.resetForTest(configFile);
        assertEquals(SkinAssetConfig.MemoryTier.HIGH, SkinAssetConfig.memoryTier());
        assertEquals(HatVisibility.OWN_ONLY, SkinAssetConfig.hatVisibility());
    }

    @Test
    void upstreamReloadReappliesSavedChoiceAndUpstreamSaveSyncsUserEdits() {
        Path configFile = tempDir.resolve("habitrain_lottery-client.json");
        SkinAssetConfig.resetForTest(configFile);
        WardrobeExtras.resetHatVisibilityStateForTest();

        // Saving default flags while hatVisibility is unset does not create the local file
        FakeHatFlags defaultFlags = new FakeHatFlags(false, false);
        WardrobeExtras.onConfigSaved(defaultFlags);
        assertNull(SkinAssetConfig.hatVisibility());
        assertFalse(Files.exists(configFile));

        // Enabling hideAllHats in SRE's Cloth Config screen persists locally
        FakeHatFlags editedInCloth = new FakeHatFlags(true, false);
        WardrobeExtras.onConfigSaved(editedInCloth);
        assertEquals(HatVisibility.HIDE_ALL, SkinAssetConfig.hatVisibility());

        // Reloading SREClientConfig from an overwritten default file restores HIDE_ALL
        FakeHatFlags reloaded = new FakeHatFlags(false, false);
        WardrobeExtras.onConfigLoaded(reloaded);
        assertTrue(reloaded.hideAllHats);
        assertFalse(reloaded.showOwnHatOnly);

        // Turning hats back on in Cloth Config updates the persisted local choice to SHOW_ALL
        FakeHatFlags restoredInCloth = new FakeHatFlags(false, false);
        WardrobeExtras.onConfigSaved(restoredInCloth);
        assertEquals(HatVisibility.SHOW_ALL, SkinAssetConfig.hatVisibility());
    }

    @Test
    void ignoresInvalidHatVisibilityValueInConfigJson() throws Exception {
        Path configFile = tempDir.resolve("habitrain_lottery-client.json");
        Files.writeString(configFile, """
                {
                  "onDemandSkinAssets": true,
                  "memoryTier": "AUTO",
                  "skinTextureQuality": "AUTO",
                  "hatVisibility": "UNKNOWN_VALUE"
                }
                """, StandardCharsets.UTF_8);

        SkinAssetConfig.resetForTest(configFile);
        WardrobeExtras.resetHatVisibilityStateForTest();
        assertNull(SkinAssetConfig.hatVisibility());
    }
}
