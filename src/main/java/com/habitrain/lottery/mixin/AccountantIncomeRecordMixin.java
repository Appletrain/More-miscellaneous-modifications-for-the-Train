package com.habitrain.lottery.mixin;

import com.habitrain.lottery.record.MatchDetailRecorder;
import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import org.agmas.noellesroles.game.roles.innocence.accountant.AccountantPlayerComponent;
import org.spongepowered.asm.mixin.Mixin;

/**
 * Attributes Accountant passive income ticks.
 */
@Mixin(value = AccountantPlayerComponent.class, remap = false)
public class AccountantIncomeRecordMixin {

    @WrapMethod(method = "givePassiveIncome")
    private void habi$wrapAccountantIncome(Operation<Void> original) {
        MatchDetailRecorder.pushReason(MatchDetailRecorder.CoinReason.PASSIVE_ACCOUNTANT);
        try {
            original.call();
        } finally {
            MatchDetailRecorder.popReason();
        }
    }
}
