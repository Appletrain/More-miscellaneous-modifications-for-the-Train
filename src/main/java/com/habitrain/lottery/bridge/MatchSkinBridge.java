package com.habitrain.lottery.bridge;

import com.habitrain.lottery.HabiLotteryMod;
import com.habitrain.lottery.api.skin.MatchSkinCollector;
import com.habitrain.lottery.api.skin.SkinDefinition;
import com.habitrain.lottery.skin.MatchSkinManifestNetwork;
import com.habitrain.lottery.storage.PlayerLotteryStore;
import com.habitrain.lottery.util.FakePlayerGuards;
import io.wifi.starrailexpress.contract.match.GameLifecycleEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.Level;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Server-side bridge that collects all equipped skins for every participant when a match enters
 * {@code STARTING} (the 3-second fade-in window), broadcasts a deduplicated
 * {@link MatchSkinManifestNetwork.MatchSkinManifestS2CPayload} to the room, sends mid-match deltas
 * on live equipment changes, unicasts the active manifest to late joiners, and releases the match
 * scope when the round returns to {@code INACTIVE}.
 */
public final class MatchSkinBridge {
    private static final AtomicBoolean REGISTERED = new AtomicBoolean();
    private static final AtomicInteger MATCH_EPOCH = new AtomicInteger();

    private record ActiveManifest(int epoch, Set<String> entries) {
    }

    private static final Map<ResourceKey<Level>, ActiveManifest> ACTIVE_BY_LEVEL = new ConcurrentHashMap<>();

    private MatchSkinBridge() {
    }

    public static void register() {
        if (!REGISTERED.compareAndSet(false, true)) {
            return;
        }
        GameLifecycleEvents.STATUS_CHANGED.register((level, status) -> {
            if (level == null || status == null) {
                return;
            }
            if ("STARTING".equals(status)) {
                broadcastMatchStart(level);
            } else if ("ACTIVE".equals(status) && !ACTIVE_BY_LEVEL.containsKey(level.dimension())) {
                // Safety fallback if a mode transitioned directly into ACTIVE without STARTING.
                broadcastMatchStart(level);
            } else if ("INACTIVE".equals(status)) {
                broadcastMatchEnd(level);
            }
        });

        ServerPlayConnectionEvents.JOIN.register((handler, sender, server) -> {
            ServerPlayer player = handler.player;
            if (player == null || FakePlayerGuards.isFakePlayer(player)) {
                return;
            }
            server.execute(() -> {
                if (player.hasDisconnected()) {
                    return;
                }
                ActiveManifest manifest = ACTIVE_BY_LEVEL.get(player.serverLevel().dimension());
                if (manifest != null && !manifest.entries.isEmpty()) {
                    sendToPlayer(player, new MatchSkinManifestNetwork.MatchSkinManifestS2CPayload(
                            manifest.epoch, List.copyOf(manifest.entries), true));
                }
            });
        });
    }

    /** Called by {@link SkinStateCoordinator#commitEquipped} when a player equips a skin during an active match. */
    public static void onPlayerEquippedChanged(ServerPlayer player, String type, String skin) {
        if (player == null || type == null || skin == null || skin.isBlank() || "default".equals(skin)) {
            return;
        }
        ServerLevel level = player.serverLevel();
        ActiveManifest active = ACTIVE_BY_LEVEL.get(level.dimension());
        if (active == null) {
            return;
        }
        String entry = normalizeEntry(type + "/" + skin);
        if (entry == null) {
            return;
        }
        synchronized (active) {
            if (active.entries.size() >= MatchSkinManifestNetwork.MAX_ENTRIES || !active.entries.add(entry)) {
                return;
            }
        }
        var delta = new MatchSkinManifestNetwork.MatchSkinManifestS2CPayload(active.epoch, List.of(entry), false);
        for (ServerPlayer peer : level.players()) {
            if (peer != null && !FakePlayerGuards.isFakePlayer(peer)) {
                sendToPlayer(peer, delta);
            }
        }
    }

    public static void reset() {
        ACTIVE_BY_LEVEL.clear();
    }

    private static void broadcastMatchStart(ServerLevel level) {
        List<ServerPlayer> players = new ArrayList<>();
        for (ServerPlayer player : level.players()) {
            if (player != null && !FakePlayerGuards.isFakePlayer(player)) {
                players.add(player);
            }
        }
        Set<String> collected = collectManifestEntries(level, players);
        int epoch = MATCH_EPOCH.incrementAndGet();
        ActiveManifest manifest = new ActiveManifest(epoch, collected);
        ACTIVE_BY_LEVEL.put(level.dimension(), manifest);

        var payload = new MatchSkinManifestNetwork.MatchSkinManifestS2CPayload(
                epoch, List.copyOf(collected), true);
        for (ServerPlayer player : players) {
            sendToPlayer(player, payload);
        }
    }

    private static void broadcastMatchEnd(ServerLevel level) {
        ActiveManifest removed = ACTIVE_BY_LEVEL.remove(level.dimension());
        int epoch = removed != null ? removed.epoch : MATCH_EPOCH.get();
        var clearPayload = new MatchSkinManifestNetwork.MatchSkinManifestS2CPayload(epoch, List.of(), true);
        for (ServerPlayer player : level.players()) {
            if (player != null && !FakePlayerGuards.isFakePlayer(player)) {
                sendToPlayer(player, clearPayload);
            }
        }
    }

    private static Set<String> collectManifestEntries(ServerLevel level, Collection<ServerPlayer> players) {
        Set<String> entries = new LinkedHashSet<>();
        PlayerLotteryStore store = PlayerLotteryStore.get();
        if (store.isTakeoverActive()) {
            for (ServerPlayer player : players) {
                if (store.isLoadFailed(player.getUUID())) {
                    continue;
                }
                for (String type : SkinDefinition.SUPPORTED_TYPES) {
                    String equipped = store.getEquipped(player.getUUID(), type);
                    if (equipped != null && !equipped.isBlank() && !"default".equals(equipped)) {
                        addNormalized(entries, type + "/" + equipped);
                    }
                }
            }
        }
        try {
            MatchSkinCollector.EVENT.invoker().collect(level, players, raw -> addNormalized(entries, raw));
        } catch (Throwable failure) {
            HabiLotteryMod.LOGGER.warn("MatchSkinCollector callback failed", failure);
        }
        return entries;
    }

    private static void addNormalized(Set<String> sink, String raw) {
        if (sink.size() >= MatchSkinManifestNetwork.MAX_ENTRIES) {
            return;
        }
        String normalized = normalizeEntry(raw);
        if (normalized != null) {
            sink.add(normalized);
        }
    }

    private static String normalizeEntry(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String trimmed = raw.trim();
        if (trimmed.length() > MatchSkinManifestNetwork.MAX_ENTRY_LENGTH || trimmed.endsWith("/default")) {
            return null;
        }
        int slash = trimmed.indexOf('/');
        if (slash <= 0 || slash >= trimmed.length() - 1) {
            return null;
        }
        return trimmed;
    }

    private static void sendToPlayer(ServerPlayer player, MatchSkinManifestNetwork.MatchSkinManifestS2CPayload payload) {
        try {
            if (ServerPlayNetworking.canSend(player, MatchSkinManifestNetwork.MatchSkinManifestS2CPayload.TYPE)) {
                ServerPlayNetworking.send(player, payload);
            }
        } catch (Throwable ignored) {
        }
    }
}
