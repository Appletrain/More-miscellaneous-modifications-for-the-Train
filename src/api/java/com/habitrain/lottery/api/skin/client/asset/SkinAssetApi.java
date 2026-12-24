package com.habitrain.lottery.api.skin.client.asset;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.habitrain.lottery.api.skin.HabiSkinApi;
import com.habitrain.lottery.api.skin.SkinDefinition;
import com.mojang.blaze3d.platform.NativeImage;
import net.fabricmc.api.EnvType;
import net.fabricmc.api.Environment;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.Resource;
import net.minecraft.server.packs.resources.ResourceManager;
import org.jetbrains.annotations.Nullable;

import java.io.IOException;
import java.io.InputStream;
import java.io.Reader;
import java.util.Collection;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Function;
import java.util.function.Predicate;

/**
 * Public client-side facade for the on-demand skin asset runtime ({@code SkinAssetRuntime}).
 *
 * <p>External skin addons (custom meshes, Bedrock rigs, baked text animations) register loaders
 * here during client initialization with zero Mixins. Standard Blockbench JSON skins are handled
 * automatically by the built-in loader.</p>
 */
@Environment(EnvType.CLIENT)
public final class SkinAssetApi {
    private SkinAssetApi() {
    }

    public record RegisteredLoader(String providerModId, Predicate<SkinDefinition> matcher, SkinAssetLoader<?> loader) {
        public RegisteredLoader {
            Objects.requireNonNull(providerModId, "providerModId");
            Objects.requireNonNull(matcher, "matcher");
            Objects.requireNonNull(loader, "loader");
        }
    }

    public record ModelPathResolver(String providerModId, Function<ResourceLocation, @Nullable ResourceLocation> resolver) {
        public ModelPathResolver {
            Objects.requireNonNull(providerModId, "providerModId");
            Objects.requireNonNull(resolver, "resolver");
        }
    }

    public interface Backend {
        ScopeToken acquireScope(AssetScopeKind kind, Collection<String> skinEntries);

        void releaseScope(ScopeToken token);

        <T extends ManagedSkinAsset> @Nullable T getIfReady(String skinEntry, Class<T> type);

        void requestLoad(String skinEntry, LoadPriority priority);

        boolean isOnDemandEnabled();

        AssetBudgetHints currentBudgetHints();

        @Nullable ResourceLocation resolveFlatIcon(String skinEntry);

        void recordDownsample(ResourceLocation texture, int fromW, int fromH, int toW, int toH);
    }

    private static final CopyOnWriteArrayList<RegisteredLoader> LOADERS = new CopyOnWriteArrayList<>();
    private static final CopyOnWriteArrayList<ModelPathResolver> MODEL_PATH_RESOLVERS = new CopyOnWriteArrayList<>();
    private static volatile @Nullable Backend backend;

    private static final ScopeToken NOOP_TOKEN = new ScopeToken() {
        @Override public AssetScopeKind kind() { return AssetScopeKind.DYNAMIC_WORLD; }
        @Override public boolean isReleased() { return true; }
        @Override public void release() { }
    };

    public static synchronized void install(Backend impl) {
        backend = Objects.requireNonNull(impl, "impl");
    }

    public static @Nullable Backend backend() {
        return backend;
    }

    /** Registers a custom asynchronous loader for skins matching {@code matcher}. */
    public static <T extends ManagedSkinAsset> void registerLoader(
            String providerModId,
            Predicate<SkinDefinition> matcher,
            SkinAssetLoader<T> loader) {
        LOADERS.add(new RegisteredLoader(providerModId, matcher, loader));
    }

    /**
     * Registers a custom JSON model resource path resolver (e.g. mapping a stubbed {@code hats:item/<id>}
     * to {@code hats:skin_models/<id>.json} for the built-in standalone JSON skin loader).
     */
    public static void registerModelPathResolver(
            String providerModId,
            Function<ResourceLocation, @Nullable ResourceLocation> resolver) {
        MODEL_PATH_RESOLVERS.add(new ModelPathResolver(providerModId, resolver));
    }

    public static List<RegisteredLoader> registeredLoaders() {
        return List.copyOf(LOADERS);
    }

    public static List<ModelPathResolver> modelPathResolvers() {
        return List.copyOf(MODEL_PATH_RESOLVERS);
    }

    public static @Nullable SkinAssetLoader<?> findCustomLoader(SkinDefinition definition) {
        if (definition == null) {
            return null;
        }
        for (RegisteredLoader entry : LOADERS) {
            if (entry.matcher().test(definition)) {
                return entry.loader();
            }
        }
        return null;
    }

    public static boolean hasCustomLoader(SkinDefinition definition) {
        return findCustomLoader(definition) != null;
    }

    public static ScopeToken acquireScope(AssetScopeKind kind, Collection<String> skinEntries) {
        Backend impl = backend;
        if (impl == null || kind == null || skinEntries == null || skinEntries.isEmpty()) {
            return NOOP_TOKEN;
        }
        return impl.acquireScope(kind, skinEntries);
    }

    public static void releaseScope(@Nullable ScopeToken token) {
        if (token == null || token == NOOP_TOKEN) {
            return;
        }
        Backend impl = backend;
        if (impl != null) {
            impl.releaseScope(token);
        } else {
            token.release();
        }
    }

    public static <T extends ManagedSkinAsset> @Nullable T getIfReady(String skinEntry, Class<T> type) {
        Backend impl = backend;
        if (impl == null || skinEntry == null || type == null) {
            return null;
        }
        return impl.getIfReady(skinEntry, type);
    }

    public static void requestLoad(String skinEntry, LoadPriority priority) {
        Backend impl = backend;
        if (impl == null || skinEntry == null || skinEntry.isBlank()) {
            return;
        }
        impl.requestLoad(skinEntry, priority == null ? LoadPriority.DYNAMIC : priority);
    }

    public static boolean isOnDemandEnabled() {
        Backend impl = backend;
        return impl != null && impl.isOnDemandEnabled();
    }

    public static AssetBudgetHints currentBudgetHints() {
        Backend impl = backend;
        if (impl != null) {
            return impl.currentBudgetHints();
        }
        long maxHeap = Runtime.getRuntime().maxMemory();
        boolean low = maxHeap <= 4L * 1024L * 1024L * 1024L;
        return new AssetBudgetHints(low ? 1024 : 2048, low);
    }

    /**
     * Resolves a lightweight 64x64 2D flat icon for {@code skinEntry} ({@code "<type>/<id>"}) using
     * the unified path {@code <ns>:textures/gui/skin_icons/<type>/<id>.png} with legacy fallback
     * {@code <ns>:textures/gui/hat_icons/<id>.png}.
     */
    public static @Nullable ResourceLocation resolveFlatIcon(String skinEntry) {
        Backend impl = backend;
        return impl == null ? null : impl.resolveFlatIcon(skinEntry);
    }

    /** Convenience overload resolving a flat icon by {@code (type, id)}. */
    public static @Nullable ResourceLocation resolveFlatIcon(String type, String id) {
        if (type == null || id == null || type.isBlank() || id.isBlank()) {
            return null;
        }
        return resolveFlatIcon(type + "/" + id);
    }

    /** Resolves canonical {@code "<type>/<id>"} entry from {@link HabiSkinApi} if registered. */
    public static Optional<SkinDefinition> findDefinition(String skinEntry) {
        return HabiSkinApi.fromEntry(skinEntry);
    }

    /**
     * Reads a standalone PNG texture on a background IO thread and automatically applies premultiplied-alpha
     * 2x2 box downsampling whenever the single-frame dimension exceeds {@link AssetBudgetHints#maxTextureSize()}.
     *
     * <p>Animated sprite strips ({@code .png.mcmeta}) are measured by single-frame dimensions and downsampled
     * frame-by-frame so adjacent animation frames never bleed into each other. Original {@link NativeImage}
     * buffers are always closed in a {@code finally} block to prevent off-heap memory leaks.</p>
     */
    public static NativeImage readAndScaleTexture(
            ResourceManager resources,
            ResourceLocation texture,
            AssetBudgetHints hints) throws IOException {
        Objects.requireNonNull(resources, "resources");
        Objects.requireNonNull(texture, "texture");
        int maxDim = hints == null ? 2048 : Math.max(64, hints.maxTextureSize());

        Resource resource = resources.getResourceOrThrow(texture);
        NativeImage image;
        try (InputStream stream = resource.open()) {
            image = NativeImage.read(stream);
        }

        int origW = image.getWidth();
        int origH = image.getHeight();
        int frameW = origW;
        int frameH = resolveSingleFrameHeight(resources, texture, origW, origH);

        if (Math.max(frameW, frameH) <= maxDim) {
            return image;
        }

        NativeImage current = image;
        boolean downsampled = false;
        try {
            while (Math.max(frameW, frameH) > maxDim
                    && current.getWidth() >= 32
                    && current.getHeight() >= 32
                    && frameW >= 16
                    && frameH >= 16) {
                NativeImage next = downsampleHalfPremul(current, frameH);
                current.close();
                current = next;
                frameW = Math.max(1, frameW / 2);
                frameH = Math.max(1, frameH / 2);
                downsampled = true;
            }
            if (downsampled) {
                Backend impl = backend;
                if (impl != null) {
                    impl.recordDownsample(texture, origW, origH, current.getWidth(), current.getHeight());
                }
            }
            return current;
        } catch (Throwable failure) {
            current.close();
            throw failure;
        }
    }

    /**
     * Pure premultiplied-alpha 2x2 box downsample on a {@link NativeImage}. Respects {@code frameHeight}
     * boundaries for vertical animation strips. Does not close {@code source}.
     */
    public static NativeImage downsampleHalfPremul(NativeImage source, int frameHeight) {
        int srcW = source.getWidth();
        int srcH = source.getHeight();
        int dstW = Math.max(1, srcW / 2);
        int effectiveFrameH = (frameHeight > 0 && frameHeight <= srcH && srcH % frameHeight == 0)
                ? frameHeight : srcH;
        int frameCount = Math.max(1, srcH / effectiveFrameH);
        int dstFrameH = Math.max(1, effectiveFrameH / 2);
        int dstH = dstFrameH * frameCount;

        NativeImage dst = new NativeImage(source.format(), dstW, dstH, false);
        try {
            for (int f = 0; f < frameCount; f++) {
                int srcBaseY = f * effectiveFrameH;
                int dstBaseY = f * dstFrameH;
                int maxSrcY = srcBaseY + effectiveFrameH - 1;
                for (int y = 0; y < dstFrameH; y++) {
                    int sy0 = Math.min(maxSrcY, srcBaseY + y * 2);
                    int sy1 = Math.min(maxSrcY, sy0 + 1);
                    for (int x = 0; x < dstW; x++) {
                        int sx0 = Math.min(srcW - 1, x * 2);
                        int sx1 = Math.min(srcW - 1, sx0 + 1);
                        int p00 = source.getPixelRGBA(sx0, sy0);
                        int p10 = source.getPixelRGBA(sx1, sy0);
                        int p01 = source.getPixelRGBA(sx0, sy1);
                        int p11 = source.getPixelRGBA(sx1, sy1);
                        dst.setPixelRGBA(x, dstBaseY + y, blend2x2PremulAbgr(p00, p10, p01, p11));
                    }
                }
            }
            return dst;
        } catch (Throwable failure) {
            dst.close();
            throw failure;
        }
    }

    /**
     * Pure pixel-array premultiplied-alpha 2x2 box downsample (ABGR layout matching {@link NativeImage}).
     * Exposed for headless unit tests without OpenGL/STB.
     */
    public static int[] downsamplePixels2x2Premul(int[] srcAbgr, int srcW, int srcH, int frameHeight) {
        int dstW = Math.max(1, srcW / 2);
        int effectiveFrameH = (frameHeight > 0 && frameHeight <= srcH && srcH % frameHeight == 0)
                ? frameHeight : srcH;
        int frameCount = Math.max(1, srcH / effectiveFrameH);
        int dstFrameH = Math.max(1, effectiveFrameH / 2);
        int dstH = dstFrameH * frameCount;
        int[] dst = new int[dstW * dstH];
        for (int f = 0; f < frameCount; f++) {
            int srcBaseY = f * effectiveFrameH;
            int dstBaseY = f * dstFrameH;
            int maxSrcY = srcBaseY + effectiveFrameH - 1;
            for (int y = 0; y < dstFrameH; y++) {
                int sy0 = Math.min(maxSrcY, srcBaseY + y * 2);
                int sy1 = Math.min(maxSrcY, sy0 + 1);
                for (int x = 0; x < dstW; x++) {
                    int sx0 = Math.min(srcW - 1, x * 2);
                    int sx1 = Math.min(srcW - 1, sx0 + 1);
                    int p00 = srcAbgr[sy0 * srcW + sx0];
                    int p10 = srcAbgr[sy0 * srcW + sx1];
                    int p01 = srcAbgr[sy1 * srcW + sx0];
                    int p11 = srcAbgr[sy1 * srcW + sx1];
                    dst[(dstBaseY + y) * dstW + x] = blend2x2PremulAbgr(p00, p10, p01, p11);
                }
            }
        }
        return dst;
    }

    /** Premultiplied-alpha 2x2 box average in NativeImage ABGR format (low byte = R, high byte = A). */
    public static int blend2x2PremulAbgr(int p00, int p10, int p01, int p11) {
        int a0 = (p00 >>> 24) & 0xFF;
        int a1 = (p10 >>> 24) & 0xFF;
        int a2 = (p01 >>> 24) & 0xFF;
        int a3 = (p11 >>> 24) & 0xFF;
        int sumA = a0 + a1 + a2 + a3;
        if (sumA == 0) {
            return 0;
        }
        int outA = (sumA + 2) >>> 2;
        int half = sumA >>> 1;
        int r = ((p00 & 0xFF) * a0 + (p10 & 0xFF) * a1 + (p01 & 0xFF) * a2 + (p11 & 0xFF) * a3 + half) / sumA;
        int g = (((p00 >>> 8) & 0xFF) * a0 + ((p10 >>> 8) & 0xFF) * a1
                + ((p01 >>> 8) & 0xFF) * a2 + ((p11 >>> 8) & 0xFF) * a3 + half) / sumA;
        int b = (((p00 >>> 16) & 0xFF) * a0 + ((p10 >>> 16) & 0xFF) * a1
                + ((p01 >>> 16) & 0xFF) * a2 + ((p11 >>> 16) & 0xFF) * a3 + half) / sumA;
        return (outA << 24) | ((b & 0xFF) << 16) | ((g & 0xFF) << 8) | (r & 0xFF);
    }

    public static int resolveSingleFrameHeight(
            ResourceManager resources,
            ResourceLocation texture,
            int imageW,
            int imageH) {
        if (imageH <= imageW) {
            return imageH;
        }
        ResourceLocation metaId = texture.withPath(texture.getPath() + ".mcmeta");
        Optional<Resource> metaRes = resources.getResource(metaId);
        if (metaRes.isEmpty()) {
            return imageH;
        }
        try (Reader reader = metaRes.get().openAsReader()) {
            JsonElement parsed = JsonParser.parseReader(reader);
            if (!parsed.isJsonObject()) {
                return imageH;
            }
            JsonObject root = parsed.getAsJsonObject();
            if (!root.has("animation") || !root.get("animation").isJsonObject()) {
                return imageH;
            }
            JsonObject anim = root.getAsJsonObject("animation");
            if (anim.has("height") && anim.get("height").isJsonPrimitive()) {
                int declaredH = anim.get("height").getAsInt();
                if (declaredH > 0 && declaredH <= imageH && imageH % declaredH == 0) {
                    return declaredH;
                }
            }
            if (anim.has("width") && anim.get("width").isJsonPrimitive()
                    && anim.has("height") && anim.get("height").isJsonPrimitive()) {
                int rw = anim.get("width").getAsInt();
                int rh = anim.get("height").getAsInt();
                if (rw > 0 && rh > 0) {
                    int scaledH = (int) Math.round((double) imageW * rh / rw);
                    if (scaledH > 0 && scaledH <= imageH && imageH % scaledH == 0) {
                        return scaledH;
                    }
                }
            }
            if (imageW > 0 && imageH % imageW == 0) {
                return imageW;
            }
        } catch (Exception ignored) {
            // Invalid mcmeta: treat as static image dimensions.
        }
        return imageH;
    }
}
