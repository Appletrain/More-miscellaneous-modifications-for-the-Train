package com.habitrain.lottery.storage;

import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;

public final class PlayerLotteryData {
    public static final int RECENT_GRANTS_CAP = 64;
    public static final int REWARD_RECEIPTS_CAP = 512;
    public static final int CRATE_RECEIPTS_CAP = 32;
    public static final int CRATE_OPEN_HISTORY_CAP = 1024;
    public static final int PAID_SHOP_ORDERS_CAP = 128;

    public int version = 2;
    public long updatedAt;
    /** New currency. Legacy coin and draw balances are discarded, never converted. */
    public int greenApples;
    /** Bounded FIFO reward transaction receipts; independent of the public grant-key window. */
    public Set<String> rewardReceipts = new BoundedStringSet(REWARD_RECEIPTS_CAP);
    /** Unfinished cross-file rewards must survive eviction of the completed-receipt window. */
    public Set<String> pendingRewardReceipts = new LinkedHashSet<>();
    /** Virtual system rewards, separate from the physical player inventory. */
    public Map<String, Integer> systemItems = new HashMap<>();
    public Map<String, Map<String, Boolean>> unlocked = new HashMap<>();
    /** Canonical type/id -> number of copies awarded. Access-only grants stay idempotent. */
    public Map<String, Integer> ownedSkinCounts = new HashMap<>();
    /** Durable crate receipts prevent a repeated network request from granting a second reward. */
    public Map<String, String> crateReceipts = new java.util.LinkedHashMap<>();
    public java.util.Set<String> crateOpenHistory = new BoundedStringSet(CRATE_OPEN_HISTORY_CAP);
    /** Open IDs whose crate and key have already been pre-debited before crate settlement finishes. */
    public Set<String> pendingCrateDebits = new LinkedHashSet<>();
    /** Cancelled animation IDs cannot be replayed to charge or draw again. */
    public Set<String> cancelledCrateOpens = new BoundedStringSet(CRATE_OPEN_HISTORY_CAP);
    /** Card reservations and their quota debit commit together, before the backpack debit. */
    public Map<String, CardUse> pendingCardUses = new HashMap<>();

    public static final class CardUse {
        public String kind;
        public String roleId;
        public long day;

        public CardUse() { }
        public CardUse(String kind, String roleId, long day) {
            this.kind = kind;
            this.roleId = roleId;
            this.day = day;
        }
    }
    /** Shop purchase keys whose green-apple debit and limit counter have committed on disk. */
    public Set<String> paidShopPurchases = new BoundedStringSet(PAID_SHOP_ORDERS_CAP);
    public long inventoryRevision;
    public Map<String, String> equipped = new HashMap<>();
    /** Canonical type/id entries for which this shooter uses the original weapon sounds. */
    public Set<String> disabledSkinSounds = new HashSet<>();
    /** Most recent distinct grant keys in insertion order, cap {@link #RECENT_GRANTS_CAP}. */
    public Set<String> recentGrants = new RecentGrants();

    /** UTC epoch day of last login settlement; -1 = never. */
    public long lastLoginEpochDay = -1L;
    public int consecutiveLoginDays;
    /** "yyyy-MM" for loginDaysThisMonth, UTC. */
    public String loginDaysMonthKey = "";
    public Set<Integer> loginDaysThisMonth = new HashSet<>();
    /** UTC day and successful faction-card uses; base limit is DailyFactionCardService.MAX_DAILY_USES. */
    public long lastFactionCardUseEpochDay = -1L;
    public int factionCardUsesToday;
    /** Extra faction-card uses redeemed from limit break cards on the current UTC day. */
    public int factionCardBonusUsesToday;
    /** Intent for a backpack debit. The matching receipt and card count share one atomic write. */
    public String pendingLimitBreak;
    public long lastSelfSelectUseEpochDay = -1L;
    public int selfSelectUsesToday;
    /**
     * 已退役：旧「每日自动 4 张阵营卡」的发放日标记（1.1.29 起不再写入）。
     * 字段保留仅为兼容旧存档 JSON，避免读取旧文件时丢字段。
     */
    public long lastFactionCardGrantEpochDay = -1L;
    /** Daily-task progress is reset lazily on the next UTC day. */
    public long dailyTaskEpochDay = -1L;
    public Map<String, Integer> dailyTaskProgress = new HashMap<>();
    public Set<String> dailyTaskClaims = new HashSet<>();
    /** Persisted before an external reward callback; retryable after a crash. */
    public Set<String> dailyTaskPending = new HashSet<>();
    /** Daily-shop item id -> purchases in the item's current limit window. */
    public Map<String, ShopCounter> shopPurchases = new HashMap<>();

    /**
     * Purchases of one shop item inside one limit window. {@code days} and {@code period} identify
     * the window, so changing an item's window length in the editor starts a fresh count.
     */
    public static final class ShopCounter {
        public int days;
        public long period;
        public int count;

        public ShopCounter() { }

        public ShopCounter(int days, long period, int count) {
            this.days = days;
            this.period = period;
            this.count = count;
        }
    }

    public PlayerLotteryData copy() {
        PlayerLotteryData c = new PlayerLotteryData();
        c.version = version;
        c.updatedAt = updatedAt;
        c.greenApples = greenApples;
        c.rewardReceipts = new BoundedStringSet(REWARD_RECEIPTS_CAP, rewardReceipts);
        if (pendingRewardReceipts != null) c.pendingRewardReceipts.addAll(pendingRewardReceipts);
        if (systemItems != null) c.systemItems.putAll(systemItems);
        unlocked.forEach((k, v) -> c.unlocked.put(k, new HashMap<>(v)));
        if (ownedSkinCounts != null) c.ownedSkinCounts.putAll(ownedSkinCounts);
        if (crateReceipts != null) c.crateReceipts.putAll(crateReceipts);
        c.crateOpenHistory = new BoundedStringSet(CRATE_OPEN_HISTORY_CAP, crateOpenHistory);
        if (pendingCrateDebits != null) c.pendingCrateDebits.addAll(pendingCrateDebits);
        c.cancelledCrateOpens = new BoundedStringSet(CRATE_OPEN_HISTORY_CAP, cancelledCrateOpens);
        if (pendingCardUses != null) pendingCardUses.forEach((id, use) -> {
            if (use != null) c.pendingCardUses.put(id, new CardUse(use.kind, use.roleId, use.day));
        });
        c.paidShopPurchases = new BoundedStringSet(PAID_SHOP_ORDERS_CAP, paidShopPurchases);
        c.inventoryRevision = inventoryRevision;
        c.equipped.putAll(equipped);
        if (disabledSkinSounds != null) c.disabledSkinSounds.addAll(disabledSkinSounds);
        c.recentGrants = new RecentGrants(recentGrants);
        c.lastLoginEpochDay = lastLoginEpochDay;
        c.consecutiveLoginDays = consecutiveLoginDays;
        c.loginDaysMonthKey = loginDaysMonthKey;
        if (loginDaysThisMonth != null) {
            c.loginDaysThisMonth = new HashSet<>(loginDaysThisMonth);
        }
        c.lastFactionCardUseEpochDay = lastFactionCardUseEpochDay;
        c.factionCardUsesToday = factionCardUsesToday;
        c.factionCardBonusUsesToday = factionCardBonusUsesToday;
        c.pendingLimitBreak = pendingLimitBreak;
        c.lastSelfSelectUseEpochDay = lastSelfSelectUseEpochDay;
        c.selfSelectUsesToday = selfSelectUsesToday;
        c.lastFactionCardGrantEpochDay = lastFactionCardGrantEpochDay;
        c.dailyTaskEpochDay = dailyTaskEpochDay;
        if (dailyTaskProgress != null) c.dailyTaskProgress.putAll(dailyTaskProgress);
        if (dailyTaskClaims != null) c.dailyTaskClaims.addAll(dailyTaskClaims);
        if (dailyTaskPending != null) c.dailyTaskPending.addAll(dailyTaskPending);
        if (shopPurchases != null) shopPurchases.forEach((k, v) -> {
            if (v != null) c.shopPurchases.put(k, new ShopCounter(v.days, v.period, v.count));
        });
        return c;
    }

    /** Wrap {@code src} as a capped insertion-order set; copies if necessary. */
    public static Set<String> asRecentGrants(Set<String> src) {
        if (src instanceof RecentGrants) {
            return src;
        }
        return new RecentGrants(src);
    }

    /** Wrap {@code src} as a FIFO insertion-order set capped at {@code maxSize}. */
    public static Set<String> asBoundedSet(Collection<String> src, int maxSize) {
        if (src instanceof BoundedStringSet bounded && bounded.maxSize() == maxSize) {
            return bounded;
        }
        return new BoundedStringSet(maxSize, src);
    }

    /** Insertion-order FIFO set that evicts the oldest entry once {@code maxSize} is exceeded. */
    public static class BoundedStringSet extends LinkedHashSet<String> {
        private final int maxSize;

        public BoundedStringSet(int maxSize) {
            super(Math.min(Math.max(1, maxSize) + 4, 128));
            this.maxSize = Math.max(1, maxSize);
        }

        public BoundedStringSet(int maxSize, Collection<? extends String> initial) {
            this(maxSize);
            if (initial != null) {
                for (String item : initial) {
                    if (item != null && !item.isBlank()) {
                        add(item);
                    }
                }
            }
        }

        public int maxSize() {
            return maxSize;
        }

        @Override
        public boolean add(String s) {
            if (s == null) {
                return false;
            }
            boolean added = super.add(s);
            while (size() > maxSize) {
                var it = iterator();
                if (!it.hasNext()) {
                    break;
                }
                it.next();
                it.remove();
            }
            return added;
        }
    }

    /** Insertion-order set that drops the oldest key once {@link #RECENT_GRANTS_CAP} is exceeded. */
    public static final class RecentGrants extends LinkedHashSet<String> {
        public RecentGrants() {
            super(RECENT_GRANTS_CAP + 4);
        }

        public RecentGrants(Collection<? extends String> c) {
            super(RECENT_GRANTS_CAP + 4);
            if (c != null) {
                addAll(c);
            }
        }

        @Override
        public boolean add(String s) {
            boolean added = super.add(s);
            while (size() > RECENT_GRANTS_CAP) {
                var it = iterator();
                if (!it.hasNext()) {
                    break;
                }
                it.next();
                it.remove();
            }
            return added;
        }
    }

}
