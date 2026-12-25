package com.habitrain.lottery.api.player;

import net.minecraft.server.level.ServerPlayer;

import java.util.List;
import java.util.UUID;

/**
 * Retired no-op backend for {@link HabiTitleApi}, retained solely for ABI compatibility with
 * external callers while the legacy lottery title system is removed.
 */
@Deprecated(forRemoval = true)
public final class HabiTitleApiService implements HabiTitleApi.Backend {
    public HabiTitleApiService() {
    }

    @Override
    public List<String> owned(UUID uuid) {
        return List.of();
    }

    @Override
    public String current(UUID uuid) {
        return "";
    }

    @Override
    public HabiAssetResult grant(UUID uuid, String display) {
        return HabiAssetResult.fail(HabiFailure.INVALID_OPERATION);
    }

    @Override
    public HabiAssetResult grant(ServerPlayer player, String display) {
        return HabiAssetResult.fail(HabiFailure.INVALID_OPERATION);
    }

    @Override
    public HabiAssetResult revoke(UUID uuid, String display) {
        return HabiAssetResult.fail(HabiFailure.INVALID_OPERATION);
    }

    @Override
    public HabiAssetResult revoke(ServerPlayer player, String display) {
        return HabiAssetResult.fail(HabiFailure.INVALID_OPERATION);
    }

    @Override
    public HabiAssetResult setCurrent(UUID uuid, String display) {
        return HabiAssetResult.fail(HabiFailure.INVALID_OPERATION);
    }

    @Override
    public HabiAssetResult setCurrent(ServerPlayer player, String display) {
        return HabiAssetResult.fail(HabiFailure.INVALID_OPERATION);
    }

    @Override
    public HabiAssetResult clear(UUID uuid) {
        return HabiAssetResult.fail(HabiFailure.INVALID_OPERATION);
    }

    @Override
    public HabiAssetResult clear(ServerPlayer player) {
        return HabiAssetResult.fail(HabiFailure.INVALID_OPERATION);
    }
}
