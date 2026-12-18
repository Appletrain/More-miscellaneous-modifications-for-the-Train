package com.habitrain.lottery.bridge;

import com.habitrain.core.api.MatchRestStateApi;
import com.habitrain.lottery.HabiLotteryMod;
import net.minecraft.server.level.ServerPlayer;

/** Asset operations fail closed if Core cannot be queried. Name tags can check availability separately. */
public final class RestAreaStateBridge {
    private static volatile boolean degradedLogged;

    private RestAreaStateBridge() {}

    public static boolean isResting(ServerPlayer player) {
        if (player == null) return false;
        try {
            return MatchRestStateApi.isResting(player);
        } catch (RuntimeException | LinkageError failure) {
            logDegraded(failure);
            return true;
        }
    }

    public static boolean isAvailable() {
        try {
            return MatchRestStateApi.isAvailable();
        } catch (RuntimeException | LinkageError failure) {
            logDegraded(failure);
            return false;
        }
    }

    private static void logDegraded(Throwable failure) {
        if (degradedLogged) return;
        degradedLogged = true;
        HabiLotteryMod.LOGGER.error("[资产] 休息区 API 读取失败，邮件/用卡门禁将按休息中保守拒绝", failure);
    }
}
