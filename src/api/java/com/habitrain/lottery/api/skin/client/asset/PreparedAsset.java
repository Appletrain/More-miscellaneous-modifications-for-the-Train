package com.habitrain.lottery.api.skin.client.asset;

import net.fabricmc.api.EnvType;
import net.fabricmc.api.Environment;
import net.minecraft.client.renderer.texture.TextureManager;

/**
 * Background-decoded intermediate asset waiting to upload its textures on the render thread within
 * the per-frame budget.
 */
@Environment(EnvType.CLIENT)
public interface PreparedAsset<T extends ManagedSkinAsset> extends AutoCloseable {
    /**
     * Executed on the client render thread within the frame budget to upload standalone GPU textures
     * and materialize the ready runtime asset.
     */
    T commitOnRenderThread(TextureManager textures);

    /** Estimated pixel upload size in bytes, used by the frame-budget uploader to throttle uploads. */
    long estimatedUploadBytes();

    /**
     * Releases any off-heap {@code NativeImage} or staging buffers if this prepared asset is cancelled,
     * superseded by a generation change, or fails before commit. Must be idempotent.
     */
    @Override
    void close();
}
