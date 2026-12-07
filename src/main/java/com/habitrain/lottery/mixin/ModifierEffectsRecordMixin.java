package com.habitrain.lottery.mixin;

import com.habitrain.lottery.record.MatchDetailRecorder;
import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import org.agmas.noellesroles.role.ModifierEffects;
import org.spongepowered.asm.mixin.Mixin;

/**
 * Attributes coin grants triggered by {@link ModifierEffects}.
 */
@Mixin(value = ModifierEffects.class, remap = false)
public class ModifierEffectsRecordMixin {

    @WrapMethod(method = "onServerTick")
    private static void habi$wrapModifierTick(MinecraftServer server, Operation<Void> original) {
        MatchDetailRecorder.pushReason(MatchDetailRecorder.CoinReason.MODIFIER_EFFECT);
        try {
            original.call(server);
        } finally {
            MatchDetailRecorder.popReason();
        }
    }

    @WrapMethod(method = "onBigEaterTaskComplete")
    private static void habi$wrapBigEater(ServerPlayer player, Operation<Void> original) {
        MatchDetailRecorder.pushReason(MatchDetailRecorder.CoinReason.BIG_EATER);
        try {
            original.call(player);
        } finally {
            MatchDetailRecorder.popReason();
        }
    }

    @WrapMethod(method = "onStingyPurchase")
    private static void habi$wrapStingyRefund(ServerPlayer player, int originalPrice, Operation<Void> original) {
        MatchDetailRecorder.pushReason(MatchDetailRecorder.CoinReason.STINGY_REFUND);
        try {
            original.call(player, originalPrice);
        } finally {
            MatchDetailRecorder.popReason();
        }
    }
}
