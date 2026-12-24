package com.habitrain.lottery.client.asset;

import com.habitrain.lottery.HabiLotteryMod;
import com.habitrain.lottery.api.skin.HabiSkinApi;
import com.habitrain.lottery.api.skin.SkinDefinition;
import com.habitrain.lottery.api.skin.SkinItems;
import com.habitrain.lottery.api.skin.client.asset.AssetBudgetHints;
import com.habitrain.lottery.api.skin.client.asset.AssetScopeKind;
import com.habitrain.lottery.api.skin.client.asset.LoadPriority;
import com.habitrain.lottery.api.skin.client.asset.ManagedSkinAsset;
import com.habitrain.lottery.api.skin.client.asset.ScopeToken;
import com.habitrain.lottery.api.skin.client.asset.SkinAssetApi;
import com.habitrain.lottery.client.BackSkinClient;
import com.habitrain.lottery.client.SkinClient;
import com.habitrain.lottery.client.gui.CardGuiGameState;
import net.fabricmc.api.EnvType;
import net.fabricmc.api.Environment;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandManager;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.resources.model.BakedModel;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;
import org.jetbrains.annotations.Nullable;

import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Top-level client lifecycle coordinator for the on-demand skin streaming runtime.
 *
 * <p>Owns the {@link SkinMemoryGovernor}, installs {@link SkinAssetApi.Backend}, drives the
 * {@link AssetScopeKind#LOBBY_VISIBLE} proximity scan every 20 ticks while in lobby, manages
 * {@code F3+T} / {@code DISCONNECT} / {@code CLIENT_STOPPING} cleanup, and exposes the
 * {@code /hlt skins mem} diagnostic command.</p>
 */
@Environment(EnvType.CLIENT)
public final class SkinAssetRuntime {
    private static final int LOBBY_SCAN_INTERVAL_TICKS = 20;
    private static final double LOBBY_SCAN_RADIUS_SQ = 48.0 * 48.0;

    private static final AtomicBoolean REGISTERED = new AtomicBoolean();
    private static final SharedTexturePool TEXTURE_POOL = new SharedTexturePool();
    private static final StandaloneJsonSkinLoader JSON_LOADER = new StandaloneJsonSkinLoader(TEXTURE_POOL);
    private static final SkinMemoryGovernor GOVERNOR = new SkinMemoryGovernor(JSON_LOADER, TEXTURE_POOL);
    private static final SkinAssetApi.Backend BACKEND = new BackendImpl();

    /** Cached lightweight metadata index (availability by skin entry, < 50 KiB for 650+ skins). */
    private static final ConcurrentHashMap<String, Boolean> MANIFEST_AVAILABILITY = new ConcurrentHashMap<>();
    /** Cached proxy models keyed by "<type>/<id>#<0|1>" so identical lookups reuse one tiny proxy object. */
    private static final ConcurrentHashMap<String, LazySkinBakedModel> PROXY_CACHE = new ConcurrentHashMap<>();

    private static volatile ScopeToken lobbyScopeToken;
    private static volatile Set<String> lastLobbyEntries = Set.of();
    private static int lobbyScanCounter;

    private SkinAssetRuntime() {
    }

    public static void register() {
        if (!REGISTERED.compareAndSet(false, true)) {
            return;
        }
        SkinAssetConfig.ensureLoaded();
        SkinAssetApi.install(BACKEND);
        StandaloneSkinRenderer.register();

        ClientTickEvents.END_CLIENT_TICK.register(client -> {
            GOVERNOR.tickOnRenderThread();
            if (++lobbyScanCounter >= LOBBY_SCAN_INTERVAL_TICKS) {
                lobbyScanCounter = 0;
                updateLobbyVisibleScope(client);
            }
        });

        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> onDisconnect());
        ClientLifecycleEvents.CLIENT_STOPPING.register(client -> GOVERNOR.shutdown());

        registerDiagnosticCommands();
    }

    public static SkinMemoryGovernor governor() {
        return GOVERNOR;
    }

    public static SharedTexturePool texturePool() {
        return TEXTURE_POOL;
    }

    public static boolean isEnabled() {
        return SkinAssetConfig.isOnDemandEnabled();
    }

    public static void onResourceReload() {
        MANIFEST_AVAILABILITY.clear();
        PROXY_CACHE.clear();
        SkinIconResolver.clearCache();
        GOVERNOR.invalidateAll(false);
    }

    public static void onDisconnect() {
        releaseLobbyScope();
        PROXY_CACHE.clear();
        GOVERNOR.invalidateAll(true);
    }

    /** Called when the player hot-switches memory tier or texture quality in ModMenu (no F3+T needed). */
    public static void onQualityOrTierChanged() {
        GOVERNOR.invalidateAll(false);
    }

    /**
     * Checks whether {@code definition} can be served by the on-demand streaming runtime (either via a
     * registered custom {@code SkinAssetLoader} or via a JSON model resource discovered on disk).
     */
    public static boolean supportsOnDemand(SkinDefinition definition) {
        if (definition == null || !isEnabled()) {
            return false;
        }
        String entry = definition.type() + "/" + definition.id();
        return MANIFEST_AVAILABILITY.computeIfAbsent(entry, ignored -> {
            if (SkinAssetApi.hasCustomLoader(definition)) {
                return true;
            }
            Minecraft mc = Minecraft.getInstance();
            return mc != null && mc.getResourceManager() != null
                    && StandaloneJsonSkinLoader.hasJsonModelResource(mc.getResourceManager(), definition);
        });
    }

    /** Returns a lightweight {@link LazySkinBakedModel} proxy for {@code definition}, or null if unsupported. */
    public static @Nullable LazySkinBakedModel proxyModel(
            SkinDefinition definition,
            boolean inHand,
            BakedModel fallback) {
        if (definition == null || !isEnabled() || SkinAssetApi.hasCustomLoader(definition)) {
            return null;
        }
        if (!supportsOnDemand(definition)) {
            return null;
        }
        String entry = definition.type() + "/" + definition.id();
        String cacheKey = entry + "#" + (inHand ? '1' : '0');
        LazySkinBakedModel existing = PROXY_CACHE.get(cacheKey);
        if (existing != null && existing.fallback() == fallback) {
            return existing;
        }
        LazySkinBakedModel created = new LazySkinBakedModel(entry, definition, inHand, fallback);
        PROXY_CACHE.put(cacheKey, created);
        return created;
    }

    /** Static convenience wrappers matching {@link SkinAssetApi}. */
    public static ScopeToken acquireScope(AssetScopeKind kind, Collection<String> skinEntries) {
        return BACKEND.acquireScope(kind, skinEntries);
    }

    public static void releaseScope(@Nullable ScopeToken token) {
        BACKEND.releaseScope(token);
    }

    public static <T extends ManagedSkinAsset> @Nullable T getIfReady(String skinEntry, Class<T> type) {
        return BACKEND.getIfReady(skinEntry, type);
    }

    public static void requestLoad(String skinEntry, LoadPriority priority) {
        BACKEND.requestLoad(skinEntry, priority);
    }

    private static final class BackendImpl implements SkinAssetApi.Backend {
        @Override
        public ScopeToken acquireScope(AssetScopeKind kind, Collection<String> skinEntries) {
            return GOVERNOR.acquireScope(kind, skinEntries);
        }

        @Override
        public void releaseScope(ScopeToken token) {
            if (token != null) {
                token.release();
            }
        }

        @Override
        public <T extends ManagedSkinAsset> @Nullable T getIfReady(String skinEntry, Class<T> type) {
            return GOVERNOR.getIfReady(skinEntry, type);
        }

        @Override
        public void requestLoad(String skinEntry, LoadPriority priority) {
            GOVERNOR.requestLoad(skinEntry, priority);
        }

        @Override
        public boolean isOnDemandEnabled() {
            return SkinAssetConfig.isOnDemandEnabled();
        }

        @Override
        public AssetBudgetHints currentBudgetHints() {
            return SkinAssetConfig.effectiveBudget().toHints();
        }

        @Override
        public @Nullable ResourceLocation resolveFlatIcon(String skinEntry) {
            return SkinIconResolver.resolve(skinEntry);
        }

        @Override
        public void recordDownsample(ResourceLocation texture, int fromW, int fromH, int toW, int toH) {
            GOVERNOR.recordDownsample();
            HabiLotteryMod.LOGGER.debug("Downsampled standalone skin texture {} from {}x{} to {}x{}",
                    texture, fromW, fromH, toW, toH);
        }
    }

    // ---- Lobby proximity scope ----

    private static void updateLobbyVisibleScope(Minecraft mc) {
        if (mc == null || mc.level == null || mc.player == null || !isEnabled()) {
            releaseLobbyScope();
            return;
        }
        // Only maintain LOBBY_VISIBLE while in lobby; during active matches MATCH scope takes over.
        if (CardGuiGameState.gameActiveOrStarting()) {
            releaseLobbyScope();
            return;
        }
        Set<String> visible = new LinkedHashSet<>();
        // Local player's own equipped hat & back cosmetics (never weapons in lobby).
        String ownHat = SkinClient.equippedSkinId("hat");
        if (ownHat != null && !ownHat.isBlank() && !"default".equals(ownHat)) {
            visible.add("hat/" + ownHat);
        }
        String ownBack = SkinClient.equippedSkinId("back");
        if (ownBack != null && !ownBack.isBlank() && !"default".equals(ownBack)) {
            visible.add("back/" + ownBack);
        }
        // Nearby visible players' worn hat/back cosmetics within 48 blocks.
        for (AbstractClientPlayer player : mc.level.players()) {
            if (player == null || player.isSpectator() || player.isInvisibleTo(mc.player)) {
                continue;
            }
            if (player != mc.player && player.distanceToSqr(mc.player) > LOBBY_SCAN_RADIUS_SQ) {
                continue;
            }
            ItemStack head = player.getItemBySlot(EquipmentSlot.HEAD);
            String headEntry = SkinItems.entryOf(head);
            if (headEntry != null && headEntry.startsWith("hat/")) {
                visible.add(headEntry);
            }
            BackSkinClient.appearanceFor(player).ifPresent(skin -> visible.add("back/" + skin.id()));
        }
        if (visible.equals(lastLobbyEntries)) {
            return;
        }
        ScopeToken next = visible.isEmpty() ? null : GOVERNOR.acquireScope(AssetScopeKind.LOBBY_VISIBLE, visible);
        ScopeToken prev = lobbyScopeToken;
        lobbyScopeToken = next;
        lastLobbyEntries = Set.copyOf(visible);
        if (prev != null) {
            prev.release();
        }
    }

    public static void releaseLobbyScope() {
        ScopeToken prev = lobbyScopeToken;
        lobbyScopeToken = null;
        lastLobbyEntries = Set.of();
        if (prev != null) {
            prev.release();
        }
    }

    // ---- Diagnostic client command: /hlt skins mem ----

    private static void registerDiagnosticCommands() {
        ClientCommandRegistrationCallback.EVENT.register((dispatcher, registryAccess) -> {
            for (String root : new String[]{"hlt", "habitrain_lottery"}) {
                dispatcher.register(ClientCommandManager.literal(root)
                        .then(ClientCommandManager.literal("skins")
                                .then(ClientCommandManager.literal("mem")
                                        .executes(ctx -> {
                                            ctx.getSource().sendFeedback(formatDiagnostics(GOVERNOR.diagnostics()));
                                            return 1;
                                        }))));
            }
        });
    }

    public static Component formatDiagnostics(SkinMemoryGovernor.DiagnosticsSnapshot s) {
        double vramMb = s.vramUsedBytes() / (1024.0 * 1024.0);
        double vramLimitMb = s.vramLimitBytes() / (1024.0 * 1024.0);
        double heapMb = s.heapUsedBytes() / (1024.0 * 1024.0);
        double heapLimitMb = s.heapLimitBytes() / (1024.0 * 1024.0);
        StringBuilder scopes = new StringBuilder();
        for (Map.Entry<AssetScopeKind, Integer> e : s.activeScopesByKind().entrySet()) {
            if (!scopes.isEmpty()) scopes.append(", ");
            scopes.append(e.getKey().name()).append('=').append(e.getValue());
        }
        if (scopes.isEmpty()) {
            scopes.append("none");
        }
        return Component.literal(String.format(Locale.ROOT,
                "§6[SkinAssetRuntime]§r mode=%s tier=%s maxTex=%d gen=%d\n"
                        + "  §bVRAM§r: %.2f / %.0f MiB | §bHeap§r: %.2f / %.0f MiB | §bTextures§r: live=%d pendingDel=%d\n"
                        + "  §aAssets§r: ready=%d lru=%d queued=%d io=%d upload=%d failed=%d\n"
                        + "  §eScopes (%d)§r: %s\n"
                        + "  §7Totals§r: loads=%d evictions=%d downsamples=%d",
                s.onDemandEnabled() ? "ON_DEMAND" : "LEGACY",
                s.resolvedTier().name(),
                s.maxTextureSize(),
                s.generation(),
                vramMb, vramLimitMb,
                heapMb, heapLimitMb,
                s.liveSharedTextures(), s.pendingTextureDeletes(),
                s.readyCount(), s.lruCount(), s.queuedCount(), s.loadingCount(), s.pendingUploadCount(), s.failedCount(),
                s.activeScopeCount(), scopes,
                s.totalLoads(), s.totalEvictions(), s.totalDownsamples()));
    }
}
