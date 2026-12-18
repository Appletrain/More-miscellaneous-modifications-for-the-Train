package com.habitrain.lottery.api.player;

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
public final class HabiTitleApi {

    private HabiTitleApi() {}

    private static final class Holder {
        static final Backend INSTANCE = java.util.ServiceLoader.load(Backend.class, Backend.class.getClassLoader())
                .findFirst().orElseThrow(() -> new IllegalStateException("Missing HabiTitleApi backend"));
    }

    public static List<String> owned(UUID uuid) {
        return Holder.INSTANCE.owned(uuid);
    }

    public static String current(UUID uuid) {
        return Holder.INSTANCE.current(uuid);
    }

    public static HabiAssetResult grant(UUID uuid, String display) {
        return Holder.INSTANCE.grant(uuid, display);
    }

    public static HabiAssetResult grant(ServerPlayer player, String display) {
        return Holder.INSTANCE.grant(player, display);
    }

    public static HabiAssetResult revoke(UUID uuid, String display) {
        return Holder.INSTANCE.revoke(uuid, display);
    }

    public static HabiAssetResult revoke(ServerPlayer player, String display) {
        return Holder.INSTANCE.revoke(player, display);
    }

    public static HabiAssetResult setCurrent(UUID uuid, String display) {
        return Holder.INSTANCE.setCurrent(uuid, display);
    }

    public static HabiAssetResult setCurrent(ServerPlayer player, String display) {
        return Holder.INSTANCE.setCurrent(player, display);
    }

    public static HabiAssetResult clear(UUID uuid) {
        return Holder.INSTANCE.clear(uuid);
    }

    public static HabiAssetResult clear(ServerPlayer player) {
        return Holder.INSTANCE.clear(player);
    }

    public interface Backend {
        List<String> owned(UUID uuid);
        String current(UUID uuid);
        HabiAssetResult grant(UUID uuid, String display);
        HabiAssetResult grant(ServerPlayer player, String display);
        HabiAssetResult revoke(UUID uuid, String display);
        HabiAssetResult revoke(ServerPlayer player, String display);
        HabiAssetResult setCurrent(UUID uuid, String display);
        HabiAssetResult setCurrent(ServerPlayer player, String display);
        HabiAssetResult clear(UUID uuid);
        HabiAssetResult clear(ServerPlayer player);
    }
}
