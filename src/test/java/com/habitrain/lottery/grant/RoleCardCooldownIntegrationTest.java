package com.habitrain.lottery.grant;

import com.habitrain.lottery.backpack.ActiveCardForces;
import com.habitrain.lottery.backpack.LocalBackpackStore;
import com.habitrain.lottery.card.CardUseCooldowns;
import com.habitrain.lottery.card.CardUseService;
import com.habitrain.lottery.card.SelfSelectForces;
import com.habitrain.lottery.storage.PlayerLotteryStore;
import com.habitrain.lottery.storage.WorldLotteryPaths;
import io.wifi.starrailexpress.progression.ProgressionState.FactionCardType;
import net.minecraft.resources.ResourceLocation;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class RoleCardCooldownIntegrationTest {
    @TempDir
    Path temp;

    @BeforeEach
    void setUp() {
        ActiveCardForces.clear();
        SelfSelectForces.clear();
        CardUseCooldowns.clear();
        CardUseService.clearRefundState();
        PlayerLotteryStore.get().reset();
        WorldLotteryPaths.clear();
        WorldLotteryPaths.initForTests(temp);
    }

    @AfterEach
    void tearDown() {
        ActiveCardForces.clear();
        SelfSelectForces.clear();
        CardUseCooldowns.clear();
        CardUseService.clearRefundState();
        PlayerLotteryStore.get().reset();
        WorldLotteryPaths.clear();
    }

    @Test
    void honoredFactionCardEntersCooldownAfterMatchEndAndClearsAfterMatch2() {
        UUID player = UUID.randomUUID();
        ActiveCardForces.record(player, FactionCardType.KILLER);

        // Match 1 true start honors the killer card (roleType 4).
        CardUseCooldowns.recordMatchParticipants(List.of(player));
        CardForceGuaranteeHook.settleCard(player, 4, true, null);
        assertFalse(CardUseCooldowns.isOnCooldown(player));

        // Match 1 ends -> enters cooldown.
        CardForceGuaranteeHook.refundPendingCards();
        CardUseCooldowns.onGameEnd();
        assertEquals(1, CardUseCooldowns.remainingMatches(player));

        // Match 2 with participation -> ends -> cooldown cleared.
        CardUseCooldowns.recordMatchParticipants(List.of(player));
        CardUseCooldowns.onGameEnd();
        assertEquals(0, CardUseCooldowns.remainingMatches(player));
    }

    @Test
    void refundedFactionCardsNeverEnterCooldown() {
        UUID wrongFaction = UUID.randomUUID();
        UUID overflowRefunded = UUID.randomUUID();
        UUID absentAtStart = UUID.randomUUID();
        UUID abortedPrep = UUID.randomUUID();

        ActiveCardForces.record(wrongFaction, FactionCardType.KILLER);
        ActiveCardForces.record(overflowRefunded, FactionCardType.NEUTRAL);
        ActiveCardForces.record(absentAtStart, FactionCardType.CIVILIAN);

        // Overflow refunded before OnGameTrueStarted (e.g. MurderFactionCardRefundMixin / ProgressionDataManagerMixin).
        assertTrue(CardUseService.refundForcedCard(overflowRefunded));

        // OnGameTrueStarted settles wrong faction & absent player -> both refunded.
        CardUseCooldowns.recordMatchParticipants(List.of(wrongFaction, overflowRefunded));
        CardForceGuaranteeHook.settleCard(wrongFaction, 1, true, null);
        CardForceGuaranteeHook.settleCard(absentAtStart, null, false, null);
        CardForceGuaranteeHook.refundPendingCards();
        CardUseCooldowns.onGameEnd();

        assertEquals(0, CardUseCooldowns.remainingMatches(wrongFaction));
        assertEquals(0, CardUseCooldowns.remainingMatches(overflowRefunded));
        assertEquals(0, CardUseCooldowns.remainingMatches(absentAtStart));
        assertEquals(1, LocalBackpackStore.load(wrongFaction).get("killer"));
        assertEquals(1, LocalBackpackStore.load(overflowRefunded).get("neutral"));
        assertEquals(1, LocalBackpackStore.load(absentAtStart).get("civilian"));

        // Match aborted in prep before OnGameTrueStarted -> refunded at OnGameEnd, no cooldown.
        ActiveCardForces.record(abortedPrep, FactionCardType.NEUTRAL_FOR_KILLER);
        CardForceGuaranteeHook.refundPendingCards();
        CardUseCooldowns.onGameEnd();
        assertEquals(0, CardUseCooldowns.remainingMatches(abortedPrep));
        assertEquals(1, LocalBackpackStore.load(abortedPrep).get("neutral_for_killer"));
    }

    @Test
    void honoredSelfSelectCardEntersCooldownWhileRefundedSelfSelectDoesNot() {
        UUID confirmed = UUID.randomUUID();
        UUID overwritten = UUID.randomUUID();
        UUID missingCompanion = UUID.randomUUID();
        UUID abortedPrep = UUID.randomUUID();
        ResourceLocation roleA = ResourceLocation.fromNamespaceAndPath("starrailexpress", "killer");
        ResourceLocation roleB = ResourceLocation.fromNamespaceAndPath("starrailexpress", "civilian");
        ResourceLocation roleC = ResourceLocation.fromNamespaceAndPath("starrailexpress", "vigilante");
        ResourceLocation companion = ResourceLocation.fromNamespaceAndPath("starrailexpress", "stalker");

        SelfSelectForces.record(confirmed, roleC);
        SelfSelectForces.record(overwritten, roleA);
        SelfSelectForces.record(missingCompanion, roleA);
        SelfSelectRoleHook.recordPrepAssignmentForTest(confirmed, roleC);
        SelfSelectRoleHook.recordPrepAssignmentForTest(overwritten, roleA);
        SelfSelectRoleHook.recordPrepAssignmentForTest(missingCompanion, roleA);
        SelfSelectRoleHook.recordPrepCompanionsForTest(missingCompanion, Set.of(companion));

        CardUseCooldowns.recordMatchParticipants(List.of(confirmed, overwritten, missingCompanion));
        SelfSelectRoleHook.confirmStartedRoles(
                Map.of(confirmed, roleC, overwritten, roleB, missingCompanion, roleA),
                Set.of(roleC, roleB, roleA),
                u -> null);
        SelfSelectRoleHook.finishSelections();
        CardUseCooldowns.onGameEnd();

        assertEquals(1, CardUseCooldowns.remainingMatches(confirmed),
                "Honored self-select card must enter cooldown after match ends");
        assertEquals(0, CardUseCooldowns.remainingMatches(overwritten),
                "Overwritten/refunded self-select card must NOT enter cooldown");
        assertEquals(0, CardUseCooldowns.remainingMatches(missingCompanion),
                "Missing-companion refunded self-select card must NOT enter cooldown");

        // Aborted prep self-select refunded on game end -> no cooldown.
        SelfSelectForces.record(abortedPrep, roleB);
        SelfSelectRoleHook.finishSelections();
        CardUseCooldowns.onGameEnd();
        assertEquals(0, CardUseCooldowns.remainingMatches(abortedPrep));
    }
}
