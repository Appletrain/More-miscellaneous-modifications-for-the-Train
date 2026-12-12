package com.habitrain.lottery.mixin;

import com.habitrain.lottery.daily.config.DailyTaskTracker;
import com.habitrain.lottery.record.MatchDetailRecorder;
import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import io.wifi.starrailexpress.cca.SREPlayerMinigameTaskComponent;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;
import org.spongepowered.asm.mixin.Mixin;

/**
 * Captures minigame block task completions and coin rewards.
 */
@Mixin(value = SREPlayerMinigameTaskComponent.class, remap = false)
public class MinigameTaskRecordMixin {

    @WrapMethod(method = "onMinigameBlockCompleted")
    private boolean habi$wrapMinigameScope(
            ServerPlayer sp,
            BlockPos pos,
            int reward,
            String blockMinigameId,
            Operation<Boolean> original
    ) {
        boolean completed = false;
        MatchDetailRecorder.beginMinigameTaskScope(sp, blockMinigameId);
        try {
            completed = Boolean.TRUE.equals(original.call(sp, pos, reward, blockMinigameId));
            if (completed) {
                DailyTaskTracker.onQuestFinished(sp, blockMinigameId);
            }
            return completed;
        } finally {
            MatchDetailRecorder.endMinigameTaskScope(sp, blockMinigameId, completed);
        }
    }
}
