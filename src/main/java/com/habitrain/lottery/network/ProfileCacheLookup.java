package com.habitrain.lottery.network;

import net.minecraft.server.players.GameProfileCache;
import com.mojang.authlib.GameProfile;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

import java.util.Locale;
import java.util.Optional;
import java.util.UUID;

/**
 * Pure local-memory lookup for player {@link UUID}s and names without ever invoking
 * {@code GameProfileCache#get(String)} (which performs blocking Mojang Yggdrasil HTTPS
 * requests on cache misses and can stall the server tick thread into a Watchdog crash).
 */
public final class ProfileCacheLookup {
    private ProfileCacheLookup() {}

    /**
     * Resolves a player's {@link UUID} by name using only in-memory server state:
     * online player list, whitelist entries, and {@code GameProfileCache}'s in-memory map.
     * Never performs network or disk I/O.
     */
    public static Optional<UUID> lookupCachedUuid(MinecraftServer server, String rawName) {
        if (server == null || rawName == null || rawName.isBlank()) {
            return Optional.empty();
        }
        String name = rawName.trim();
        try {
            var playerList = server.getPlayerList();
            if (playerList != null) {
                ServerPlayer online = playerList.getPlayerByName(name);
                if (online != null && online.getUUID() != null) {
                    return Optional.of(online.getUUID());
                }
                var whiteList = playerList.getWhiteList();
                if (whiteList != null) {
                    for (var entry : whiteList.getEntries()) {
                        GameProfile profile = entry.getUser();
                        if (profile != null
                                && profile.getId() != null
                                && profile.getName() != null
                                && profile.getName().equalsIgnoreCase(name)) {
                            return Optional.of(profile.getId());
                        }
                    }
                }
            }
        } catch (Throwable ignored) {
        }
        try {
            return lookupCachedUuidFromCache(server.getProfileCache(), name);
        } catch (Throwable ignored) {
            return Optional.empty();
        }
    }

    /**
     * Resolves a player's display name by {@link UUID} using only in-memory server state:
     * online player list, whitelist entries, and {@code GameProfileCache}'s in-memory map.
     * Never performs network or disk I/O.
     */
    public static Optional<String> lookupCachedName(MinecraftServer server, UUID uuid) {
        if (server == null || uuid == null) {
            return Optional.empty();
        }
        try {
            var playerList = server.getPlayerList();
            if (playerList != null) {
                ServerPlayer online = playerList.getPlayer(uuid);
                if (online != null) {
                    String name = online.getGameProfile().getName();
                    if (name != null && !name.isBlank()) {
                        return Optional.of(name);
                    }
                }
                var whiteList = playerList.getWhiteList();
                if (whiteList != null) {
                    for (var entry : whiteList.getEntries()) {
                        GameProfile profile = entry.getUser();
                        if (profile != null
                                && uuid.equals(profile.getId())
                                && profile.getName() != null
                                && !profile.getName().isBlank()) {
                            return Optional.of(profile.getName());
                        }
                    }
                }
            }
        } catch (Throwable ignored) {
        }
        try {
            return lookupCachedNameFromCache(server.getProfileCache(), uuid);
        } catch (Throwable ignored) {
            return Optional.empty();
        }
    }

    public static Optional<UUID> lookupCachedUuidFromCache(GameProfileCache cache, String rawName) {
        if (cache == null || rawName == null || rawName.isBlank()) return Optional.empty();
        String name = rawName.trim();
        var entry = cache.profilesByName.get(name.toLowerCase(Locale.ROOT));
        if (entry == null) return Optional.empty();
        GameProfile profile = entry.getProfile();
        if (profile.getName() != null && !profile.getName().equalsIgnoreCase(name)) return Optional.empty();
        return Optional.ofNullable(profile.getId());
    }

    public static Optional<String> lookupCachedNameFromCache(GameProfileCache cache, UUID id) {
        if (cache == null || id == null) return Optional.empty();
        var entry = cache.profilesByUUID.get(id);
        if (entry == null || !id.equals(entry.getProfile().getId())) return Optional.empty();
        return Optional.ofNullable(entry.getProfile().getName()).filter(name -> !name.isBlank());
    }
}
