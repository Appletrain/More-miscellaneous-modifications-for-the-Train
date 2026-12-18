package com.habitrain.lottery.api.player;

import com.habitrain.lottery.api.skin.HabiSkinApi;
import com.habitrain.lottery.api.skin.SkinDefinition;
import net.minecraft.server.level.ServerPlayer;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;
import java.util.UUID;

/**
 * Public API for one player's skin ownership and equipped skin.
 *
 * <p>Unlike {@link com.habitrain.lottery.api.skin.HabiSkinApi}, which registers
 * new skin definitions, this facade edits a player's saved skin state. Unlock
 * and lock changes are persisted through the same transactional commit the
 * in-game {@code /hlt skins} command uses, so the world JSON stays
 * authoritative and online skin state mirrors are refreshed automatically.</p>
 *
 * <p>Server thread only. Before world readiness, reads return temporary empty/default
 * skin state without caching it; default skins and enabled sounds remain defaults.</p>
 */
public final class HabiSkinPlayerApi {
    public static final String DEFAULT_SKIN = "default";

    private HabiSkinPlayerApi() {}

    private static final class Holder {
        static final Backend INSTANCE = java.util.ServiceLoader.load(Backend.class, Backend.class.getClassLoader())
                .findFirst().orElseThrow(() -> new IllegalStateException("Missing HabiSkinPlayerApi backend"));
    }

    public static boolean isRegistered(String type, String skin) {
        return Holder.INSTANCE.isRegistered(type, skin);
    }

    public static boolean isUnlocked(UUID uuid, String type, String skin) {
        return Holder.INSTANCE.isUnlocked(uuid, type, skin);
    }

    public static List<String> unlocked(UUID uuid, String type) {
        return Holder.INSTANCE.unlocked(uuid, type);
    }

    public static Map<String, List<String>> unlockedAll(UUID uuid) {
        return Holder.INSTANCE.unlockedAll(uuid);
    }

    public static String equipped(UUID uuid, String type) {
        return Holder.INSTANCE.equipped(uuid, type);
    }

    public static Map<String, String> equippedAll(UUID uuid) {
        return Holder.INSTANCE.equippedAll(uuid);
    }

    public static HabiAssetResult unlock(UUID uuid, String type, String skin) {
        return Holder.INSTANCE.unlock(uuid, type, skin);
    }

    public static HabiAssetResult lock(UUID uuid, String type, String skin) {
        return Holder.INSTANCE.lock(uuid, type, skin);
    }

    public static HabiAssetResult unlock(ServerPlayer player, String type, String skin) {
        return Holder.INSTANCE.unlock(player, type, skin);
    }

    public static HabiAssetResult lock(ServerPlayer player, String type, String skin) {
        return Holder.INSTANCE.lock(player, type, skin);
    }

    public static HabiAssetResult equip(UUID uuid, String type, String skin) {
        return Holder.INSTANCE.equip(uuid, type, skin);
    }

    public static HabiAssetResult equip(ServerPlayer player, String type, String skin) {
        return Holder.INSTANCE.equip(player, type, skin);
    }

    public static HabiAssetResult clearEquipped(UUID uuid, String type) {
        return Holder.INSTANCE.clearEquipped(uuid, type);
    }

    public static boolean isCustomSoundEnabled(UUID uuid, String type, String skin) {
        return Holder.INSTANCE.isCustomSoundEnabled(uuid, type, skin);
    }

    public static HabiAssetResult setCustomSoundEnabled(UUID uuid, String type, String skin, boolean enabled) {
        return Holder.INSTANCE.setCustomSoundEnabled(uuid, type, skin, enabled);
    }

    public static HabiAssetResult setCustomSoundEnabled(ServerPlayer player, String type, String skin, boolean enabled) {
        return Holder.INSTANCE.setCustomSoundEnabled(player, type, skin, enabled);
    }

    static String canonicalType(String raw) {
        return Holder.INSTANCE.canonicalType(raw);
    }

    public interface Backend {
        boolean isRegistered(String type, String skin);
        boolean isUnlocked(UUID uuid, String type, String skin);
        List<String> unlocked(UUID uuid, String type);
        Map<String, List<String>> unlockedAll(UUID uuid);
        String equipped(UUID uuid, String type);
        Map<String, String> equippedAll(UUID uuid);
        HabiAssetResult unlock(UUID uuid, String type, String skin);
        HabiAssetResult lock(UUID uuid, String type, String skin);
        HabiAssetResult unlock(ServerPlayer player, String type, String skin);
        HabiAssetResult lock(ServerPlayer player, String type, String skin);
        HabiAssetResult equip(UUID uuid, String type, String skin);
        HabiAssetResult equip(ServerPlayer player, String type, String skin);
        HabiAssetResult clearEquipped(UUID uuid, String type);
        boolean isCustomSoundEnabled(UUID uuid, String type, String skin);
        HabiAssetResult setCustomSoundEnabled(UUID uuid, String type, String skin, boolean enabled);
        HabiAssetResult setCustomSoundEnabled(ServerPlayer player, String type, String skin, boolean enabled);
        String canonicalType(String raw);
    }
}
