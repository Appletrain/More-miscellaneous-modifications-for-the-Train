package com.habitrain.lottery.mixin;

import com.habitrain.lottery.record.MatchDetailRecorder;
import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import io.wifi.starrailexpress.api.RoleMethodDispatcher;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.player.Player;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Tracks quest completion attribution and flushes/freezes balances before {@code onEndGame} resets shop components.
 */
@Mixin(value = RoleMethodDispatcher.class, remap = false)
public class TaskCoinRecordMixin {

    @WrapMethod(method = "callOnFinishQuest(Lnet/minecraft/world/entity/player/Player;Ljava/lang/String;IZ)V")
    private static void habi$wrapQuestScope(
            Player player,
            String quest,
            int taskStreak,
            boolean isParallelTask,
            Operation<Void> original
    ) {
        MatchDetailRecorder.beginTaskScope(player, quest);
        try {
            original.call(player, quest, taskStreak, isParallelTask);
        } finally {
            MatchDetailRecorder.endTaskScope(player, quest);
        }
    }

    @Inject(
            method = "onEndGame(Lnet/minecraft/server/level/ServerLevel;)V",
            at = @At("HEAD")
    )
    private static void habi$flushBeforeEndGameReset(ServerLevel serverLevel, CallbackInfo ci) {
        MatchDetailRecorder.flushAndFreezeOnEndGame(serverLevel);
    }
}
