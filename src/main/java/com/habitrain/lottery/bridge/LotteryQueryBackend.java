package com.habitrain.lottery.bridge;

import com.habitrain.lottery.HabiLotteryMod;
import com.habitrain.lottery.api.bridge.LotteryPublicQueryAndSkinApi.CrateAndDailyShopBackend;
import com.habitrain.lottery.api.bridge.LotteryPublicQueryAndSkinApi.CratePoolSnapshot;
import com.habitrain.lottery.api.bridge.LotteryPublicQueryAndSkinApi.CrateQuotaSnapshot;
import com.habitrain.lottery.api.bridge.LotteryPublicQueryAndSkinApi.DailyBoardSnapshot;
import com.habitrain.lottery.api.bridge.LotteryPublicQueryAndSkinApi.DailyOfferSnapshot;
import com.habitrain.lottery.api.bridge.LotteryPublicQueryAndSkinApi.DailyTask;
import com.habitrain.lottery.api.player.ApiGuards;
import com.habitrain.lottery.crate.CrateService;
import com.habitrain.lottery.daily.DailyTaskBoardService;
import com.habitrain.lottery.daily.shop.DailyShopService;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Stateless across integrated server sessions. Do not retain player objects in API snapshots. */
public final class LotteryQueryBackend implements CrateAndDailyShopBackend {
    @Override
    public List<CrateQuotaSnapshot> queryCrateQuotas(String crateId) {
        return ApiGuards.isServerThreadAndReady() ? CrateService.quotaSnapshot(crateId) : List.of();
    }

    @Override
    public Optional<CratePoolSnapshot> queryCratePool(String crateId) {
        return ApiGuards.isServerThreadAndReady() ? CrateService.poolSnapshot(crateId) : Optional.empty();
    }

    private static ServerPlayer online(UUID id) {
        var server = HabiLotteryMod.getServer();
        if (server == null || !ApiGuards.isServerThreadAndReady()) return null;
        return server.getPlayerList().getPlayer(id);
    }

    @Override
    public Optional<DailyBoardSnapshot> queryDailyBoard(UUID playerUuid) {
        ServerPlayer player = online(playerUuid);
        if (player == null) return Optional.empty();
        var board = DailyTaskBoardService.snapshot(player);
        var tasks = board.tasks().stream().map(row -> new DailyTask(row.id(), row.title(), row.description(),
                row.reward(), row.progress(), row.target(), row.claimed())).toList();
        return Optional.of(new DailyBoardSnapshot(board.epochDayUtc(), board.greenApples(),
                board.cards(), board.cardTotal(), tasks));
    }

    @Override
    public List<DailyOfferSnapshot> queryDailyOffers(UUID playerUuid) {
        ServerPlayer player = online(playerUuid);
        if (player == null) return List.of();
        // The authoritative board uses text and a reward kind instead of a physical inventory item.
        return DailyShopService.rows(player).stream().map(row -> new DailyOfferSnapshot(
                row.id(), ItemStack.EMPTY, row.price(), "green_apples", row.owned(), row.title(),
                row.description(), row.reward(), row.kind(), row.limited(), row.limitCount(),
                row.limitDays(), row.used(), row.resetDay(), row.matchLocked())).toList();
    }

    @Override
    public boolean dailyShopOpen() {
        return ApiGuards.isServerThreadAndReady() && DailyShopService.open();
    }

    @Override
    public String tryPurchaseDailyOffer(ServerPlayer player, String offerId, int expectedPrice) {
        if (online(player.getUUID()) != player) return "unavailable";
        return DailyShopService.buy(player, offerId, expectedPrice);
    }
}
