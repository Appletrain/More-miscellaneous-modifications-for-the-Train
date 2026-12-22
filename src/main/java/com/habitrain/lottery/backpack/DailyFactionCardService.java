package com.habitrain.lottery.backpack;

import com.habitrain.lottery.HabiLotteryMod;
import com.habitrain.lottery.storage.PlayerLotteryData;
import com.habitrain.lottery.storage.PlayerLotteryStore;
import com.habitrain.lottery.time.LotteryDayClock;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;

import java.util.UUID;

/**
 * 每日阵营卡<b>使用次数</b>上限与额外次数。
 *
 * <p>1.1.29 起本类不再发放每日登录阵营卡：旧的「登录白送 4 张阵营卡」已取消，
 * 登录奖励改为在每日任务终端领取 160 绿苹果（见
 * {@link com.habitrain.lottery.daily.DailyLoginRewardTask}）。这里只保留每日 4 次
 * 用卡配额、突破上限卡的额外次数与失败返还逻辑。
 */
public final class DailyFactionCardService {
    public static final int MAX_DAILY_USES = com.habitrain.lottery.api.player.HabiCardApi.DAILY_FACTION_CARD_LIMIT;
    public static final int MAX_BONUS_USES = Integer.MAX_VALUE - MAX_DAILY_USES;

    private DailyFactionCardService() {}

    public static boolean hasReachedLimit(ServerPlayer player) {
        if (player == null) {
            return true;
        }
        normalizeUseDay(player);
        return remaining(player) <= 0;
    }

    public static int remaining(ServerPlayer player) {
        if (player == null) return 0;
        var store = PlayerLotteryStore.get();
        if (store.isLoadFailed(player.getUUID())) return 0;
        normalizeUseDay(player);
        if (store.isLoadFailed(player.getUUID())) return 0;
        PlayerLotteryData data = store.getOrLoad(player);
        return Math.max(0, MAX_DAILY_USES + Math.min(MAX_BONUS_USES, data.factionCardBonusUsesToday)
                - data.factionCardUsesToday);
    }

    /** Use the normal day rollover and persist the deduction before returning it to the caller. */
    public static int deduct(ServerPlayer player, int amount) {
        if (player == null || amount <= 0) return 0;
        var store = PlayerLotteryStore.get();
        if (!store.isTakeoverActive()) return 0;
        int deduction = Math.min(amount, remaining(player));
        if (deduction <= 0) return 0;
        boolean committed = store.applyToPlayerWithRollback(player.getUUID(), data -> {
            long limit = (long) MAX_DAILY_USES + Math.clamp(data.factionCardBonusUsesToday, 0, MAX_BONUS_USES);
            data.factionCardUsesToday = (int) Math.min(limit, (long) Math.max(0, data.factionCardUsesToday) + deduction);
        });
        return committed ? deduction : 0;
    }

    /** Persist one extra use before its card is consumed. */
    public static boolean grantBonusUse(ServerPlayer player) {
        if (player == null) return false;
        var store = PlayerLotteryStore.get();
        UUID uuid = player.getUUID();
        if (store.isLoadFailed(uuid)) return false;
        PlayerLotteryData before = store.getOrLoad(player).copy();
        if (store.isLoadFailed(uuid)) return false;
        boolean wasDirty = store.isDirty(uuid);
        long today = LotteryDayClock.monotonicEpochDay(before.lastFactionCardUseEpochDay);
        int currentBonus = before.lastFactionCardUseEpochDay == today
                ? before.factionCardBonusUsesToday : 0;
        if (currentBonus >= MAX_BONUS_USES) return false;
        store.update(uuid, data -> {
            if (data.lastFactionCardUseEpochDay != today) {
                data.lastFactionCardUseEpochDay = today;
                data.factionCardUsesToday = 0;
                data.factionCardBonusUsesToday = 0;
            }
            data.factionCardBonusUsesToday++;
        });
        if (!store.flush(uuid)) {
            store.restoreSnapshot(uuid, before, wasDirty);
            return false;
        }
        return true;
    }

    /** Compensates a failed virtual-card debit after the bonus was persisted. */
    public static boolean revokeBonusUse(ServerPlayer player) {
        if (player == null) return false;
        var store = PlayerLotteryStore.get();
        UUID uuid = player.getUUID();
        if (store.isLoadFailed(uuid)) return false;
        PlayerLotteryData before = store.getOrLoad(player).copy();
        boolean wasDirty = store.isDirty(uuid);
        long today = LotteryDayClock.monotonicEpochDay(before.lastFactionCardUseEpochDay);
        if (before.lastFactionCardUseEpochDay != today
                || before.factionCardBonusUsesToday <= 0) return false;
        store.update(uuid, data -> data.factionCardBonusUsesToday--);
        if (!store.flush(uuid)) {
            store.restoreSnapshot(uuid, before, wasDirty);
            return false;
        }
        return true;
    }

    public static boolean recordSuccessfulUse(ServerPlayer player) {
        if (player == null) {
            return false;
        }
        UUID uuid = player.getUUID();
        var store = PlayerLotteryStore.get();
        if (!store.isTakeoverActive() || store.isLoadFailed(uuid) || store.isFlushDeferred()) {
            return false;
        }
        PlayerLotteryData before = store.getOrLoad(player).copy();
        if (store.isLoadFailed(uuid)) {
            return false;
        }
        boolean wasDirty = store.isDirty(uuid);
        long today = LotteryDayClock.monotonicEpochDay(before.lastFactionCardUseEpochDay);
        store.update(uuid, data -> {
            if (data.lastFactionCardUseEpochDay != today) {
                data.lastFactionCardUseEpochDay = today;
                data.factionCardUsesToday = 0;
                data.factionCardBonusUsesToday = 0;
            }
            data.factionCardUsesToday = (int) Math.min(
                    (long) MAX_DAILY_USES + data.factionCardBonusUsesToday,
                    (long) data.factionCardUsesToday + 1);
        });
        if (!store.flush(uuid)) {
            store.restoreSnapshot(uuid, before, wasDirty);
            HabiLotteryMod.LOGGER.error("Failed persisting faction-card daily quota for {}; rolled back", uuid);
            return false;
        }
        player.sendSystemMessage(Component.translatable(
                "message.habitrain_lottery.card.remaining_today", remaining(player)), true);
        return true;
    }

    /**
     * 失败返还职业卡时，恢复一次今日使用配额。
     * <p>职业卡激活时 {@link #recordSuccessfulUse} 使 {@code factionCardUsesToday}+1；
     * 若该卡在分配时未能兑现被退回，则此处-1，让每日 4 次上限配额复原。
     * 仅当今日确有成功使用记录时递减；跨 UTC 日时计数器已重置，无需退还。
     */
    public static void refundSuccessfulUse(ServerPlayer player) {
        if (player == null) {
            return;
        }
        refundSuccessfulUse(player.getUUID());
    }

    /** Offline-safe daily-use refund; does not require a {@link ServerPlayer}. */
    public static void refundSuccessfulUse(UUID uuid) {
        if (uuid == null) {
            return;
        }
        var store = PlayerLotteryStore.get();
        if (store.isLoadFailed(uuid)) {
            return;
        }
        PlayerLotteryData before = store.getOrLoad(uuid);
        long today = LotteryDayClock.monotonicEpochDay(before.lastFactionCardUseEpochDay);
        store.update(uuid, data -> {
            if (data.lastFactionCardUseEpochDay != today) {
                return;
            }
            data.factionCardUsesToday = Math.max(0, data.factionCardUsesToday - 1);
        });
        store.flush(uuid);
    }

    private static void normalizeUseDay(ServerPlayer player) {
        var store = PlayerLotteryStore.get();
        if (store.isLoadFailed(player.getUUID())) {
            return;
        }
        PlayerLotteryData data = store.getOrLoad(player);
        if (store.isLoadFailed(player.getUUID())) {
            return;
        }
        long today = LotteryDayClock.monotonicEpochDay(data.lastFactionCardUseEpochDay);
        if (data.lastFactionCardUseEpochDay == today) {
            return;
        }
        store.update(player.getUUID(), d -> {
            d.lastFactionCardUseEpochDay = today;
            d.factionCardUsesToday = 0;
            d.factionCardBonusUsesToday = 0;
        });
        store.flush(player.getUUID());
    }
}
