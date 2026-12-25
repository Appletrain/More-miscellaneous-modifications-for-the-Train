package com.habitrain.lottery.card;

import com.habitrain.lottery.backpack.ActiveCardForces;
import com.habitrain.lottery.backpack.DailyFactionCardService;
import com.habitrain.lottery.backpack.DailySelfSelectService;
import com.habitrain.lottery.backpack.LocalBackpackStore;
import com.habitrain.lottery.network.CardUseMenuS2C;
import com.habitrain.lottery.network.CardUsePolicyS2C;
import com.habitrain.lottery.network.ClientLotteryState;
import com.habitrain.lottery.storage.PlayerLotteryStore;
import com.habitrain.lottery.storage.WorldLotteryPaths;
import io.netty.buffer.Unpooled;
import io.wifi.starrailexpress.progression.ProgressionState.FactionCardType;
import net.minecraft.core.RegistryAccess;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class CardUseCooldownsTest {
    @TempDir
    Path temp;

    @BeforeEach
    void setUp() {
        PlayerLotteryStore.get().reset();
        WorldLotteryPaths.clear();
        WorldLotteryPaths.initForTests(temp);
        ActiveCardForces.clear();
        SelfSelectForces.clear();
        CardUseCooldowns.clear();
        CardUseService.clearRefundState();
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
    void sharedCooldownBlocksFactionAndSelfSelectForMatch2AndUnlocksBeforeMatch3() {
        UUID player = UUID.randomUUID();
        UUID other = UUID.randomUUID();
        assertTrue(LocalBackpackStore.addCards(player, FactionCardType.KILLER, 2));
        assertTrue(LocalBackpackStore.addCards(player, FactionCardType.CIVILIAN, 2));
        assertTrue(LocalBackpackStore.setSelfSelectCards(player, 2));
        assertTrue(LocalBackpackStore.addCards(other, FactionCardType.KILLER, 2));

        // Match 1: player uses a card and it is honored at OnGameTrueStarted.
        CardUseCooldowns.recordMatchParticipants(List.of(player, other));
        CardUseCooldowns.markCardHonoredInMatch(player);
        assertFalse(CardUseCooldowns.isOnCooldown(player), "Cooldown begins after Match 1 ends");

        // Match 1 ends -> player enters 1-match cooldown, other player unaffected.
        CardUseCooldowns.onGameEnd();
        assertTrue(CardUseCooldowns.isOnCooldown(player));
        assertEquals(1, CardUseCooldowns.remainingMatches(player));
        assertFalse(CardUseCooldowns.isOnCooldown(other));

        // Lobby before Match 2: all faction cards and self-select card are blocked without debiting.
        assertNull(CardActivationJournal.activate(player, "killer", null));
        assertNull(CardActivationJournal.activate(player, "civilian", null));
        assertFalse(CardUseService.consumeSelfSelect(player, ResourceLocation.parse("test:vigilante")));
        assertEquals(2, LocalBackpackStore.load(player).get("killer"));
        assertEquals(2, LocalBackpackStore.load(player).get("civilian"));
        assertEquals(2, LocalBackpackStore.selfSelectCards(player));
        assertEquals(DailySelfSelectService.MAX_DAILY_USES, DailySelfSelectService.remaining(player));
        assertEquals(0, PlayerLotteryStore.get().getOrLoad(player).factionCardUsesToday);

        // Other player is unaffected and can still activate a card.
        UUID otherActivation = CardActivationJournal.activate(other, "killer", null);
        assertNotNull(otherActivation);
        CardActivationJournal.settle(other, otherActivation);

        // Match 2: player participates and finishes Match 2.
        CardUseCooldowns.recordMatchParticipants(List.of(player, other));
        assertTrue(CardUseCooldowns.isOnCooldown(player), "Cooldown remains until Match 2 ends");
        CardUseCooldowns.onGameEnd();

        // Lobby before Match 3: cooldown cleared; both faction and self-select cards can be used again.
        assertFalse(CardUseCooldowns.isOnCooldown(player));
        assertEquals(0, CardUseCooldowns.remainingMatches(player));
        UUID match3Activation = CardActivationJournal.activate(player, "civilian", null);
        assertNotNull(match3Activation);
        assertEquals(1, LocalBackpackStore.load(player).get("civilian"));
        CardActivationJournal.settle(player, match3Activation);
        assertTrue(CardUseService.consumeSelfSelect(player, ResourceLocation.parse("test:civilian")));
        assertEquals(1, LocalBackpackStore.selfSelectCards(player));
        assertEquals(DailyFactionCardService.MAX_DAILY_USES - 1,
                DailyFactionCardService.MAX_DAILY_USES - PlayerLotteryStore.get().getOrLoad(player).factionCardUsesToday);
    }

    @Test
    void listenerOrderAtGameTrueStartedDoesNotClearMatch1Cooldown() {
        UUID player = UUID.randomUUID();

        // Simulate card hook confirming before CardUseCooldowns snapshots participants.
        CardUseCooldowns.markCardHonoredInMatch(player);
        CardUseCooldowns.recordMatchParticipants(List.of(player));
        CardUseCooldowns.onGameEnd();

        assertEquals(1, CardUseCooldowns.remainingMatches(player));
    }

    @Test
    void nonParticipationOrAbortedPrepMatchDoesNotClearCooldown() {
        UUID player = UUID.randomUUID();
        UUID bystander = UUID.randomUUID();

        // Match 1 honored -> ends -> cooldown 1.
        CardUseCooldowns.markCardHonoredInMatch(player);
        CardUseCooldowns.onGameEnd();
        assertEquals(1, CardUseCooldowns.remainingMatches(player));

        // Aborted prep match (OnGameEnd without OnGameTrueStarted) does not decrement cooldown.
        CardUseCooldowns.onGameEnd();
        CardUseCooldowns.onGameEnd();
        assertEquals(1, CardUseCooldowns.remainingMatches(player));

        // Match 2 runs without this player -> cooldown stays 1.
        CardUseCooldowns.recordMatchParticipants(List.of(bystander));
        CardUseCooldowns.onGameEnd();
        assertEquals(1, CardUseCooldowns.remainingMatches(player));

        // Match 3 includes this player -> ends -> cooldown clears.
        CardUseCooldowns.recordMatchParticipants(List.of(player, bystander));
        CardUseCooldowns.onGameEnd();
        assertEquals(0, CardUseCooldowns.remainingMatches(player));
    }

    @Test
    void clearResetsInMemoryCooldownOnServerStop() {
        UUID player = UUID.randomUUID();
        CardUseCooldowns.markCardHonoredInMatch(player);
        CardUseCooldowns.onGameEnd();
        assertEquals(1, CardUseCooldowns.remainingMatches(player));

        CardUseCooldowns.clear();
        assertEquals(0, CardUseCooldowns.remainingMatches(player));
        assertFalse(CardUseCooldowns.isOnCooldown(player));
    }

    @Test
    void disablingCardsDoesNotLeakToTheNextServer() {
        RegistryFriendlyByteBuf buf = new RegistryFriendlyByteBuf(Unpooled.buffer(), RegistryAccess.EMPTY);
        CardUsePolicyS2C.CODEC.encode(buf, new CardUsePolicyS2C(false));
        ClientLotteryState.cardUseEnabled = CardUsePolicyS2C.CODEC.decode(buf).enabled();
        assertFalse(ClientLotteryState.cardUseEnabled);
        ClientLotteryState.resetAll();
        assertTrue(ClientLotteryState.cardUseEnabled);
    }

    @Test
    void cardUseMenuCodecRoundTripsCooldownAndClientResetClearsIt() {
        CardUseMenuS2C original = new CardUseMenuS2C(
                "inventory", 3, "[]", "{\"killer\":2,\"self_select\":1}", 2, 1);
        RegistryFriendlyByteBuf buf = new RegistryFriendlyByteBuf(Unpooled.buffer(), RegistryAccess.EMPTY);
        CardUseMenuS2C.CODEC.encode(buf, original);
        CardUseMenuS2C decoded = CardUseMenuS2C.CODEC.decode(buf);
        assertEquals(original, decoded);
        assertEquals(1, decoded.cooldownMatches());

        // Negative values clamp to 0 on wire.
        CardUseMenuS2C negative = new CardUseMenuS2C("inventory", 3, "[]", "{}", 2, -5);
        RegistryFriendlyByteBuf negBuf = new RegistryFriendlyByteBuf(Unpooled.buffer(), RegistryAccess.EMPTY);
        CardUseMenuS2C.CODEC.encode(negBuf, negative);
        assertEquals(0, CardUseMenuS2C.CODEC.decode(negBuf).cooldownMatches());

        ClientLotteryState.cardUseCooldownMatches = 1;
        ClientLotteryState.resetAll();
        assertEquals(0, ClientLotteryState.cardUseCooldownMatches);
    }
}
