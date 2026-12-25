package com.habitrain.lottery.client.asset;

import com.habitrain.lottery.api.skin.client.CustomSkinRenderPipeline;
import com.habitrain.lottery.api.skin.client.asset.LoadPriority;
import com.habitrain.lottery.api.skin.client.asset.SkinBoundsProvider;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.fabricmc.api.EnvType;
import net.fabricmc.api.Environment;
import net.fabricmc.fabric.api.renderer.v1.model.WrapperBakedModel;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.resources.model.BakedModel;
import org.jetbrains.annotations.Nullable;
import org.joml.Matrix4f;
import org.joml.Vector3f;

/**
 * Unified standalone renderer plugged into {@link CustomSkinRenderPipeline#MESH}.
 *
 * <p>Unwraps {@link WrapperBakedModel} chains (such as {@code SkinAnimationModels.AnimatedBakedModel})
 * to find a {@link LazySkinBakedModel}, submits standalone cutout/translucent/emissive batches to
 * standard Minecraft {@link MultiBufferSource} (100% compatible with Sodium and Iris shaders), and
 * gracefully falls back to the vanilla model while background decoding is in flight.</p>
 */
@Environment(EnvType.CLIENT)
public final class StandaloneSkinRenderer {
    private static final int MAX_UNWRAP_DEPTH = 16;
    private static final ThreadLocal<Vector3f> NORMAL_SCRATCH = ThreadLocal.withInitial(Vector3f::new);

    private StandaloneSkinRenderer() {
    }

    public static void register() {
        CustomSkinRenderPipeline.MESH.register(StandaloneSkinRenderer::tryRender);
    }

    public static boolean tryRender(
            BakedModel model,
            PoseStack poses,
            MultiBufferSource buffers,
            int light,
            int overlay) {
        LazySkinBakedModel lazy = unwrapLazy(model);
        if (lazy == null) {
            return false;
        }
        LoadedJsonSkinAsset asset = lazy.readyAsset();
        if (asset == null) {
            // Non-blocking fallback: trigger async background load and let vanilla render placeholder this frame.
            SkinAssetRuntime.requestLoad(lazy.skinEntry(), LoadPriority.DYNAMIC);
            return false;
        }

        renderAsset(asset, poses, buffers, light, overlay);
        return true;
    }

    public static void renderAsset(
            LoadedJsonSkinAsset asset,
            PoseStack poses,
            MultiBufferSource buffers,
            int light,
            int overlay) {
        PoseStack.Pose pose = poses.last();
        Matrix4f matrix = pose.pose();
        Vector3f normalScratch = NORMAL_SCRATCH.get();
        SharedTexturePool pool = asset.texturePool();

        emitBatches(asset.batches(), pool, buffers, pose, matrix, normalScratch, light, overlay);
        LoadedJsonSkinAsset.TextureBatch[] emissives = asset.emissiveBatches();
        if (emissives != null && emissives.length > 0) {
            emitBatches(emissives, pool, buffers, pose, matrix, normalScratch, LightTexture.FULL_BRIGHT, overlay);
        }
    }

    private static void emitBatches(
            LoadedJsonSkinAsset.TextureBatch[] batches,
            SharedTexturePool pool,
            MultiBufferSource buffers,
            PoseStack.Pose pose,
            Matrix4f matrix,
            Vector3f normalScratch,
            int light,
            int overlay) {
        boolean forceTranslucent = buffers instanceof com.habitrain.lottery.api.skin.client.asset.SkinRenderTypes.OpacityAwareBufferSource aware
                && aware.skinOpacity() < 1.0F;
        for (LoadedJsonSkinAsset.TextureBatch batch : batches) {
            if (batch.quadCount <= 0) {
                continue;
            }
            float vScale = 1.0F;
            float vOffset = 0.0F;
            LoadedJsonSkinAsset.AnimatedTexMeta anim = batch.animMeta;
            if (anim != null && anim.frameCount() > 1) {
                if (anim.interpolate()) {
                    // On-demand single-frame interpolation: updates GPU subimage only when phase changes.
                    OnDemandAnimatedTexture animTex = pool == null ? null : pool.getAnimated(batch.gpuTextureId);
                    if (animTex != null) {
                        animTex.updateForCurrentTime();
                    }
                } else {
                    // Non-interpolated frame strip: zero-copy UV vertical slice mapping.
                    int frameIdx = anim.currentFrameIndex();
                    vScale = 1.0F / anim.frameCount();
                    vOffset = frameIdx * vScale;
                }
            }

            VertexConsumer consumer = buffers.getBuffer(batch.renderTypeForOpacity(forceTranslucent));
            float[] v = batch.vertices;
            int totalVerts = batch.quadCount * 4;
            for (int i = 0; i < totalVerts; i++) {
                int o = i * LoadedJsonSkinAsset.TextureBatch.FLOATS_PER_VERTEX;
                pose.transformNormal(v[o + 5], v[o + 6], v[o + 7], normalScratch);
                consumer.addVertex(matrix, v[o], v[o + 1], v[o + 2])
                        .setColor(-1)
                        .setUv(v[o + 3], v[o + 4] * vScale + vOffset)
                        .setOverlay(overlay)
                        .setLight(light)
                        .setNormal(normalScratch.x, normalScratch.y, normalScratch.z);
            }
        }
    }

    public static @Nullable LazySkinBakedModel unwrapLazy(@Nullable BakedModel model) {
        BakedModel current = model;
        for (int depth = 0; depth < MAX_UNWRAP_DEPTH && current != null; depth++) {
            if (current instanceof LazySkinBakedModel lazy) {
                return lazy;
            }
            if (current instanceof WrapperBakedModel wrapper) {
                BakedModel next = wrapper.getWrappedModel();
                if (next == current) {
                    return null;
                }
                current = next;
            } else {
                return null;
            }
        }
        return null;
    }

    public static @Nullable SkinBoundsProvider unwrapBoundsProvider(@Nullable BakedModel model) {
        BakedModel current = model;
        for (int depth = 0; depth < MAX_UNWRAP_DEPTH && current != null; depth++) {
            if (current instanceof SkinBoundsProvider provider) {
                return provider;
            }
            if (current instanceof WrapperBakedModel wrapper) {
                BakedModel next = wrapper.getWrappedModel();
                if (next == current) {
                    return null;
                }
                current = next;
            } else {
                return null;
            }
        }
        return null;
    }
}
