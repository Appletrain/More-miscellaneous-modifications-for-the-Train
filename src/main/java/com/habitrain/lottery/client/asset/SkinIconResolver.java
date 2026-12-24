package com.habitrain.lottery.client.asset;

import com.habitrain.lottery.api.skin.HabiSkinApi;
import com.habitrain.lottery.api.skin.SkinDefinition;
import net.fabricmc.api.EnvType;
import net.fabricmc.api.Environment;
import net.minecraft.client.Minecraft;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.ResourceManager;
import org.jetbrains.annotations.Nullable;

import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Resolves offline-baked {@code 64x64} 2D flat skin icons across all 6 cosmetic categories using
 * the unified convention {@code <ns>:textures/gui/skin_icons/<type>/<id>.png}, with automatic
 * backward-compatible fallback to {@code <ns>:textures/gui/hat_icons/<id>.png}.
 *
 * <p>Each icon is a tiny 16 KiB RGBA texture; grid/reel screens use these icons directly and never
 * touch 3D models, Bedrock skeletons, or 2048x2048 textures while scrolling.</p>
 */
@Environment(EnvType.CLIENT)
public final class SkinIconResolver {
    private static final Optional<ResourceLocation> NONE = Optional.empty();
    private static final ConcurrentHashMap<String, Optional<ResourceLocation>> CACHE = new ConcurrentHashMap<>();

    private SkinIconResolver() {
    }

    public static void clearCache() {
        CACHE.clear();
    }

    public static @Nullable ResourceLocation resolve(String skinEntry) {
        if (skinEntry == null || skinEntry.isBlank() || skinEntry.endsWith("/default")) {
            return null;
        }
        return CACHE.computeIfAbsent(skinEntry, SkinIconResolver::probe).orElse(null);
    }

    public static @Nullable ResourceLocation resolve(String type, String id) {
        if (type == null || id == null || type.isBlank() || id.isBlank() || "default".equals(id)) {
            return null;
        }
        return resolve(type + "/" + id);
    }

    private static Optional<ResourceLocation> probe(String skinEntry) {
        Minecraft mc = Minecraft.getInstance();
        if (mc == null || mc.getResourceManager() == null) {
            return NONE;
        }
        ResourceManager resources = mc.getResourceManager();
        Optional<SkinDefinition> defOpt = HabiSkinApi.fromEntry(skinEntry);
        if (defOpt.isEmpty()) {
            return NONE;
        }
        SkinDefinition def = defOpt.get();
        String type = def.type();
        String id = def.id();
        String modelNs = def.model().getNamespace();

        // 1) Unified 64x64 path in the skin's model namespace
        ResourceLocation unified = ResourceLocation.tryBuild(
                modelNs, "textures/gui/skin_icons/" + type + "/" + id + ".png");
        if (unified != null && resources.getResource(unified).isPresent()) {
            return Optional.of(unified);
        }

        // 2) For pifu-mod weapon skins (model namespace = starrailexpress), also probe pifu namespace
        if ("starrailexpress".equals(modelNs) || "hats".equals(modelNs)) {
            ResourceLocation pifuUnified = ResourceLocation.tryBuild(
                    "pifu", "textures/gui/skin_icons/" + type + "/" + id + ".png");
            if (pifuUnified != null && resources.getResource(pifuUnified).isPresent()) {
                return Optional.of(pifuUnified);
            }
        }

        // 3) Legacy hat_icons/<id>.png fallback for existing hats
        if ("hat".equals(type)) {
            ResourceLocation legacyHat = ResourceLocation.tryBuild(
                    modelNs, "textures/gui/hat_icons/" + id + ".png");
            if (legacyHat != null && resources.getResource(legacyHat).isPresent()) {
                return Optional.of(legacyHat);
            }
        }

        return NONE;
    }
}
