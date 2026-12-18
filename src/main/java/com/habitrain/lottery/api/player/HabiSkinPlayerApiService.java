package com.habitrain.lottery.api.player;

import static com.habitrain.lottery.api.player.HabiSkinPlayerApi.*;

import com.habitrain.lottery.api.skin.HabiSkinApi;
import com.habitrain.lottery.api.skin.SkinDefinition;
import com.habitrain.lottery.bridge.SkinStateCoordinator;
import com.habitrain.lottery.storage.PlayerLotteryData;
import com.habitrain.lottery.storage.PlayerLotteryStore;
import com.habitrain.lottery.storage.SkinTypeKeys;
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
public final class HabiSkinPlayerApiService implements HabiSkinPlayerApi.Backend {
    /** Skin used when nothing is equipped. */

    public HabiSkinPlayerApiService() {
    }

    /** True when {@code type/id} exists in the local registry (or is {@code default}). */
    @Override
    public boolean isRegistered(String type, String skin) {
        String canonical = canonicalType(type);
        if (canonical == null) {
            return false;
        }
        String id = PlayerLotteryStore.normalizeEquippedSkin(skin);
        if (DEFAULT_SKIN.equals(id)) {
            return true;
        }
        try {
            Map<String, ?> skins = HabiSkinApi.getSkins(canonical);
            return skins != null && skins.containsKey(id);
        } catch (Throwable ignored) {
            return false;
        }
    }

    /** True when the player owns {@code type/skin}; {@code default} is always owned. */
    @Override
    public boolean isUnlocked(UUID uuid, String type, String skin) {
        if (uuid == null || !ApiGuards.isOnServerThread()) {
            return false;
        }
        String canonical = canonicalType(type);
        if (canonical == null) {
            return false;
        }
        String id = PlayerLotteryStore.normalizeEquippedSkin(skin);
        if (DEFAULT_SKIN.equals(id)) {
            return true;
        }
        return PlayerLotteryStore.get().isSkinUnlocked(uuid, canonical, id);
    }

    /** Sorted immutable owned skin ids for one type (never includes {@code default}). */
    @Override
    public List<String> unlocked(UUID uuid, String type) {
        String canonical = canonicalType(type);
        if (uuid == null || canonical == null || !ApiGuards.isOnServerThread()) {
            return List.of();
        }
        PlayerLotteryData data = PlayerLotteryStore.get().getOrLoad(uuid);
        return collect(data, canonical);
    }

    /** All owned skins grouped by canonical type (immutable outer map and inner lists). */
    @Override
    public Map<String, List<String>> unlockedAll(UUID uuid) {
        if (uuid == null || !ApiGuards.isOnServerThread()) {
            return Map.of();
        }
        PlayerLotteryData data = PlayerLotteryStore.get().getOrLoad(uuid);
        if (data == null || data.unlocked == null) {
            return Map.of();
        }
        Map<String, List<String>> out = new LinkedHashMap<>();
        for (String type : data.unlocked.keySet()) {
            if (type == null) {
                continue;
            }
            String canonical = SkinTypeKeys.canonical(type);
            if (DEFAULT_SKIN.equals(canonical) || out.containsKey(canonical)) {
                continue;
            }
            List<String> skins = collect(data, canonical);
            if (!skins.isEmpty()) {
                out.put(canonical, skins);
            }
        }
        return out.isEmpty() ? Map.of() : Collections.unmodifiableMap(out);
    }

    /** Equipped skin id for one type, or {@value #DEFAULT_SKIN}. */
    @Override
    public String equipped(UUID uuid, String type) {
        String canonical = canonicalType(type);
        if (uuid == null || canonical == null || !ApiGuards.isOnServerThread()) {
            return DEFAULT_SKIN;
        }
        String equipped = PlayerLotteryStore.get().getEquipped(uuid, canonical);
        return equipped == null || equipped.isBlank() ? DEFAULT_SKIN : equipped;
    }

    /** All non-default equipped skins by canonical type (immutable view). */
    @Override
    public Map<String, String> equippedAll(UUID uuid) {
        if (uuid == null || !ApiGuards.isOnServerThread()) {
            return Map.of();
        }
        PlayerLotteryData data = PlayerLotteryStore.get().getOrLoad(uuid);
        if (data == null || data.equipped == null) {
            return Map.of();
        }
        Map<String, String> out = new LinkedHashMap<>();
        for (Map.Entry<String, String> entry : data.equipped.entrySet()) {
            if (entry.getKey() == null || entry.getValue() == null || entry.getValue().isBlank()) {
                continue;
            }
            String canonical = SkinTypeKeys.canonical(entry.getKey());
            if (!DEFAULT_SKIN.equals(canonical)) {
                out.put(canonical, entry.getValue());
            }
        }
        return out.isEmpty() ? Map.of() : Collections.unmodifiableMap(out);
    }

    /** Grants one player ownership of {@code type/skin}. */
    @Override
    public HabiAssetResult unlock(UUID uuid, String type, String skin) {
        return changeAccess(uuid, type, skin, true);
    }

    /** Revokes ownership of {@code type/skin} (also clears it from equipped slots). */
    @Override
    public HabiAssetResult lock(UUID uuid, String type, String skin) {
        return changeAccess(uuid, type, skin, false);
    }

    @Override
    public HabiAssetResult unlock(ServerPlayer player, String type, String skin) {
        return unlock(player == null ? null : player.getUUID(), type, skin);
    }

    @Override
    public HabiAssetResult lock(ServerPlayer player, String type, String skin) {
        return lock(player == null ? null : player.getUUID(), type, skin);
    }

    /**
     * Equips an owned skin. Online players get skin state and inventory updated
     * immediately; offline players get the durable world JSON updated.
     */
    @Override
    public HabiAssetResult equip(UUID uuid, String type, String skin) {
        if (uuid == null) {
            return HabiAssetResult.fail(HabiFailure.NOT_FOUND);
        }
        HabiFailure guard = ApiGuards.checkServerThreadAndReady();
        if (guard != null) {
            return HabiAssetResult.fail(guard);
        }
        String canonical = canonicalType(type);
        if (canonical == null) {
            return HabiAssetResult.fail(HabiFailure.UNKNOWN_SKIN_TYPE);
        }
        String id = PlayerLotteryStore.normalizeEquippedSkin(skin);
        if (!isRegistered(canonical, id)) return HabiAssetResult.fail(HabiFailure.UNKNOWN_SKIN);
        PlayerLotteryStore store = PlayerLotteryStore.get();
        if (store.isLoadFailed(uuid)) {
            return HabiAssetResult.fail(HabiFailure.CORRUPT_STORAGE);
        }
        if (!DEFAULT_SKIN.equals(id) && !store.isSkinUnlocked(uuid, canonical, id)) {
            return HabiAssetResult.fail(HabiFailure.SKIN_NOT_UNLOCKED);
        }
        ServerPlayer online = HabiLotteryApi.online(uuid);
        if (online != null) {
            SkinStateCoordinator.CommitOutcome outcome =
                    SkinStateCoordinator.commitEquipped(online, canonical, id);
            if (!outcome.committed()) {
                return HabiAssetResult.fail("locked".equals(outcome.failure())
                        ? HabiFailure.SKIN_NOT_UNLOCKED
                        : HabiFailure.WRITE_FAILED);
            }
            return HabiAssetResult.success();
        }
        PlayerLotteryStore.EquippedCommitResult committed = store.commitEquipped(uuid, canonical, id);
        return committed.committed()
                ? HabiAssetResult.success()
                : HabiAssetResult.fail(HabiFailure.WRITE_FAILED);
    }

    @Override
    public HabiAssetResult equip(ServerPlayer player, String type, String skin) {
        return equip(player == null ? null : player.getUUID(), type, skin);
    }

    /** Clears the equipped skin for one type. */
    @Override
    public HabiAssetResult clearEquipped(UUID uuid, String type) {
        return equip(uuid, type, DEFAULT_SKIN);
    }

    /** Reads this shooter's saved preference for a sound-capable skin. Server thread only. */
    @Override
    public boolean isCustomSoundEnabled(UUID uuid, String type, String skin) {
        return uuid != null && ApiGuards.isOnServerThread()
                && com.habitrain.lottery.api.skin.SkinSounds.supports(type, skin)
                && PlayerLotteryStore.get().isCustomSoundEnabled(uuid, type, skin);
    }

    /**
     * Saves a per-skin shooter preference, including for a skin the player is only browsing.
     * Online inventory/equipment and the wardrobe are synchronized only after durable storage.
     */
    @Override
    public HabiAssetResult setCustomSoundEnabled(UUID uuid, String type, String skin, boolean enabled) {
        if (uuid == null) return HabiAssetResult.fail(HabiFailure.NOT_FOUND);
        HabiFailure guard = ApiGuards.checkServerThreadAndReady();
        if (guard != null) return HabiAssetResult.fail(guard);
        var definition = HabiSkinApi.find(type, skin);
        if (definition.isEmpty()) return HabiAssetResult.fail(HabiFailure.UNKNOWN_SKIN);
        if (!com.habitrain.lottery.api.skin.SkinSounds.supports(type, skin))
            return HabiAssetResult.fail(HabiFailure.INVALID_VALUE);
        var store = PlayerLotteryStore.get();
        if (store.isLoadFailed(uuid)) return HabiAssetResult.fail(HabiFailure.CORRUPT_STORAGE);
        String canonical = definition.get().type(), id = definition.get().id();
        if (!store.commitCustomSound(uuid, canonical, id, enabled))
            return HabiAssetResult.fail(store.isLoadFailed(uuid) ? HabiFailure.CORRUPT_STORAGE : HabiFailure.WRITE_FAILED);
        ServerPlayer online = HabiLotteryApi.online(uuid);
        if (online != null) {
            com.habitrain.lottery.bridge.InventorySkinApplier.applyAllEquipped(online, null);
            com.habitrain.lottery.skin.SkinNetwork.syncSounds(online);
        }
        return HabiAssetResult.success();
    }

    @Override
    public HabiAssetResult setCustomSoundEnabled(ServerPlayer player, String type, String skin, boolean enabled) {
        return setCustomSoundEnabled(player == null ? null : player.getUUID(), type, skin, enabled);
    }

    // ------------------------------------------------------------------
    // Internals
    // ------------------------------------------------------------------

    private HabiAssetResult changeAccess(UUID uuid, String type, String skin, boolean unlocked) {
        if (uuid == null) {
            return HabiAssetResult.fail(HabiFailure.NOT_FOUND);
        }
        HabiFailure guard = ApiGuards.checkServerThreadAndReady();
        if (guard != null) {
            return HabiAssetResult.fail(guard);
        }
        String canonical = canonicalType(type);
        if (canonical == null) {
            return HabiAssetResult.fail(HabiFailure.UNKNOWN_SKIN_TYPE);
        }
        String id = PlayerLotteryStore.normalizeEquippedSkin(skin);
        if (DEFAULT_SKIN.equals(id)) {
            return HabiAssetResult.fail(HabiFailure.INVALID_VALUE);
        }
        if (unlocked && !isRegistered(canonical, id)) {
            return HabiAssetResult.fail(HabiFailure.UNKNOWN_SKIN);
        }
        PlayerLotteryStore store = PlayerLotteryStore.get();
        if (store.isLoadFailed(uuid)) {
            return HabiAssetResult.fail(HabiFailure.CORRUPT_STORAGE);
        }
        if (!store.commitSkinAccess(uuid, canonical, id, unlocked)) {
            return HabiAssetResult.fail(store.isLoadFailed(uuid)
                    ? HabiFailure.CORRUPT_STORAGE
                    : HabiFailure.WRITE_FAILED);
        }
        ServerPlayer online = HabiLotteryApi.online(uuid);
        if (online != null) {
            com.habitrain.lottery.skin.SkinNetwork.syncAccess(online, store.getOrLoad(uuid), canonical, id, unlocked);
        }
        return HabiAssetResult.success();
    }

    private List<String> collect(PlayerLotteryData data, String canonical) {
        TreeSet<String> ids = new TreeSet<>();
        if (data == null || data.unlocked == null) {
            return List.of();
        }
        for (Map.Entry<String, Map<String, Boolean>> entry : data.unlocked.entrySet()) {
            if (entry.getKey() == null || entry.getValue() == null) {
                continue;
            }
            if (!canonical.equals(SkinTypeKeys.canonical(entry.getKey()))) {
                continue;
            }
            for (Map.Entry<String, Boolean> skin : entry.getValue().entrySet()) {
                if (Boolean.TRUE.equals(skin.getValue()) && skin.getKey() != null
                        && !DEFAULT_SKIN.equals(skin.getKey())) {
                    ids.add(skin.getKey());
                }
            }
        }
        return ids.isEmpty() ? List.of() : List.copyOf(ids);
    }

    @Override
    public String canonicalType(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String canonical = SkinTypeKeys.canonical(raw);
        return SkinDefinition.SUPPORTED_TYPES.contains(canonical) ? canonical : null;
    }
}
