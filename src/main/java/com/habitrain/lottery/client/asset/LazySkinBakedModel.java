package com.habitrain.lottery.client.asset;

import com.habitrain.lottery.api.skin.SkinDefinition;
import com.habitrain.lottery.api.skin.client.asset.LoadPriority;
import com.habitrain.lottery.api.skin.client.asset.SkinBoundsProvider;
import net.fabricmc.api.EnvType;
import net.fabricmc.api.Environment;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.renderer.block.model.ItemOverrides;
import net.minecraft.client.renderer.block.model.ItemTransforms;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.resources.model.BakedModel;
import net.minecraft.core.Direction;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import org.jetbrains.annotations.Nullable;

import java.util.List;

/**
 * Zero-bake proxy {@link BakedModel} handed out for on-demand skins.
 *
 * <p>Delegates display transforms and tight {@link AABB} bounds to the loaded {@link LoadedJsonSkinAsset}
 * once ready, and falls back gracefully to {@code fallback} while background decoding is in flight
 * (never blocks the render thread).</p>
 */
@Environment(EnvType.CLIENT)
public final class LazySkinBakedModel implements BakedModel, SkinBoundsProvider {
    private static final AABB UNIT_BOUNDS = new AABB(0.0, 0.0, 0.0, 1.0, 1.0, 1.0);

    private final String skinEntry;
    private final SkinDefinition definition;
    private final boolean inHand;
    private final BakedModel fallback;

    public LazySkinBakedModel(
            String skinEntry,
            SkinDefinition definition,
            boolean inHand,
            BakedModel fallback) {
        this.skinEntry = skinEntry;
        this.definition = definition;
        this.inHand = inHand;
        this.fallback = fallback;
    }

    public String skinEntry() {
        return skinEntry;
    }

    public SkinDefinition definition() {
        return definition;
    }

    public boolean inHand() {
        return inHand;
    }

    public BakedModel fallback() {
        return fallback;
    }

    public @Nullable LoadedJsonSkinAsset readyAsset() {
        LoadedJsonSkinAsset asset = SkinAssetRuntime.getIfReady(skinEntry, LoadedJsonSkinAsset.class);
        return asset != null && !asset.isUnloaded() ? asset : null;
    }

    @Override
    public AABB localBounds() {
        LoadedJsonSkinAsset asset = readyAsset();
        if (asset != null) {
            return asset.localBounds();
        }
        SkinAssetRuntime.requestLoad(skinEntry, LoadPriority.IMMEDIATE_PREVIEW);
        return UNIT_BOUNDS;
    }

    @Override
    public List<BakedQuad> getQuads(@Nullable BlockState state, @Nullable Direction direction, RandomSource random) {
        return fallback == null ? List.of() : fallback.getQuads(state, direction, random);
    }

    @Override
    public boolean useAmbientOcclusion() {
        return false;
    }

    @Override
    public boolean isGui3d() {
        LoadedJsonSkinAsset asset = readyAsset();
        return asset != null ? asset.isGui3d() : (fallback != null && fallback.isGui3d());
    }

    @Override
    public boolean usesBlockLight() {
        LoadedJsonSkinAsset asset = readyAsset();
        return asset != null ? asset.usesBlockLight() : (fallback != null && fallback.usesBlockLight());
    }

    @Override
    public boolean isCustomRenderer() {
        return false;
    }

    @Override
    public TextureAtlasSprite getParticleIcon() {
        return fallback == null ? null : fallback.getParticleIcon();
    }

    @Override
    public ItemTransforms getTransforms() {
        LoadedJsonSkinAsset asset = readyAsset();
        if (asset != null) {
            return asset.transforms(inHand);
        }
        return fallback == null ? ItemTransforms.NO_TRANSFORMS : fallback.getTransforms();
    }

    @Override
    public ItemOverrides getOverrides() {
        return fallback == null ? ItemOverrides.EMPTY : fallback.getOverrides();
    }
}
