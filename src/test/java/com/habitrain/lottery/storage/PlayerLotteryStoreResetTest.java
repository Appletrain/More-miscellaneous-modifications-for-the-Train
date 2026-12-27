package com.habitrain.lottery.storage;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class PlayerLotteryStoreResetTest {
    @TempDir
    Path temp;

    @AfterEach
    void tearDown() {
        PlayerLotteryStore.get().reset();
        WorldLotteryPaths.clear();
    }

    @Test
    void initialJoinPreservesBothCalendarAndDailyTaskGenerations() throws Exception {
        WorldLotteryPaths.initForTests(temp);
        var store = PlayerLotteryStore.get();
        var id = UUID.randomUUID();
        var file = WorldLotteryPaths.playerFile(id);
        var backup = AtomicJsonFiles.bakPath(file);
        store.adoptJoin(id);
        store.markDirty(id);
        store.update(id, data -> data.lastLoginEpochDay = 20001);
        assertTrue(store.flush(id));
        String calendar = Files.readString(file);
        store.update(id, data -> data.dailyTaskProgress.put("login", 1));
        assertTrue(store.flush(id));
        store.finishNewAccount(id);
        assertEquals(calendar, Files.readString(backup));
        store.reset();
        var loaded = store.adoptJoin(id);
        assertEquals(20001, loaded.lastLoginEpochDay);
        assertEquals(1, loaded.dailyTaskProgress.get("login"));
    }

    @Test
    void initialJoinWithNoDailyWriteSeedsBackupAndKeepsFailedWriteDirty() throws Exception {
        WorldLotteryPaths.initForTests(temp);
        var store = PlayerLotteryStore.get();
        var id = UUID.randomUUID();
        var file = WorldLotteryPaths.playerFile(id);
        store.adoptJoin(id);
        store.update(id, data -> data.lastLoginEpochDay = 20001);
        store.beginDeferredFlush();
        try {
            store.finishNewAccount(id);
            assertTrue(store.isDirty(id));
            assertFalse(Files.exists(file));
        } finally {
            store.endDeferredFlush();
        }
        store.finishNewAccount(id);
        assertFalse(store.isDirty(id));
        assertEquals(-1L, Files.mismatch(file, AtomicJsonFiles.bakPath(file)));
        Files.delete(file);
        store.reset();
        assertEquals(20001, store.adoptJoin(id).lastLoginEpochDay);
    }

    @Test
    void resetTurnsOffStoreAndDropsCache() throws Exception {
        WorldLotteryPaths.initForTests(temp);
        PlayerLotteryStore store = PlayerLotteryStore.get();
        store.onServerStarted(null);
        assertTrue(store.isTakeoverActive());

        UUID id = UUID.randomUUID();
        store.setGreenApples(id, 99);
        assertEquals(99, store.getGreenApples(id));

        store.reset();
        assertFalse(store.isTakeoverActive());
        assertTrue(WorldLotteryPaths.ready());

        Path file = WorldLotteryPaths.playerFile(id);
        assertNotNull(file);
        Files.writeString(file, "{\"greenApples\":3}", StandardCharsets.UTF_8);
        assertEquals(3, store.getGreenApples(id));
    }

    @Test
    void readyWithoutOnServerStartedIsNotTakeover() {
        WorldLotteryPaths.initForTests(temp);
        assertTrue(WorldLotteryPaths.ready());
        assertFalse(PlayerLotteryStore.get().isTakeoverActive());
    }

    @Test
    void startupScrubsLegacyBalancesFromPrimaryAndRecoveryFiles() throws Exception {
        WorldLotteryPaths.initForTests(temp);
        UUID primaryId = UUID.randomUUID();
        UUID backupOnlyId = UUID.randomUUID();
        Path primary = WorldLotteryPaths.playerFile(primaryId);
        Path primaryBak = AtomicJsonFiles.bakPath(primary);
        Path backupOnly = WorldLotteryPaths.playerFile(backupOnlyId);
        Path backupOnlyBak = AtomicJsonFiles.bakPath(backupOnly);

        Files.writeString(primary,
                "{\"version\":\"invalid\",\"lootChance\":9,\"coinNum\":42,\"greenApples\":-3}",
                StandardCharsets.UTF_8);
        Files.writeString(primaryBak,
                "{\"version\":1,\"lootChance\":7,\"coinNum\":1}",
                StandardCharsets.UTF_8);
        Files.writeString(backupOnlyBak,
                "{\"version\":0,\"lootChance\":2,\"coinNum\":5}",
                StandardCharsets.UTF_8);

        PlayerLotteryStore store = PlayerLotteryStore.get();
        store.onServerStarted(null);

        assertTrue(store.isTakeoverActive());
        for (Path file : new Path[]{primary, primaryBak, backupOnlyBak}) {
            String json = Files.readString(file, StandardCharsets.UTF_8);
            assertFalse(json.contains("lootChance"), file.toString());
            assertFalse(json.contains("coinNum"), file.toString());
            assertTrue(json.contains("\"version\":2"), file.toString());
        }
        assertTrue(Files.readString(primary, StandardCharsets.UTF_8).contains("\"greenApples\":0"));
        assertTrue(Files.isRegularFile(backupOnly), "Offline scans need a healed primary for a valid backup-only account");
        assertEquals(Files.readString(backupOnlyBak), Files.readString(backupOnly));
    }

    @Test
    void unreadableLegacyFilePreventsAccountTakeover() throws Exception {
        WorldLotteryPaths.initForTests(temp);
        UUID id = UUID.randomUUID();
        Path file = WorldLotteryPaths.playerFile(id);
        Files.writeString(file, "{not-json", StandardCharsets.UTF_8);

        PlayerLotteryStore store = PlayerLotteryStore.get();
        assertThrows(IllegalStateException.class, () -> store.onServerStarted(null));
        assertFalse(store.isTakeoverActive());
        store.reset();
        assertThrows(IllegalStateException.class, () -> store.onServerStarted(null));
        assertFalse(store.applyToPlayerWithRollback(id, data -> data.greenApples = 10));
        assertTrue(store.isLoadFailed(id));
    }

    @Test
    void callbackFailureRestoresCacheAndDirtyState() {
        WorldLotteryPaths.initForTests(temp);
        PlayerLotteryStore store = PlayerLotteryStore.get();
        UUID id = UUID.randomUUID();
        assertTrue(store.applyToPlayerWithRollback(id, data -> data.greenApples = 10));
        assertThrows(ArithmeticException.class, () -> store.applyToPlayerWithRollback(id, data -> {
            data.greenApples = 1;
            throw new ArithmeticException("second asset failed");
        }));
        assertEquals(10, store.getGreenApples(id));
        assertFalse(store.isDirty(id));
        store.reset();
        assertEquals(10, store.getGreenApples(id));
    }

    @Test
    void nullSkinMapIsNormalizedBeforeSnapshot() throws Exception {
        WorldLotteryPaths.initForTests(temp);
        UUID id = UUID.randomUUID();
        Files.writeString(WorldLotteryPaths.playerFile(id), "{\"unlocked\":{\"knife\":null}}");
        assertTrue(PlayerLotteryStore.get().applyToPlayerWithRollback(id, data -> data.greenApples = 7));
    }

    @Test
    void deferredFlushCannotBeReportedAsDurableOrRunTransactionalMutator() {
        WorldLotteryPaths.initForTests(temp);
        UUID id = UUID.randomUUID();
        var store = PlayerLotteryStore.get();
        store.setGreenApples(id, 5);
        store.beginDeferredFlush();
        try {
            assertFalse(store.flush(id));
            assertFalse(store.applyToPlayerWithRollback(id, data -> fail("Must not invoke deferred transaction")));
            assertFalse(Files.exists(WorldLotteryPaths.playerFile(id)));
        } finally {
            store.endDeferredFlush();
        }
        assertTrue(store.flush(id));
        store.reset();
        assertEquals(5, store.getGreenApples(id));
    }

    @Test
    void nonRegularRecoveryFilePreventsAccountTakeover() throws Exception {
        WorldLotteryPaths.initForTests(temp);
        UUID id = UUID.randomUUID();
        Path file = WorldLotteryPaths.playerFile(id);
        Files.writeString(file, "{\"version\":2,\"greenApples\":4}", StandardCharsets.UTF_8);
        Files.createDirectory(AtomicJsonFiles.bakPath(file));

        PlayerLotteryStore store = PlayerLotteryStore.get();
        assertThrows(IllegalStateException.class, () -> store.onServerStarted(null));
        assertFalse(store.isTakeoverActive());
    }

    @Test
    void abortResetsStoreAndPathsTogether() {
        WorldLotteryPaths.initForTests(temp);
        PlayerLotteryStore store = PlayerLotteryStore.get();
        store.onServerStarted(null);
        assertTrue(store.isTakeoverActive());
        store.reset();
        WorldLotteryPaths.reset();
        assertFalse(WorldLotteryPaths.ready());
        assertFalse(store.isTakeoverActive());
    }
}
