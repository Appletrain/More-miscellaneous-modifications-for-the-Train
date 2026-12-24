package com.habitrain.lottery.api.skin.client.asset;

import net.fabricmc.api.EnvType;
import net.fabricmc.api.Environment;
import net.minecraft.world.phys.AABB;
import org.jetbrains.annotations.Nullable;

/**
 * Optional interface implemented by lazy or custom {@code BakedModel} instances to expose precomputed
 * local-space bounds directly to 3D preview screens (such as {@code WarehouseScreen}), avoiding
 * expensive {@code BakedModel#getQuads} calls that would otherwise allocate thousands of throwaway quads.
 */
@Environment(EnvType.CLIENT)
public interface SkinBoundsProvider {
    /** Local-space bounding box in model coordinates (typically within [0, 1]^3), or {@code null} if unknown. */
    @Nullable
    AABB localBounds();
}
