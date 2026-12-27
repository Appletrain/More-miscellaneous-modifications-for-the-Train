package com.habitrain.lottery.backpack;

import com.habitrain.lottery.HabiLotteryMod;
import com.habitrain.lottery.storage.AtomicJsonFiles;
import com.habitrain.lottery.storage.MetaFeaturePaths;
import com.habitrain.lottery.storage.WorldLotteryPaths;
import io.wifi.starrailexpress.backpack.BackpackManager;
import io.wifi.starrailexpress.progression.ProgressionState.FactionCardType;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

import java.io.IOException;
import java.nio.file.Files;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * JOIN overlay of world backpack JSON onto SRE memory.
 *
 * <p>Existing JSON (including zeros) is the authority. A missing file seeds JSON from
 * SRE (add-only). Corrupt JSON is not applied and not replaced with zeros.
 */
public final class BackpackJoinService {
    private static final Set<UUID> PENDING_RETRY = ConcurrentHashMap.newKeySet();
    private static final Set<UUID> CORRUPT_UNSAVED = ConcurrentHashMap.newKeySet();

    private BackpackJoinService() {
    }

    public static void apply(ServerPlayer player) {
        apply(player, false);
    }

    /** Only a completed overlay and resend can replace a subsequent JOIN-only mirror refresh. */
    public static boolean applyForJoin(ServerPlayer player) {
        return apply(player, false);
    }

    public static void forget(UUID uuid) {
        if (uuid != null) {
            PENDING_RETRY.remove(uuid);
            CORRUPT_UNSAVED.remove(uuid);
        }
    }

    public static void clearAll() {
        PENDING_RETRY.clear();
        CORRUPT_UNSAVED.clear();
    }

    private static boolean apply(ServerPlayer player, boolean retry) {
        if (player == null || !WorldLotteryPaths.ready()) {
            return false;
        }
        UUID uuid = player.getUUID();
        boolean ok;
        try {
            ok = applyOnce(player, retry) && LimitBreakCardService.recover(uuid);
        } catch (Exception e) {
            HabiLotteryMod.LOGGER.error("applyLocalBackpack failed for {}", uuid, e);
            ok = false;
        }
        if (ok) {
            PENDING_RETRY.remove(uuid);
            CORRUPT_UNSAVED.remove(uuid);
            return true;
        }
        HabiLotteryMod.LOGGER.error("applyLocalBackpack failed for {}", uuid);
        if (retry) {
            PENDING_RETRY.remove(uuid);
            return false;
        }
        if (!PENDING_RETRY.add(uuid)) {
            return false;
        }
        MinecraftServer server = player.getServer();
        if (server == null) {
            PENDING_RETRY.remove(uuid);
            return false;
        }
        server.execute(() -> {
            ServerPlayer online = server.getPlayerList().getPlayer(uuid);
            // A replacement connection owns a fresh overlay and its own retry state.
            if (online != null && online.connection != player.connection) return;
            if (online == null) {
                PENDING_RETRY.remove(uuid);
                return;
            }
            apply(online, true);
        });
        return false;
    }

    private static boolean applyOnce(ServerPlayer player, boolean retry) {
        UUID uuid = player.getUUID();
        boolean saved;
        if (!retry) {
            LocalBackpackStore.LoadResult load = LocalBackpackStore.loadResult(uuid);
            if (load.corrupt()) {
                HabiLotteryMod.LOGGER.error(
                        "Corrupt backpack JSON for {}, skipping overlay/save (will retry once)",
                        uuid);
                CORRUPT_UNSAVED.add(uuid);
                return false;
            }
            if (load.ok()) {
                overlay(player, load.cards(), load.factionCardsPendingJoin());
            }
            saved = persistOverlay(uuid, load, BackpackManager.getCards(player));
            // 注意：这里曾调用 DailyFactionCardService.grantLoginCard（每日白送 4 张阵营卡）。
            // 1.1.29 起取消，登录奖励改为每日任务终端上的「每日登录」任务（160 绿苹果）。
        } else if (CORRUPT_UNSAVED.contains(uuid)) {
            HabiLotteryMod.LOGGER.error(
                    "Corrupt backpack JSON for {} still unreadable, leaving unsaved", uuid);
            return false;
        } else {
            saved = LocalBackpackStore.saveFromEnumMap(uuid, BackpackManager.getCards(player));
        }
        if (!saved) {
            HabiLotteryMod.LOGGER.error("Failed persisting backpack JSON for {}", uuid);
            return false;
        }
        BackpackManager.resend(player);
        return true;
    }

    static boolean persistOverlay(UUID uuid, LocalBackpackStore.LoadResult load,
                                  Map<FactionCardType, Integer> current) {
        if (load.corrupt()) return false;
        var primary = MetaFeaturePaths.backpackPlayer(uuid);
        if (primary == null) return false;
        var backup = AtomicJsonFiles.bakPath(primary);
        // Reconnect can omit a no-op write only if both durable copies already agree.
        if (load.status() == LocalBackpackStore.LoadResult.Status.OK && !load.factionCardsPendingJoin()
                && LocalBackpackStore.sameCounts(load.cards(), current) && Files.isRegularFile(backup)) {
            try {
                if (Files.mismatch(primary, backup) == -1L) return true;
            } catch (IOException ignored) {
                // Fall back to the normal guarded read and atomic write.
            }
        }
        if (!LocalBackpackStore.saveFromEnumMap(uuid, current)) return false;
        // The old double save seeded .bak on first login. Copy the exact committed bytes instead.
        return !load.isMissing() || AtomicJsonFiles.copyFile(primary, backup, false, false);
    }

    private static void overlay(ServerPlayer player, Map<String, Integer> local, boolean addOnly) {
        Map<FactionCardType, Integer> current = BackpackManager.getCards(player);
        overlayCards(current, local, addOnly, (type, delta) -> BackpackManager.addCard(player, type, delta));
    }

    static void overlayCards(
            Map<FactionCardType, Integer> current,
            Map<String, Integer> local,
            boolean addOnly,
            java.util.function.BiConsumer<FactionCardType, Integer> addCard
    ) {
        LocalBackpackStore.runWithApplyingCommitted(() -> {
            for (FactionCardType type : FactionCardType.values()) {
                if (type == FactionCardType.NONE) {
                    continue;
                }
                int want = local == null ? 0 : local.getOrDefault(
                        type.questKey.toLowerCase(java.util.Locale.ROOT),
                        local.getOrDefault(type.questKey, 0));
                int have = current == null ? 0 : current.getOrDefault(type, 0);
                int delta = (addOnly ? Math.max(want, have) : want) - have;
                if (delta != 0) {
                    addCard.accept(type, delta);
                }
            }
        });
    }
}
