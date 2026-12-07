package com.habitrain.lottery.mixin;

import com.habitrain.lottery.record.MatchDetailRecorder;
import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import io.wifi.starrailexpress.cca.SREPlayerShopComponent;
import net.minecraft.world.entity.player.Player;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Observes shop balance changes on {@link SREPlayerShopComponent#sync()} while suppressing round-reset {@code init()}.
 */
@Mixin(value = SREPlayerShopComponent.class, remap = false)
public abstract class ShopCoinLedgerMixin {

    @Shadow
    public int balance;

    @Shadow
    public abstract Player getPlayer();

    @WrapMethod(method = "init")
    private void habi$wrapInitSuppress(Operation<Void> original) {
        Player player = this.getPlayer();
        MatchDetailRecorder.beginInitSuppress(player);
        try {
            original.call();
        } finally {
            MatchDetailRecorder.endInitSuppress(player, this.balance);
        }
    }

    @Inject(method = "sync", at = @At("HEAD"))
    private void habi$observeShopSync(CallbackInfo ci) {
        MatchDetailRecorder.onShopBalanceObserved(this.getPlayer(), this.balance);
    }
}
