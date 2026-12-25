package com.habitrain.lottery.storage;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class WorldLotteryPathsTest {
    @TempDir
    Path temp;

    @AfterEach
    void tearDown() {
        WorldLotteryPaths.clear();
    }

    @Test
    void initForTestsReadyThenClearDropsRoot() {
        WorldLotteryPaths.initForTests(temp);
        assertTrue(WorldLotteryPaths.ready());
        assertNotNull(WorldLotteryPaths.root());
        assertTrue(Files.isDirectory(WorldLotteryPaths.configDir()));
        assertTrue(Files.isDirectory(WorldLotteryPaths.playersDir()));

        WorldLotteryPaths.clear();
        assertFalse(WorldLotteryPaths.ready());
        assertNull(WorldLotteryPaths.root());
        assertNull(WorldLotteryPaths.configDir());
        assertNull(WorldLotteryPaths.playersDir());
        assertNull(WorldLotteryPaths.playerFile(UUID.randomUUID()));
    }

    @Test
    void mkdirFailureLeavesReadyFalse() throws Exception {
        Path blocker = temp.resolve("not-a-dir");
        Files.writeString(blocker, "x");
        IllegalStateException ex = assertThrows(
                IllegalStateException.class, () -> WorldLotteryPaths.initForTests(blocker));
        assertFalse(WorldLotteryPaths.ready());
        assertNull(WorldLotteryPaths.root());
        assertNotNull(ex.getCause());
    }

    @Test
    void resolveBackupRootStaysOutsideWorldDirAndSavesDir() {
        Path serverDir = temp.resolve("server");
        Path dedicatedWorld = serverDir.resolve("world");
        Path dedicatedBackup = WorldLotteryPaths.resolveBackupRoot(serverDir, dedicatedWorld, true);
        assertEquals(serverDir.resolve("backups/lottery").toAbsolutePath().normalize(), dedicatedBackup);
        assertFalse(dedicatedBackup.startsWith(dedicatedWorld.toAbsolutePath().normalize()));
        assertEquals("backups/lottery/", WorldLotteryPaths.backupDisplayPrefix(dedicatedWorld, true));

        Path gameDir = temp.resolve("client");
        boolean isWindows = System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("win");
        Path spWorld = gameDir.resolve("saves/" + (isWindows ? "My..World" : "My:World.."));
        Path spBackup = WorldLotteryPaths.resolveBackupRoot(gameDir, spWorld, false);
        assertEquals(gameDir.resolve("backups/lottery/My_World").toAbsolutePath().normalize(), spBackup);
        assertFalse(spBackup.startsWith(gameDir.resolve("saves").toAbsolutePath().normalize()));
        assertEquals("backups/lottery/My_World/", WorldLotteryPaths.backupDisplayPrefix(spWorld, false));
    }
}
