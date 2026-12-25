package com.habitrain.lottery.api.skin.client.asset;

import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.VertexFormat;
import net.fabricmc.api.EnvType;
import net.fabricmc.api.Environment;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderStateShard;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.resources.ResourceLocation;
import org.jetbrains.annotations.Nullable;

/**
 * Shared render types and opacity-buffer contract for standalone on-demand skin meshes.
 *
 * <p>Extends {@link RenderStateShard} purely to access vanilla protected state shards with zero
 * Mixins or AccessWideners; keeps no static {@link RenderType} fields so headless classloading
 * stays side-effect free.</p>
 */
@Environment(EnvType.CLIENT)
public final class SkinRenderTypes extends RenderStateShard {
    /** Alpha threshold matching vanilla entity_cutout / entity_translucent fragment discard (0.1 * 255 ≈ 25.5). */
    public static final int VISIBLE_ALPHA_THRESHOLD = 26;
    public static final String TRANSLUCENT_NO_DEPTH_WRITE_NAME = "habitrain_skin_translucent_no_depth_write";

    private SkinRenderTypes() {
        super("habitrain_skin_render_types", () -> { }, () -> { });
    }

    /**
     * MultiBufferSource wrapper carrying an overall opacity multiplier (e.g. semi-visible invisible
     * teammates at 0.15 alpha). Standalone skin renderers switch opaque cutout batches to
     * {@link #entityTranslucentNoDepthWrite(ResourceLocation)} when {@code skinOpacity() < 1.0F}
     * so standalone dynamic textures keep their own UVs instead of being redirected to BLOCK_ATLAS.
     */
    public interface OpacityAwareBufferSource extends MultiBufferSource {
        float skinOpacity();
    }

    /**
     * Creates a translucent entity {@link RenderType} with depth testing enabled ({@code LEQUAL})
     * and depth buffer writes disabled ({@code COLOR_WRITE}).
     *
     * <p>Prevents semi-transparent cosmetic faces (e.g. tinted glasses) from writing near depth
     * into {@code MAIN_TARGET} and culling the wearer's own face or entities behind them under
     * Iris / ImmediatelyFast deferred batching. Callers should retain the returned instance on
     * the loaded skin batch so it is GC'd when the dynamic texture is unloaded.</p>
     */
    public static RenderType entityTranslucentNoDepthWrite(ResourceLocation texture) {
        RenderType.CompositeState state = RenderType.CompositeState.builder()
                .setShaderState(RENDERTYPE_ENTITY_TRANSLUCENT_SHADER)
                .setTextureState(new TextureStateShard(texture, false, false))
                .setTransparencyState(TRANSLUCENT_TRANSPARENCY)
                .setCullState(NO_CULL)
                .setLightmapState(LIGHTMAP)
                .setOverlayState(OVERLAY)
                .setDepthTestState(LEQUAL_DEPTH_TEST)
                .setWriteMaskState(COLOR_WRITE)
                .createCompositeState(true);
        return RenderType.create(
                TRANSLUCENT_NO_DEPTH_WRITE_NAME,
                DefaultVertexFormat.NEW_ENTITY,
                VertexFormat.Mode.QUADS,
                1536,
                true,
                true,
                state);
    }

    /**
     * Returns true if {@code type} is already a standalone-texture translucent/emissive render type
     * that should preserve its own dynamic texture binding inside opacity-wrapping buffer sources.
     */
    public static boolean isStandaloneTranslucentRenderType(@Nullable RenderType type) {
        if (type == null) {
            return false;
        }
        String desc = type.toString();
        return desc.contains(TRANSLUCENT_NO_DEPTH_WRITE_NAME)
                || desc.contains("entity_translucent_emissive");
    }

    /**
     * Scans {@code image} for any pixel with visible partial alpha ({@code 26 <= alpha <= 254}).
     */
    public static boolean hasVisiblePartialAlpha(@Nullable NativeImage image) {
        if (image == null) {
            return false;
        }
        int w = image.getWidth();
        int h = image.getHeight();
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                int a = (image.getPixelRGBA(x, y) >>> 24) & 0xFF;
                if (a >= VISIBLE_ALPHA_THRESHOLD && a < 255) {
                    return true;
                }
            }
        }
        return false;
    }
}
