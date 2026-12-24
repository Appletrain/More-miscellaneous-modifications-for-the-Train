package com.habitrain.lottery.api.skin.client.asset;

import net.fabricmc.api.EnvType;
import net.fabricmc.api.Environment;
import net.minecraft.client.renderer.texture.TextureManager;

/** Runtime handle for a loaded skin asset managed by {@link SkinAssetApi}. */
@Environment(EnvType.CLIENT)
public interface ManagedSkinAsset {
    /** Estimated GPU texture memory held by this asset, in bytes. */
    long estimatedVramBytes();

    /** Estimated JVM heap memory held by geometry/animation caches in this asset, in bytes. */
    long estimatedHeapBytes();

    /**
     * Called on the render thread when this asset is evicted, disconnected, or superseded by a reload.
     * Implementations must release owned GPU textures via {@code textures.release(...)} (or shared handles)
     * and clear internal geometry/pose caches.
     */
    void unload(TextureManager textures);
}
