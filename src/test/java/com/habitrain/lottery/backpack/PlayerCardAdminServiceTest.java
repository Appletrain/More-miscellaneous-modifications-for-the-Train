package com.habitrain.lottery.backpack;

import io.wifi.starrailexpress.progression.ProgressionState.FactionCardType;
import org.junit.jupiter.api.Test;

import java.util.EnumMap;
import java.util.Map;

import static com.habitrain.lottery.backpack.PlayerCardAdminModels.CardOperation.SET;
import static com.habitrain.lottery.backpack.PlayerCardAdminModels.CardOperation.ADD;
import static com.habitrain.lottery.backpack.PlayerCardAdminModels.CardStoreStatus.ONLINE_LIVE;
import static org.junit.jupiter.api.Assertions.*;

class PlayerCardAdminServiceTest {
    @Test
    void liveSnapshotCombinesOnlineFactionsWithOneCommittedVirtualCardSnapshot() {
        var file = new LocalBackpackStore.FileRoot();
        file.cards.put("killer", 10);
        file.selfSelectCards = 2;
        file.limitBreakCards = 3;
        var live = Map.of(FactionCardType.KILLER, 5);
        var snapshot = PlayerCardAdminService.liveSnapshot(live, LocalBackpackStore.parseRoot(file));
        assertEquals(ONLINE_LIVE, snapshot.status());
        assertEquals(5, snapshot.cards().get("killer"));
        assertEquals(2, snapshot.cards().get("self_select"));
        assertEquals(3, snapshot.cards().get("limit_break"));
        var missing = PlayerCardAdminService.liveSnapshot(live, LocalBackpackStore.LoadResult.missing());
        assertEquals(5, missing.cards().get("killer"));
        assertEquals(0, missing.cards().get("self_select"));
        var corrupt = PlayerCardAdminService.liveSnapshot(live, LocalBackpackStore.LoadResult.corrupt(null));
        assertEquals(PlayerCardAdminModels.CardStoreStatus.CORRUPT, corrupt.status());
        assertTrue(corrupt.cards().values().stream().allMatch(count -> count == 0));
    }

    @Test
    void onlineSetUsesDeltaPersistsAndResends() {
        FakeOnlineCardAccess live = new FakeOnlineCardAccess(2, true);

        var result = PlayerCardAdminService.mutateOnline(
                live, FactionCardType.KILLER, SET, 5);

        assertTrue(result.ok());
        assertEquals(ONLINE_LIVE, result.status());
        assertEquals(5, result.newCount());
        assertEquals(3, live.lastDelta);
        assertEquals(5, live.count(FactionCardType.KILLER));
        assertEquals(1, live.persistCalls);
        assertTrue(live.resent);
    }

    @Test
    void persistenceFailureRollsBackLiveCountAndDoesNotResendSuccess() {
        FakeOnlineCardAccess live = new FakeOnlineCardAccess(2, false);

        var result = PlayerCardAdminService.mutateOnline(
                live, FactionCardType.KILLER, SET, 5);

        assertFalse(result.ok());
        assertEquals(2, live.count(FactionCardType.KILLER));
        assertEquals(0, live.lastDelta);
        assertFalse(live.resent);
    }

    @Test
    void corruptOnlineStorageIsRejectedBeforeLiveMemoryChanges() {
        FakeOnlineCardAccess live = new FakeOnlineCardAccess(2, true);
        live.storageCorrupt = true;

        var result = PlayerCardAdminService.mutateOnline(
                live, FactionCardType.KILLER, SET, 5);

        assertFalse(result.ok());
        assertEquals(2, live.count(FactionCardType.KILLER));
        assertEquals(0, live.persistCalls);
        assertFalse(live.resent);
    }

    @Test
    void onlineIncrementAboveSetLimitPreservesActualBalanceAndRollsBackFailedWrites() {
        FakeOnlineCardAccess live = new FakeOnlineCardAccess(200_000, true);
        var added = PlayerCardAdminService.mutateOnline(live, FactionCardType.KILLER, ADD, 1);
        assertTrue(added.ok());
        assertEquals(200_001, added.newCount());
        assertEquals(1, live.lastDelta);
        assertTrue(live.resent);

        FakeOnlineCardAccess failing = new FakeOnlineCardAccess(200_000, false);
        assertFalse(PlayerCardAdminService.mutateOnline(failing, FactionCardType.KILLER, ADD, 1).ok());
        assertEquals(200_000, failing.count(FactionCardType.KILLER));
        assertFalse(failing.resent);
    }

    @Test
    void onlineOverflowDoesNotWriteOrResend() {
        FakeOnlineCardAccess live = new FakeOnlineCardAccess(Integer.MAX_VALUE, true);
        assertFalse(PlayerCardAdminService.mutateOnline(live, FactionCardType.KILLER, ADD, 1).ok());
        assertEquals(Integer.MAX_VALUE, live.count(FactionCardType.KILLER));
        assertEquals(0, live.lastDelta);
        assertEquals(0, live.persistCalls);
        assertFalse(live.resent);
    }

    private static final class FakeOnlineCardAccess implements PlayerCardAdminService.OnlineCardAccess {
        private final Map<FactionCardType, Integer> cards = new EnumMap<>(FactionCardType.class);
        private final boolean persistResult;
        private int lastDelta;
        private int persistCalls;
        private boolean resent;
        private boolean storageCorrupt;

        private FakeOnlineCardAccess(int killerCount, boolean persistResult) {
            cards.put(FactionCardType.KILLER, killerCount);
            this.persistResult = persistResult;
        }

        @Override
        public int count(FactionCardType type) {
            return cards.getOrDefault(type, 0);
        }

        @Override
        public void add(FactionCardType type, int delta) {
            lastDelta += delta;
            cards.put(type, Math.max(0, count(type) + delta));
        }

        @Override
        public boolean persist() {
            persistCalls++;
            return persistResult;
        }

        @Override
        public void resend() {
            resent = true;
        }

        @Override
        public Map<FactionCardType, Integer> cards() {
            return new EnumMap<>(cards);
        }

        @Override
        public boolean storageCorrupt() {
            return storageCorrupt;
        }
    }
}
