package com.habitrain.lottery.client;

import com.habitrain.lottery.api.skin.HabiSkinApi;
import com.habitrain.lottery.api.skin.SkinDefinition;
import com.habitrain.lottery.api.skin.SkinQuality;
import com.habitrain.lottery.bridge.DisguiseIdentityBridge;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Verifies that {@link BackSkinClient} follows {@code jeb_} shuffled targets using the
 * online-synced back cosmetic cache and never leaks the wearer's own back cosmetic.
 */
class BackSkinClientJebTest {
    private static final String PROVIDER = "test_back_jeb_provider";
    private static final String AWP_ID = "jeb_test_awp";
    private static final String ELYTRA_ID = "jeb_test_elytra";

    private final UUID jebPlayer = UUID.randomUUID();
    private final UUID remoteWithElytra = UUID.randomUUID();
    private final UUID remoteWithoutBack = UUID.randomUUID();

    @BeforeEach
    void setUp() {
        BackSkinClient.clearForTests();
        String previous = HabiSkinApi.beginProvider(PROVIDER);
        try {
            HabiSkinApi.register(SkinDefinition.builder("back", AWP_ID, SkinQuality.RED).build());
            HabiSkinApi.register(SkinDefinition.builder("back", ELYTRA_ID, SkinQuality.WHITE).build());
        } finally {
            HabiSkinApi.endProvider(previous);
        }
        BackSkinClient.applyAppearance(jebPlayer, AWP_ID);
        BackSkinClient.applyAppearance(remoteWithElytra, ELYTRA_ID);
    }

    @AfterEach
    void tearDown() {
        BackSkinClient.clearForTests();
        HabiSkinApi.removeProvider(PROVIDER);
    }

    @Test
    void jebFollowsShuffledTargetAndNeverFallsBackToOwnBackSkin() {
        assertEquals(AWP_ID,
                BackSkinClient.resolveAppearance(jebPlayer, DisguiseIdentityBridge.Resolution.self())
                        .orElseThrow().id());

        assertEquals(ELYTRA_ID,
                BackSkinClient.resolveAppearance(jebPlayer,
                                DisguiseIdentityBridge.Resolution.disguisedAs(remoteWithElytra))
                        .orElseThrow().id(),
                "Shuffled jeb_ player must show the target player's synced back cosmetic");

        assertTrue(BackSkinClient.resolveAppearance(jebPlayer,
                        DisguiseIdentityBridge.Resolution.disguisedAs(remoteWithoutBack)).isEmpty(),
                "Shuffled jeb_ targeting a player without a back cosmetic must hide instead of falling back");

        assertTrue(BackSkinClient.resolveAppearance(jebPlayer,
                        DisguiseIdentityBridge.Resolution.hidden()).isEmpty(),
                "Unpopulated jeb_ shuffle cache (HIDDEN_ANONYMOUS) must never leak own back cosmetic");
    }

    @Test
    void onlineCacheUpdatesAndDisconnectClearsReflectImmediatelyForJeb() {
        var disguised = DisguiseIdentityBridge.Resolution.disguisedAs(remoteWithElytra);
        assertEquals(ELYTRA_ID, BackSkinClient.resolveAppearance(jebPlayer, disguised).orElseThrow().id());

        BackSkinClient.applyAppearance(remoteWithElytra, AWP_ID);
        assertEquals(AWP_ID, BackSkinClient.resolveAppearance(jebPlayer, disguised).orElseThrow().id());

        BackSkinClient.applyAppearance(remoteWithElytra, "");
        assertTrue(BackSkinClient.resolveAppearance(jebPlayer, disguised).isEmpty(),
                "Clearing a disconnected/unequipped target must not fall back to the jeb_ player's own back skin");
    }
}
