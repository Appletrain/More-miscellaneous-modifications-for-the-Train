package com.habitrain.lottery.api.player;

import static com.habitrain.lottery.api.player.HabiTitleApi.*;

import com.habitrain.lottery.title.LocalTitleStore;
import com.habitrain.lottery.title.PlayerTitleData;
import com.habitrain.lottery.title.TitleService;
import net.minecraft.server.level.ServerPlayer;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * Public API for one player's owned titles (称号) and the equipped title.
 *
 * <p>Titles are stored per player under {@code titles/players/<uuid>.json} and
 * mirrored into SRE's {@code NameTagInventoryComponent}. Online mutations use
 * the component path (which also pushes tab-list and display-name updates);
 * offline mutations write the JSON directly.</p>
 *
 * <p>Server thread only.</p>
 */
public final class HabiTitleApiService implements HabiTitleApi.Backend {
    public HabiTitleApiService() {
    }

    /** Owned titles in storage order; empty before world readiness or on missing/corrupt data. */
    @Override
    public List<String> owned(UUID uuid) {
        if (uuid == null || !ApiGuards.isOnServerThread()) {
            return List.of();
        }
        LocalTitleStore.PlayerLoad load = LocalTitleStore.get().loadPlayerDetailed(uuid);
        if (load.corrupt() || load.data() == null) {
            return List.of();
        }
        PlayerTitleData data = load.data();
        if (data.owned == null) {
            return List.of();
        }
        List<String> out = new ArrayList<>();
        for (String title : data.owned) {
            if (title != null && !title.isBlank()) {
                out.add(title);
            }
        }
        return List.copyOf(out);
    }

    /** Currently equipped title, or {@code ""} before world readiness or when none. */
    @Override
    public String current(UUID uuid) {
        if (uuid == null || !ApiGuards.isOnServerThread()) {
            return "";
        }
        LocalTitleStore.PlayerLoad load = LocalTitleStore.get().loadPlayerDetailed(uuid);
        if (load.corrupt() || load.data() == null || load.data().current == null) {
            return "";
        }
        return load.data().current;
    }

    /** Grants a title. Idempotent: an already-owned title returns {@code ok}. */
    @Override
    public HabiAssetResult grant(UUID uuid, String display) {
        if (uuid == null) {
            return HabiAssetResult.fail(HabiFailure.NOT_FOUND);
        }
        HabiFailure guard = ApiGuards.checkServerThreadAndReady();
        if (guard != null) {
            return HabiAssetResult.fail(guard);
        }
        if (display == null || display.isBlank()) {
            return HabiAssetResult.fail(HabiFailure.INVALID_VALUE);
        }
        LocalTitleStore.PlayerLoad load = LocalTitleStore.get().loadPlayerDetailed(uuid);
        if (load.corrupt()) {
            return HabiAssetResult.fail(HabiFailure.CORRUPT_STORAGE);
        }
        if (load.data() != null && load.data().owned != null && load.data().owned.contains(display)) {
            return HabiAssetResult.success();
        }
        ServerPlayer online = HabiLotteryApi.online(uuid);
        boolean granted = online != null
                ? TitleService.grantOnline(online, display)
                : TitleService.grantOffline(uuid, display);
        return granted ? HabiAssetResult.success() : HabiAssetResult.fail(HabiFailure.WRITE_FAILED);
    }

    @Override
    public HabiAssetResult grant(ServerPlayer player, String display) {
        return grant(player == null ? null : player.getUUID(), display);
    }

    /** Revokes a title. Idempotent: a missing title returns {@code ok}. */
    @Override
    public HabiAssetResult revoke(UUID uuid, String display) {
        if (uuid == null) {
            return HabiAssetResult.fail(HabiFailure.NOT_FOUND);
        }
        HabiFailure guard = ApiGuards.checkServerThreadAndReady();
        if (guard != null) {
            return HabiAssetResult.fail(guard);
        }
        if (display == null || display.isBlank()) {
            return HabiAssetResult.fail(HabiFailure.INVALID_VALUE);
        }
        LocalTitleStore.PlayerLoad load = LocalTitleStore.get().loadPlayerDetailed(uuid);
        if (load.corrupt()) {
            return HabiAssetResult.fail(HabiFailure.CORRUPT_STORAGE);
        }
        if (load.data() == null || load.data().owned == null || !load.data().owned.contains(display)) {
            return HabiAssetResult.success();
        }
        ServerPlayer online = HabiLotteryApi.online(uuid);
        boolean revoked = online != null
                ? TitleService.revokeOnline(online, display)
                : TitleService.revokeOffline(uuid, display);
        return revoked ? HabiAssetResult.success() : HabiAssetResult.fail(HabiFailure.WRITE_FAILED);
    }

    @Override
    public HabiAssetResult revoke(ServerPlayer player, String display) {
        return revoke(player == null ? null : player.getUUID(), display);
    }

    /**
     * Equips an owned title; a {@code null}/blank display clears the current
     * title. Returns {@link HabiFailure#TITLE_NOT_OWNED} when the player does
     * not own it, and {@link HabiFailure#CORRUPT_STORAGE} if the player's title
     * storage is unreadable.
     */
    @Override
    public HabiAssetResult setCurrent(UUID uuid, String display) {
        if (uuid == null) {
            return HabiAssetResult.fail(HabiFailure.NOT_FOUND);
        }
        HabiFailure guard = ApiGuards.checkServerThreadAndReady();
        if (guard != null) {
            return HabiAssetResult.fail(guard);
        }
        LocalTitleStore.PlayerLoad load = LocalTitleStore.get().loadPlayerDetailed(uuid);
        if (load.corrupt()) {
            return HabiAssetResult.fail(HabiFailure.CORRUPT_STORAGE);
        }
        String wanted = display == null ? "" : display;
        if (!wanted.isBlank()) {
            if (load.data() == null || load.data().owned == null || !load.data().owned.contains(wanted)) {
                return HabiAssetResult.fail(HabiFailure.TITLE_NOT_OWNED);
            }
        }
        ServerPlayer online = HabiLotteryApi.online(uuid);
        boolean ok = online != null
                ? TitleService.setCurrentOnline(online, wanted)
                : TitleService.setCurrentOffline(uuid, wanted);
        return ok ? HabiAssetResult.success() : HabiAssetResult.fail(HabiFailure.WRITE_FAILED);
    }

    @Override
    public HabiAssetResult setCurrent(ServerPlayer player, String display) {
        return setCurrent(player == null ? null : player.getUUID(), display);
    }

    /** Removes every owned title and clears the current one. */
    @Override
    public HabiAssetResult clear(UUID uuid) {
        if (uuid == null) {
            return HabiAssetResult.fail(HabiFailure.NOT_FOUND);
        }
        HabiFailure guard = ApiGuards.checkServerThreadAndReady();
        if (guard != null) {
            return HabiAssetResult.fail(guard);
        }
        LocalTitleStore.PlayerLoad load = LocalTitleStore.get().loadPlayerDetailed(uuid);
        if (load.corrupt()) {
            return HabiAssetResult.fail(HabiFailure.CORRUPT_STORAGE);
        }
        ServerPlayer online = HabiLotteryApi.online(uuid);
        boolean saved = online != null ? TitleService.clearOnlineChecked(online)
                : LocalTitleStore.get().clearChecked(uuid);
        return saved ? HabiAssetResult.success() : HabiAssetResult.fail(HabiFailure.WRITE_FAILED);
    }

    @Override
    public HabiAssetResult clear(ServerPlayer player) {
        return clear(player == null ? null : player.getUUID());
    }
}
