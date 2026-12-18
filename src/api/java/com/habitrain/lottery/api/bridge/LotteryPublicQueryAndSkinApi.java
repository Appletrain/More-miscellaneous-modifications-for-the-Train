package com.habitrain.lottery.api.bridge;

import net.fabricmc.api.EnvType;
import net.fabricmc.api.Environment;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;

import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Function;

/** Read-only server snapshots and a client-only extension point for the wardrobe. */
public final class LotteryPublicQueryAndSkinApi {
    private LotteryPublicQueryAndSkinApi() {}

    public record CrateQuotaSnapshot(String crateId, String tierKey, int remainingQuota, int maxQuota,
                                     long nextRefreshEpochSecond, int qualityColor, String period,
                                     long produced, long reserved, long used, int percent, boolean allows) {}

    public record ExtraRewardSnapshot(String type, String cardKind, int amount, double chance,
                                      int weight, int maxPerOpen) {}

    public record CratePoolSnapshot(boolean enabled, boolean archived, String name, String description,
                                    String rewardMode, int skinDrawCount, int rollCount, int minimumSkinCount,
                                    boolean allowSameSkinInOneOpen, boolean duplicateProtection, boolean customPool,
                                    List<ExtraRewardSnapshot> extraRewards) {
        public CratePoolSnapshot {
            extraRewards = List.copyOf(extraRewards);
        }
    }

    public record DailyOfferSnapshot(String offerId, ItemStack displayIcon, int priceAmount, String currencyType,
                                     boolean alreadyPurchased, String title, String description, String reward,
                                     String kind, boolean limited, int limitCount, int limitDays, int used,
                                     long resetDay, boolean matchLocked) {
        public DailyOfferSnapshot {
            displayIcon = displayIcon.copy();
        }

        @Override public ItemStack displayIcon() { return displayIcon.copy(); }
    }

    public record DailyTask(String id, String title, String description, String reward,
                            int progress, int target, boolean claimed) {}

    public record DailyBoardSnapshot(long epochDayUtc, int greenApples, Map<String, Integer> cards,
                                     int cardTotal, List<DailyTask> tasks) {
        public DailyBoardSnapshot {
            cards = Map.copyOf(cards);
            tasks = List.copyOf(tasks);
        }
    }

    public interface CrateAndDailyShopBackend {
        List<CrateQuotaSnapshot> queryCrateQuotas(String crateId);
        Optional<CratePoolSnapshot> queryCratePool(String crateId);
        Optional<DailyBoardSnapshot> queryDailyBoard(UUID playerUuid);
        List<DailyOfferSnapshot> queryDailyOffers(UUID playerUuid);
        boolean dailyShopOpen();
        String tryPurchaseDailyOffer(ServerPlayer player, String offerId, int expectedPrice);

        /** Immediate server action. Clients with a quote must use the price-checking overload. */
        default boolean tryPurchaseDailyOffer(ServerPlayer player, String offerId) {
            for (var row : queryDailyOffers(player.getUUID())) {
                if (row.offerId().equals(offerId)) {
                    return "ok".equals(tryPurchaseDailyOffer(player, offerId, row.priceAmount()));
                }
            }
            return false;
        }
    }

    private static volatile CrateAndDailyShopBackend backend;

    public static synchronized void installBackend(CrateAndDailyShopBackend service) {
        if (backend != null) throw new IllegalStateException("Lottery backend already installed");
        backend = Objects.requireNonNull(service);
    }

    public static boolean available() { return backend != null; }

    public static List<CrateQuotaSnapshot> getCrateQuotas(String crateId) {
        return backend == null || crateId == null ? List.of() : List.copyOf(backend.queryCrateQuotas(crateId));
    }

    public static Optional<CratePoolSnapshot> getCratePool(String crateId) {
        return backend == null || crateId == null ? Optional.empty() : backend.queryCratePool(crateId);
    }

    public static Optional<DailyBoardSnapshot> getDailyBoard(UUID playerUuid) {
        return backend == null || playerUuid == null ? Optional.empty() : backend.queryDailyBoard(playerUuid);
    }

    public static List<DailyOfferSnapshot> getDailyOffers(UUID playerUuid) {
        return backend == null || playerUuid == null ? List.of() : List.copyOf(backend.queryDailyOffers(playerUuid));
    }

    public static boolean isDailyShopOpen() {
        return backend != null && backend.dailyShopOpen();
    }

    public static boolean tryBuyDailyOffer(ServerPlayer player, String offerId) {
        return backend != null && player != null && offerId != null && backend.tryPurchaseDailyOffer(player, offerId);
    }

    /** Returns the original shop status, including price_changed if the quote expired. */
    public static String tryBuyDailyOffer(ServerPlayer player, String offerId, int expectedPrice) {
        if (backend == null || player == null || offerId == null) return "unavailable";
        return backend.tryPurchaseDailyOffer(player, offerId, expectedPrice);
    }

    /** The selection uses habitrain_lottery:&lt;type&gt;/&lt;id&gt;. One slot is shared with the sound button. */
    public record WardrobePreviewContext(ResourceLocation selectedSkinId, int panelRightX, int panelBottomY) {}

    @Environment(EnvType.CLIENT)
    private static final class Widgets {
        static final List<Function<WardrobePreviewContext, Optional<AbstractWidget>>> FACTORIES =
                new CopyOnWriteArrayList<>();
    }

    @Environment(EnvType.CLIENT)
    public static void registerWardrobeActionWidget(Function<WardrobePreviewContext, Optional<AbstractWidget>> factory) {
        Widgets.FACTORIES.add(Objects.requireNonNull(factory));
    }

    @Environment(EnvType.CLIENT)
    public static List<Function<WardrobePreviewContext, Optional<AbstractWidget>>> wardrobeWidgetFactories() {
        return List.copyOf(Widgets.FACTORIES);
    }

    @Environment(EnvType.CLIENT)
    public static com.habitrain.lottery.api.skin.client.CustomSkinRenderPipeline.Item getWeaponRenderer(String entry) {
        return com.habitrain.lottery.api.skin.client.CustomSkinRenderPipeline.getWeaponRenderer(entry);
    }
}
