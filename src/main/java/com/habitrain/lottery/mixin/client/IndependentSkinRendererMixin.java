package com.habitrain.lottery.mixin.client;

import com.habitrain.lottery.api.skin.SkinItems;
import com.habitrain.lottery.api.skin.client.SkinPreviewContext;
import com.habitrain.lottery.bridge.DisguiseIdentityBridge;
import com.habitrain.lottery.bridge.SkinItemPolicy;
import com.habitrain.lottery.client.SkinClient;
import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.entity.ItemRenderer;
import net.minecraft.client.resources.model.BakedModel;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import com.habitrain.lottery.api.bridge.LotteryPublicQueryAndSkinApi;
import com.habitrain.lottery.api.skin.client.CustomSkinRenderPipeline;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/** Applies our component at the vanilla renderer boundary, including held and dropped items. */
@Mixin(ItemRenderer.class)
public abstract class IndependentSkinRendererMixin {

    @Unique
    private static final ThreadLocal<List<LivingEntity>> HABI_HOLDER_STACK =
            ThreadLocal.withInitial(ArrayList::new);

    @WrapMethod(
            method = "renderStatic(Lnet/minecraft/world/entity/LivingEntity;Lnet/minecraft/world/item/ItemStack;Lnet/minecraft/world/item/ItemDisplayContext;ZLcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/MultiBufferSource;Lnet/minecraft/world/level/Level;III)V"
    )
    private void habi$wrapRenderHolder(
            LivingEntity entity,
            ItemStack itemStack,
            ItemDisplayContext displayContext,
            boolean leftHand,
            PoseStack poseStack,
            MultiBufferSource bufferSource,
            Level level,
            int combinedLight,
            int combinedOverlay,
            int seed,
            Operation<Void> original) {
        List<LivingEntity> stack = HABI_HOLDER_STACK.get();
        stack.add(entity);
        int pushedIndex = stack.size() - 1;
        try {
            CustomSkinRenderPipeline.HOLDER.invoker().around(entity, itemStack, () ->
                    original.call(entity, itemStack, displayContext, leftHand, poseStack,
                            bufferSource, level, combinedLight, combinedOverlay, seed));
        } finally {
            while (stack.size() > pushedIndex) {
                stack.remove(stack.size() - 1);
            }
        }
    }

    @WrapMethod(method = "render")
    private void habi$render(ItemStack stack, ItemDisplayContext context, boolean left,
            PoseStack poses, MultiBufferSource buffers, int light, int overlay, BakedModel originalModel,
            Operation<Void> original) {
        BakedModel model = habi$skinModel(originalModel, stack, context);
        ItemRenderer renderer = (ItemRenderer) (Object) this;
        var custom = LotteryPublicQueryAndSkinApi.getWeaponRenderer(SkinItems.entryOf(stack));
        if (custom != null && custom.render(renderer, stack, context, left, poses, buffers, light, overlay, model)) return;
        if (CustomSkinRenderPipeline.ITEM.invoker().render(renderer, stack, context, left, poses, buffers,
                light, overlay, model)) return;
        original.call(stack, context, left, poses, buffers, light, overlay, model);
    }

    @Inject(method = "render", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/resources/model/BakedModel;isCustomRenderer()Z"), cancellable = true)
    private void habi$renderMesh(ItemStack stack, ItemDisplayContext context, boolean left, PoseStack poses,
            MultiBufferSource buffers, int light, int overlay, BakedModel model, CallbackInfo ci) {
        if (CustomSkinRenderPipeline.MESH.invoker().render(model, poses, buffers, light, overlay)) {
            poses.popPose();
            ci.cancel();
        }
    }

    @Unique
    private static BakedModel habi$skinModel(BakedModel model, ItemStack stack, ItemDisplayContext context) {
        boolean inHand = context == ItemDisplayContext.FIRST_PERSON_LEFT_HAND
                || context == ItemDisplayContext.FIRST_PERSON_RIGHT_HAND
                || context == ItemDisplayContext.THIRD_PERSON_LEFT_HAND
                || context == ItemDisplayContext.THIRD_PERSON_RIGHT_HAND;
        LivingEntity holder = habi$currentHolder();
        if (holder != null && SkinPreviewContext.currentFor(holder) == null) {
            DisguiseIdentityBridge.Resolution identity = DisguiseIdentityBridge.Client.resolve(holder);
            if (identity.kind() == DisguiseIdentityBridge.Kind.HIDDEN_ANONYMOUS) {
                if (!identity.allowsOwnSkinFor(SkinItems.typeOf(stack))) {
                    return model;
                }
            } else if (identity.kind() == DisguiseIdentityBridge.Kind.DISGUISED_AS) {
                return habi$resolveDisguisedModel(holder, identity.targetUuid(), stack, inHand, model);
            }
        }
        return SkinClient.model(stack, inHand, model);
    }

    @Unique
    private static LivingEntity habi$currentHolder() {
        List<LivingEntity> stack = HABI_HOLDER_STACK.get();
        return stack.isEmpty() ? null : stack.get(stack.size() - 1);
    }

    @Unique
    private static BakedModel habi$resolveDisguisedModel(
            LivingEntity holder,
            UUID targetUuid,
            ItemStack stack,
            boolean inHand,
            BakedModel fallback) {
        if (targetUuid == null || stack == null || stack.isEmpty() || SkinItemPolicy.excludesSkin(stack)) {
            return fallback;
        }
        String type = SkinItems.typeOf(stack);
        if (type == null) {
            return fallback;
        }
        Minecraft mc = Minecraft.getInstance();
        if (mc != null && mc.player != null && targetUuid.equals(mc.player.getUUID())) {
            String equipped = SkinClient.equippedSkinId(type);
            return equipped == null ? fallback : SkinClient.modelForSkin(type, equipped, inHand, fallback);
        }
        Level level = holder.level();
        Player target = level == null ? null : level.getPlayerByUUID(targetUuid);
        if (target != null) {
            ItemStack main = target.getMainHandItem();
            if (type.equals(SkinItems.typeOf(main))) {
                return SkinClient.model(main, inHand, fallback);
            }
            ItemStack off = target.getOffhandItem();
            if (type.equals(SkinItems.typeOf(off))) {
                return SkinClient.model(off, inHand, fallback);
            }
        }
        return fallback;
    }
}
