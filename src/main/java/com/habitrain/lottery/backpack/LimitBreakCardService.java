package com.habitrain.lottery.backpack;

import com.habitrain.lottery.storage.PlayerLotteryStore;
import com.habitrain.lottery.time.LotteryDayClock;
import java.util.UUID;
import com.habitrain.lottery.card.SelfSelectRoleConfigService;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;

/** Redeems persistent virtual cards for additional daily faction-card uses. */
public final class LimitBreakCardService {
    private LimitBreakCardService() {}

    static boolean redeem(UUID id) {
        var store = PlayerLotteryStore.get();
        var account = store.getOrLoad(id);
        if (store.isLoadFailed(id)) return false;
        if (account.pendingLimitBreak != null) {
            // Do not start a second debit while recovering a previous request.
            recover(id);
            return false;
        }
        long day = LotteryDayClock.monotonicEpochDay(account.lastFactionCardUseEpochDay);
        if (LocalBackpackStore.limitBreakCards(id) < 1 || (account.lastFactionCardUseEpochDay == day
                && account.factionCardBonusUsesToday >= DailyFactionCardService.MAX_BONUS_USES)) return false;
        String receipt = "limit-break:" + UUID.randomUUID();
        if (!store.applyToPlayerWithRollback(id, data -> data.pendingLimitBreak = receipt)) return false;
        boolean debited = LocalBackpackStore.applyOnce(id, receipt, root -> root.limitBreakCards--);
        return recover(id) && debited;
    }

    /** A crash before the debit leaves no receipt. A crash after it leaves exactly one bonus to grant. */
    static boolean recover(UUID id) {
        var store = PlayerLotteryStore.get();
        var account = store.getOrLoad(id);
        if (store.isLoadFailed(id)) return false;
        String receipt = account.pendingLimitBreak;
        if (receipt == null) return true;
        var cards = LocalBackpackStore.loadResult(id);
        if (!cards.ok() || !receipt.startsWith("limit-break:")) return false;
        boolean paid = cards.rewardReceipts().contains(receipt);
        long day = LotteryDayClock.monotonicEpochDay(account.lastFactionCardUseEpochDay);
        if (paid && day == account.lastFactionCardUseEpochDay
                && account.factionCardBonusUsesToday >= DailyFactionCardService.MAX_BONUS_USES) return false;
        return store.applyToPlayerWithRollback(id, data -> {
            if (paid) {
                if (day != data.lastFactionCardUseEpochDay) {
                    data.lastFactionCardUseEpochDay = day;
                    data.factionCardUsesToday = data.factionCardBonusUsesToday = 0;
                }
                data.factionCardBonusUsesToday++;
            }
            data.pendingLimitBreak = null;
        });
    }

    /** One card in the virtual backpack grants exactly one additional use today. */
    public static boolean useFromBackpack(ServerPlayer player) {
        if (player == null || !SelfSelectRoleConfigService.cardUseEnabled()) return false;
        if (!redeem(player.getUUID())) return false;
        player.sendSystemMessage(Component.translatable(
                "message.habitrain_lottery.limit_break.used",
                DailyFactionCardService.remaining(player)), true);
        return true;
    }
}
