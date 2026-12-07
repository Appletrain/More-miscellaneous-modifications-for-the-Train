package com.habitrain.lottery.util;

import com.habitrain.core.api.role.v2.RoleAssignmentProtectionApi;
import com.habitrain.core.api.role.v2.definition.RoleCompatibilityProfile;
import com.habitrain.lottery.card.CardUseService;
import com.habitrain.lottery.grant.SelfSelectRoleHook;
import io.wifi.starrailexpress.api.NormalRole;
import io.wifi.starrailexpress.api.SRERole;
import net.minecraft.resources.ResourceLocation;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class FakePlayerAndSelfSelectGuardTest {

    @Test
    void detectsSyntheticAndDummyPlayersByTagClassAndConnection() {
        assertFalse(FakePlayerGuards.isFakePlayer(null));
        assertFalse(FakePlayerGuards.isFakePlayerClassOrTag(
                "net.minecraft.server.level.ServerPlayer",
                "ServerGamePacketListenerImpl",
                Set.of()));

        assertTrue(FakePlayerGuards.isFakePlayerClassOrTag(
                "net.minecraft.server.level.ServerPlayer",
                "ServerGamePacketListenerImpl",
                List.of(FakePlayerGuards.FAKE_PLAYER_TAG)));
        assertTrue(FakePlayerGuards.isFakePlayerClassOrTag(
                "net.minecraft.server.level.ServerPlayer",
                "ServerGamePacketListenerImpl",
                List.of(FakePlayerGuards.QIHAI_DUMMY_TAG)));
        assertTrue(FakePlayerGuards.isFakePlayerClassOrTag(
                "io.qihai.content.entity.TrainingDummyFakePlayer",
                null,
                null));
        assertTrue(FakePlayerGuards.isFakePlayerClassOrTag(
                "net.minecraft.server.level.ServerPlayer",
                "DummyPlayPacketListener",
                null));
    }

    @Test
    void selfSelectDisabledFlagBlocksCandidateEligibility() {
        SRERole blocked = new NormalRole(
                ResourceLocation.fromNamespaceAndPath("qihai", "last_hope"),
                0xFFFFFF, true, false, SRERole.MoodType.REAL, 20, false);
        blocked.addFlag(RoleCompatibilityProfile.SELF_SELECT_DISABLED_FLAG);

        SRERole allowed = new NormalRole(
                ResourceLocation.fromNamespaceAndPath("test", "open_role"),
                0xFFFFFF, true, false, SRERole.MoodType.REAL, 20, false);

        assertFalse(CardUseService.isRoleSelfSelectAllowed(null));
        assertFalse(CardUseService.isRoleSelfSelectAllowed(blocked));
        assertTrue(CardUseService.isRoleSelfSelectAllowed(allowed));
    }

    @Test
    void andersonAndOpposingProtectedRolesBlockConflictingSelfSelect() {
        SRERole anderson = new NormalRole(
                ResourceLocation.fromNamespaceAndPath("qihai", "anderson_employee"),
                0xFFFFFF, false, false, SRERole.MoodType.NONE, 20, false)
                .setNeutrals(true);
        SRERole neutralOther = new NormalRole(
                ResourceLocation.fromNamespaceAndPath("test", "neutral_other"),
                0xFFFFFF, false, false, SRERole.MoodType.NONE, 20, false)
                .setNeutrals(true);
        SRERole civilian = new NormalRole(
                ResourceLocation.fromNamespaceAndPath("test", "civilian_other"),
                0xFFFFFF, true, false, SRERole.MoodType.REAL, 20, false);

        assertFalse(anderson.getFlags().contains(RoleCompatibilityProfile.SELF_SELECT_DISABLED_FLAG));
        assertTrue(SelfSelectRoleHook.conflictsWithAssignedRole(anderson, false, neutralOther));
        assertFalse(SelfSelectRoleHook.conflictsWithAssignedRole(anderson, true, civilian));

        anderson.addOpposingRole(civilian);
        assertTrue(SelfSelectRoleHook.conflictsWithAssignedRole(anderson, true, civilian));
        assertFalse(SelfSelectRoleHook.conflictsWithAssignedRole(anderson, false, civilian));
        assertFalse(SelfSelectRoleHook.conflictsWithAssignedRole(anderson, false, false, neutralOther));
        assertTrue(SelfSelectRoleHook.conflictsWithAssignedRole(anderson, false, true, neutralOther));
        assertFalse(SelfSelectRoleHook.hasProtectedRoleConflict(Map.of(), neutralOther, Set.of()));
        assertFalse(SelfSelectRoleHook.hasProtectedRoleConflict(null, civilian, Set.of()));

        java.util.UUID id = java.util.UUID.randomUUID();
        RoleAssignmentProtectionApi.markProtected(id);
        assertTrue(RoleAssignmentProtectionApi.isProtected(id));
        RoleAssignmentProtectionApi.clearRound();
        assertFalse(RoleAssignmentProtectionApi.isProtected(id));
    }
}
