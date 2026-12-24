package com.habitrain.lottery.client.render;

import com.habitrain.lottery.api.skin.SkinItems;
import com.habitrain.lottery.api.skin.client.CustomSkinRenderPipeline;
import com.habitrain.lottery.client.BackSkinClient;
import com.habitrain.lottery.client.SkinAnimationModels;
import com.habitrain.lottery.client.SkinClient;
import com.mojang.blaze3d.vertex.PoseStack;
import net.fabricmc.api.EnvType;
import net.fabricmc.api.Environment;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.PlayerModel;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.entity.layers.RenderLayer;
import net.minecraft.client.renderer.entity.player.PlayerRenderer;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.world.item.ItemDisplayContext;

/** Independent cosmetic anchored to the torso, following crouching, swimming and body rotation. */
@Environment(EnvType.CLIENT)
public final class BackSkinLayer extends RenderLayer<AbstractClientPlayer, PlayerModel<AbstractClientPlayer>> {
    private static final java.util.concurrent.ConcurrentHashMap<String, net.minecraft.world.item.ItemStack> PREVIEW_CACHE =
            new java.util.concurrent.ConcurrentHashMap<>();

    public BackSkinLayer(PlayerRenderer renderer) { super(renderer); }

    public static void clearCache() {
        PREVIEW_CACHE.clear();
    }

    @Override
    public void render(PoseStack pose, MultiBufferSource buffers, int light, AbstractClientPlayer player,
                       float limbSwing, float limbSwingAmount, float partialTick, float ageInTicks,
                       float netHeadYaw, float headPitch) {
        var viewer = Minecraft.getInstance().player;
        if (player.isInvisible() || player.isSpectator()
                || (viewer != null && player.isInvisibleTo(viewer))) return;
        var skin = BackSkinClient.appearanceFor(player).orElse(null);
        if (skin == null || CustomSkinRenderPipeline.HIDE_BACK.invoker().hide(player)) return;
        var attrs = CustomSkinRenderPipeline.attributes("back/" + skin.id());
        var renderer = CustomSkinRenderPipeline.backRenderer(skin);
        pose.pushPose();
        try {
            pose.translate(attrs.backLayerOffsetX(), attrs.backLayerOffsetY(), attrs.backLayerOffsetZ());
            if (renderer != null && renderer.render(getParentModel(), pose, buffers, light, player,
                    limbSwing, limbSwingAmount, partialTick, ageInTicks, netHeadYaw, headPitch)) return;
            var model = SkinClient.modelForSkin("back", skin.id(), false, null);
            if (model == null) return;
            var lazy = com.habitrain.lottery.client.asset.StandaloneSkinRenderer.unwrapLazy(model);
            if (lazy != null && lazy.readyAsset() == null) {
                com.habitrain.lottery.client.asset.SkinAssetRuntime.requestLoad(
                        "back/" + skin.id(), com.habitrain.lottery.api.skin.client.asset.LoadPriority.DYNAMIC);
                return;
            }
            var stack = PREVIEW_CACHE.computeIfAbsent(skin.id(), id -> SkinItems.preview("back/" + id));
            getParentModel().body.translateAndRotate(pose);
            // Torso centre (6 pixels down), just behind its rear surface (2 pixels).
            // FIXED in the extension's model JSON controls size, offset and orientation.
            pose.translate(0.0F, 0.375F, 0.1875F);
            pose.scale(1.0F, -1.0F, -1.0F);
            Minecraft.getInstance().getItemRenderer().render(stack, ItemDisplayContext.FIXED, false,
                    pose, buffers, light, OverlayTexture.NO_OVERLAY, model);
        } finally { pose.popPose(); }
    }
}
