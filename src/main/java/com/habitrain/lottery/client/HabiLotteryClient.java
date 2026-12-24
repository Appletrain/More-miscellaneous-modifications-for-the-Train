package com.habitrain.lottery.client;

import io.wifi.starrailexpress.client.gui.screen.BackpackScreen;
import io.wifi.starrailexpress.client.gui.screen.MapIntroduceScreen;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import com.habitrain.lottery.network.CardUseRequestC2S;
import com.habitrain.lottery.client.gui.WarehouseScreen;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;

import com.habitrain.lottery.client.render.LoginCalendarWorldRender;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.resource.ResourceManagerHelper;
import net.fabricmc.fabric.api.resource.SimpleSynchronousResourceReloadListener;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.PackType;
import net.minecraft.server.packs.resources.ResourceManager;

public final class HabiLotteryClient implements ClientModInitializer {

    @Override
    public void onInitializeClient() {
        com.habitrain.lottery.client.record.LotteryRecordsScreen.register();
        BackpackScreen.installFactory(parent -> {
            if (Minecraft.getInstance().getConnection() == null || !ClientPlayNetworking.canSend(CardUseRequestC2S.TYPE))
                return new BackpackScreen(parent);
            return parent instanceof WarehouseScreen ? parent : new WarehouseScreen(parent);
        });
        MapIntroduceScreen.UPDATED.register(payload -> {
            if (payload == null) {
                return;
            }
            boolean emptyMaps = payload.maps() == null || payload.maps().isEmpty();
            boolean emptyVotes = payload.voteMaps() == null || payload.voteMaps().isEmpty();
            if (emptyMaps && emptyVotes) {
                Minecraft mc = Minecraft.getInstance();
                if (mc.player != null) {
                    mc.player.displayClientMessage(
                            Component.translatableWithFallback(
                                    "message.habitrain_lottery.map_introduce.empty",
                                    "§c暂无地图介绍数据。请检查世界目录 train_maps/ 与地图配置。"),
                            false);
                }
            }
        });
        SkinRenderBridge.register();
        io.wifi.starrailexpress.contract.client.RoleViewEvents.RENDER_PROJECTILE.register(
                com.habitrain.lottery.api.skin.ProjectileSkinRendererRegistry::render);
        com.habitrain.lottery.client.asset.SkinAssetRuntime.register();
        SkinClient.register();
        MatchSkinClientBridge.register();
        BackSkinClient.register();
        WarehouseHoldKey.register();
        // Skin effects API v1, client half: flight trails for skinned projectiles.
        SkinTrailTicker.register();
        LoginCalendarWorldRender.register();
        LotteryClientNetwork.ensureRegistered();
        CrateClientNetwork.register();
        DailyTaskAdminClient.register();
        SelfSelectAdminClient.register();
        DailyShopClient.register();
        com.habitrain.lottery.client.record.MatchRecordClient.register();
        com.habitrain.lottery.client.record.MatchRecordsScreenshotSelfTest.initIfRequested();
        ResourceManagerHelper.get(PackType.CLIENT_RESOURCES).registerReloadListener(new SimpleSynchronousResourceReloadListener() {
            private final ResourceLocation id = ResourceLocation.fromNamespaceAndPath("habitrain_lottery", "warehouse_art_cache");

            @Override
            public ResourceLocation getFabricId() {
                return id;
            }

            @Override
            public void onResourceManagerReload(ResourceManager resourceManager) {
                com.habitrain.lottery.client.asset.SkinAssetRuntime.onResourceReload();
                WarehouseScreen.clearArtCache();
                com.habitrain.lottery.client.gui.SkinWardrobeScreen.clearArtCache();
                com.habitrain.lottery.client.render.BackSkinLayer.clearCache();
            }
        });
    }
}
