package com.habitrain.lottery.bridge;

import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * Regression tests for {@code jeb_} identity resolution in {@link DisguiseIdentityBridge}.
 */
class DisguiseIdentityBridgeJebTest {

    @Test
    void nonJebReturnsNullToAllowOtherDisguiseResolvers() {
        UUID subject = UUID.randomUUID();
        UUID other = UUID.randomUUID();
        assertNull(DisguiseIdentityBridge.resolveJebTarget(false, subject, other));
        assertNull(DisguiseIdentityBridge.resolveJebTarget(false, subject, null));
    }

    @Test
    void jebWithoutCachedTargetHidesCosmeticsInsteadOfLeakingSelf() {
        UUID subject = UUID.randomUUID();
        var resolution = DisguiseIdentityBridge.resolveJebTarget(true, subject, null);
        assertEquals(DisguiseIdentityBridge.Kind.HIDDEN_ANONYMOUS, resolution.kind());
        assertNull(resolution.targetUuid());
    }

    @Test
    void jebShuffledToOtherPlayerDisguisesAsThatTarget() {
        UUID subject = UUID.randomUUID();
        UUID target = UUID.randomUUID();
        var resolution = DisguiseIdentityBridge.resolveJebTarget(true, subject, target);
        assertEquals(DisguiseIdentityBridge.Kind.DISGUISED_AS, resolution.kind());
        assertEquals(target, resolution.targetUuid());
    }

    @Test
    void jebShuffledToSelfMatchesRolledSelfSkin() {
        UUID subject = UUID.randomUUID();
        var resolution = DisguiseIdentityBridge.resolveJebTarget(true, subject, subject);
        assertEquals(DisguiseIdentityBridge.Kind.SELF, resolution.kind());
        assertNull(resolution.targetUuid());
    }
}
