package com.habitrain.lottery.api.skin.client.asset;

import net.fabricmc.api.EnvType;
import net.fabricmc.api.Environment;
import net.minecraft.server.packs.resources.ResourceManager;

import java.io.IOException;

/**
 * Pluggable asynchronous loader for custom-mesh / skeletal skin addons.
 * Standard Blockbench JSON skins do not need to implement this; they are handled by the built-in loader.
 */
@Environment(EnvType.CLIENT)
@FunctionalInterface
public interface SkinAssetLoader<T extends ManagedSkinAsset> {
    /**
     * Executed on a background IO worker thread. Reads JSON/geometry/animation/PNG resources
     * (honoring {@link AssetBudgetHints#maxTextureSize()}). Must NEVER call OpenGL or {@code TextureManager}.
     */
    PreparedAsset<T> prepareAsync(SkinAssetKey key, ResourceManager resources, AssetBudgetHints hints) throws IOException;
}
