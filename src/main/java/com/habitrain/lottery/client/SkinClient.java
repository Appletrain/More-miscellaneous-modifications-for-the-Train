package com.habitrain.lottery.client;

import com.habitrain.core.api.client.menu.InventoryMenuClientApi;
import com.habitrain.lottery.api.skin.HabiSkinApi;
import com.habitrain.lottery.api.skin.SkinDefinition;
import com.habitrain.lottery.bridge.SkinItemPolicy;
import com.habitrain.lottery.skin.SkinNetwork;
import com.habitrain.lottery.skin.SkinComponents;
import com.habitrain.lottery.client.gui.SkinWardrobeScreen;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.model.loading.v1.ModelLoadingPlugin;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.renderer.texture.MissingTextureAtlasSprite;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.resources.model.BakedModel;
import net.minecraft.client.resources.model.ModelResourceLocation;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

public final class SkinClient {
    private static final Logger LOGGER = LoggerFactory.getLogger("habitrain_lottery_skins");
    private static List<SkinNetwork.Entry> entries = List.of();
    private static java.util.Map<String, String> equippedByType = java.util.Map.of();
    private static java.util.Map<String, Boolean> soundPreferences = java.util.Map.of();
    private static boolean soundPreferencesReady;
    private static volatile boolean pendingMissingModelAudit;
    private static final java.util.ArrayDeque<SkinDefinition> modelAudit = new java.util.ArrayDeque<>();
    private static final java.util.Map<SkinDefinition, Boolean> availability = new java.util.HashMap<>();
    private SkinClient() {}
    public static List<SkinNetwork.Entry> entries() { return entries; }
    public static String equippedSkinId(String type) { return type == null ? null : equippedByType.get(type); }
    public static boolean customSoundEnabled(String entry) { return soundPreferences.getOrDefault(entry, true); }
    public static boolean soundPreferencesReady() { return soundPreferencesReady; }
    public static void openWardrobe(Minecraft client, Screen parent) {
        if (client == null || client.screen instanceof SkinWardrobeScreen) {
            return;
        }
        client.setScreen(new SkinWardrobeScreen(parent));
    }

    public static void register() {
        InventoryMenuClientApi.registerHubEntry(
                "habitrain_lottery:wardrobe",
                Component.translatable("screen.limited_inventory.menu.skin_manage"),
                SkinClient::openWardrobe);
        WardrobeExtras.registerKeybind();
        ModelLoadingPlugin.register(ctx -> {
            boolean onDemand = com.habitrain.lottery.client.asset.SkinAssetRuntime.isEnabled();
            if (onDemand) {
                com.habitrain.lottery.client.asset.SkinAssetRuntime.onResourceReload();
            }
            // One registration per distinct id; the catalogue is de-duplicated here
            // because addModels only accepts a collection of ids.
            Set<ResourceLocation> requested = new LinkedHashSet<>();
            for (var skin : HabiSkinApi.registrations()) {
                // On-demand skins (custom loaders or standalone JSON assets) bypass startup ModelBakery
                // completely so zero skin BakedQuads are eagerly baked during launch/reload.
                if (onDemand && com.habitrain.lottery.client.asset.SkinAssetRuntime.supportsOnDemand(skin)) {
                    continue;
                }
                // If the skin points at an already-registered item's own model (<ns>:item/<id>),
                // Minecraft already bakes ModelResourceLocation(<ns>:<id>, "inventory"); reuse it
                // instead of baking a duplicate standalone copy for hundreds of hat items.
                if (existingItemInventoryModel(skin.model()) == null) {
                    requested.add(skin.model());
                }
                // Hats and back cosmetics do not have separate in-hand weapon variants; for weapon
                // skins, only ask the bakery to load _in_hand when the optional json exists.
                if (supportsInHandVariant(skin.type())) {
                    ResourceLocation inHand = skin.model(true);
                    if (modelResourceExists(inHand)) {
                        requested.add(inHand);
                    }
                }
                ResourceLocation legacy = skin.legacyModel(false);
                if (legacy != null) {
                    if (modelResourceExists(legacy)) {
                        requested.add(legacy);
                    }
                    if (supportsInHandVariant(skin.type())) {
                        ResourceLocation legacyInHand = skin.legacyModel(true);
                        if (modelResourceExists(legacyInHand)) {
                            requested.add(legacyInHand);
                        }
                    }
                }
            }
            requested.forEach(ctx::addModels);
            // Wrappers point at baked models, so they must be dropped whenever models are
            // (re)baked; otherwise a resource reload would animate yesterday's model.
            SkinAnimationModels.invalidate();
            // Only run eager baked-model audit in legacy mode; on-demand mode checks JSON existence lazily.
            pendingMissingModelAudit = !onDemand;
        });
        ClientTickEvents.END_CLIENT_TICK.register(client -> {
            if (client.getOverlay() != null || client.getModelManager() == null) return;
            if (pendingMissingModelAudit) {
                pendingMissingModelAudit = false;
                availability.clear();
                modelAudit.clear();
                modelAudit.addAll(HabiSkinApi.registrations());
            }
            if (!modelAudit.isEmpty()) warnAboutMissingModels();
        });
        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> {
            entries = List.of(); equippedByType = java.util.Map.of(); soundPreferences = java.util.Map.of(); soundPreferencesReady = false;
            SkinAnimationModels.invalidate();
            com.habitrain.lottery.client.render.BackSkinLayer.clearCache();
        });
        ClientPlayNetworking.registerGlobalReceiver(SkinNetwork.SoundSnapshot.TYPE, (p, ctx) -> ctx.client().execute(() -> {
            java.util.Map<String, Boolean> preferences = new java.util.HashMap<>();
            for (var entry : p.entries()) preferences.put(entry.type() + "/" + entry.id(), entry.enabled());
            soundPreferences = java.util.Map.copyOf(preferences);
            soundPreferencesReady = true;
            if (ctx.client().screen instanceof SkinWardrobeScreen screen) screen.refreshSounds();
        }));
        ClientPlayNetworking.registerGlobalReceiver(SkinNetwork.Snapshot.TYPE, (p, ctx) -> ctx.client().execute(() -> {
            entries = p.entries();
            java.util.Map<String, String> equipped = new java.util.HashMap<>();
            for (var entry : entries) {
                if (entry != null && entry.equipped() && entry.type() != null && entry.id() != null) {
                    equipped.put(entry.type(), entry.id());
                }
            }
            equippedByType = java.util.Map.copyOf(equipped);
            if (ctx.client().screen instanceof SkinWardrobeScreen screen) screen.refresh();
            else if (p.open()) {
                var screen = new SkinWardrobeScreen(ctx.client().screen);
                ctx.client().setScreen(screen);
                screen.refresh();
            }
        }));
    }

    /**
     * Resolves the model for a skin-carrying stack.
     *
     * <p>Vanilla and Fabric both express "no such model" with a baked stand-in that
     * carries the {@code minecraft:missingno} particle sprite — and, crucially, the
     * model loader caches per {@code (location, rotation, uvLock)}, so the stand-in
     * returned for one id is a <em>different instance</em> from
     * {@code ModelManager#getMissingModel()}. Comparing references therefore never
     * matched, which turned "missing model" into a purple-and-black render instead of
     * the documented fallback. Availability is decided by the sprite instead.</p>
     */
    public static BakedModel model(ItemStack stack, boolean inHand, BakedModel fallback) {
        if (SkinItemPolicy.excludesSkin(stack)) return fallback;
        var skin = HabiSkinApi.fromEntry(stack.get(SkinComponents.SKIN));
        if (skin.isEmpty()) return fallback;
        return modelForDefinition(skin.get(), inHand, fallback);
    }

    public static BakedModel modelForSkin(String type, String id, boolean inHand, BakedModel fallback) {
        var skin = HabiSkinApi.find(type, id);
        return skin.isEmpty() ? fallback : modelForDefinition(skin.get(), inHand, fallback);
    }

    private static BakedModel modelForDefinition(SkinDefinition definition, boolean inHand, BakedModel fallback) {
        boolean effectiveInHand = inHand && supportsInHandVariant(definition.type());
        BakedModel model = null;
        if (com.habitrain.lottery.client.asset.SkinAssetRuntime.isEnabled()) {
            model = com.habitrain.lottery.client.asset.SkinAssetRuntime.proxyModel(definition, effectiveInHand, fallback);
        }
        if (model == null) {
            model = resolveModel(definition, inHand);
        }
        if (model == null) return fallback;
        // Last step: hand the model to the skin-effects half, which wraps it when the
        // extension registered a SkinAnimation for this skin. A skin without one — every
        // v2-era skin — comes back untouched, so this cannot change existing looks.
        return SkinAnimationModels.animate(definition, model, effectiveInHand);
    }

    private static boolean supportsInHandVariant(String type) {
        return !"hat".equals(type) && !"back".equals(type);
    }

    private static ModelResourceLocation existingItemInventoryModel(ResourceLocation modelId) {
        if (modelId == null) {
            return null;
        }
        String path = modelId.getPath();
        if (!path.startsWith("item/")) {
            return null;
        }
        String itemPath = path.substring("item/".length());
        if (itemPath.isEmpty() || itemPath.indexOf('/') >= 0) {
            return null;
        }
        ResourceLocation itemId = ResourceLocation.tryBuild(modelId.getNamespace(), itemPath);
        if (itemId == null || !BuiltInRegistries.ITEM.containsKey(itemId)) {
            return null;
        }
        return new ModelResourceLocation(itemId, "inventory");
    }

    private static boolean modelResourceExists(ResourceLocation modelId) {
        if (modelId == null) {
            return false;
        }
        Minecraft mc = Minecraft.getInstance();
        if (mc == null || mc.getResourceManager() == null) {
            return true;
        }
        ResourceLocation jsonId = modelId.withPath("models/" + modelId.getPath() + ".json");
        return mc.getResourceManager().getResource(jsonId).isPresent();
    }

    private static BakedModel resolveModel(SkinDefinition definition, boolean inHand) {
        boolean tryInHand = inHand && supportsInHandVariant(definition.type());
        BakedModel model = bakedModel(definition.model(tryInHand));
        // The in-hand model is optional: fall back to the base model, then the
        // original item, exactly as docs/skin-api.md promises.
        if (model == null && tryInHand) model = bakedModel(definition.model());
        if (model == null && definition.usesDefaultModel()) {
            // v1 resolved the same default model under starrailexpress; try it so
            // extensions that have not been recompiled keep working (audit F-04).
            model = legacyLookup(definition, tryInHand);
        }
        return model;
    }

    /** The v1 {@code starrailexpress} model, preferring the requested variant over the base one. */
    private static BakedModel legacyLookup(SkinDefinition definition, boolean inHand) {
        BakedModel legacy = bakedModel(definition.legacyModel(inHand));
        return legacy == null && inHand ? bakedModel(definition.legacyModel(false)) : legacy;
    }

    /** True when the base or the optional in-hand model exists for {@code type/id}. */
    public static boolean hasModel(String type, String id) {
        return HabiSkinApi.find(type, id)
                .map(skin -> {
                    if (com.habitrain.lottery.client.asset.SkinAssetRuntime.isEnabled()
                            && com.habitrain.lottery.client.asset.SkinAssetRuntime.supportsOnDemand(skin)) {
                        return true;
                    }
                    return availability.computeIfAbsent(skin, definition -> resolveModel(definition, false) != null
                            || (supportsInHandVariant(definition.type()) && resolveModel(definition, true) != null));
                })
                .orElse(false);
    }

    /**
     * The baked model for {@code id}, or {@code null} when the id is unknown to the
     * bakery (never added, or registered after the last resource reload) or baked to
     * the missing-model stand-in.
     */
    public static BakedModel bakedModel(ResourceLocation id) {
        if (id == null) {
            return null;
        }
        BakedModel model;
        try {
            var modelManager = Minecraft.getInstance().getModelManager();
            ModelResourceLocation itemLoc = existingItemInventoryModel(id);
            if (itemLoc != null) {
                BakedModel itemModel = modelManager.getModel(itemLoc);
                if (!isMissing(itemModel)) {
                    return itemModel;
                }
            }
            // FabricBakedModelManager.getModel(ResourceLocation): a bare map lookup that
            // returns null for an id that is not in the baked table.
            model = modelManager.getModel(id);
        } catch (RuntimeException e) {
            LOGGER.debug("Model lookup failed for {}", id, e);
            return null;
        }
        return isMissing(model) ? null : model;
    }

    /** True for {@code null} and for the missing-model stand-in (missingno particle sprite). */
    public static boolean isMissing(BakedModel model) {
        if (model == null) {
            return true;
        }
        TextureAtlasSprite particle = model.getParticleIcon();
        if (particle == null) {
            return false;
        }
        ResourceLocation sprite = particle.contents().name();
        return MissingTextureAtlasSprite.getLocation().equals(sprite);
    }

    /**
     * One-shot diagnostic after each reload: a skin whose model is baked to the
     * missing stand-in is almost always a path/namespace mistake in the extension
     * (a v1 extension that omitted {@code .model(...)} resolves to
     * {@code habitrain_lottery:item/skins/<type>/<id>}, which this mod ships no
     * assets for). The wardrobe reports those as "missing" instead of letting them
     * be equipped and rendered as a purple-black model.
     */
    private static void warnAboutMissingModels() {
        // Preserve the baked sprite check for missing/legacy models, including generated models.
        long start = System.nanoTime();
        for (int i = 0; i < 8 && !modelAudit.isEmpty(); i++) {
            if (i > 0 && System.nanoTime() - start >= 1_000_000L) break;
            SkinDefinition definition = modelAudit.removeFirst();
            if (hasModel(definition.type(), definition.id())) {
                continue;
            }
            LOGGER.warn(
                    "Skin {} declares model {} but no such model could be baked; the wardrobe "
                            + "will report it as missing. Pin an explicit model namespace "
                            + "(.model(\"yourmod\", \"item/skins/...\")) so the extension owns its assets",
                    definition.type() + "/" + definition.id(), definition.model());
        }
    }
}
