package com.habitrain.lottery;

import io.wifi.starrailexpress.contract.record.RoleCardProviderSpi;
import io.wifi.starrailexpress.contract.combat.ProjectileImpactEvents;
import io.wifi.starrailexpress.contract.economy.QuestEvents;
import io.wifi.starrailexpress.progression.ProgressionDataManager;
import io.wifi.starrailexpress.content.entity.GrenadeEntity;
import com.habitrain.lottery.bridge.SkinEffectRuntime;
import com.habitrain.lottery.daily.config.DailyTaskTracker;

import com.habitrain.lottery.block.ModBlocks;
import com.habitrain.lottery.bridge.SkinStateCoordinator;
import com.habitrain.lottery.command.LotteryCommands;
import com.habitrain.lottery.crate.CrateService;
import com.habitrain.lottery.config.LegacyConfigRetirement;
import com.habitrain.lottery.daily.DailyLoginRewardTask;
import com.habitrain.lottery.grant.CardForceGuaranteeHook;
import com.habitrain.lottery.grant.LoginRewardService;
import com.habitrain.lottery.network.LotteryNetwork;
import com.habitrain.lottery.skin.SkinContentBootstrap;
import com.habitrain.lottery.backpack.ActiveCardForces;
import com.habitrain.lottery.backpack.BackpackJoinService;
import com.habitrain.lottery.card.SelfSelectForces;
import com.habitrain.lottery.record.LocalMatchRecordStore;
import com.habitrain.lottery.storage.MetaFeaturePaths;
import com.habitrain.lottery.storage.PlayerLotteryStore;
import com.habitrain.lottery.storage.WorldLotteryPaths;
import com.habitrain.lottery.util.FakePlayerGuards;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.UUID;

public final class HabiLotteryMod implements ModInitializer {
    public static final String MOD_ID = "habitrain_lottery";
    public static final Logger LOGGER = LoggerFactory.getLogger(MOD_ID);

    private static volatile MinecraftServer server;

    @Override
    public void onInitialize() {
        LOGGER.info("Initializing 哈比列车抽奖补齐");

        ModBlocks.register();
        CrateService.register();
        com.habitrain.lottery.api.bridge.LotteryOperations.install(new ServerLotteryOperations());
        com.habitrain.lottery.api.bridge.CrateConfigurationApi.install(
                new com.habitrain.lottery.api.bridge.CrateConfigurationApi.Service() {
                    public String configJson() { return CrateService.configJson(); }
                    public boolean applyConfigJson(String json) { return CrateService.applyConfigJson(json); }
                    public String configError() { return CrateService.configError(); }
                });
        com.habitrain.lottery.api.bridge.LotteryPublicQueryAndSkinApi.installBackend(
                new com.habitrain.lottery.bridge.LotteryQueryBackend());
        // 每日任务改为世界级可配置任务（config/daily_tasks.json，Mod Menu「每日任务」页编辑）。
        // 默认配置里的 daily_login 延续旧「每日登录 160 绿苹果」，因此不再静态注册 DailyLoginRewardTask。
        com.habitrain.lottery.daily.config.DailyTaskTracker.register();
        SkinContentBootstrap.registerAll();
        com.habitrain.lottery.skin.SkinComponents.register();
        com.habitrain.lottery.skin.SkinNetwork.register();
        com.habitrain.lottery.skin.BackSkinNetwork.register();
        com.habitrain.lottery.skin.MatchSkinManifestNetwork.register();
        LotteryNetwork.registerServer();
        net.exmo.sre.record.MatchRecordStore.install(new com.habitrain.lottery.record.LotteryRecordProvider());
        RoleCardProviderSpi.EVENT.register(new com.habitrain.lottery.bridge.LotteryCardProvider());
        QuestEvents.ROUND_QUEST.register(DailyTaskTracker::onQuestFinished);
        QuestEvents.AFTER_MINIGAME.register((player, pos, reward, id) -> DailyTaskTracker.onQuestFinished(player, id));
        ProgressionDataManager.ROUND_SETTLED.register(DailyTaskTracker::onRoundSettled);
        ProjectileImpactEvents.GRENADE_EXPLODE.register((grenade, at) -> {
            if (grenade instanceof GrenadeEntity && grenade.level() instanceof net.minecraft.server.level.ServerLevel level)
                SkinEffectRuntime.dispatchImpact(level, grenade);
        });
        ProjectileImpactEvents.REPLACE_GRENADE_BURST.register(SkinEffectRuntime::replacesVanillaBurst);
        com.habitrain.lottery.record.MatchDetailRecorder.register();
        com.habitrain.lottery.network.MatchRecordNetwork.register();
        com.habitrain.lottery.network.SelfSelectAdminNetwork.register();
        com.habitrain.lottery.network.MailboxPages.register();
        com.habitrain.lottery.network.CrateNetwork.register();
        com.habitrain.lottery.network.DailyTaskAdminNetwork.register();
        com.habitrain.lottery.network.DailyShopNetwork.register();
        SkinStateCoordinator.registerLifecycle();
        com.habitrain.lottery.bridge.MatchSkinBridge.register();
        // Skin effects API v1: thrown-projectile skin inheritance, impact dispatch and the
        // delayed-action queue behind SkinImpactContext#schedule.
        com.habitrain.lottery.bridge.SkinEffectRuntime.register();

        ServerLifecycleEvents.SERVER_STARTED.register(s -> {
            server = s;
            try {
                WorldLotteryPaths.init(s);
                com.habitrain.lottery.storage.LotteryPlayerSync.recover(WorldLotteryPaths.root());
                com.habitrain.lottery.time.LotteryDayClock.loadWorldConfig(WorldLotteryPaths.configFile("clock.json"));
                com.habitrain.lottery.card.SelfSelectRoleConfigService.load();
                try {
                    MetaFeaturePaths.ensureDirs();
                } catch (Exception e) {
                    LOGGER.warn("Failed creating meta feature dirs: {}", e.toString());
                }
                if (!LegacyConfigRetirement.retire()) {
                    LOGGER.error("Obsolete lottery configs could not be retired; refusing player store startup");
                    abortPlayerStoreStartup();
                    return;
                }
                PlayerLotteryStore.get().onServerStarted(s);
                com.habitrain.lottery.card.CardActivationJournal.recoverAll();
                com.habitrain.lottery.card.FactionCardRefunds.recover();
                com.habitrain.lottery.mail.RewardDelivery.sweepCompletedOnStartup();
                com.habitrain.lottery.card.ActiveForcesStore.recoverOnServerStarted();
                if (!LocalMatchRecordStore.repairIndex(WorldLotteryPaths.root()))
                    LOGGER.error("Match record index recovery failed; original files retained");
                CrateService.onServerStarted();
                com.habitrain.lottery.daily.config.DailyTaskConfigService.onServerStarted();
                com.habitrain.lottery.daily.shop.DailyShopService.onServerStarted();
                LOGGER.info("World player-data root: {}", WorldLotteryPaths.root());
            } catch (Throwable e) {
                LOGGER.error("Player store SERVER_STARTED init failed; refusing player store startup", e);
                abortPlayerStoreStartup();
            }
        });

        // 审核 S-02：SERVER_STOPPING 处理器必须自身吞掉异常。
        // Fabric 按注册顺序分发，异常穿出会跳过<b>其后的</b>监听器——
        // 那可能是核心或另一个模组的存档/退款收尾，直接导致整档丢失。
        // 因此：先在最外层包 try/catch，再把每个步骤单独包一层，
        // 使「一个步骤失败」不会连带跳过同一次停服里的其它收尾步骤。
        ServerLifecycleEvents.SERVER_STOPPING.register(s -> {
            try {
                // Drain in-flight OP mail dispatch batches before stores/world paths shut down (B-07).
                runQuietly("MailDispatchExecutor.shutdownAndAwait",
                        () -> com.habitrain.lottery.network.MailDispatchExecutor.shutdownAndAwait());
                runQuietly("LotteryBackupService.shutdownAndAwait",
                        () -> com.habitrain.lottery.storage.LotteryBackupService.shutdownAndAwait());
                runQuietly("SkinStateCoordinator.clearPending", () -> SkinStateCoordinator.clearPending(s));
                // Reservations live in memory; return unused self-select cards before clearing stores.
                runQuietly("SelfSelectRoleHook.finishSelections",
                        com.habitrain.lottery.grant.SelfSelectRoleHook::finishSelections);
                runQuietly("CardForceGuaranteeHook.refundPendingCards",
                        CardForceGuaranteeHook::refundPendingCards);
                if (!SelfSelectForces.isEmpty()) {
                    LOGGER.error("Unfinished self-select refunds at shutdown: {}", SelfSelectForces.snapshot());
                }
                runQuietly("CrateService.onServerStopping", CrateService::onServerStopping);
                runQuietly("PlayerLotteryStore.onServerStopping", () -> PlayerLotteryStore.get().onServerStopping());
                runQuietly("DailyTaskConfigService.onServerStopping",
                        com.habitrain.lottery.daily.config.DailyTaskConfigService::onServerStopping);
                runQuietly("DailyShopService.onServerStopping",
                        com.habitrain.lottery.daily.shop.DailyShopService::onServerStopping);
                // 注意：这里刻意用 lambda 而不是方法引用——本类同时有 Runnable 与
                // BooleanSupplier 两个重载，void 方法的引用会变得含糊（编译期歧义）。
                runQuietly("LocalMatchRecordStore.shutdownAndAwait",
                        () -> LocalMatchRecordStore.shutdownAndAwait());
            } catch (Throwable t) {
                LOGGER.error("Lottery SERVER_STOPPING cleanup failed (other mods' stop listeners are unaffected)", t);
            } finally {
                // 清理动作本身也要保证执行完，且不影响其它模组的停服收尾。
                runQuietly("shutdown reset", () -> {
                    com.habitrain.lottery.mail.MailService.onServerStopping();
                    com.habitrain.lottery.mail.LocalMailboxStore.clearRecoveredState();
                    BackpackJoinService.clearAll();
                    LotteryNetwork.onServerStopping();
                    SkinStateCoordinator.forgetAll();
                    com.habitrain.lottery.bridge.MatchSkinBridge.reset();
                    com.habitrain.lottery.daily.config.DailyTaskTracker.reset();
                    com.habitrain.lottery.card.SelfSelectRoleConfigService.reset();
                    ActiveCardForces.clear();
                    SelfSelectForces.clear();
                    com.habitrain.lottery.card.CardUseCooldowns.clear();
                    com.habitrain.lottery.card.CardUseService.clearRefundState();
                    LoginRewardService.resetObservedDayUtc();
                    com.habitrain.lottery.time.LotteryDayClock.resetAll();
                    WorldLotteryPaths.reset();
                    com.habitrain.lottery.record.MatchDetailRecorder.reset();
                    server = null;
                });
            }
        });

        ServerPlayConnectionEvents.JOIN.register((handler, sender, s) -> {
            if (FakePlayerGuards.isFakePlayer(handler.player)) {
                return;
            }
            if (com.habitrain.lottery.storage.LotteryPlayerSync.blocked(handler.player.getUUID())) {
                handler.disconnect(net.minecraft.network.chat.Component.translatable("habitrain_lottery.sync.recovery"));
                return;
            }
            UUID id = handler.player.getUUID();
            var store = PlayerLotteryStore.get();
            boolean seed = store.loadForLogin(handler.player);
            try {
                LoginRewardService.onPlayerJoin(handler.player);
                // 登录即完成当日「每日登录」任务，奖励仍需玩家在面板上手动领取。
                DailyLoginRewardTask.onLogin(handler.player);
            } finally {
                if (seed) store.finishNewAccount(id);
            }
            // Fabric may invoke JOIN before PlayerList publishes this UUID. Unlike execute(), tell()
            // cannot run inline here. A replacement connection must not inherit the previous callback.
            s.tell(new net.minecraft.server.TickTask(s.getTickCount(), () -> {
                ServerPlayer p = s.getPlayerList().getPlayer(id);
                if (p != null && p.connection == handler && !p.hasDisconnected() && !FakePlayerGuards.isFakePlayer(p)) {
                    boolean mirrored = BackpackJoinService.applyForJoin(p);
                    if (!mirrored || store.isLoadFailed(id) || com.habitrain.lottery.card.CardActivationJournal.hasPending(id)) {
                        com.habitrain.lottery.card.CardActivationJournal.recover(id);
                        com.habitrain.lottery.backpack.LocalBackpackStore.syncCommitted(p);
                        mirrored = false;
                    }
                    com.habitrain.lottery.card.FactionCardRefunds.recoverPending(p);
                    try {
                        com.habitrain.lottery.skin.BackSkinNetwork.syncOnJoin(p, s);
                    } catch (RuntimeException failure) {
                        LOGGER.warn("Back appearance failed for {}, continuing reward recovery", id, failure);
                        mirrored = false;
                    }
                    com.habitrain.lottery.mail.RewardDelivery.recoverOnJoin(p, mirrored);
                }
            }));
        });

        ServerPlayConnectionEvents.DISCONNECT.register((handler, s) -> {
            if (FakePlayerGuards.isFakePlayer(handler.player)) {
                return;
            }
            if (handler.player != null) CrateService.cancelAnimations(handler.player.getUUID());
            PlayerLotteryStore.get().onPlayerQuit(handler.player);
            // 审核 B-05：限流器按 玩家×频道 记账，旧实现在本模组里从不 clear，
            // 内存随时间无限增长。核心的对应实现是在 DISCONNECT 里清理的。
            if (handler.player != null) {
                BackpackJoinService.forget(handler.player.getUUID());
                LotteryNetwork.clearRateLimits(handler.player.getUUID());
                // 皮肤镜像按玩家缓存背包指纹，也要随之释放，否则离线玩家的条目会一直留在内存里。
                com.habitrain.lottery.bridge.SkinStateCoordinator.forget(handler.player.getUUID());
                com.habitrain.lottery.daily.config.DailyTaskTracker.forget(handler.player.getUUID());
            }
        });

        ServerTickEvents.END_SERVER_TICK.register(LoginRewardService::onEndServerTick);
        ServerTickEvents.END_SERVER_TICK.register(CrateService::tickAnimations);
        // 运行期间定期尝试保存保留的脏缓存；持续 I/O 故障仍可能阻止写入。
        // 检查成本 O(cache)，仅对 dirty 项写盘。跨文件奖励另由持久化回执恢复。
        ServerTickEvents.END_SERVER_TICK.register(HabiLotteryMod::retryPendingFlush);

        CommandRegistrationCallback.EVENT.register(LotteryCommands::register);
        com.habitrain.lottery.grant.SelfSelectRoleHook.register();
        CardForceGuaranteeHook.register();
        com.habitrain.lottery.card.CardUseCooldowns.register();
    }

    public static MinecraftServer getServer() {
        return server;
    }

    /** 每 {@value #FLUSH_RETRY_INTERVAL_TICKS} tick 重试一次未落盘的玩家存档（审核 B-03/B-04）。 */
    private static final int FLUSH_RETRY_INTERVAL_TICKS = 100;

    private static int flushRetryCountdown = FLUSH_RETRY_INTERVAL_TICKS;
    /** 避免写盘持续失败时每 5 秒刷一条 ERROR 日志。 */
    private static boolean flushRetryFailureLogged = false;

    private static void retryPendingFlush(MinecraftServer s) {
        if (s == null || flushRetryCountdown-- > 0) {
            return;
        }
        flushRetryCountdown = FLUSH_RETRY_INTERVAL_TICKS;
        try {
            // 遍历缓存并只写 dirty 条目。
            if (!PlayerLotteryStore.get().flushAll()) {
                if (!flushRetryFailureLogged) {
                    flushRetryFailureLogged = true;
                    LOGGER.error("Player lottery flush retry failed; will keep retrying every {} ticks "
                            + "(writes are held in memory and reported as failures to players)",
                            FLUSH_RETRY_INTERVAL_TICKS);
                }
            } else {
                flushRetryFailureLogged = false;
            }
        } catch (Throwable t) {
            LOGGER.error("Player lottery flush retry threw; continuing", t);
        }
    }

    /**
     * 审核 S-02：执行一个停服收尾步骤，失败只记日志、绝不外抛；
     * 返回该步骤的布尔结果（{@code false} 表示步骤报告失败或抛异常）。
     *
     * @return {@code true} 当且仅当 {@code step} 正常返回 {@code true}
     */
    private static boolean runQuietly(String label, java.util.function.BooleanSupplier step) {
        try {
            return step.getAsBoolean();
        } catch (Throwable t) {
            LOGGER.error("SERVER_STOPPING step '{}' failed; continuing with the remaining steps", label, t);
            return false;
        }
    }

    /** {@link #runQuietly(String, java.util.function.BooleanSupplier)} 的 void 版本。 */
    private static void runQuietly(String label, Runnable step) {
        runQuietly(label, () -> {
            step.run();
            return true;
        });
    }

    /** Clears takeover and world paths so JOIN / MySQL mixins cannot run half-initialized. */
    private static void abortPlayerStoreStartup() {
        PlayerLotteryStore.get().reset();
        com.habitrain.lottery.card.SelfSelectRoleConfigService.reset();
        com.habitrain.lottery.time.LotteryDayClock.resetAll();
        WorldLotteryPaths.reset();
        server = null;
    }
}
