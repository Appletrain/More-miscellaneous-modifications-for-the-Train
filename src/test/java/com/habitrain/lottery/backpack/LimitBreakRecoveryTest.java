package com.habitrain.lottery.backpack;

import com.habitrain.lottery.storage.PlayerLotteryStore;
import com.habitrain.lottery.storage.WorldLotteryPaths;
import com.habitrain.lottery.time.LotteryDayClock;
import java.nio.file.Path;
import java.util.UUID;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;

class LimitBreakRecoveryTest {
    @TempDir Path temp;
    private final UUID id = UUID.randomUUID();
    private final String token = "limit-break:" + UUID.randomUUID();

    @BeforeEach void start() {
        LotteryDayClock.resetAll();
        PlayerLotteryStore.get().reset();
        WorldLotteryPaths.initForTests(temp);
        assertTrue(LocalBackpackStore.setLimitBreakCards(id, 1));
    }

    @AfterEach void stop() {
        PlayerLotteryStore.get().reset();
        WorldLotteryPaths.clear();
        LotteryDayClock.resetAll();
    }

    @Test void crashBeforeDebitClearsOnlyTheIntent() {
        assertTrue(PlayerLotteryStore.get().applyToPlayerWithRollback(id, d -> d.pendingLimitBreak = token));
        PlayerLotteryStore.get().reset();
        assertTrue(LimitBreakCardService.recover(id));
        assertEquals(1, LocalBackpackStore.limitBreakCards(id));
        assertEquals(0, PlayerLotteryStore.get().getOrLoad(id).factionCardBonusUsesToday);
        assertNull(PlayerLotteryStore.get().getOrLoad(id).pendingLimitBreak);
    }

    @Test void crashAfterDebitGrantsBonusExactlyOnce() {
        assertTrue(PlayerLotteryStore.get().applyToPlayerWithRollback(id, d -> d.pendingLimitBreak = token));
        assertTrue(LocalBackpackStore.applyOnce(id, token, root -> root.limitBreakCards--));
        PlayerLotteryStore.get().reset();
        assertTrue(LimitBreakCardService.recover(id));
        PlayerLotteryStore.get().reset();
        assertTrue(LimitBreakCardService.recover(id));
        assertEquals(0, LocalBackpackStore.limitBreakCards(id));
        assertEquals(1, PlayerLotteryStore.get().getOrLoad(id).factionCardBonusUsesToday);
        assertNull(PlayerLotteryStore.get().getOrLoad(id).pendingLimitBreak);
    }

    @Test void normalRedemptionIsDurable() {
        assertTrue(LimitBreakCardService.redeem(id));
        assertFalse(LimitBreakCardService.redeem(id));
        PlayerLotteryStore.get().reset();
        assertEquals(0, LocalBackpackStore.limitBreakCards(id));
        assertEquals(1, PlayerLotteryStore.get().getOrLoad(id).factionCardBonusUsesToday);
    }
}
