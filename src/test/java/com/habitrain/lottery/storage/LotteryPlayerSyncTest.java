package com.habitrain.lottery.storage;

import com.habitrain.lottery.crate.CrateService;
import com.habitrain.lottery.mail.LocalMailboxStore;
import com.habitrain.lottery.backpack.LocalBackpackStore;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import java.io.IOException;
import java.nio.file.*;
import java.util.UUID;
import static org.junit.jupiter.api.Assertions.*;

class LotteryPlayerSyncTest {
    @TempDir Path world;
    final UUID id = UUID.randomUUID();
    final LotteryPlayerSync sync = new LotteryPlayerSync();
    final String assets = """
        {"account":{"version":2,"greenApples":73,"ownedSkinCounts":{"test":3}},"cards":{"cards":{},"selfSelectCards":2}}
        """;
    final String mail = """
        {"mail":{"mails":[{"id":"test","claimed":true}]}}
        """;
    @BeforeEach void start() {
        WorldLotteryPaths.initForTest(world);
        PlayerLotteryStore.get().onServerStarted(null);
        CrateService.onServerStarted();
    }
    @AfterEach void stop() {
        CrateService.onServerStopping();
        WorldLotteryPaths.clear();
    }
    @Test void preservesDisjointFilesAndDropsCleanCache() throws Exception {
        assertEquals(0, PlayerLotteryStore.get().getGreenApples(id));
        assertEquals(sync.reconcile(mail, assets), sync.reconcile(assets, mail));
        sync.write(world, id, sync.reconcile(mail, assets));
        assertEquals(73, PlayerLotteryStore.get().getGreenApples(id));
        assertTrue(LocalMailboxStore.load(id).getFirst().claimed);
        assertEquals(2, LocalBackpackStore.loadResult(id).selfSelectCards());
        assertEquals(sync.reconcile(mail, assets), sync.read(world, id).json());
        PlayerLotteryStore.get().markDirty(id);
        assertFalse(sync.ready(id));
        assertThrows(IOException.class, () -> sync.write(world, id, assets));
    }
    @Test void failedImportIsQuarantinedUntilRecovery() throws Exception {
        sync.write(world, id, mail);
        Path blocker = Files.createDirectory(AtomicJsonFiles.bakPath(MetaFeaturePaths.mailPlayer(id)));
        String incoming = sync.reconcile(mail.replace("true", "false"), assets);
        assertThrows(IOException.class, () -> sync.write(world, id, incoming));
        assertTrue(PlayerLotteryStore.get().isLoadFailed(id));
        assertTrue(LocalMailboxStore.loadWithStatus(id).corrupt());
        assertTrue(LocalBackpackStore.loadResult(id).corrupt());
        Files.delete(blocker);
        LotteryPlayerSync.recover(WorldLotteryPaths.root());
        assertEquals(incoming, sync.read(world, id).json());
        assertFalse(LocalMailboxStore.load(id).getFirst().claimed);
    }
    @Test void unsettledAccountIsNotPublished() throws Exception {
        sync.write(world, id, assets);
        Path dir = Files.createDirectories(WorldLotteryPaths.root().resolve("reward-deliveries").resolve(id.toString()));
        Files.writeString(dir.resolve("pending.json"), "{}");
        assertThrows(IOException.class, () -> sync.read(world, id));
        assertThrows(IOException.class, () -> LotteryPlayerSync.checked("""
                {"account":{"greenApples":5,"pendingCrateDebits":["pending"]}}
                """));
    }
}
