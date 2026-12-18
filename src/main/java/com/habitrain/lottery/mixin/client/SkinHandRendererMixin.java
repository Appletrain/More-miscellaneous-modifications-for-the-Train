package com.habitrain.lottery.mixin.client;

import com.habitrain.lottery.api.skin.client.CustomSkinRenderPipeline;
import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.renderer.ItemInHandRenderer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ItemInHandRenderer.class)
public abstract class SkinHandRendererMixin {
    @Inject(method = "renderArmWithItem", at = @At("HEAD"), cancellable = true)
    private void habi$renderHand(AbstractClientPlayer player, float partial, float pitch, InteractionHand hand,
            float swing, ItemStack stack, float equip, PoseStack poses, MultiBufferSource buffers,
            int light, CallbackInfo ci) {
        if (CustomSkinRenderPipeline.HAND.invoker().render(player, partial, pitch, hand, swing, stack,
                equip, poses, buffers, light)) ci.cancel();
    }

    @Inject(method = "renderPlayerArm", at = @At("HEAD"), cancellable = true)
    private void habi$hideArm(PoseStack poses, MultiBufferSource buffers, int light,
            float equip, float swing, HumanoidArm arm, CallbackInfo ci) {
        var player = Minecraft.getInstance().player;
        if (player != null && CustomSkinRenderPipeline.HIDE_ARM.invoker().hide(player)) ci.cancel();
    }
}
