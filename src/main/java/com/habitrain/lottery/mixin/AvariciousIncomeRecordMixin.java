package com.habitrain.lottery.mixin;

import com.habitrain.lottery.record.MatchDetailRecorder;
import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import io.wifi.starrailexpress.cca.SREGameWorldComponent;
import net.minecraft.server.level.ServerPlayer;
import org.spongepowered.asm.mixin.Mixin;
import pro.fazeclan.river.stupid_express.role.avaricious.AvariciousGoldHandler;

/**
 * Attributes Avaricious role passive gold ticks.
 */
@Mixin(value = AvariciousGoldHandler.class, remap = false)
public class AvariciousIncomeRecordMixin {

    @WrapMethod(method = "playerServerTick")
    private static void habi$wrapAvariciousIncome(
            ServerPlayer player,
            SREGameWorldComponent gameWorldComponent,
            Operation<Void> original
    ) {
        MatchDetailRecorder.pushReason(MatchDetailRecorder.CoinReason.PASSIVE_AVARICIOUS);
        try {
            original.call(player, gameWorldComponent);
        } finally {
            MatchDetailRecorder.popReason();
        }
    }
}
