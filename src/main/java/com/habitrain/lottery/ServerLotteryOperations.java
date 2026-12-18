package com.habitrain.lottery;

import com.habitrain.lottery.api.bridge.LotteryOperations.*;
import com.habitrain.lottery.backpack.DailyFactionCardService;
import com.habitrain.lottery.card.SelfSelectForces;
import com.habitrain.lottery.crate.CrateCatalog;
import com.habitrain.lottery.crate.CrateService;
import com.habitrain.lottery.mail.LocalMailboxStore;
import com.habitrain.lottery.mail.MailDraft;
import com.habitrain.lottery.mail.MailService;
import com.habitrain.lottery.network.LotteryNetwork;
import com.habitrain.lottery.storage.PlayerLotteryStore;
import com.habitrain.lottery.storage.SkinTypeKeys;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;

final class ServerLotteryOperations implements Service {
    static Crate snapshot(CrateCatalog.Entry e) {
        return new Crate(e.id(), e.nameKey(), e.keyId(), e.keyItemId(), e.keyName(), e.color(), e.primary(), e.prism(),
                e.enabled(), e.archived(), e.rewardMode(), e.skinDrawCount(), e.rollCount(), e.minimumSkinCount(),
                e.badge(), e.rewards().stream().map(r -> new RewardPreview(r.kind(), r.id(), r.amount(), r.quality())).toList());
    }

    @Override public List<Crate> crates() {
        return CrateCatalog.entries().stream().map(ServerLotteryOperations::snapshot).toList();
    }

    @Override public Crate crate(String id) {
        var entry = CrateCatalog.find(id);
        return entry == null ? null : snapshot(entry);
    }

    @Override public Map<String, Integer> inventory(UUID player) { return CrateService.inventory(player); }
    @Override public java.util.Optional<Map<String, Integer>> readInventory(UUID player) {
        return CrateService.readInventory(player);
    }
    @Override public String crateItemId(String id) { return CrateService.crateItemId(id); }
    @Override public String keyItemId(String id) { return CrateService.keyItemId(id); }

    @Override public OpenResult open(ServerPlayer player, String crateId, String keyId) {
        var result = CrateService.open(player, crateId, keyId);
        return new OpenResult(result.success(), result.crateId(), result.keyId(), result.type(), result.skin(),
                result.quality(), result.message(), result.weeklyRemaining(), result.monthlyRemaining(),
                result.rewards().stream().map(r -> new Reward(r.kind(), r.id(), r.amount())).toList(),
                result.inventoryRevision());
    }

    @Override public List<Message> inbox(UUID player) {
        return LocalMailboxStore.load(player).stream().filter(Objects::nonNull)
                .map(m -> new Message(m.id, m.sender, m.title, m.content, m.claimed, m.read, m.sentAt, m.expiresAt))
                .toList();
    }
    @Override public boolean sendOnce(UUID recipient, String key, MailDraft draft) {
        return MailService.sendOnce(recipient, key, draft);
    }
    @Override public boolean claim(ServerPlayer player, String id) { return MailService.claim(player, id); }
    @Override public int claimAll(ServerPlayer player) { return MailService.claimAll(player); }
    @Override public void openMailbox(ServerPlayer player) { LotteryNetwork.sendOpenMailbox(player); }
    @Override public boolean roleTaken(ResourceLocation id) { return SelfSelectForces.isRoleTaken(id); }
    @Override public boolean hasSelection(UUID player) { return SelfSelectForces.has(player); }
    @Override public ResourceLocation selection(UUID player) { return SelfSelectForces.get(player); }
    @Override public int remainingUses(ServerPlayer player) { return DailyFactionCardService.remaining(player); }
    @Override public int deductUses(ServerPlayer player, int amount) {
        return DailyFactionCardService.deduct(player, amount);
    }

    private static String key(String type, String skin) {
        return SkinTypeKeys.canonical(type) + "/" + PlayerLotteryStore.normalizeEquippedSkin(skin);
    }

    @Override public int skinCopies(UUID player, String type, String skin) {
        var store = PlayerLotteryStore.get();
        if (player == null || !com.habitrain.lottery.storage.WorldLotteryPaths.ready() || store.isLoadFailed(player)) return -1;
        var data = store.getOrLoad(player);
        if (data == null || store.isLoadFailed(player)) return -1;
        var counts = data.ownedSkinCounts;
        return counts == null ? 0 : Math.max(0, counts.getOrDefault(key(type, skin), 0));
    }
    @Override public boolean adjustCopies(UUID player, String type, String skin, int delta) {
        if (delta == 0) return false;
        var id = key(type, skin);
        return PlayerLotteryStore.get().applyToPlayerWithRollback(player, data -> {
            if (data.ownedSkinCounts == null) data.ownedSkinCounts = new HashMap<>();
            long count = (long) data.ownedSkinCounts.getOrDefault(id, 0) + delta;
            data.ownedSkinCounts.put(id, Math.clamp(count, 0, Integer.MAX_VALUE));
        });
    }
    @Override public boolean setCopies(UUID player, String type, String skin, int count) {
        if (count < 0) return false;
        var id = key(type, skin);
        return PlayerLotteryStore.get().applyToPlayerWithRollback(player, data -> {
            if (data.ownedSkinCounts == null) data.ownedSkinCounts = new HashMap<>();
            if (count == 0) data.ownedSkinCounts.remove(id);
            else data.ownedSkinCounts.put(id, count);
        });
    }
}
