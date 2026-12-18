package com.habitrain.lottery.api.player;

import static com.habitrain.lottery.api.player.HabiCardApi.*;

import com.habitrain.lottery.HabiLotteryMod;
import com.habitrain.lottery.backpack.DailyFactionCardService;
import com.habitrain.lottery.backpack.DailySelfSelectService;
import com.habitrain.lottery.backpack.PlayerCardAdminModels.CardMutationResult;
import com.habitrain.lottery.backpack.PlayerCardAdminModels.CardOperation;
import com.habitrain.lottery.backpack.PlayerCardAdminModels.CardSnapshot;
import com.habitrain.lottery.backpack.PlayerCardAdminModels.CardStoreStatus;
import com.habitrain.lottery.backpack.PlayerCardAdminService;
import com.habitrain.lottery.backpack.PlayerCardMutationPolicy;
import com.habitrain.lottery.grant.LoginRewardService;
import com.habitrain.lottery.storage.PlayerLotteryData;
import com.habitrain.lottery.storage.PlayerLotteryStore;
import com.habitrain.lottery.storage.WorldLotteryPaths;
import io.wifi.starrailexpress.progression.ProgressionState.FactionCardType;
import net.minecraft.server.level.ServerPlayer;

import java.util.Collections;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/**
 * Public API for the six per-player card balances and their daily use quotas.
 *
 * <p>Faction cards ({@link HabiCardKind#isFactionCard()}) are read for online
 * players from SRE's live {@code BackpackManager} and otherwise from this mod's
 * world JSON. The two virtual cards (自选卡 / 突破上限卡) always live in the
 * world backpack JSON.</p>
 *
 * <ul>
 *   <li>Balances: {@link #all(UUID)}, {@link #get(UUID, HabiCardKind)},
 *       {@link #add(UUID, HabiCardKind, int)}, {@link #set(UUID, HabiCardKind, int)}</li>
 *   <li>Daily quota: {@link #dailyFactionCardRemaining(UUID)},
 *       {@link #dailySelfSelectRemaining(UUID)}, resets</li>
 * </ul>
 *
 * <p>Server thread only; mutations require {@link HabiLotteryApi#isReady()}.</p>
 */
public final class HabiCardApiService implements HabiCardApi.Backend {
    /** Largest absolute balance accepted by {@link #set}. */
    /** Largest accumulated balance; distinct from the single-SET limit. */
    /** Largest additive delta accepted by {@link #add} (absolute value). */
    /** Daily faction-card uses before bonus cards. */
    /** Daily self-select uses. */

    public HabiCardApiService() {
    }

    /** Ordered immutable map of all six balances (missing values are {@code 0}). */
    @Override
    public Map<String, Integer> all(UUID uuid) {
        Map<String, Integer> out = HabiLotteryApi.emptyCardMap();
        if (uuid == null || !ApiGuards.isOnServerThread() || !WorldLotteryPaths.ready()) {
            return Collections.unmodifiableMap(out);
        }
        ServerPlayer online = HabiLotteryApi.online(uuid);
        CardSnapshot snapshot = online != null
                ? PlayerCardAdminService.snapshotOnline(online)
                : PlayerCardAdminService.snapshotOffline(uuid);
        if (snapshot.status() == CardStoreStatus.CORRUPT) {
            return Collections.unmodifiableMap(out);
        }
        Map<String, Integer> live = snapshot.cards();
        if (live == null) {
            return Collections.unmodifiableMap(out);
        }
        for (HabiCardKind kind : HabiCardKind.ordered()) {
            Integer value = live.get(kind.id());
            if (value == null) {
                value = live.get(kind.id().toLowerCase(Locale.ROOT));
            }
            out.put(kind.id(), value == null ? 0 : Math.max(0, value));
        }
        return Collections.unmodifiableMap(out);
    }

    /** One balance; {@code 0} when unknown or unreadable. */
    @Override
    public int get(UUID uuid, HabiCardKind kind) {
        if (kind == null) {
            return 0;
        }
        return all(uuid).getOrDefault(kind.id(), 0);
    }

    /**
     * Adds a nonzero delta in {@code [-1000, 1000]} to the actual balance, flooring at zero.
     * Overflow returns {@link HabiFailure#INVALID_VALUE} without changing the balance.
     */
    @Override
    public HabiAssetResult add(UUID uuid, HabiCardKind kind, int delta) {
        return mutate(uuid, kind, HabiAssetOperation.ADD, delta);
    }

    /** Sets {@code kind} to {@code amount} cards. Amount must be in {@code [0, 100000]}. */
    @Override
    public HabiAssetResult set(UUID uuid, HabiCardKind kind, int amount) {
        return mutate(uuid, kind, HabiAssetOperation.SET, amount);
    }

    @Override
    public HabiAssetResult add(ServerPlayer player, HabiCardKind kind, int delta) {
        return add(player == null ? null : player.getUUID(), kind, delta);
    }

    @Override
    public HabiAssetResult set(ServerPlayer player, HabiCardKind kind, int amount) {
        return set(player == null ? null : player.getUUID(), kind, amount);
    }

    // ------------------------------------------------------------------
    // Daily quota
    // ------------------------------------------------------------------

    /**
     * Remaining faction-card uses for the current UTC day
     * ({@link #DAILY_FACTION_CARD_LIMIT} plus bonuses, minus today's uses).
     */
    @Override
    public int dailyFactionCardRemaining(UUID uuid) {
        if (uuid == null || !ApiGuards.isOnServerThread() || !WorldLotteryPaths.ready()) {
            return 0;
        }
        PlayerLotteryStore store = PlayerLotteryStore.get();
        if (store.isLoadFailed(uuid)) {
            return 0;
        }
        PlayerLotteryData data = store.getOrLoad(uuid);
        if (store.isLoadFailed(uuid)) {
            return 0;
        }
        long today = com.habitrain.lottery.time.LotteryDayClock.monotonicEpochDay(data.lastFactionCardUseEpochDay);
        boolean sameDay = data.lastFactionCardUseEpochDay == today;
        int used = sameDay ? Math.max(0, data.factionCardUsesToday) : 0;
        int bonus = sameDay ? Math.max(0, data.factionCardBonusUsesToday) : 0;
        return HabiAssetPolicy.dailyRemaining(used, bonus, DAILY_FACTION_CARD_LIMIT);
    }

    /** Remaining self-select uses for the current UTC day. */
    @Override
    public int dailySelfSelectRemaining(UUID uuid) {
        if (uuid == null || !ApiGuards.isOnServerThread() || !WorldLotteryPaths.ready()) {
            return 0;
        }
        return DailySelfSelectService.remaining(uuid);
    }

    /**
     * Persists one extra faction-card use for today (the effect of redeeming one
     * 突破上限卡). Requires the player to be online.
     */
    @Override
    public HabiAssetResult grantDailyFactionCardBonusUse(ServerPlayer player) {
        if (player == null) {
            return HabiAssetResult.fail(HabiFailure.PLAYER_OFFLINE);
        }
        HabiFailure guard = ApiGuards.checkServerThreadAndReady();
        if (guard != null) {
            return HabiAssetResult.fail(guard);
        }
        boolean ok = DailyFactionCardService.grantBonusUse(player);
        return ok ? HabiAssetResult.success(dailyFactionCardRemaining(player.getUUID()))
                : HabiAssetResult.fail(HabiFailure.WRITE_FAILED, dailyFactionCardRemaining(player.getUUID()));
    }

    /** Reverts a previously granted bonus use for today. Requires the player to be online. */
    @Override
    public HabiAssetResult revokeDailyFactionCardBonusUse(ServerPlayer player) {
        if (player == null) {
            return HabiAssetResult.fail(HabiFailure.PLAYER_OFFLINE);
        }
        HabiFailure guard = ApiGuards.checkServerThreadAndReady();
        if (guard != null) {
            return HabiAssetResult.fail(guard);
        }
        boolean ok = DailyFactionCardService.revokeBonusUse(player);
        return ok ? HabiAssetResult.success(dailyFactionCardRemaining(player.getUUID()))
                : HabiAssetResult.fail(HabiFailure.WRITE_FAILED, dailyFactionCardRemaining(player.getUUID()));
    }

    /** Resets today's faction-card use counters (uses and bonuses) to zero. */
    @Override
    public HabiAssetResult resetDailyFactionCardUsage(UUID uuid) {
        return resetDailyCounter(uuid, true);
    }

    /** Resets today's self-select use counter to zero. */
    @Override
    public HabiAssetResult resetDailySelfSelectUsage(UUID uuid) {
        return resetDailyCounter(uuid, false);
    }

    // ------------------------------------------------------------------
    // Internals
    // ------------------------------------------------------------------

    private HabiAssetResult mutate(UUID uuid, HabiCardKind kind,
                                          HabiAssetOperation operation, int value) {
        if (uuid == null) {
            return HabiAssetResult.fail(HabiFailure.NOT_FOUND);
        }
        if (kind == null) {
            return HabiAssetResult.fail(HabiFailure.UNKNOWN_CARD_TYPE);
        }
        if (operation == null) {
            return HabiAssetResult.fail(HabiFailure.INVALID_OPERATION);
        }
        if (!HabiAssetPolicy.isValidCardOperation(operation, value)) {
            return HabiAssetResult.fail(HabiFailure.INVALID_VALUE);
        }
        HabiFailure guard = ApiGuards.checkServerThreadAndReady();
        if (guard != null) {
            return HabiAssetResult.fail(guard);
        }
        CardOperation cardOperation = operation == HabiAssetOperation.ADD ? CardOperation.ADD : CardOperation.SET;
        if (operation == HabiAssetOperation.ADD && value > 0) {
            int current = get(uuid, kind);
            if ((long) current + value > MAX_BALANCE)
                return HabiAssetResult.fail(HabiFailure.INVALID_VALUE, current);
        }
        CardMutationResult result;
        if (kind.isFactionCard()) {
            FactionCardType type = PlayerCardMutationPolicy.parseType(kind.id());
            if (type == null || type == FactionCardType.NONE) {
                return HabiAssetResult.fail(HabiFailure.UNKNOWN_CARD_TYPE);
            }
            result = PlayerCardAdminService.mutate(HabiLotteryMod.getServer(), uuid, type, cardOperation, value);
        } else if (kind == HabiCardKind.SELF_SELECT) {
            result = PlayerCardAdminService.mutateSelfSelect(uuid, cardOperation, value);
        } else {
            result = PlayerCardAdminService.mutateLimitBreak(uuid, cardOperation, value);
        }
        if (result.ok()) {
            return HabiAssetResult.success(result.newCount());
        }
        HabiFailure failure = result.status() == CardStoreStatus.CORRUPT
                ? HabiFailure.CORRUPT_STORAGE
                : HabiFailure.WRITE_FAILED;
        return HabiAssetResult.fail(failure, get(uuid, kind));
    }

    private HabiAssetResult resetDailyCounter(UUID uuid, boolean factionCard) {
        if (uuid == null) {
            return HabiAssetResult.fail(HabiFailure.NOT_FOUND);
        }
        HabiFailure guard = ApiGuards.checkServerThreadAndReady();
        if (guard != null) {
            return HabiAssetResult.fail(guard);
        }
        PlayerLotteryStore store = PlayerLotteryStore.get();
        if (store.isLoadFailed(uuid)) {
            return HabiAssetResult.fail(HabiFailure.CORRUPT_STORAGE);
        }
        PlayerLotteryData before = store.getOrLoad(uuid).copy();
        if (store.isLoadFailed(uuid)) {
            return HabiAssetResult.fail(HabiFailure.CORRUPT_STORAGE);
        }
        boolean wasDirty = store.isDirty(uuid);
        long today = LoginRewardService.todayEpochDayUtc();
        store.update(uuid, data -> {
            if (factionCard) {
                data.lastFactionCardUseEpochDay = today;
                data.factionCardUsesToday = 0;
                data.factionCardBonusUsesToday = 0;
            } else {
                data.lastSelfSelectUseEpochDay = today;
                data.selfSelectUsesToday = 0;
            }
        });
        if (!store.flush(uuid)) {
            store.restoreSnapshot(uuid, before, wasDirty);
            return HabiAssetResult.fail(HabiFailure.WRITE_FAILED);
        }
        return HabiAssetResult.success();
    }
}
