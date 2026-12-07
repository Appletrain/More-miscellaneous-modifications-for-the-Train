package com.habitrain.lottery.mixin;

import com.habitrain.lottery.record.MatchDetailRecorder;
import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import io.wifi.starrailexpress.api.GameMode;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.player.Player;
import org.jetbrains.annotations.Nullable;
import org.spongepowered.asm.mixin.Mixin;

/**
 * Attributes kill/death reward coins triggered inside {@link GameMode#killPlayer}.
 */
@Mixin(value = GameMode.class, remap = false)
public class KillCoinRecordMixin {

    @WrapMethod(method = "killPlayer")
    private void habi$wrapKillScope(
            Player victim,
            boolean spawnBody,
            @Nullable Player killer,
            ResourceLocation deathReason,
            boolean forceDeath,
            Operation<Void> original
    ) {
        MatchDetailRecorder.beginKillScope(victim, killer);
        try {
            original.call(victim, spawnBody, killer, deathReason, forceDeath);
        } finally {
            MatchDetailRecorder.endKillScope(victim, killer);
        }
    }
}
