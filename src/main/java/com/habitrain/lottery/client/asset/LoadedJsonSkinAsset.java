package com.habitrain.lottery.client.asset;

import com.habitrain.lottery.api.skin.client.asset.ManagedSkinAsset;
import net.fabricmc.api.EnvType;
import net.fabricmc.api.Environment;
import net.minecraft.Util;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.block.model.ItemTransforms;
import net.minecraft.client.renderer.texture.TextureManager;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.phys.AABB;
import org.jetbrains.annotations.Nullable;

import java.util.List;

/**
 * Compact standalone representation of a loaded Blockbench/JSON skin asset (~1/3 the heap of vanilla
 * {@code BakedQuad} lists), sharing a single geometry array between base and {@code _in_hand} variants.
 */
@Environment(EnvType.CLIENT)
public final class LoadedJsonSkinAsset implements ManagedSkinAsset {

    /** Animation metadata parsed from a {@code .png.mcmeta} file. */
    public record AnimatedTexMeta(
            int frameCount,
            int[] frameIndices,
            int[] frameDurationsTicks,
            int totalDurationTicks,
            boolean interpolate) {

        public int currentFrameIndex() {
            if (frameCount <= 1 || frameIndices.length == 0) {
                return 0;
            }
            long ticks = Util.getMillis() / 50L;
            int mod = (int) (ticks % Math.max(1, totalDurationTicks));
            int acc = 0;
            for (int i = 0; i < frameDurationsTicks.length; i++) {
                acc += Math.max(1, frameDurationsTicks[i]);
                if (mod < acc) {
                    return Math.floorMod(frameIndices[i], frameCount);
                }
            }
            return Math.floorMod(frameIndices[0], frameCount);
        }
    }

    /**
     * Single texture batch of quads stored as a flat interleaved array:
     * 8 floats per vertex ({@code x, y, z, u, v, nx, ny, nz}), 4 vertices = 32 floats per quad.
     */
    public static final class TextureBatch {
        public static final int FLOATS_PER_VERTEX = 8;
        public static final int FLOATS_PER_QUAD = FLOATS_PER_VERTEX * 4;

        public final ResourceLocation gpuTextureId;
        public final boolean translucent;
        public final boolean emissive;
        public final @Nullable AnimatedTexMeta animMeta;
        public final float[] vertices;
        public final int quadCount;
        public final RenderType renderType;
        private @Nullable RenderType opacityTranslucentRenderType;

        public TextureBatch(
                ResourceLocation gpuTextureId,
                boolean translucent,
                boolean emissive,
                @Nullable AnimatedTexMeta animMeta,
                float[] vertices,
                int quadCount) {
            this.gpuTextureId = gpuTextureId;
            this.translucent = translucent;
            this.emissive = emissive;
            this.animMeta = animMeta;
            this.vertices = vertices;
            this.quadCount = quadCount;
            if (emissive) {
                this.renderType = RenderType.entityTranslucentEmissive(gpuTextureId);
            } else if (translucent) {
                this.renderType = com.habitrain.lottery.api.skin.client.asset.SkinRenderTypes
                        .entityTranslucentNoDepthWrite(gpuTextureId);
            } else {
                this.renderType = RenderType.entityCutoutNoCull(gpuTextureId);
            }
        }

        public RenderType renderTypeForOpacity(boolean forceTranslucent) {
            if (!forceTranslucent || emissive || translucent) {
                return renderType;
            }
            RenderType cached = opacityTranslucentRenderType;
            if (cached == null) {
                cached = com.habitrain.lottery.api.skin.client.asset.SkinRenderTypes
                        .entityTranslucentNoDepthWrite(gpuTextureId);
                opacityTranslucentRenderType = cached;
            }
            return cached;
        }

        public long estimatedHeapBytes() {
            return 96L + (long) vertices.length * 4L;
        }
    }

    private final ItemTransforms baseTransforms;
    private final @Nullable ItemTransforms inHandTransforms;
    private final boolean gui3d;
    private final boolean usesBlockLight;
    private final AABB localBounds;
    private final TextureBatch[] batches;
    private final @Nullable TextureBatch[] emissiveBatches;
    private final List<ResourceLocation> ownedTextures;
    private final SharedTexturePool texturePool;
    private final long vramBytes;
    private final long heapBytes;
    private volatile boolean unloaded;

    public LoadedJsonSkinAsset(
            ItemTransforms baseTransforms,
            @Nullable ItemTransforms inHandTransforms,
            boolean gui3d,
            boolean usesBlockLight,
            AABB localBounds,
            TextureBatch[] batches,
            @Nullable TextureBatch[] emissiveBatches,
            List<ResourceLocation> ownedTextures,
            SharedTexturePool texturePool,
            long vramBytes) {
        this.baseTransforms = baseTransforms == null ? ItemTransforms.NO_TRANSFORMS : baseTransforms;
        this.inHandTransforms = inHandTransforms;
        this.gui3d = gui3d;
        this.usesBlockLight = usesBlockLight;
        this.localBounds = localBounds == null ? new AABB(0, 0, 0, 1, 1, 1) : localBounds;
        this.batches = batches == null ? new TextureBatch[0] : batches;
        this.emissiveBatches = emissiveBatches;
        this.ownedTextures = ownedTextures == null ? List.of() : List.copyOf(ownedTextures);
        this.texturePool = texturePool;
        this.vramBytes = Math.max(0L, vramBytes);
        long heap = 256L;
        for (TextureBatch b : this.batches) {
            heap += b.estimatedHeapBytes();
        }
        if (this.emissiveBatches != null) {
            for (TextureBatch b : this.emissiveBatches) {
                heap += b.estimatedHeapBytes();
            }
        }
        this.heapBytes = heap;
    }

    public ItemTransforms transforms(boolean inHand) {
        return inHand && inHandTransforms != null ? inHandTransforms : baseTransforms;
    }

    public boolean isGui3d() {
        return gui3d;
    }

    public boolean usesBlockLight() {
        return usesBlockLight;
    }

    public AABB localBounds() {
        return localBounds;
    }

    public TextureBatch[] batches() {
        return batches;
    }

    public @Nullable TextureBatch[] emissiveBatches() {
        return emissiveBatches;
    }

    public SharedTexturePool texturePool() {
        return texturePool;
    }

    public boolean isUnloaded() {
        return unloaded;
    }

    @Override
    public long estimatedVramBytes() {
        return vramBytes;
    }

    @Override
    public long estimatedHeapBytes() {
        return heapBytes;
    }

    @Override
    public void unload(TextureManager textures) {
        if (unloaded) {
            return;
        }
        unloaded = true;
        if (texturePool != null) {
            for (ResourceLocation gpuId : ownedTextures) {
                texturePool.release(gpuId);
            }
        }
    }
}
