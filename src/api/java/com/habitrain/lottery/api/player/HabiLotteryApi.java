package com.habitrain.lottery.api.player;

import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

/**
 * Public green-apple and player-asset API. Mutations must run on the server thread.
 * A successful result means the authoritative world JSON was written; a failed
 * write restores the in-memory snapshot.
 */
public final class HabiLotteryApi {
    public static final int API_VERSION = 2;
    public static final String MOD_ID = "habitrain_lottery";
    public static final String PROVIDES = "habitrain_lottery_player_api";

    private HabiLotteryApi() {}

    private static final class Holder {
        static final Backend INSTANCE = java.util.ServiceLoader.load(Backend.class, Backend.class.getClassLoader())
                .findFirst().orElseThrow(() -> new IllegalStateException("Missing HabiLotteryApi backend"));
    }

    public static boolean isReady() {
        return Holder.INSTANCE.isReady();
    }

    public static boolean isPlayerStoreActive() {
        return Holder.INSTANCE.isPlayerStoreActive();
    }

    public static MinecraftServer server() {
        return Holder.INSTANCE.server();
    }

    public static int getGreenApples(UUID uuid) {
        return Holder.INSTANCE.getGreenApples(uuid);
    }

    public static int getGreenApples(ServerPlayer player) {
        return Holder.INSTANCE.getGreenApples(player);
    }

    public static HabiAssetResult setGreenApples(UUID uuid, int amount) {
        return Holder.INSTANCE.setGreenApples(uuid, amount);
    }

    public static HabiAssetResult addGreenApples(UUID uuid, int delta) {
        return Holder.INSTANCE.addGreenApples(uuid, delta);
    }

    public static HabiAssetResult setGreenApples(ServerPlayer player, int amount) {
        return Holder.INSTANCE.setGreenApples(player, amount);
    }

    public static HabiAssetResult addGreenApples(ServerPlayer player, int delta) {
        return Holder.INSTANCE.addGreenApples(player, delta);
    }

    public static HabiAssetResult grantGreenApples(UUID uuid, int amount, String reason, boolean dedupe) {
        return Holder.INSTANCE.grantGreenApples(uuid, amount, reason, dedupe);
    }

    public static int addGreenApplesToOnline(int delta) {
        return Holder.INSTANCE.addGreenApplesToOnline(delta);
    }

    public static int setGreenApplesToOnline(int amount) {
        return Holder.INSTANCE.setGreenApplesToOnline(amount);
    }

    public static int clearGreenApplesForOnline() {
        return Holder.INSTANCE.clearGreenApplesForOnline();
    }

    public static HabiPlayerAssets snapshot(UUID uuid) {
        return Holder.INSTANCE.snapshot(uuid);
    }

    public static HabiPlayerAssets snapshot(ServerPlayer player) {
        return Holder.INSTANCE.snapshot(player);
    }

    static ServerPlayer online(UUID uuid) {
        return Holder.INSTANCE.online(uuid);
    }

    static HabiAssetResult mutateGreenApples(UUID uuid, HabiAssetOperation operation, int value) {
        return Holder.INSTANCE.mutateGreenApples(uuid, operation, value);
    }

    static Map<String, Integer> emptyCardMap() {
        return Holder.INSTANCE.emptyCardMap();
    }

    public interface Backend {
        boolean isReady();
        boolean isPlayerStoreActive();
        MinecraftServer server();
        int getGreenApples(UUID uuid);
        int getGreenApples(ServerPlayer player);
        HabiAssetResult setGreenApples(UUID uuid, int amount);
        HabiAssetResult addGreenApples(UUID uuid, int delta);
        HabiAssetResult setGreenApples(ServerPlayer player, int amount);
        HabiAssetResult addGreenApples(ServerPlayer player, int delta);
        HabiAssetResult grantGreenApples(UUID uuid, int amount, String reason, boolean dedupe);
        int addGreenApplesToOnline(int delta);
        int setGreenApplesToOnline(int amount);
        int clearGreenApplesForOnline();
        HabiPlayerAssets snapshot(UUID uuid);
        HabiPlayerAssets snapshot(ServerPlayer player);
        ServerPlayer online(UUID uuid);
        HabiAssetResult mutateGreenApples(UUID uuid, HabiAssetOperation operation, int value);
        Map<String, Integer> emptyCardMap();
    }
}
