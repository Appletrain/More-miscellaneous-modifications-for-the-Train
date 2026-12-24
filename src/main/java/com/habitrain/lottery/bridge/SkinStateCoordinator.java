package com.habitrain.lottery.bridge;

import com.habitrain.lottery.api.player.HabiSkinPlayerApi;
import com.habitrain.lottery.skin.SkinComponents;
import com.habitrain.lottery.skin.SkinNetwork;
import com.habitrain.lottery.storage.PlayerLotteryStore;
import com.habitrain.lottery.storage.SkinTypeKeys;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.core.NonNullList;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;

import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;

/** World JSON is authoritative. Vanilla inventory networking transports equipped models. */
public final class SkinStateCoordinator {
    private static final AtomicBoolean REGISTERED = new AtomicBoolean();
    private static final boolean LEGACY_SCAN = Boolean.getBoolean("habitrain.perf.skin.legacy");
    private static final boolean MEASURE = Boolean.getBoolean("habitrain.perf.skin");
    /**
     * Per-player fingerprint of the last inventory the mirror inspected after applying
     * equipped skins ({@code I-17}). Only recorded once {@link PlayerLotteryStore}
     * takeover is active and the player's profile is healthy, so early ticks never
     * suppress retries.
     */
    private static final Map<UUID, Long> LAST_INVENTORY = new HashMap<>();
    private SkinStateCoordinator() {}
    public static void registerLifecycle() {
        if (!REGISTERED.compareAndSet(false, true)) return;
        ServerTickEvents.END_SERVER_TICK.register(server -> {
            var store = PlayerLotteryStore.get();
            if (!store.isTakeoverActive()) return;
            long start = MEASURE ? System.nanoTime() : 0;
            int players = 0, slots = 0, applications = 0, recomputations = 0, changes = 0;
            DisguiseIdentityBridge.beginServerBatch();
            try {
                for (ServerPlayer player : server.getPlayerList().getPlayers()) {
                    if (player == null || store.isLoadFailed(player.getUUID())) continue;
                    if (MEASURE) {
                        players++;
                        slots += player.getInventory().getContainerSize();
                    }
                    long before = fingerprint(player);
                    Long previous = LAST_INVENTORY.get(player.getUUID());
                    if (previous != null && previous == before) continue;
                    int changed = InventorySkinApplier.applyAllEquipped(player, null);
                    if (MEASURE) {
                        applications++;
                        changes += changed;
                    }
                    if (!store.isLoadFailed(player.getUUID())) {
                        if (MEASURE && changed > 0) {
                            recomputations++;
                            slots += player.getInventory().getContainerSize();
                        }
                        LAST_INVENTORY.put(player.getUUID(), changed > 0 ? fingerprint(player) : before);
                    }
                }
            } finally {
                DisguiseIdentityBridge.endServerBatch();
            }
            if (MEASURE) {
                com.habitrain.lottery.HabiLotteryMod.LOGGER.info(
                        "[SkinScan] tick={} players={} fingerprintSlots={} applications={} recomputations={} changedStacks={} ns={}",
                        server.getTickCount(), players, slots, applications, recomputations, changes, System.nanoTime() - start);
            }
        });
    }

    /**
     * Order-sensitive hash over item identities and skin components. Two slots swapping
     * their contents must count as a change, hence the positional mix.
     */
    private static long fingerprint(ServerPlayer player) {
        return fingerprint(player.getInventory(), DisguiseIdentityBridge.resolveServer(player));
    }

    static long fingerprint(Inventory inventory, DisguiseIdentityBridge.Resolution identity) {
        long hash = 1125899906842597L;
        hash = hash * 31 + identity.kind().ordinal();
        hash = hash * 31 + (identity.psychoMode() ? 1 : 0);
        hash = hash * 31 + Objects.hashCode(identity.targetUuid());
        int size = inventory.getContainerSize();
        hash = hash * 31 + size;
        // 1.21.1 Inventory.getItem allocates a compartment iterator for each individual slot.
        if (!LEGACY_SCAN && standardLayout(inventory, size)) {
            hash = mixPartition(hash, inventory.items, 0);
            hash = mixPartition(hash, inventory.armor, Inventory.INVENTORY_SIZE);
            return mixPartition(hash, inventory.offhand, Inventory.SLOT_OFFHAND);
        }
        for (int i = 0; i < size; i++) hash = mixSlot(hash, i, inventory.getItem(i));
        return hash;
    }

    private static boolean standardLayout(Inventory inventory, int size) {
        return inventory.getClass() == Inventory.class && size == Inventory.SLOT_OFFHAND + 1
                && inventory.items.getClass() == NonNullList.class && inventory.items.size() == Inventory.INVENTORY_SIZE
                && inventory.armor.getClass() == NonNullList.class && inventory.armor.size() == 4
                && inventory.offhand.getClass() == NonNullList.class && inventory.offhand.size() == 1;
    }

    private static long mixPartition(long hash, NonNullList<ItemStack> partition, int base) {
        for (int i = 0; i < partition.size(); i++) hash = mixSlot(hash, base + i, partition.get(i));
        return hash;
    }

    private static long mixSlot(long hash, int index, ItemStack stack) {
        hash = hash * 31 + index;
        if (stack == null || stack.isEmpty()) return hash;
        hash = hash * 31 + Item.getId(stack.getItem());
        hash = hash * 31 + stack.getCount();
        hash = hash * 31 + Objects.hashCode(stack.get(SkinComponents.SKIN));
        return hash * 31 + Objects.hashCode(stack.get(SkinComponents.CUSTOM_SOUND));
    }

    /** Drops the cached fingerprint, e.g. on disconnect, so the next tick rescans. */
    public static void forget(UUID player) {
        if (player != null) LAST_INVENTORY.remove(player);
    }

    public static void forgetAll() { LAST_INVENTORY.clear(); }
    public static CommitOutcome commitEquipped(ServerPlayer player, String rawType, String rawSkin) {
        if (player == null) return new CommitOutcome(false, "missing_player", "", "", "", 0);
        var store = PlayerLotteryStore.get();
        String type = SkinTypeKeys.canonical(rawType);
        String skin = PlayerLotteryStore.normalizeEquippedSkin(rawSkin);
        String previous = store.getEquipped(player.getUUID(), type);
        if (!store.isTakeoverActive() || store.isLoadFailed(player.getUUID()))
            return new CommitOutcome(false, "not_ready", type, skin, previous, 0);
        if (!HabiSkinPlayerApi.isRegistered(type, skin))
            return new CommitOutcome(false, "unknown_skin", type, skin, previous, 0);
        if (!store.isSkinUnlocked(player.getUUID(), type, skin))
            return new CommitOutcome(false, "locked", type, skin, previous, 0);
        var result = store.commitEquipped(player.getUUID(), type, skin);
        if (!result.committed()) return new CommitOutcome(false, result.failure(), type, skin, previous, 0);
        int changed = InventorySkinApplier.applyEquippedToInventory(player, type, skin);
        LAST_INVENTORY.put(player.getUUID(), fingerprint(player));
        SkinNetwork.sync(player);
        MatchSkinBridge.onPlayerEquippedChanged(player, type, skin);
        return new CommitOutcome(true, "", type, skin, previous, changed);
    }
    public static ReassertOutcome reassertPlayer(ServerPlayer player, String reason) {
        if (player == null) return new ReassertOutcome(false, 0);
        var store = PlayerLotteryStore.get();
        int changed = InventorySkinApplier.applyAllEquipped(player, null);
        if (store.isTakeoverActive() && !store.isLoadFailed(player.getUUID())) {
            LAST_INVENTORY.put(player.getUUID(), fingerprint(player));
        }
        SkinNetwork.sync(player);
        return new ReassertOutcome(true, changed);
    }
    public static int reassertAll(MinecraftServer server, String reason) {
        if (server == null) return 0;
        for (ServerPlayer player : server.getPlayerList().getPlayers()) reassertPlayer(player, reason);
        return server.getPlayerList().getPlayerCount();
    }
    public static void clearPending(MinecraftServer server) { forgetAll(); }
    public record CommitOutcome(boolean committed, String failure, String type, String skin, String previous, int changedStacks) {}
    public record ReassertOutcome(boolean mirrored, int changedStacks) {}
}
