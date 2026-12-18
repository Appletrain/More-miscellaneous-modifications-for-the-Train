package com.habitrain.lottery.crate;

import com.habitrain.lottery.bridge.LotteryQueryBackend;
import com.habitrain.lottery.storage.WorldLotteryPaths;
import com.habitrain.lottery.time.LotteryDayClock;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;

import static org.junit.jupiter.api.Assertions.*;

class PublicQuotaSnapshotTest {
    @TempDir Path root;

    @AfterEach void stop() {
        CrateService.onServerStopping();
        WorldLotteryPaths.clear();
        LotteryDayClock.resetAll();
    }

    @Test void pendingReservationsAndLastUnitAreVisibleWithoutExposingTheLedger() {
        LotteryDayClock.setTestClock(Clock.fixed(Instant.parse("2026-12-18T12:00:00Z"), ZoneOffset.UTC));
        WorldLotteryPaths.initForTests(root);
        CrateService.onServerStarted();
        var backend = new LotteryQueryBackend();
        assertTrue(backend.queryCratePool("missing").isEmpty());
        var pool = new CrateService.CratePool();
        pool.outputLimits.put("red", new CrateOutputQuota.Limit("weekly", 2));
        pool.extraRewards.add(new CrateService.ExtraReward());
        CrateService.configurePoolForTest("woodland", pool);
        var pending = new CrateService.PendingOpen();
        pending.crateId = "woodland";
        pending.openId = "test-pending";
        pending.weekKey = "2026-12-14";
        pending.outputDelta.put("red", 1L);
        CrateService.putPendingOpenForTest(pending);
        var quotas = backend.queryCrateQuotas("woodland");
        var row = quotas.getFirst();
        assertEquals(1, row.remainingQuota());
        assertEquals(1L, row.reserved());
        assertTrue(row.allows());
        assertEquals(50, row.percent());
        assertEquals(Instant.parse("2026-12-21T00:00:00Z").getEpochSecond(), row.nextRefreshEpochSecond());
        assertThrows(UnsupportedOperationException.class, quotas::clear);
        var snapshot = backend.queryCratePool("woodland").orElseThrow();
        assertThrows(UnsupportedOperationException.class, snapshot.extraRewards()::clear);
        pending.outputDelta.put("red", 2L);
        assertFalse(backend.queryCrateQuotas("woodland").getFirst().allows());
        assertEquals(1L, row.reserved());
    }
}
