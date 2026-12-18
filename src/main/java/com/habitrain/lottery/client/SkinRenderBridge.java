package com.habitrain.lottery.client;

import com.habitrain.lottery.api.skin.SkinItems;
import com.habitrain.lottery.api.skin.client.CustomSkinRenderPipeline;
import com.habitrain.lottery.api.skin.client.CustomSkinRenderPipeline.Entry;
import com.habitrain.lottery.api.skin.client.CustomSkinRenderPipeline.Identity;
import com.habitrain.lottery.api.skin.client.CustomSkinRenderPipeline.Kind;
import com.habitrain.lottery.bridge.DisguiseIdentityBridge;
import io.wifi.starrailexpress.contract.client.ClientWeaponEffectEvents;
import io.wifi.starrailexpress.contract.client.PlayerLayerEvents;
import net.minecraft.client.resources.model.BakedModel;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;

import java.util.List;

final class SkinRenderBridge implements CustomSkinRenderPipeline.Client {
    static void register() {
        CustomSkinRenderPipeline.install(new SkinRenderBridge());
        PlayerLayerEvents.HEAD_ITEM.register((renderer, entity, stack, display, left, poses, buffers, light) ->
                CustomSkinRenderPipeline.HIDE_HEAD_ITEM.invoker().hide(entity)
                        || CustomSkinRenderPipeline.HEAD.invoker().render(renderer, entity, stack, display,
                                left, poses, buffers, light));
        PlayerLayerEvents.HIDE_CAPE.register(player -> BackSkinClient.appearanceFor(player)
                .map(skin -> CustomSkinRenderPipeline.attributes("back/" + skin.id()).suppressCapeWhenEquipped())
                .orElse(false));
        ClientWeaponEffectEvents.FLASH.register(player -> {
            var stack = player.getMainHandItem();
            return player.isAlive() && !player.isSpectator()
                    && CustomSkinRenderPipeline.attributes(SkinItems.entryOf(stack)).suppressVanillaMuzzleFlash()
                    && CustomSkinRenderPipeline.FLASH_READY.invoker().ready(stack);
        });
    }

    public Identity resolve(LivingEntity player) {
        var result = DisguiseIdentityBridge.Client.resolve(player);
        return new Identity(Kind.valueOf(result.kind().name()), result.targetUuid(), result.psychoMode());
    }
    public BakedModel model(ItemStack stack, boolean inHand, BakedModel fallback) {
        return SkinClient.model(stack, inHand, fallback);
    }
    public boolean isMissing(BakedModel model) { return SkinClient.isMissing(model); }
    public BakedModel bakedModel(ResourceLocation id) { return SkinClient.bakedModel(id); }
    public boolean hasModel(String type, String id) { return SkinClient.hasModel(type, id); }
    public List<Entry> entries() {
        return SkinClient.entries().stream().map(e -> new Entry(e.type(), e.id(), e.owned(), e.equipped())).toList();
    }
}
