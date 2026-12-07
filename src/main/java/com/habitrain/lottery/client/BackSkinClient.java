package com.habitrain.lottery.client;

import com.habitrain.lottery.api.skin.HabiSkinApi;
import com.habitrain.lottery.api.skin.SkinDefinition;
import com.habitrain.lottery.api.skin.client.SkinPreviewContext;
import com.habitrain.lottery.bridge.DisguiseIdentityBridge;
import com.habitrain.lottery.client.render.BackSkinLayer;
import com.habitrain.lottery.skin.BackSkinNetwork;
import net.fabricmc.api.EnvType;
import net.fabricmc.api.Environment;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.fabric.api.client.rendering.v1.LivingEntityFeatureRendererRegistrationCallback;
import net.minecraft.client.renderer.entity.player.PlayerRenderer;
import net.minecraft.world.entity.LivingEntity;

import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/** Client-thread back appearance cache; wardrobe preview overrides never mutate saved state. */
@Environment(EnvType.CLIENT)
public final class BackSkinClient {
    private static final Map<UUID, String> EQUIPPED = new HashMap<>();
    private BackSkinClient() { }

    public static void register() {
        ClientPlayNetworking.registerGlobalReceiver(BackSkinNetwork.Appearance.TYPE, (p, ctx) -> ctx.client().execute(() ->
                applyAppearance(p.player(), p.skin())));
        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> EQUIPPED.clear());
        LivingEntityFeatureRendererRegistrationCallback.EVENT.register((type, renderer, helper, context) -> {
            if (renderer instanceof PlayerRenderer playerRenderer) helper.register(new BackSkinLayer(playerRenderer));
        });
    }

    static void applyAppearance(UUID playerId, String skin) {
        if (playerId == null) {
            return;
        }
        if (skin == null || skin.isEmpty()) {
            EQUIPPED.remove(playerId);
        } else {
            EQUIPPED.put(playerId, skin);
        }
    }

    static void clearForTests() {
        EQUIPPED.clear();
    }

    public static Optional<SkinDefinition> appearanceFor(LivingEntity player) {
        if (player == null) {
            return Optional.empty();
        }
        var preview = SkinPreviewContext.currentFor(player);
        if (preview != null) {
            if (preview.entry().startsWith("back/")) {
                // back/default intentionally resolves to empty, suppressing the worn cosmetic.
                return HabiSkinApi.fromEntry(preview.entry());
            }
            return HabiSkinApi.find("back", EQUIPPED.get(player.getUUID()));
        }
        return resolveAppearance(player.getUUID(), DisguiseIdentityBridge.Client.resolve(player));
    }

    static Optional<SkinDefinition> resolveAppearance(UUID subjectUuid, DisguiseIdentityBridge.Resolution identity) {
        DisguiseIdentityBridge.Resolution resolved =
                identity == null ? DisguiseIdentityBridge.Resolution.self() : identity;
        return switch (resolved.kind()) {
            case HIDDEN_ANONYMOUS -> Optional.empty();
            case DISGUISED_AS -> HabiSkinApi.find("back",
                    resolved.targetUuid() == null ? null : EQUIPPED.get(resolved.targetUuid()));
            case SELF -> HabiSkinApi.find("back", subjectUuid == null ? null : EQUIPPED.get(subjectUuid));
        };
    }
}
