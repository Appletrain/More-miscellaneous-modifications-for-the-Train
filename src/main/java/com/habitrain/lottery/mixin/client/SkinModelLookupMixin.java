package com.habitrain.lottery.mixin.client;

import com.habitrain.lottery.api.skin.client.CustomSkinRenderPipeline;
import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import net.minecraft.client.resources.model.BakedModel;
import net.minecraft.client.resources.model.ModelManager;
import net.minecraft.client.resources.model.ModelResourceLocation;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(ModelManager.class)
public abstract class SkinModelLookupMixin {
    @ModifyReturnValue(method = "getModel(Lnet/minecraft/client/resources/model/ModelResourceLocation;)Lnet/minecraft/client/resources/model/BakedModel;",
            at = @At("RETURN"))
    private BakedModel habi$lookup(BakedModel original, ModelResourceLocation location) {
        return CustomSkinRenderPipeline.MODEL.invoker().wrap(location.id(), original);
    }
}
