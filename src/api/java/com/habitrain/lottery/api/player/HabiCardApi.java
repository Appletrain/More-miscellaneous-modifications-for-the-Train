package com.habitrain.lottery.api.player;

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
public final class HabiCardApi {
    public static final int MAX_COUNT = HabiAssetPolicy.MAX_CARD_COUNT;
    public static final int MAX_BALANCE = HabiAssetPolicy.MAX_CARD_BALANCE;
    public static final int MAX_DELTA = HabiAssetPolicy.MAX_CARD_DELTA;
    public static final int DAILY_FACTION_CARD_LIMIT = 4;
    public static final int DAILY_SELF_SELECT_LIMIT = DAILY_FACTION_CARD_LIMIT;

    private HabiCardApi() {}

    private static final class Holder {
        static final Backend INSTANCE = java.util.ServiceLoader.load(Backend.class, Backend.class.getClassLoader())
                .findFirst().orElseThrow(() -> new IllegalStateException("Missing HabiCardApi backend"));
    }

    public static Map<String, Integer> all(UUID uuid) {
        return Holder.INSTANCE.all(uuid);
    }

    public static int get(UUID uuid, HabiCardKind kind) {
        return Holder.INSTANCE.get(uuid, kind);
    }

    public static HabiAssetResult add(UUID uuid, HabiCardKind kind, int delta) {
        return Holder.INSTANCE.add(uuid, kind, delta);
    }

    public static HabiAssetResult set(UUID uuid, HabiCardKind kind, int amount) {
        return Holder.INSTANCE.set(uuid, kind, amount);
    }

    public static HabiAssetResult add(ServerPlayer player, HabiCardKind kind, int delta) {
        return Holder.INSTANCE.add(player, kind, delta);
    }

    public static HabiAssetResult set(ServerPlayer player, HabiCardKind kind, int amount) {
        return Holder.INSTANCE.set(player, kind, amount);
    }

    public static int dailyFactionCardRemaining(UUID uuid) {
        return Holder.INSTANCE.dailyFactionCardRemaining(uuid);
    }

    public static int dailySelfSelectRemaining(UUID uuid) {
        return Holder.INSTANCE.dailySelfSelectRemaining(uuid);
    }

    public static HabiAssetResult grantDailyFactionCardBonusUse(ServerPlayer player) {
        return Holder.INSTANCE.grantDailyFactionCardBonusUse(player);
    }

    public static HabiAssetResult revokeDailyFactionCardBonusUse(ServerPlayer player) {
        return Holder.INSTANCE.revokeDailyFactionCardBonusUse(player);
    }

    public static HabiAssetResult resetDailyFactionCardUsage(UUID uuid) {
        return Holder.INSTANCE.resetDailyFactionCardUsage(uuid);
    }

    public static HabiAssetResult resetDailySelfSelectUsage(UUID uuid) {
        return Holder.INSTANCE.resetDailySelfSelectUsage(uuid);
    }

    public interface Backend {
        Map<String, Integer> all(UUID uuid);
        int get(UUID uuid, HabiCardKind kind);
        HabiAssetResult add(UUID uuid, HabiCardKind kind, int delta);
        HabiAssetResult set(UUID uuid, HabiCardKind kind, int amount);
        HabiAssetResult add(ServerPlayer player, HabiCardKind kind, int delta);
        HabiAssetResult set(ServerPlayer player, HabiCardKind kind, int amount);
        int dailyFactionCardRemaining(UUID uuid);
        int dailySelfSelectRemaining(UUID uuid);
        HabiAssetResult grantDailyFactionCardBonusUse(ServerPlayer player);
        HabiAssetResult revokeDailyFactionCardBonusUse(ServerPlayer player);
        HabiAssetResult resetDailyFactionCardUsage(UUID uuid);
        HabiAssetResult resetDailySelfSelectUsage(UUID uuid);
    }
}
