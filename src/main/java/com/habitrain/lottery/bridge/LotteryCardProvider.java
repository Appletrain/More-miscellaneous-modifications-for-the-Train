package com.habitrain.lottery.bridge;

import com.habitrain.lottery.HabiLotteryMod;
import com.habitrain.lottery.backpack.LocalBackpackStore;
import com.habitrain.lottery.card.CardUseService;
import com.habitrain.lottery.grant.SelfSelectRoleHook;
import com.habitrain.lottery.storage.WorldLotteryPaths;
import io.wifi.starrailexpress.backpack.BackpackManager;
import io.wifi.starrailexpress.contract.record.RoleCardProviderSpi;
import io.wifi.starrailexpress.progression.ProgressionState.FactionCardType;
import net.minecraft.server.level.ServerPlayer;

import java.util.List;
import java.util.UUID;

public final class LotteryCardProvider implements RoleCardProviderSpi {
    @Override public Result activate(ServerPlayer player, String card) {
        return CardUseService.activateFactionCard(player, FactionCardType.valueOf(card)) ? Result.ACCEPT : Result.DENY;
    }

    @Override public void changed(ServerPlayer player, String card, int delta) { persist(player); }

    // Assignment refunds own both the card and its daily use. Direct grants use BackpackManager.addCard.
    @Override public boolean refund(ServerPlayer player, String card, int count) {
        if (!CardUseService.refundForcedCard(player.getUUID())) {
            HabiLotteryMod.LOGGER.warn("No reservation for card refund (player={}, card={}, count={})",
                    player.getUUID(), card, count);
        }
        return true;
    }

    @Override public void beforeAssignment(List<ServerPlayer> players) { SelfSelectRoleHook.capturePrePityForces(players); }
    @Override public void afterAssignment() { SelfSelectRoleHook.clearPrePityForces(); }

    @Override public Result flush(UUID playerUuid) {
        if (!WorldLotteryPaths.ready() || playerUuid == null) return Result.PASS;
        try {
            var server = HabiLotteryMod.getServer();
            if (server != null) {
                ServerPlayer online = server.getPlayerList().getPlayer(playerUuid);
                if (online != null) {
                    boolean saved = LocalBackpackStore.saveFromEnumMap(playerUuid, BackpackManager.getCards(online));
                    if (!saved) {
                        HabiLotteryMod.LOGGER.error("Failed persisting backpack for {}", playerUuid);
                    }
                    return saved ? Result.ACCEPT : Result.DENY;
                }
            }
            return Result.ACCEPT;
        } catch (Exception e) {
            HabiLotteryMod.LOGGER.error("Failed persisting backpack for {}", playerUuid, e);
            return Result.DENY;
        }
    }

    private static void persist(ServerPlayer player) {
        if (player == null || !WorldLotteryPaths.ready() || LocalBackpackStore.isApplyingCommitted()) {
            return;
        }
        try {
            if (!LocalBackpackStore.saveFromEnumMap(player.getUUID(), BackpackManager.getCards(player))) {
                HabiLotteryMod.LOGGER.error("Failed persisting backpack for {}", player.getUUID());
            }
        } catch (Exception e) {
            HabiLotteryMod.LOGGER.error("Failed persisting backpack for {}", player.getUUID(), e);
        }
    }
}
