package com.habitrain.lottery.storage;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import static org.junit.jupiter.api.Assertions.*;

class LotteryBackupServiceTest {
    @TempDir
    Path temp;

    @AfterEach
    void tearDown() {
        LotteryBackupService.shutdownAndAwait(5, TimeUnit.SECONDS);
        PlayerLotteryStore.get().reset();
        WorldLotteryPaths.clear();
    }

    @Test
    void copyTreeRecursesAndPreservesRelativePaths() throws Exception {
        Path src = temp.resolve("habitrain_lottery");
        Path nested = src.resolve("players");
        Files.createDirectories(nested);
        Files.writeString(nested.resolve("a.json"), "{\"greenApples\":3}", StandardCharsets.UTF_8);
        Files.createDirectories(src.resolve("mail/players"));
        Files.writeString(src.resolve("mail/players/b.json"), "[]", StandardCharsets.UTF_8);

        Path dest = temp.resolve("lottery_backup").resolve("20260718-120000");
        LotteryBackupService.copyTree(src, dest);

        assertTrue(Files.isRegularFile(dest.resolve("players/a.json")));
        assertEquals("{\"greenApples\":3}", Files.readString(dest.resolve("players/a.json")));
        assertTrue(Files.isRegularFile(dest.resolve("mail/players/b.json")));
        assertFalse(Files.exists(LotteryBackupService.partialDir(dest)));
    }

    @Test
    void copyTreeFailsWhenSourceMissing() {
        Path src = temp.resolve("missing");
        Path dest = temp.resolve("out");
        assertThrows(Exception.class, () -> LotteryBackupService.copyTree(src, dest));
    }

    @Test
    void backupDestStaysUnderBackupRoot() throws Exception {
        Path backupRoot = temp.resolve("world").resolve("lottery_backup");
        Files.createDirectories(backupRoot);

        assertNull(LotteryBackupService.resolveBackupFolder(backupRoot, "../secret"));
        assertNull(LotteryBackupService.resolveBackupFolder(backupRoot, "..\\secret"));
        assertNull(LotteryBackupService.resolveBackupFolder(backupRoot, "a/b"));
        assertNull(LotteryBackupService.resolveBackupFolder(backupRoot, ".."));

        Path escaped = backupRoot.resolve("../secret").normalize();
        assertFalse(LotteryBackupService.isUnder(backupRoot, escaped));

        Path ok = LotteryBackupService.resolveBackupFolder(backupRoot, "20260718-120000");
        assertNotNull(ok);
        assertTrue(LotteryBackupService.isUnder(backupRoot, ok));
        assertEquals(backupRoot.toAbsolutePath().normalize(), ok.getParent());
    }

    @Test
    void zipTreeCompressesFilesSkipsTempAndIncludesRecords() throws Exception {
        Path src = temp.resolve("habitrain_lottery");
        Files.createDirectories(src.resolve("players"));
        Files.createDirectories(src.resolve("records/matches"));
        Files.writeString(src.resolve("players/a.json"), "{\"greenApples\":12}", StandardCharsets.UTF_8);
        Files.writeString(src.resolve("players/a.json.123.tmp"), "{half-written", StandardCharsets.UTF_8);
        Files.writeString(src.resolve("records/index.jsonl"), "{\"matchId\":\"m1\"}\n", StandardCharsets.UTF_8);
        Files.writeString(src.resolve("records/matches/m1.json"), "{\"matchId\":\"m1\"}", StandardCharsets.UTF_8);

        Path destZip = temp.resolve("backups/lottery/20261203-100000.zip");
        LotteryBackupService.zipTree(src, destZip);

        assertTrue(Files.isRegularFile(destZip));
        assertFalse(Files.exists(LotteryBackupService.partialDir(destZip)));

        Map<String, String> entries = readZipEntries(destZip);
        assertEquals("{\"greenApples\":12}", entries.get("players/a.json"));
        assertEquals("{\"matchId\":\"m1\"}\n", entries.get("records/index.jsonl"));
        assertEquals("{\"matchId\":\"m1\"}", entries.get("records/matches/m1.json"));
        assertFalse(entries.containsKey("players/a.json.123.tmp"));
    }

    @Test
    void createTimestampedBackupWritesZipOutsideWorldAndPrunesOldArchives() throws Exception {
        Path lotteryRoot = temp.resolve("world/habitrain_lottery");
        Path backupRoot = temp.resolve("backups/lottery");
        WorldLotteryPaths.initForTests(lotteryRoot, backupRoot);

        UUID player = UUID.randomUUID();
        assertTrue(PlayerLotteryStore.get().applyToPlayerWithRollback(player, d -> d.greenApples = 77));

        Files.createDirectories(backupRoot);
        Path old1 = backupRoot.resolve("20261001-010000.zip");
        Path old2 = backupRoot.resolve("20261002-010000.zip");
        Path old3 = backupRoot.resolve("20261003-010000.zip");
        Path unrelated = backupRoot.resolve("manual-note.txt");
        Files.writeString(old1, "old1");
        Files.writeString(old2, "old2");
        Files.writeString(old3, "old3");
        Files.writeString(unrelated, "keep me");
        Files.setLastModifiedTime(old1, FileTime.from(Instant.parse("2026-10-01T01:00:00Z")));
        Files.setLastModifiedTime(old2, FileTime.from(Instant.parse("2026-10-02T01:00:00Z")));
        Files.setLastModifiedTime(old3, FileTime.from(Instant.parse("2026-10-03T01:00:00Z")));

        LotteryBackupService.Result result = LotteryBackupService.createTimestampedBackup(3);
        assertTrue(result.ok(), result.message());
        assertNotNull(result.snapshotDir());
        assertTrue(result.snapshotDir().getFileName().toString().endsWith(".zip"));
        assertEquals(backupRoot.toAbsolutePath().normalize(), result.snapshotDir().getParent());
        assertFalse(Files.exists(temp.resolve("world/lottery_backup")), "must not write backups under world/");

        assertFalse(Files.exists(old1), "oldest archive beyond retention cap must be pruned");
        assertTrue(Files.exists(old2));
        assertTrue(Files.exists(old3));
        assertTrue(Files.exists(result.snapshotDir()));
        assertTrue(Files.exists(unrelated), "unrelated user files must not be pruned");

        Map<String, String> entries = readZipEntries(result.snapshotDir());
        assertTrue(entries.containsKey("players/" + player + ".json"));
    }

    @Test
    void startAsyncBackupRunsOnBackgroundThreadAndCompletesCleanly() throws Exception {
        Path lotteryRoot = temp.resolve("world/habitrain_lottery");
        Path backupRoot = temp.resolve("backups/lottery");
        WorldLotteryPaths.initForTests(lotteryRoot, backupRoot);

        UUID player = UUID.randomUUID();
        PlayerLotteryStore.get().update(player, d -> d.greenApples = 42);
        assertTrue(PlayerLotteryStore.get().isDirty(player));

        CountDownLatch done = new CountDownLatch(1);
        AtomicReference<LotteryBackupService.Result> resultRef = new AtomicReference<>();
        AtomicReference<String> callbackThread = new AtomicReference<>();

        LotteryBackupService.StartResult started = LotteryBackupService.startAsyncBackup(null, result -> {
            callbackThread.set(Thread.currentThread().getName());
            resultRef.set(result);
            done.countDown();
        });

        assertEquals(LotteryBackupService.StartStatus.STARTED, started.status());
        assertFalse(PlayerLotteryStore.get().isDirty(player), "dirty player store must flush before handing off");
        assertTrue(done.await(10, TimeUnit.SECONDS), "background backup did not finish in time");
        assertNotNull(resultRef.get());
        assertTrue(resultRef.get().ok(), resultRef.get().message());
        assertEquals("habitrain-lottery-backup", callbackThread.get());
        assertFalse(LotteryBackupService.isRunning());
        assertTrue(Files.isRegularFile(resultRef.get().snapshotDir()));
    }

    private static Map<String, String> readZipEntries(Path zipFile) throws Exception {
        Map<String, String> out = new HashMap<>();
        try (ZipInputStream zis = new ZipInputStream(Files.newInputStream(zipFile))) {
            ZipEntry entry;
            while ((entry = zis.getNextEntry()) != null) {
                if (!entry.isDirectory()) {
                    out.put(entry.getName(), new String(zis.readAllBytes(), StandardCharsets.UTF_8));
                }
                zis.closeEntry();
            }
        }
        return out;
    }
}
