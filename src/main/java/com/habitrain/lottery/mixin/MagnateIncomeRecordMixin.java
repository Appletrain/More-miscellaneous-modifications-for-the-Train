package com.habitrain.lottery.mixin;

import com.habitrain.lottery.record.MatchDetailRecorder;
import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import net.minecraft.server.MinecraftServer;
import org.spongepowered.asm.mixin.Mixin;
import pro.fazeclan.river.stupid_express.modifier.magnate.MagnatePassiveIncomeHandler;

/**
 * Attributes passive coin income ticks from {@link MagnatePassiveIncomeHandler}.
 */
@Mixin(value = MagnatePassiveIncomeHandler.class, remap = false)
public class MagnateIncomeRecordMixin {

    @WrapMethod(method = "onServerTick")
    private static void habi$wrapMagnateIncome(MinecraftServer server, Operation<Void> original) {
        MatchDetailRecorder.pushReason(MatchDetailRecorder.CoinReason.PASSIVE_MAGNATE);
        try {
            original.call(server);
        } finally {
            MatchDetailRecorder.popReason();
        }
    }
}
