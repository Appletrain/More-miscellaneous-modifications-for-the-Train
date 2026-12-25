package com.habitrain.lottery.client.asset;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.habitrain.lottery.api.skin.SkinDefinition;
import com.habitrain.lottery.api.skin.client.asset.AssetBudgetHints;
import com.habitrain.lottery.api.skin.client.asset.PreparedAsset;
import com.habitrain.lottery.api.skin.client.asset.SkinAssetApi;
import com.habitrain.lottery.api.skin.client.asset.SkinAssetKey;
import com.habitrain.lottery.api.skin.client.asset.SkinAssetLoader;
import com.mojang.blaze3d.platform.NativeImage;
import net.fabricmc.api.EnvType;
import net.fabricmc.api.Environment;
import net.minecraft.client.renderer.block.model.ItemTransform;
import net.minecraft.client.renderer.block.model.ItemTransforms;
import net.minecraft.client.renderer.texture.TextureManager;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.Resource;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.AABB;
import org.jetbrains.annotations.Nullable;
import org.joml.Vector3f;

import java.io.IOException;
import java.io.Reader;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Built-in asynchronous loader for standard Blockbench / vanilla JSON skin models.
 *
 * <p>Runs completely off the render thread in {@link #prepareAsync}:</p>
 * <ul>
 *   <li>Resolves parent chains (including stub redirection to {@code skin_models/} and custom resolvers);</li>
 *   <li>Supports 3D Blockbench elements (including arbitrary multi-axis Euler rotations and out-of-bounds
 *       coordinates) as well as 2D {@code item/generated} / {@code item/handheld} pixel-extruded icons;</li>
 *   <li>Shares a single geometry buffer between base and {@code _in_hand} variants when {@code _in_hand}
 *       only overrides {@code display};</li>
 *   <li>Auto-detects sibling {@code <tex>_e.png} emissive textures and {@code .png.mcmeta} animations
 *       (zero-copy UV offset for non-interpolated strips; on-demand single-frame interpolation for
 *       {@code interpolate: true});</li>
 *   <li>Computes tight local {@link AABB} bounds once for {@code WarehouseScreen} and guarantees off-heap
 *       {@link NativeImage} cleanup on cancellation/failure.</li>
 * </ul>
 */
@Environment(EnvType.CLIENT)
public final class StandaloneJsonSkinLoader implements SkinAssetLoader<LoadedJsonSkinAsset> {
    private static final int NORTH = 0, SOUTH = 1, WEST = 2, EAST = 3, UP = 4, DOWN = 5;
    private static final int MAX_PARENT_DEPTH = 16;
    private static final int MAX_TEX_VAR_DEPTH = 16;
    private static final String SKIN_STUB_SUFFIX = "skin_stub";
    private static final float[] NO_ORIGIN = {0.0F, 0.0F, 0.0F};

    private final SharedTexturePool texturePool;

    public StandaloneJsonSkinLoader(SharedTexturePool texturePool) {
        this.texturePool = texturePool;
    }

    @Override
    public PreparedAsset<LoadedJsonSkinAsset> prepareAsync(
            SkinAssetKey key,
            ResourceManager resources,
            AssetBudgetHints hints) throws IOException {
        SkinDefinition def = key.definition();
        ResourceLocation baseModelId = def.model();
        ResolvedModel baseModel = loadMergedModel(resources, baseModelId);
        if (baseModel == null && def.usesDefaultModel()) {
            ResourceLocation legacy = def.legacyModel(false);
            if (legacy != null) {
                baseModel = loadMergedModel(resources, legacy);
            }
        }
        if (baseModel == null) {
            return null;
        }

        // Optional _in_hand display override (weapon categories only; shares base geometry & textures).
        ItemTransforms inHandTransforms = null;
        if (!"hat".equals(def.type()) && !"back".equals(def.type())) {
            ResolvedModel handModel = loadMergedModel(resources, def.model(true));
            if (handModel == null && def.usesDefaultModel()) {
                ResourceLocation legacyHand = def.legacyModel(true);
                if (legacyHand != null) {
                    handModel = loadMergedModel(resources, legacyHand);
                }
            }
            if (handModel != null && handModel.hasDisplay) {
                inHandTransforms = handModel.transforms;
            }
        }

        // Accumulate vertices per source texture PNG split by per-face alpha classification.
        Map<ResourceLocation, FloatBufferBuilder> byTextureCutout = new LinkedHashMap<>();
        Map<ResourceLocation, FloatBufferBuilder> byTextureTranslucent = new LinkedHashMap<>();
        Set<ResourceLocation> orderedTextures = new LinkedHashSet<>();
        Set<ResourceLocation> missingTextures = new HashSet<>();
        float[] bounds = {
                Float.POSITIVE_INFINITY, Float.POSITIVE_INFINITY, Float.POSITIVE_INFINITY,
                Float.NEGATIVE_INFINITY, Float.NEGATIVE_INFINITY, Float.NEGATIVE_INFINITY
        };

        boolean generated2d = false;
        Map<ResourceLocation, DecodedTexture> decodedTextures = new LinkedHashMap<>();

        try {
            if (!baseModel.elements.isEmpty()) {
                for (ParsedElement elem : baseModel.elements) {
                    emitElementQuads(
                            elem, baseModel.textures, resources, hints,
                            decodedTextures, missingTextures,
                            byTextureCutout, byTextureTranslucent, orderedTextures, bounds);
                }
            } else if (baseModel.isGenerated2d) {
                generated2d = true;
                ResourceLocation layer0 = resolveTextureVar("layer0", baseModel.textures);
                if (layer0 != null) {
                    ResourceLocation pngId = toPngResource(layer0);
                    DecodedTexture decoded = getOrDecodeTexture(resources, pngId, hints, decodedTextures, missingTextures);
                    if (decoded != null) {
                        Map<ResourceLocation, FloatBufferBuilder> targetMap =
                                decoded.translucent ? byTextureTranslucent : byTextureCutout;
                        FloatBufferBuilder builder = targetMap.computeIfAbsent(pngId, k -> new FloatBufferBuilder());
                        emitGenerated2dItemQuads(decoded, builder, bounds);
                        orderedTextures.add(pngId);
                    }
                }
            }

            // Build batches in strict Cutout -> Translucent (no depth write) -> Emissive order.
            List<PreparedBatch> preparedCutouts = new ArrayList<>();
            List<PreparedBatch> preparedTranslucents = new ArrayList<>();
            List<PreparedBatch> preparedEmissives = new ArrayList<>();

            for (ResourceLocation pngId : orderedTextures) {
                DecodedTexture decoded = decodedTextures.get(pngId);
                if (decoded == null) {
                    continue;
                }
                FloatBufferBuilder cutoutBuilder = byTextureCutout.get(pngId);
                FloatBufferBuilder translucentBuilder = byTextureTranslucent.get(pngId);
                float[] cutoutVerts = (cutoutBuilder != null && cutoutBuilder.quadCount() > 0)
                        ? cutoutBuilder.toArray() : null;
                float[] translucentVerts = (translucentBuilder != null && translucentBuilder.quadCount() > 0)
                        ? translucentBuilder.toArray() : null;
                if (cutoutVerts == null && translucentVerts == null) {
                    continue;
                }
                if (cutoutVerts != null) {
                    preparedCutouts.add(new PreparedBatch(
                            pngId, decoded, cutoutVerts, cutoutBuilder.quadCount(), false, false));
                }
                if (translucentVerts != null) {
                    preparedTranslucents.add(new PreparedBatch(
                            pngId, decoded, translucentVerts, translucentBuilder.quadCount(), true, false));
                }

                // Auto-detect sibling <tex>_e.png emissive overlay (covers 66 emissive hats without Continuity).
                ResourceLocation emissivePng = toEmissivePng(pngId);
                if (emissivePng != null && resources.getResource(emissivePng).isPresent()) {
                    DecodedTexture emissiveDecoded = getOrDecodeTexture(
                            resources, emissivePng, hints, decodedTextures, missingTextures);
                    if (emissiveDecoded != null) {
                        float[] emissiveVerts;
                        int emissiveQuads;
                        if (cutoutVerts != null && translucentVerts != null) {
                            emissiveVerts = new float[cutoutVerts.length + translucentVerts.length];
                            System.arraycopy(cutoutVerts, 0, emissiveVerts, 0, cutoutVerts.length);
                            System.arraycopy(translucentVerts, 0, emissiveVerts, cutoutVerts.length, translucentVerts.length);
                            emissiveQuads = cutoutBuilder.quadCount() + translucentBuilder.quadCount();
                        } else if (cutoutVerts != null) {
                            emissiveVerts = cutoutVerts;
                            emissiveQuads = cutoutBuilder.quadCount();
                        } else {
                            emissiveVerts = translucentVerts;
                            emissiveQuads = translucentBuilder.quadCount();
                        }
                        preparedEmissives.add(new PreparedBatch(
                                emissivePng, emissiveDecoded, emissiveVerts, emissiveQuads, true, true));
                    }
                }
            }

            List<PreparedBatch> preparedBatches = new ArrayList<>(preparedCutouts.size() + preparedTranslucents.size());
            preparedBatches.addAll(preparedCutouts);
            preparedBatches.addAll(preparedTranslucents);

            if (preparedBatches.isEmpty()) {
                closeDecoded(decodedTextures.values());
                return null;
            }

            AABB localBounds = bounds[0] == Float.POSITIVE_INFINITY
                    ? new AABB(0, 0, 0, 1, 1, 1)
                    : new AABB(bounds[0], bounds[1], bounds[2], bounds[3], bounds[4], bounds[5]);

            long uploadBytes = 0L;
            for (DecodedTexture tex : decodedTextures.values()) {
                uploadBytes += tex.uploadBytes();
            }

            return new PreparedJsonSkinAsset(
                    baseModel.transforms,
                    inHandTransforms,
                    !generated2d,
                    baseModel.usesBlockLight,
                    localBounds,
                    decodedTextures,
                    preparedBatches,
                    preparedEmissives,
                    texturePool,
                    uploadBytes);
        } catch (Throwable failure) {
            closeDecoded(decodedTextures.values());
            if (failure instanceof IOException io) {
                throw io;
            }
            throw new IOException("Failed preparing standalone JSON skin " + key.skinEntry(), failure);
        }
    }

    /** Quickly checks whether a JSON resource exists for {@code definition} without baking anything. */
    public static boolean hasJsonModelResource(ResourceManager resources, SkinDefinition definition) {
        if (resources == null || definition == null) {
            return false;
        }
        if (resolveModelJsonResource(resources, definition.model()) != null) {
            return true;
        }
        if (definition.usesDefaultModel()) {
            ResourceLocation legacy = definition.legacyModel(false);
            return legacy != null && resolveModelJsonResource(resources, legacy) != null;
        }
        return false;
    }

    private static @Nullable ResourceLocation resolveModelJsonResource(
            ResourceManager resources,
            @Nullable ResourceLocation modelId) {
        if (modelId == null) {
            return null;
        }
        for (SkinAssetApi.ModelPathResolver entry : SkinAssetApi.modelPathResolvers()) {
            ResourceLocation override = entry.resolver().apply(modelId);
            if (override != null && resources.getResource(override).isPresent()) {
                return override;
            }
        }
        // Check migrated skin_models/ first if standard model is a stub or absent.
        ResourceLocation standard = modelId.withPath("models/" + modelId.getPath() + ".json");
        ResourceLocation migrated = toSkinModelsPath(modelId);
        if (migrated != null && resources.getResource(migrated).isPresent()) {
            return migrated;
        }
        if (resources.getResource(standard).isPresent()) {
            return standard;
        }
        return null;
    }

    private static @Nullable ResourceLocation toSkinModelsPath(ResourceLocation modelId) {
        String path = modelId.getPath();
        if (path.startsWith("item/")) {
            return ResourceLocation.tryBuild(modelId.getNamespace(), "skin_models/" + path.substring("item/".length()) + ".json");
        }
        return ResourceLocation.tryBuild(modelId.getNamespace(), "skin_models/" + path + ".json");
    }

    private static @Nullable ResolvedModel loadMergedModel(ResourceManager resources, @Nullable ResourceLocation modelId) {
        if (modelId == null) {
            return null;
        }
        List<JsonObject> chain = new ArrayList<>();
        ResourceLocation current = modelId;
        boolean isGenerated2d = false;
        for (int depth = 0; depth < MAX_PARENT_DEPTH && current != null; depth++) {
            String fullPath = current.toString();
            if ("minecraft:item/generated".equals(fullPath) || "item/generated".equals(current.getPath())
                    || "minecraft:item/handheld".equals(fullPath) || "item/handheld".equals(current.getPath())
                    || "minecraft:builtin/generated".equals(fullPath)) {
                isGenerated2d = true;
                // Keep walking vanilla handheld parent if resource exists so we inherit standard display transforms.
            }
            ResourceLocation resLoc = resolveModelJsonResource(resources, current);
            if (resLoc == null) {
                break;
            }
            Optional<Resource> res = resources.getResource(resLoc);
            if (res.isEmpty()) {
                break;
            }
            JsonObject obj;
            try (Reader reader = res.get().openAsReader()) {
                JsonElement parsed = JsonParser.parseReader(reader);
                if (!parsed.isJsonObject()) {
                    break;
                }
                obj = parsed.getAsJsonObject();
            } catch (Exception e) {
                break;
            }
            chain.add(obj);
            if (obj.has("parent") && obj.get("parent").isJsonPrimitive()) {
                String parentRaw = obj.get("parent").getAsString();
                if (parentRaw.endsWith(SKIN_STUB_SUFFIX)) {
                    // Stub model; if a migrated skin_models file existed we already opened it above.
                    break;
                }
                if ("builtin/entity".equals(parentRaw) || "minecraft:builtin/entity".equals(parentRaw)) {
                    break;
                }
                current = parseModelRef(parentRaw);
            } else {
                current = null;
            }
        }
        if (chain.isEmpty()) {
            return null;
        }

        // Merge from root parent down to child so child overrides parent.
        Map<String, String> textures = new HashMap<>();
        JsonObject displayMerged = new JsonObject();
        List<ParsedElement> elements = List.of();
        boolean usesBlockLight = true;
        boolean hasDisplay = false;

        for (int i = chain.size() - 1; i >= 0; i--) {
            JsonObject obj = chain.get(i);
            if (obj.has("gui_light") && obj.get("gui_light").isJsonPrimitive()) {
                usesBlockLight = !"front".equalsIgnoreCase(obj.get("gui_light").getAsString());
            }
            if (obj.has("textures") && obj.get("textures").isJsonObject()) {
                for (Map.Entry<String, JsonElement> e : obj.getAsJsonObject("textures").entrySet()) {
                    if (e.getValue().isJsonPrimitive()) {
                        textures.put(e.getKey(), e.getValue().getAsString());
                    }
                }
            }
            if (obj.has("display") && obj.get("display").isJsonObject()) {
                hasDisplay = true;
                for (Map.Entry<String, JsonElement> e : obj.getAsJsonObject("display").entrySet()) {
                    displayMerged.add(e.getKey(), e.getValue());
                }
            }
            if (obj.has("elements") && obj.get("elements").isJsonArray()) {
                elements = parseElements(obj.getAsJsonArray("elements"));
            }
        }

        ItemTransforms transforms = parseItemTransforms(displayMerged);
        return new ResolvedModel(textures, transforms, hasDisplay, usesBlockLight, isGenerated2d, elements);
    }

    private static @Nullable ResourceLocation parseModelRef(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        return raw.indexOf(':') >= 0
                ? ResourceLocation.tryParse(raw)
                : ResourceLocation.tryBuild("minecraft", raw);
    }

    private static List<ParsedElement> parseElements(JsonArray array) {
        List<ParsedElement> out = new ArrayList<>(array.size());
        for (JsonElement raw : array) {
            if (!raw.isJsonObject()) {
                continue;
            }
            JsonObject obj = raw.getAsJsonObject();
            float[] from = readFloat3(obj.get("from"), 0.0F);
            float[] to = readFloat3(obj.get("to"), 16.0F);
            float[] rotation = {0.0F, 0.0F, 0.0F};
            float[] origin = {8.0F, 8.0F, 8.0F};
            boolean rescale = false;
            int singleAxis = -1;
            float singleAngle = 0.0F;

            JsonElement rotEl = obj.get("rotation");
            if (rotEl != null && rotEl.isJsonObject()) {
                JsonObject rotObj = rotEl.getAsJsonObject();
                if (rotObj.has("x") || rotObj.has("y") || rotObj.has("z")) {
                    rotation[0] = readFloat(rotObj.get("x"), 0.0F);
                    rotation[1] = readFloat(rotObj.get("y"), 0.0F);
                    rotation[2] = readFloat(rotObj.get("z"), 0.0F);
                } else if (rotObj.has("angle")) {
                    singleAngle = readFloat(rotObj.get("angle"), 0.0F);
                    String axis = rotObj.has("axis") && rotObj.get("axis").isJsonPrimitive()
                            ? rotObj.get("axis").getAsString().toLowerCase(Locale.ROOT) : "y";
                    switch (axis) {
                        case "x" -> { rotation[0] = singleAngle; singleAxis = 0; }
                        case "z" -> { rotation[2] = singleAngle; singleAxis = 2; }
                        default -> { rotation[1] = singleAngle; singleAxis = 1; }
                    }
                }
                if (rotObj.has("origin")) {
                    origin = readFloat3(rotObj.get("origin"), 8.0F);
                }
                if (rotObj.has("rescale") && rotObj.get("rescale").isJsonPrimitive()) {
                    rescale = rotObj.get("rescale").getAsBoolean();
                }
            } else if (rotEl != null && rotEl.isJsonArray()) {
                rotation = readFloat3(rotEl, 0.0F);
            }
            if (obj.has("origin")) {
                origin = readFloat3(obj.get("origin"), 8.0F);
            }

            List<ParsedFace> faces = new ArrayList<>(6);
            if (obj.has("faces") && obj.get("faces").isJsonObject()) {
                for (Map.Entry<String, JsonElement> fe : obj.getAsJsonObject("faces").entrySet()) {
                    int faceIdx = parseFaceIndex(fe.getKey());
                    if (faceIdx < 0 || !fe.getValue().isJsonObject()) {
                        continue;
                    }
                    JsonObject fObj = fe.getValue().getAsJsonObject();
                    String tex = fObj.has("texture") && fObj.get("texture").isJsonPrimitive()
                            ? fObj.get("texture").getAsString() : null;
                    if (tex == null || tex.isBlank() || "#missing".equals(tex)) {
                        continue;
                    }
                    float[] uv = fObj.has("uv") && fObj.get("uv").isJsonArray()
                            ? readFloat4(fObj.getAsJsonArray("uv"))
                            : defaultFaceUv(faceIdx, from, to);
                    int uvRot = fObj.has("rotation") && fObj.get("rotation").isJsonPrimitive()
                            ? fObj.get("rotation").getAsInt() : 0;
                    faces.add(new ParsedFace(faceIdx, uv[0], uv[1], uv[2], uv[3], uvRot, tex));
                }
            }
            if (!faces.isEmpty()) {
                out.add(new ParsedElement(from, to, rotation, origin, rescale, singleAxis, singleAngle, faces));
            }
        }
        return out;
    }

    private enum FaceAlphaKind {
        EMPTY,
        CUTOUT,
        TRANSLUCENT
    }

    private static @Nullable DecodedTexture getOrDecodeTexture(
            ResourceManager resources,
            ResourceLocation pngId,
            AssetBudgetHints hints,
            Map<ResourceLocation, DecodedTexture> decodedTextures,
            Set<ResourceLocation> missingTextures) {
        DecodedTexture existing = decodedTextures.get(pngId);
        if (existing != null) {
            return existing;
        }
        if (missingTextures.contains(pngId)) {
            return null;
        }
        DecodedTexture decoded = decodeTexture(resources, pngId, hints);
        if (decoded == null) {
            missingTextures.add(pngId);
            return null;
        }
        decodedTextures.put(pngId, decoded);
        return decoded;
    }

    private static FaceAlphaKind classifyFaceAlpha(DecodedTexture decoded, ParsedFace face) {
        NativeImage img = decoded.image;
        if (img == null) {
            return decoded.translucent ? FaceAlphaKind.TRANSLUCENT : FaceAlphaKind.CUTOUT;
        }
        int w = decoded.width;
        int fh = decoded.frameHeight;
        int totalH = img.getHeight();
        if (w <= 0 || fh <= 0 || totalH <= 0) {
            return decoded.translucent ? FaceAlphaKind.TRANSLUCENT : FaceAlphaKind.CUTOUT;
        }
        float minU = Math.min(face.u1, face.u2) / 16.0F;
        float maxU = Math.max(face.u1, face.u2) / 16.0F;
        float minV = Math.min(face.v1, face.v2) / 16.0F;
        float maxV = Math.max(face.v1, face.v2) / 16.0F;
        // Out-of-range tiled UVs fall back to whole-texture translucency so faces are never dropped.
        if (minU < -1.0E-4F || maxU > 1.0001F || minV < -1.0E-4F || maxV > 1.0001F) {
            return decoded.translucent ? FaceAlphaKind.TRANSLUCENT : FaceAlphaKind.CUTOUT;
        }
        int x0 = Math.max(0, Math.min(w - 1, (int) Math.floor(minU * w)));
        int x1 = Math.max(x0, Math.min(w - 1, (int) Math.ceil(maxU * w) - 1));
        int y0 = Math.max(0, Math.min(fh - 1, (int) Math.floor(minV * fh)));
        int y1 = Math.max(y0, Math.min(fh - 1, (int) Math.ceil(maxV * fh) - 1));
        int frames = Math.max(1, totalH / fh);
        boolean hasVisible = false;
        boolean hasPartial = false;
        for (int frame = 0; frame < frames; frame++) {
            int frameBaseY = frame * fh;
            if (frameBaseY + y1 >= totalH) {
                break;
            }
            for (int y = y0; y <= y1; y++) {
                int sy = frameBaseY + y;
                for (int x = x0; x <= x1; x++) {
                    int a = (img.getPixelRGBA(x, sy) >>> 24) & 0xFF;
                    if (a > 0) {
                        hasVisible = true;
                        if (a >= com.habitrain.lottery.api.skin.client.asset.SkinRenderTypes.VISIBLE_ALPHA_THRESHOLD
                                && a < 255) {
                            hasPartial = true;
                        }
                    }
                }
            }
        }
        if (!hasVisible) {
            return FaceAlphaKind.EMPTY;
        }
        return hasPartial ? FaceAlphaKind.TRANSLUCENT : FaceAlphaKind.CUTOUT;
    }

    private static void emitElementQuads(
            ParsedElement elem,
            Map<String, String> textures,
            ResourceManager resources,
            AssetBudgetHints hints,
            Map<ResourceLocation, DecodedTexture> decodedTextures,
            Set<ResourceLocation> missingTextures,
            Map<ResourceLocation, FloatBufferBuilder> byTextureCutout,
            Map<ResourceLocation, FloatBufferBuilder> byTextureTranslucent,
            Set<ResourceLocation> orderedTextures,
            float[] bounds) {
        RotationMatrix rotMat = RotationMatrix.of(elem.rotation);
        float rescaleFactor = 1.0F;
        if (elem.rescale && elem.singleAxis >= 0 && Math.abs(elem.singleAngle) > 1.0E-4F) {
            float cos = (float) Math.cos(Math.toRadians(elem.singleAngle));
            if (Math.abs(cos) > 1.0E-4F) {
                rescaleFactor = 1.0F / Math.abs(cos);
            }
        }

        for (ParsedFace face : elem.faces) {
            ResourceLocation texLoc = resolveTextureRef(face.texture, textures);
            if (texLoc == null) {
                continue;
            }
            ResourceLocation pngId = toPngResource(texLoc);
            DecodedTexture decoded = getOrDecodeTexture(resources, pngId, hints, decodedTextures, missingTextures);
            if (decoded == null) {
                continue;
            }
            FaceAlphaKind alphaKind = classifyFaceAlpha(decoded, face);
            if (alphaKind == FaceAlphaKind.EMPTY) {
                continue;
            }
            Map<ResourceLocation, FloatBufferBuilder> targetMap =
                    alphaKind == FaceAlphaKind.TRANSLUCENT ? byTextureTranslucent : byTextureCutout;
            FloatBufferBuilder out = targetMap.computeIfAbsent(pngId, k -> new FloatBufferBuilder());
            orderedTextures.add(pngId);

            float[][] corners = buildFaceCorners(face.faceIdx, elem.from, elem.to);
            for (int i = 0; i < 4; i++) {
                float[] c = corners[i];
                if (rescaleFactor != 1.0F) {
                    if (elem.singleAxis != 0) c[0] = (c[0] - elem.origin[0]) * rescaleFactor + elem.origin[0];
                    if (elem.singleAxis != 1) c[1] = (c[1] - elem.origin[1]) * rescaleFactor + elem.origin[1];
                    if (elem.singleAxis != 2) c[2] = (c[2] - elem.origin[2]) * rescaleFactor + elem.origin[2];
                }
                if (!rotMat.identity) {
                    corners[i] = rotMat.apply(c, elem.origin);
                }
            }

            float[] expectedNormal = rotMat.applyDirection(faceDirection(face.faceIdx));
            float[] computedNormal = computeNormal(corners);
            boolean swapped = dot(computedNormal, expectedNormal) < 0.0F;
            if (swapped) {
                float[] tmp = corners[1];
                corners[1] = corners[3];
                corners[3] = tmp;
                computedNormal = new float[]{-computedNormal[0], -computedNormal[1], -computedNormal[2]};
            }

            int[][] uvMap = uvCorners(face.faceIdx);
            float u1 = face.u1 / 16.0F;
            float v1 = face.v1 / 16.0F;
            float u2 = face.u2 / 16.0F;
            float v2 = face.v2 / 16.0F;

            out.ensureQuadCapacity();
            for (int i = 0; i < 4; i++) {
                int uvIdx = swapped ? (i == 1 ? 3 : i == 3 ? 1 : i) : i;
                int[] uvCorner = rotateUvCorner(uvMap[uvIdx], face.uvRotation);
                float u = uvCorner[0] == 0 ? u1 : u2;
                float v = uvCorner[1] == 0 ? v1 : v2;
                float px = corners[i][0] / 16.0F;
                float py = corners[i][1] / 16.0F;
                float pz = corners[i][2] / 16.0F;
                expandBounds(bounds, px, py, pz);
                out.addVertex(px, py, pz, u, v, computedNormal[0], computedNormal[1], computedNormal[2]);
            }
            out.finishQuad();
        }
    }

    /**
     * Generates front, back, and extruded pixel-silhouette edge quads for {@code item/generated}
     * 2D flat item models (matching vanilla {@code ItemModelGenerator} thickness 7.5..8.5 / 16).
     */
    private static void emitGenerated2dItemQuads(DecodedTexture decoded, FloatBufferBuilder out, float[] bounds) {
        NativeImage img = decoded.image;
        int w = img.getWidth();
        int frameH = decoded.frameHeight;
        float z0 = 7.5F / 16.0F;
        float z1 = 8.5F / 16.0F;

        // Front (south, +Z) and back (north, -Z) full faces.
        addQuadRaw(out, bounds,
                0, 0, z1, 0, 1,
                1, 0, z1, 1, 1,
                1, 1, z1, 1, 0,
                0, 1, z1, 0, 0,
                0, 0, 1);
        addQuadRaw(out, bounds,
                1, 0, z0, 1, 1,
                0, 0, z0, 0, 1,
                0, 1, z0, 0, 0,
                1, 1, z0, 1, 0,
                0, 0, -1);

        // Extruded silhouette rim for opaque pixels bordering transparent pixels (capped at 64x64 sampling).
        int step = Math.max(1, Math.max(w, frameH) / 64);
        int sw = Math.max(1, w / step);
        int sh = Math.max(1, frameH / step);
        boolean[] opaque = new boolean[sw * sh];
        for (int py = 0; py < sh; py++) {
            int sy = Math.min(frameH - 1, py * step + step / 2);
            for (int px = 0; px < sw; px++) {
                int sx = Math.min(w - 1, px * step + step / 2);
                opaque[py * sw + px] = ((img.getPixelRGBA(sx, sy) >>> 24) & 0xFF) > 12;
            }
        }
        float invW = 1.0F / sw;
        float invH = 1.0F / sh;
        for (int py = 0; py < sh; py++) {
            float yTop = 1.0F - py * invH;
            float yBot = 1.0F - (py + 1) * invH;
            float vTop = py * invH;
            float vBot = (py + 1) * invH;
            for (int px = 0; px < sw; px++) {
                if (!opaque[py * sw + px]) continue;
                float xLeft = px * invW;
                float xRight = (px + 1) * invW;
                float uLeft = px * invW;
                float uRight = (px + 1) * invW;
                // Up edge (py - 1 transparent)
                if (py == 0 || !opaque[(py - 1) * sw + px]) {
                    addQuadRaw(out, bounds,
                            xLeft, yTop, z0, uLeft, vTop,
                            xLeft, yTop, z1, uLeft, vBot,
                            xRight, yTop, z1, uRight, vBot,
                            xRight, yTop, z0, uRight, vTop,
                            0, 1, 0);
                }
                // Down edge (py + 1 transparent)
                if (py == sh - 1 || !opaque[(py + 1) * sw + px]) {
                    addQuadRaw(out, bounds,
                            xLeft, yBot, z1, uLeft, vTop,
                            xLeft, yBot, z0, uLeft, vBot,
                            xRight, yBot, z0, uRight, vBot,
                            xRight, yBot, z1, uRight, vTop,
                            0, -1, 0);
                }
                // Left edge (px - 1 transparent)
                if (px == 0 || !opaque[py * sw + (px - 1)]) {
                    addQuadRaw(out, bounds,
                            xLeft, yBot, z0, uLeft, vBot,
                            xLeft, yBot, z1, uRight, vBot,
                            xLeft, yTop, z1, uRight, vTop,
                            xLeft, yTop, z0, uLeft, vTop,
                            -1, 0, 0);
                }
                // Right edge (px + 1 transparent)
                if (px == sw - 1 || !opaque[py * sw + (px + 1)]) {
                    addQuadRaw(out, bounds,
                            xRight, yBot, z1, uLeft, vBot,
                            xRight, yBot, z0, uRight, vBot,
                            xRight, yTop, z0, uRight, vTop,
                            xRight, yTop, z1, uLeft, vTop,
                            1, 0, 0);
                }
            }
        }
    }

    private static void addQuadRaw(
            FloatBufferBuilder out, float[] bounds,
            float x0, float y0, float z0, float u0, float v0,
            float x1, float y1, float z1, float u1, float v1,
            float x2, float y2, float z2, float u2, float v2,
            float x3, float y3, float z3, float u3, float v3,
            float nx, float ny, float nz) {
        out.ensureQuadCapacity();
        expandBounds(bounds, x0, y0, z0);
        expandBounds(bounds, x1, y1, z1);
        expandBounds(bounds, x2, y2, z2);
        expandBounds(bounds, x3, y3, z3);
        out.addVertex(x0, y0, z0, u0, v0, nx, ny, nz);
        out.addVertex(x1, y1, z1, u1, v1, nx, ny, nz);
        out.addVertex(x2, y2, z2, u2, v2, nx, ny, nz);
        out.addVertex(x3, y3, z3, u3, v3, nx, ny, nz);
        out.finishQuad();
    }

    private static @Nullable DecodedTexture decodeTexture(
            ResourceManager resources,
            ResourceLocation pngId,
            AssetBudgetHints hints) {
        if (resources.getResource(pngId).isEmpty()) {
            return null;
        }
        NativeImage image = null;
        try {
            image = SkinAssetApi.readAndScaleTexture(resources, pngId, hints);
            int w = image.getWidth();
            int h = image.getHeight();
            LoadedJsonSkinAsset.AnimatedTexMeta animMeta = parseAnimationMeta(resources, pngId, w, h);
            int frameHeight = animMeta != null && animMeta.frameCount() > 1
                    ? Math.max(1, h / animMeta.frameCount()) : h;
            boolean translucent = scanHasPartialAlpha(image);
            return new DecodedTexture(pngId, image, w, frameHeight, translucent, animMeta);
        } catch (Exception e) {
            if (image != null) {
                image.close();
            }
            return null;
        }
    }

    private static boolean scanHasPartialAlpha(NativeImage image) {
        return com.habitrain.lottery.api.skin.client.asset.SkinRenderTypes.hasVisiblePartialAlpha(image);
    }

    private static @Nullable LoadedJsonSkinAsset.AnimatedTexMeta parseAnimationMeta(
            ResourceManager resources,
            ResourceLocation pngId,
            int width,
            int height) {
        ResourceLocation metaId = pngId.withPath(pngId.getPath() + ".mcmeta");
        Optional<Resource> metaRes = resources.getResource(metaId);
        if (metaRes.isEmpty()) {
            return null;
        }
        try (Reader reader = metaRes.get().openAsReader()) {
            JsonElement parsed = JsonParser.parseReader(reader);
            if (!parsed.isJsonObject()) {
                return null;
            }
            JsonObject root = parsed.getAsJsonObject();
            if (!root.has("animation") || !root.get("animation").isJsonObject()) {
                return null;
            }
            JsonObject anim = root.getAsJsonObject("animation");
            int defaultTime = anim.has("frametime") && anim.get("frametime").isJsonPrimitive()
                    ? Math.max(1, anim.get("frametime").getAsInt()) : 1;
            boolean interpolate = anim.has("interpolate") && anim.get("interpolate").isJsonPrimitive()
                    && anim.get("interpolate").getAsBoolean();

            int frameH = SkinAssetApi.resolveSingleFrameHeight(resources, pngId, width, height);
            int frameCount = Math.max(1, height / Math.max(1, frameH));
            if (frameCount <= 1) {
                return null;
            }

            int[] indices;
            int[] durations;
            if (anim.has("frames") && anim.get("frames").isJsonArray() && !anim.getAsJsonArray("frames").isEmpty()) {
                JsonArray arr = anim.getAsJsonArray("frames");
                indices = new int[arr.size()];
                durations = new int[arr.size()];
                for (int i = 0; i < arr.size(); i++) {
                    JsonElement el = arr.get(i);
                    if (el.isJsonPrimitive()) {
                        indices[i] = el.getAsInt();
                        durations[i] = defaultTime;
                    } else if (el.isJsonObject()) {
                        JsonObject fo = el.getAsJsonObject();
                        indices[i] = fo.has("index") ? fo.get("index").getAsInt() : 0;
                        durations[i] = fo.has("time") ? Math.max(1, fo.get("time").getAsInt()) : defaultTime;
                    }
                }
            } else {
                indices = new int[frameCount];
                durations = new int[frameCount];
                for (int i = 0; i < frameCount; i++) {
                    indices[i] = i;
                    durations[i] = defaultTime;
                }
            }
            int total = 0;
            for (int d : durations) {
                total += Math.max(1, d);
            }
            return new LoadedJsonSkinAsset.AnimatedTexMeta(frameCount, indices, durations, Math.max(1, total), interpolate);
        } catch (Exception ignored) {
            return null;
        }
    }

    private static @Nullable ResourceLocation resolveTextureRef(String ref, Map<String, String> textures) {
        if (ref == null || ref.isBlank()) {
            return null;
        }
        String current = ref;
        for (int depth = 0; depth < MAX_TEX_VAR_DEPTH && current != null && current.startsWith("#"); depth++) {
            String key = current.substring(1);
            current = textures.get(key);
        }
        if (current == null || current.isBlank() || current.startsWith("#")) {
            return null;
        }
        return current.indexOf(':') >= 0
                ? ResourceLocation.tryParse(current)
                : ResourceLocation.tryBuild("minecraft", current);
    }

    private static @Nullable ResourceLocation resolveTextureVar(String varName, Map<String, String> textures) {
        return resolveTextureRef("#" + varName, textures);
    }

    private static ResourceLocation toPngResource(ResourceLocation textureId) {
        String p = textureId.getPath();
        if (!p.startsWith("textures/")) {
            p = "textures/" + p;
        }
        if (!p.endsWith(".png")) {
            p = p + ".png";
        }
        return ResourceLocation.fromNamespaceAndPath(textureId.getNamespace(), p);
    }

    private static @Nullable ResourceLocation toEmissivePng(ResourceLocation pngId) {
        String p = pngId.getPath();
        if (!p.endsWith(".png") || p.endsWith("_e.png")) {
            return null;
        }
        return ResourceLocation.tryBuild(pngId.getNamespace(), p.substring(0, p.length() - 4) + "_e.png");
    }

    private static ItemTransforms parseItemTransforms(JsonObject display) {
        if (display == null || display.isEmpty()) {
            return ItemTransforms.NO_TRANSFORMS;
        }
        ItemTransform tpRight = parseTransform(display, "thirdperson_righthand", ItemTransform.NO_TRANSFORM);
        ItemTransform tpLeft = parseTransform(display, "thirdperson_lefthand", tpRight);
        ItemTransform fpRight = parseTransform(display, "firstperson_righthand", ItemTransform.NO_TRANSFORM);
        ItemTransform fpLeft = parseTransform(display, "firstperson_lefthand", fpRight);
        ItemTransform head = parseTransform(display, "head", ItemTransform.NO_TRANSFORM);
        ItemTransform gui = parseTransform(display, "gui", ItemTransform.NO_TRANSFORM);
        ItemTransform ground = parseTransform(display, "ground", ItemTransform.NO_TRANSFORM);
        ItemTransform fixed = parseTransform(display, "fixed", ItemTransform.NO_TRANSFORM);
        return new ItemTransforms(tpLeft, tpRight, fpLeft, fpRight, head, gui, ground, fixed);
    }

    private static ItemTransform parseTransform(JsonObject display, String key, ItemTransform fallback) {
        if (!display.has(key) || !display.get(key).isJsonObject()) {
            return fallback;
        }
        JsonObject obj = display.getAsJsonObject(key);
        float[] rot = readFloat3(obj.get("rotation"), 0.0F);
        float[] trans = readFloat3(obj.get("translation"), 0.0F);
        float[] scale = readFloat3(obj.get("scale"), 1.0F);
        Vector3f translation = new Vector3f(
                Mth.clamp(trans[0] * 0.0625F, -5.0F, 5.0F),
                Mth.clamp(trans[1] * 0.0625F, -5.0F, 5.0F),
                Mth.clamp(trans[2] * 0.0625F, -5.0F, 5.0F));
        Vector3f sc = new Vector3f(
                Mth.clamp(scale[0], -4.0F, 4.0F),
                Mth.clamp(scale[1], -4.0F, 4.0F),
                Mth.clamp(scale[2], -4.0F, 4.0F));
        return new ItemTransform(new Vector3f(rot[0], rot[1], rot[2]), translation, sc);
    }

    // ---- Pure geometry helpers (aligned with Minecraft FaceBakery & PifuQuadMath) ----

    private static int parseFaceIndex(String name) {
        return switch (name.toLowerCase(Locale.ROOT)) {
            case "north" -> NORTH;
            case "south" -> SOUTH;
            case "west" -> WEST;
            case "east" -> EAST;
            case "up" -> UP;
            case "down" -> DOWN;
            default -> -1;
        };
    }

    private static float[] defaultFaceUv(int face, float[] from, float[] to) {
        return switch (face) {
            case DOWN -> new float[]{from[0], 16.0F - to[2], to[0], 16.0F - from[2]};
            case UP -> new float[]{from[0], from[2], to[0], to[2]};
            case NORTH -> new float[]{16.0F - to[0], 16.0F - to[1], 16.0F - from[0], 16.0F - from[1]};
            case SOUTH -> new float[]{from[0], 16.0F - to[1], to[0], 16.0F - from[1]};
            case WEST -> new float[]{from[2], 16.0F - to[1], to[2], 16.0F - from[1]};
            case EAST -> new float[]{16.0F - to[2], 16.0F - to[1], 16.0F - from[2], 16.0F - from[1]};
            default -> new float[]{0, 0, 16, 16};
        };
    }

    private static float[] faceDirection(int face) {
        return switch (face) {
            case NORTH -> new float[]{0, 0, -1};
            case SOUTH -> new float[]{0, 0, 1};
            case WEST -> new float[]{-1, 0, 0};
            case EAST -> new float[]{1, 0, 0};
            case UP -> new float[]{0, 1, 0};
            default -> new float[]{0, -1, 0};
        };
    }

    private static float[][] buildFaceCorners(int face, float[] low, float[] high) {
        float x0 = low[0], y0 = low[1], z0 = low[2];
        float x1 = high[0], y1 = high[1], z1 = high[2];
        return switch (face) {
            case NORTH -> new float[][]{{x0, y0, z0}, {x1, y0, z0}, {x1, y1, z0}, {x0, y1, z0}};
            case SOUTH -> new float[][]{{x1, y0, z1}, {x0, y0, z1}, {x0, y1, z1}, {x1, y1, z1}};
            case WEST -> new float[][]{{x0, y0, z0}, {x0, y0, z1}, {x0, y1, z1}, {x0, y1, z0}};
            case EAST -> new float[][]{{x1, y0, z1}, {x1, y0, z0}, {x1, y1, z0}, {x1, y1, z1}};
            case UP -> new float[][]{{x0, y1, z0}, {x1, y1, z0}, {x1, y1, z1}, {x0, y1, z1}};
            default -> new float[][]{{x0, y0, z1}, {x1, y0, z1}, {x1, y0, z0}, {x0, y0, z0}};
        };
    }

    private static int[][] uvCorners(int face) {
        return switch (face) {
            case NORTH, SOUTH -> new int[][]{{0, 1}, {1, 1}, {1, 0}, {0, 0}};
            case WEST, EAST -> new int[][]{{1, 1}, {0, 1}, {0, 0}, {1, 0}};
            default -> new int[][]{{0, 0}, {1, 0}, {1, 1}, {0, 1}};
        };
    }

    private static int[] rotateUvCorner(int[] corner, int degrees) {
        int u = corner[0], v = corner[1];
        return switch (((degrees % 360) + 360) % 360) {
            case 90 -> new int[]{v, 1 - u};
            case 180 -> new int[]{1 - u, 1 - v};
            case 270 -> new int[]{1 - v, u};
            default -> new int[]{u, v};
        };
    }

    private static float[] computeNormal(float[][] c) {
        float ax = c[1][0] - c[0][0], ay = c[1][1] - c[0][1], az = c[1][2] - c[0][2];
        float bx = c[2][0] - c[0][0], by = c[2][1] - c[0][1], bz = c[2][2] - c[0][2];
        float nx = ay * bz - az * by;
        float ny = az * bx - ax * bz;
        float nz = ax * by - ay * bx;
        float len = (float) Math.sqrt(nx * nx + ny * ny + nz * nz);
        if (len < 1.0E-6F) {
            return new float[]{0, 1, 0};
        }
        return new float[]{nx / len, ny / len, nz / len};
    }

    private static float dot(float[] a, float[] b) {
        return a[0] * b[0] + a[1] * b[1] + a[2] * b[2];
    }

    private static void expandBounds(float[] b, float x, float y, float z) {
        if (!Float.isFinite(x) || !Float.isFinite(y) || !Float.isFinite(z)) return;
        if (x < b[0]) b[0] = x;
        if (y < b[1]) b[1] = y;
        if (z < b[2]) b[2] = z;
        if (x > b[3]) b[3] = x;
        if (y > b[4]) b[4] = y;
        if (z > b[5]) b[5] = z;
    }

    private static float readFloat(@Nullable JsonElement el, float fallback) {
        return el != null && el.isJsonPrimitive() ? el.getAsFloat() : fallback;
    }

    private static float[] readFloat3(@Nullable JsonElement el, float fallback) {
        float[] out = {fallback, fallback, fallback};
        if (el != null && el.isJsonArray()) {
            JsonArray arr = el.getAsJsonArray();
            for (int i = 0; i < Math.min(3, arr.size()); i++) {
                out[i] = readFloat(arr.get(i), fallback);
            }
        }
        return out;
    }

    private static float[] readFloat4(JsonArray arr) {
        float[] out = {0, 0, 16, 16};
        for (int i = 0; i < Math.min(4, arr.size()); i++) {
            out[i] = readFloat(arr.get(i), out[i]);
        }
        return out;
    }

    private static void closeDecoded(Iterable<DecodedTexture> decoded) {
        for (DecodedTexture tex : decoded) {
            tex.close();
        }
    }

    // ---- Internal data structures ----

    private record ParsedFace(int faceIdx, float u1, float v1, float u2, float v2, int uvRotation, String texture) { }

    private record ParsedElement(
            float[] from, float[] to, float[] rotation, float[] origin,
            boolean rescale, int singleAxis, float singleAngle, List<ParsedFace> faces) { }

    private record ResolvedModel(
            Map<String, String> textures,
            ItemTransforms transforms,
            boolean hasDisplay,
            boolean usesBlockLight,
            boolean isGenerated2d,
            List<ParsedElement> elements) { }

    private static final class DecodedTexture implements AutoCloseable {
        final ResourceLocation pngId;
        @Nullable NativeImage image;
        final int width;
        final int frameHeight;
        final boolean translucent;
        final @Nullable LoadedJsonSkinAsset.AnimatedTexMeta animMeta;
        final long rawBytes;

        DecodedTexture(
                ResourceLocation pngId,
                NativeImage image,
                int width,
                int frameHeight,
                boolean translucent,
                @Nullable LoadedJsonSkinAsset.AnimatedTexMeta animMeta) {
            this.pngId = pngId;
            this.image = image;
            this.width = width;
            this.frameHeight = frameHeight;
            this.translucent = translucent;
            this.animMeta = animMeta;
            this.rawBytes = (long) image.getWidth() * image.getHeight() * 4L;
        }

        long uploadBytes() {
            if (animMeta != null && animMeta.interpolate()) {
                return (long) width * frameHeight * 4L;
            }
            return rawBytes;
        }

        @Override
        public void close() {
            if (image != null) {
                image.close();
                image = null;
            }
        }
    }

    private record PreparedBatch(
            ResourceLocation pngId,
            DecodedTexture decoded,
            float[] vertices,
            int quadCount,
            boolean translucent,
            boolean emissive) { }

    private static final class FloatBufferBuilder {
        private float[] data = new float[64 * LoadedJsonSkinAsset.TextureBatch.FLOATS_PER_QUAD];
        private int cursor;
        private int quads;

        void ensureQuadCapacity() {
            int needed = cursor + LoadedJsonSkinAsset.TextureBatch.FLOATS_PER_QUAD;
            if (needed > data.length) {
                data = Arrays.copyOf(data, Math.max(needed, data.length * 2));
            }
        }

        void addVertex(float x, float y, float z, float u, float v, float nx, float ny, float nz) {
            data[cursor++] = x;
            data[cursor++] = y;
            data[cursor++] = z;
            data[cursor++] = u;
            data[cursor++] = v;
            data[cursor++] = nx;
            data[cursor++] = ny;
            data[cursor++] = nz;
        }

        void finishQuad() {
            quads++;
        }

        int quadCount() {
            return quads;
        }

        float[] toArray() {
            return Arrays.copyOf(data, cursor);
        }
    }

    private static final class RotationMatrix {
        static final RotationMatrix IDENTITY = new RotationMatrix(true, 1, 0, 0, 0, 1, 0, 0, 0, 1);
        final boolean identity;
        final double m00, m01, m02, m10, m11, m12, m20, m21, m22;

        RotationMatrix(boolean identity, double m00, double m01, double m02,
                       double m10, double m11, double m12, double m20, double m21, double m22) {
            this.identity = identity;
            this.m00 = m00; this.m01 = m01; this.m02 = m02;
            this.m10 = m10; this.m11 = m11; this.m12 = m12;
            this.m20 = m20; this.m21 = m21; this.m22 = m22;
        }

        static RotationMatrix of(float[] rot) {
            if (rot[0] == 0.0F && rot[1] == 0.0F && rot[2] == 0.0F) {
                return IDENTITY;
            }
            double rx = Math.toRadians(rot[0]), ry = Math.toRadians(rot[1]), rz = Math.toRadians(rot[2]);
            double cx = Math.cos(rx), sx = Math.sin(rx);
            double cy = Math.cos(ry), sy = Math.sin(ry);
            double cz = Math.cos(rz), sz = Math.sin(rz);
            return new RotationMatrix(
                    false,
                    cy * cz, sx * sy * cz - cx * sz, cx * sy * cz + sx * sz,
                    cy * sz, sx * sy * sz + cx * cz, cx * sy * sz - sx * cz,
                    -sy, sx * cy, cx * cy);
        }

        float[] apply(float[] p, float[] o) {
            if (identity) return new float[]{p[0], p[1], p[2]};
            double x = p[0] - o[0], y = p[1] - o[1], z = p[2] - o[2];
            return new float[]{
                    (float) (m00 * x + m01 * y + m02 * z) + o[0],
                    (float) (m10 * x + m11 * y + m12 * z) + o[1],
                    (float) (m20 * x + m21 * y + m22 * z) + o[2]
            };
        }

        float[] applyDirection(float[] d) {
            if (identity) return new float[]{d[0], d[1], d[2]};
            return new float[]{
                    (float) (m00 * d[0] + m01 * d[1] + m02 * d[2]),
                    (float) (m10 * d[0] + m11 * d[1] + m12 * d[2]),
                    (float) (m20 * d[0] + m21 * d[1] + m22 * d[2])
            };
        }
    }

    private static final class PreparedJsonSkinAsset implements PreparedAsset<LoadedJsonSkinAsset> {
        private final ItemTransforms baseTransforms;
        private final @Nullable ItemTransforms inHandTransforms;
        private final boolean gui3d;
        private final boolean usesBlockLight;
        private final AABB localBounds;
        private final Map<ResourceLocation, DecodedTexture> decodedTextures;
        private final List<PreparedBatch> preparedBatches;
        private final List<PreparedBatch> preparedEmissives;
        private final SharedTexturePool texturePool;
        private final long uploadBytes;
        private boolean consumedOrClosed;

        PreparedJsonSkinAsset(
                ItemTransforms baseTransforms,
                @Nullable ItemTransforms inHandTransforms,
                boolean gui3d,
                boolean usesBlockLight,
                AABB localBounds,
                Map<ResourceLocation, DecodedTexture> decodedTextures,
                List<PreparedBatch> preparedBatches,
                List<PreparedBatch> preparedEmissives,
                SharedTexturePool texturePool,
                long uploadBytes) {
            this.baseTransforms = baseTransforms;
            this.inHandTransforms = inHandTransforms;
            this.gui3d = gui3d;
            this.usesBlockLight = usesBlockLight;
            this.localBounds = localBounds;
            this.decodedTextures = decodedTextures;
            this.preparedBatches = preparedBatches;
            this.preparedEmissives = preparedEmissives;
            this.texturePool = texturePool;
            this.uploadBytes = uploadBytes;
        }

        @Override
        public LoadedJsonSkinAsset commitOnRenderThread(TextureManager textures) {
            if (consumedOrClosed) {
                return null;
            }
            consumedOrClosed = true;
            Map<ResourceLocation, ResourceLocation> gpuIds = new HashMap<>(decodedTextures.size() * 2);
            List<ResourceLocation> owned = new ArrayList<>(decodedTextures.size());
            long vram = 0L;
            try {
                for (DecodedTexture tex : decodedTextures.values()) {
                    NativeImage img = tex.image;
                    tex.image = null;
                    if (img == null) {
                        continue;
                    }
                    ResourceLocation gpuId;
                    if (tex.animMeta != null && tex.animMeta.interpolate()) {
                        gpuId = texturePool.acquireAnimated(
                                textures, tex.pngId, img,
                                tex.width, tex.frameHeight,
                                tex.animMeta.frameIndices(),
                                tex.animMeta.frameDurationsTicks(),
                                true);
                    } else {
                        gpuId = texturePool.acquireStatic(textures, tex.pngId, img);
                    }
                    gpuIds.put(tex.pngId, gpuId);
                    owned.add(gpuId);
                    vram += tex.uploadBytes();
                }

                LoadedJsonSkinAsset.TextureBatch[] mainBatches = buildRuntimeBatches(preparedBatches, gpuIds);
                LoadedJsonSkinAsset.TextureBatch[] emissiveBatches = preparedEmissives.isEmpty()
                        ? null : buildRuntimeBatches(preparedEmissives, gpuIds);

                return new LoadedJsonSkinAsset(
                        baseTransforms,
                        inHandTransforms,
                        gui3d,
                        usesBlockLight,
                        localBounds,
                        mainBatches,
                        emissiveBatches,
                        owned,
                        texturePool,
                        vram);
            } catch (Throwable failure) {
                for (ResourceLocation gpuId : owned) {
                    texturePool.release(gpuId);
                }
                closeRemaining();
                throw failure;
            }
        }

        private static LoadedJsonSkinAsset.TextureBatch[] buildRuntimeBatches(
                List<PreparedBatch> src,
                Map<ResourceLocation, ResourceLocation> gpuIds) {
            List<LoadedJsonSkinAsset.TextureBatch> list = new ArrayList<>(src.size());
            for (PreparedBatch b : src) {
                ResourceLocation gpuId = gpuIds.get(b.pngId);
                if (gpuId == null) {
                    continue;
                }
                list.add(new LoadedJsonSkinAsset.TextureBatch(
                        gpuId,
                        b.translucent,
                        b.emissive,
                        b.decoded.animMeta,
                        b.vertices,
                        b.quadCount));
            }
            return list.toArray(new LoadedJsonSkinAsset.TextureBatch[0]);
        }

        @Override
        public long estimatedUploadBytes() {
            return uploadBytes;
        }

        @Override
        public void close() {
            if (consumedOrClosed) {
                return;
            }
            consumedOrClosed = true;
            closeRemaining();
        }

        private void closeRemaining() {
            for (DecodedTexture tex : decodedTextures.values()) {
                tex.close();
            }
        }
    }
}
