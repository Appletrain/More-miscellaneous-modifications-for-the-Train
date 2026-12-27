package com.habitrain.lottery.mail;

import com.habitrain.lottery.backpack.LocalBackpackStore;
import com.habitrain.lottery.card.ServerMatchGate;
import com.habitrain.lottery.daily.config.DailyRewardService;
import com.habitrain.lottery.storage.AtomicJsonFiles;
import com.habitrain.lottery.storage.GrantKeys;
import com.habitrain.lottery.time.LotteryDayClock;
import com.habitrain.lottery.storage.MetaFeaturePaths;
import com.habitrain.lottery.storage.PlayerLotteryStore;
import com.habitrain.lottery.storage.WorldLotteryPaths;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class RewardDeliveryTest {
    @TempDir Path root;
    private final UUID player = UUID.randomUUID();
    private final String key = "daily:test:100";

    @BeforeEach void setup() {
        PlayerLotteryStore.get().reset();
        WorldLotteryPaths.initForTests(root);
    }

    @AfterEach void cleanup() {
        PlayerLotteryStore.get().reset();
        WorldLotteryPaths.clear();
        ServerMatchGate.clearTestOverride();
        LotteryDayClock.resetAll();
    }

    @Test void joinFastPathRejectsExistingDeliveryDirectoryIncludingBackupOnly() throws Exception {
        assertTrue(RewardDelivery.noDeliveryDirectory(player));
        saveIntent(new RewardDelivery.Plan(List.of(MailReward.greenApples(10)), List.of(), null));
        Path primary = RewardDelivery.path(player, key);
        Files.move(primary, AtomicJsonFiles.bakPath(primary));
        assertFalse(RewardDelivery.noDeliveryDirectory(player));
        RewardDelivery.recoverPending(player, false);
        assertEquals(10, PlayerLotteryStore.get().getGreenApples(player));
        RewardDelivery.recoverPending(player, false);
        assertEquals(10, PlayerLotteryStore.get().getGreenApples(player));
    }

    @Test void playerCommitSurvivesBackpackFailureAndRestartWithoutSecondAppleGrant() throws Exception {
        assertTrue(LocalBackpackStore.save(player, LocalBackpackStore.defaultCards()));
        Path blocker = blockBackup(MetaFeaturePaths.backpackPlayer(player));
        var rewards = List.of(MailReward.greenApples(160), MailReward.selfSelectCard(2));
        assertFalse(RewardDelivery.deliver(player, key, () -> plan(rewards)));
        assertEquals(160, PlayerLotteryStore.get().getGreenApples(player));
        assertEquals(0, LocalBackpackStore.selfSelectCards(player));
        PlayerLotteryStore.get().reset();
        unblock(blocker);
        assertTrue(RewardDelivery.deliver(player, key, () -> { fail("Retry must use saved intent"); return null; }));
        assertEquals(160, PlayerLotteryStore.get().getGreenApples(player));
        assertEquals(2, LocalBackpackStore.selfSelectCards(player));
    }

    @Test void finalIntentFailureDoesNotRegrantSpentAssets() throws Exception {
        var rewards = List.of(MailReward.greenApples(160), MailReward.selfSelectCard(2), MailReward.limitBreakCard(3));
        saveIntent(new RewardDelivery.Plan(rewards, List.of(), null));
        Path blocker = blockBackup(RewardDelivery.path(player, key));
        assertFalse(RewardDelivery.deliver(player, key, () -> null));
        assertEquals(160, PlayerLotteryStore.get().getGreenApples(player));
        assertTrue(PlayerLotteryStore.get().applyToPlayerWithRollback(player, data -> data.greenApples -= 100));
        assertTrue(LocalBackpackStore.addSelfSelectCards(player, -1));
        PlayerLotteryStore.get().reset();
        unblock(blocker);
        assertTrue(RewardDelivery.deliver(player, key, () -> null));
        assertTrue(RewardDelivery.deliver(player, key, () -> null));
        assertEquals(60, PlayerLotteryStore.get().getGreenApples(player));
        assertEquals(1, LocalBackpackStore.selfSelectCards(player));
        assertEquals(3, LocalBackpackStore.limitBreakCards(player));
    }

    @Test void legacyIntentWithRetiredTitlesDeliversRemainingRewardsAndCompletes() {
        saveIntent(new RewardDelivery.Plan(List.of(MailReward.greenApples(10)), List.of("legacy-title"), null));
        RewardDelivery.recoverPending(player);
        assertEquals(10, PlayerLotteryStore.get().getGreenApples(player));
        assertFalse(Files.exists(RewardDelivery.path(player, key)),
                "Completed legacy intent with retired titles must be cleaned up");
        assertTrue(RewardDelivery.deliver(player, key, () -> null));
        assertEquals(10, PlayerLotteryStore.get().getGreenApples(player));
    }

    @Test void stableMailIdDeduplicatesAfterClaimAndFinalIntentFailure() throws Exception {
        var letter = new MailDraft("test", "daily", "reward", 0, List.of(MailReward.greenApples(160)));
        saveIntent(new RewardDelivery.Plan(letter.rewards(), List.of(), letter));
        Path blocker = blockBackup(RewardDelivery.path(player, key));
        assertFalse(RewardDelivery.deliver(player, key, () -> null));
        var mails = LocalMailboxStore.load(player);
        assertEquals(1, mails.size());
        mails.getFirst().claimed = true;
        assertTrue(LocalMailboxStore.save(player, mails));
        unblock(blocker);
        PlayerLotteryStore.get().reset();
        assertTrue(RewardDelivery.deliver(player, key, () -> null));
        assertEquals(1, LocalMailboxStore.load(player).size());
        assertTrue(LocalMailboxStore.load(player).getFirst().claimed);
    }

    @Test void deletedCrateAttachmentIsKeptAndPreventsPartialPlayerCommit() {
        var rewards = MailCommandsCodec.decodeStrict(List.of("hltmail:v1:GREEN_APPLES:12", "hltmail:v1:CRATE:deleted_crate:1"));
        assertEquals(2, rewards.size());
        assertEquals("deleted_crate", rewards.get(1).factionType());
        assertFalse(RewardDelivery.deliver(player, "mail:deleted", () -> plan(rewards)));
        assertEquals(0, PlayerLotteryStore.get().getGreenApples(player));
        assertFalse(PlayerLotteryStore.get().getOrLoad(player).rewardReceipts.contains("mail:deleted"));
    }

    @Test void brokenStructuredAttachmentIsNotSilentlyClaimable() {
        assertThrows(IllegalArgumentException.class,
                () -> MailCommandsCodec.decodeStrict(List.of("hltmail:v1:CRATE:broken")));
        assertTrue(MailCommandsCodec.decodeStrict(List.of("hltmail:v1:COIN:100")).isEmpty());
    }

    @Test void oldInFlightMailRemainsLockedOnRepeatedLoads() {
        var mail = LocalMailboxStore.fromDraft(new MailDraft("system", "old", "", 0, List.of()));
        mail.commands.add(MailService.CLAIMING_PREFIX + mail.id);
        assertTrue(MailService.reconcileClaimMarkers(player, List.of(mail)));
        assertTrue(mail.claimed);
        assertNull(MailService.findClaimable(List.of(mail), mail.id));
        assertFalse(MailService.reconcileClaimMarkers(player, List.of(mail)));
    }

    @Test void deliveredMailFinalSaveFailureRetriesThroughReceipt() throws Exception {
        var mail = LocalMailboxStore.fromDraft(new MailDraft("system", "reward", "", 0, List.of(MailReward.greenApples(20))));
        var mails = List.of(mail);
        assertTrue(LocalMailboxStore.save(player, mails));
        Path blocker = blockBackup(MetaFeaturePaths.mailPlayer(player));
        assertTrue(RewardDelivery.deliver(player, "mail:" + mail.id,
                () -> plan(MailCommandsCodec.decodeStrict(mail.commands))));
        assertFalse(MailService.finishClaim(mail, true, () -> LocalMailboxStore.save(player, mails)));
        assertFalse(LocalMailboxStore.load(player).getFirst().claimed);
        PlayerLotteryStore.get().reset();
        unblock(blocker);
        assertTrue(RewardDelivery.deliver(player, "mail:" + mail.id, () -> null));
        assertTrue(MailService.finishClaim(mail, true, () -> LocalMailboxStore.save(player, mails)));
        assertEquals(20, PlayerLotteryStore.get().getGreenApples(player));
        assertTrue(LocalMailboxStore.load(player).getFirst().claimed);
    }

    @Test void dailyCardRouteSurvivesGrantKeyWriteFailureAndStartupInBothDirections() throws Exception {
        var store = PlayerLotteryStore.get();
        long day = LotteryDayClock.todayEpochDay();
        String task = "habitrain_lottery:finish_tasks";
        String grant = DailyRewardService.grantKey("finish_tasks", day);
        for (boolean firstMail : List.of(false, true)) {
            for (boolean retryMail : List.of(false, true)) {
                UUID id = UUID.randomUUID();
                assertTrue(store.applyToPlayerWithRollback(id, d -> {
                    d.dailyTaskEpochDay = day;
                    d.dailyTaskPending.add(task);
                }));
                ServerMatchGate.setTestOverride(firstMail);
                assertTrue(RewardDelivery.deliver(id, grant, () -> dailyCard(firstMail)));
                Path blocker = blockBackup(WorldLotteryPaths.playerFile(id));
                assertFalse(store.applyToPlayerWithRollback(id, d -> GrantKeys.tryConsume(d, grant)));
                unblock(blocker);
                store.reset();
                ServerMatchGate.setTestOverride(retryMail);
                RewardDelivery.sweepCompletedOnStartup();
                RewardDelivery.recoverPending(id, retryMail);
                assertTrue(Files.isRegularFile(RewardDelivery.path(id, grant)));
                assertTrue(RewardDelivery.deliver(id, grant, () -> dailyCard(retryMail)));
                assertTrue(store.applyToPlayerWithRollback(id, d -> GrantKeys.tryConsume(d, grant)));
                RewardDelivery.cleanupCompleted(id, grant);
                assertTrue(Files.isRegularFile(RewardDelivery.path(id, grant)), "board is not yet committed");
                assertTrue(store.applyToPlayerWithRollback(id, d -> {
                    d.dailyTaskPending.remove(task);
                    d.dailyTaskClaims.add(task);
                }));
                RewardDelivery.cleanupCompleted(id, grant);
                assertFalse(Files.exists(RewardDelivery.path(id, grant)));

                // Old builds removed the complete plan even before the grant key had been saved.
                // A retry without a plan must consult both delivery channels.
                assertTrue(RewardDelivery.deliver(id, grant, () -> dailyCard(!firstMail)));
                ServerMatchGate.setTestOverride(false);
                var letters = LocalMailboxStore.load(id);
                assertEquals(firstMail ? 1 : 0, letters.size());
                for (var letter : letters) {
                    assertTrue(RewardDelivery.deliver(id, "mail:" + letter.id,
                            () -> plan(MailCommandsCodec.decodeStrict(letter.commands))));
                }
                assertEquals(1, LocalBackpackStore.selfSelectCards(id));
            }
        }
    }

    @Test void dailyPartialDirectPlanWaitsForLobbyAndResumesOnlyUnfinishedStore() throws Exception {
        String grant = DailyRewardService.grantKey("mixed", LotteryDayClock.todayEpochDay());
        assertTrue(LocalBackpackStore.setSelfSelectCards(player, 1));
        Path blocker = blockBackup(MetaFeaturePaths.backpackPlayer(player));
        var rewards = List.of(MailReward.greenApples(10), MailReward.selfSelectCard(1));
        ServerMatchGate.setTestOverride(false);
        assertFalse(RewardDelivery.deliver(player, grant, () -> plan(rewards)));
        unblock(blocker);
        ServerMatchGate.setTestOverride(true);
        assertFalse(RewardDelivery.deliver(player, grant, () -> dailyCard(true)));
        assertEquals(1, LocalBackpackStore.selfSelectCards(player));
        assertTrue(LocalMailboxStore.load(player).isEmpty());
        ServerMatchGate.setTestOverride(false);
        RewardDelivery.recoverPending(player, false);
        assertEquals(10, PlayerLotteryStore.get().getGreenApples(player));
        assertEquals(2, LocalBackpackStore.selfSelectCards(player));
    }

    private static RewardDelivery.Plan dailyCard(boolean mail) {
        var rewards = List.of(MailReward.selfSelectCard(1));
        return new RewardDelivery.Plan(rewards, mail ? new MailDraft("system", "task", "", 0, rewards) : null);
    }

    @Test void sweepCompletedOnStartupCleansLegacyCompletedPlansAndEmptyDirsWithoutRunningPending() throws Exception {
        UUID offlineDone = UUID.randomUUID();
        UUID offlineEmpty = UUID.randomUUID();
        UUID offlinePending = UUID.randomUUID();

        // 1. Legacy completed daily-task receipt (.json + .bak)
        String doneKey = DailyRewardService.grantKey("daily_login", LotteryDayClock.todayEpochDay() - 1);
        RewardDelivery.Plan donePlan = plan(List.of(MailReward.greenApples(160)));
        donePlan.key = doneKey;
        donePlan.complete = true;
        Path doneFile = RewardDelivery.path(offlineDone, doneKey);
        assertTrue(AtomicJsonFiles.writeJson(doneFile, donePlan, new com.google.gson.Gson(), true));
        assertTrue(AtomicJsonFiles.writeJson(AtomicJsonFiles.bakPath(doneFile), donePlan, new com.google.gson.Gson(), true, false));

        // 2. Empty player dir left over from earlier cleanup
        Path emptyDir = RewardDelivery.directory(offlineEmpty);
        Files.createDirectories(emptyDir);

        // 3. Unfinished pending plan (complete=false) must NOT be executed or deleted at startup
        String pendingKey = "habitrain_lottery:daily_task:finish_tasks:20765";
        RewardDelivery.Plan pendingPlan = plan(List.of(MailReward.greenApples(50)));
        pendingPlan.key = pendingKey;
        pendingPlan.complete = false;
        Path pendingFile = RewardDelivery.path(offlinePending, pendingKey);
        assertTrue(AtomicJsonFiles.writeJson(pendingFile, pendingPlan, new com.google.gson.Gson(), true));

        RewardDelivery.sweepCompletedOnStartup();

        assertFalse(Files.exists(doneFile), "completed receipt .json must be swept");
        assertFalse(Files.exists(AtomicJsonFiles.bakPath(doneFile)), "completed receipt .bak must be swept");
        assertFalse(Files.exists(RewardDelivery.directory(offlineDone)), "empty player dir must be deleted");
        assertFalse(Files.exists(emptyDir), "pre-existing empty player dir must be deleted");
        assertTrue(Files.isRegularFile(pendingFile), "incomplete plan must remain untouched until player join");
        assertEquals(0, PlayerLotteryStore.get().getGreenApples(offlinePending), "startup sweep must not execute incomplete plans");
    }

    private static RewardDelivery.Plan plan(List<MailReward> rewards) {
        return new RewardDelivery.Plan(rewards, List.of(), null);
    }

    private void saveIntent(RewardDelivery.Plan plan) {
        plan.key = key;
        assertTrue(AtomicJsonFiles.writeJson(RewardDelivery.path(player, key), plan, new com.google.gson.Gson(), true));
    }

    private static Path blockBackup(Path file) throws Exception {
        Path directory = AtomicJsonFiles.bakPath(file);
        Files.createDirectories(directory);
        Files.writeString(directory.resolve("blocked"), "force backup replacement to fail");
        return directory;
    }

    private static void unblock(Path directory) throws Exception {
        Files.delete(directory.resolve("blocked"));
        Files.delete(directory);
    }
}
