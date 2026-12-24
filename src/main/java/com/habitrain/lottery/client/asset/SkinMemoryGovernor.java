package com.habitrain.lottery.client.asset;

import com.habitrain.lottery.HabiLotteryMod;
import com.habitrain.lottery.api.skin.HabiSkinApi;
import com.habitrain.lottery.api.skin.SkinDefinition;
import com.habitrain.lottery.api.skin.client.asset.AssetBudgetHints;
import com.habitrain.lottery.api.skin.client.asset.AssetScopeKind;
import com.habitrain.lottery.api.skin.client.asset.LoadPriority;
import com.habitrain.lottery.api.skin.client.asset.ManagedSkinAsset;
import com.habitrain.lottery.api.skin.client.asset.PreparedAsset;
import com.habitrain.lottery.api.skin.client.asset.ScopeToken;
import com.habitrain.lottery.api.skin.client.asset.SkinAssetApi;
import com.habitrain.lottery.api.skin.client.asset.SkinAssetKey;
import com.habitrain.lottery.api.skin.client.asset.SkinAssetLoader;
import net.fabricmc.api.EnvType;
import net.fabricmc.api.Environment;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.TextureManager;
import net.minecraft.server.packs.resources.ResourceManager;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.PriorityQueue;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Supplier;

/**
 * Dual-budget (VRAM + Heap) asynchronous skin asset scheduler, reference-counted scope tracker,
 * frame-budget GPU uploader, and LRU+TTL eviction governor.
 *
 * <p>State machine per skin entry:
 * {@code UNLOADED -> QUEUED -> LOADING_IO -> PENDING_UPLOAD -> READY <-> EVICTABLE_LRU -> UNLOADED}
 * (plus {@code FAILED_BACKOFF} to prevent per-frame retry storms on missing/broken assets).</p>
 */
@Environment(EnvType.CLIENT)
public final class SkinMemoryGovernor {
    public static final long FRAME_UPLOAD_BUDGET_NANOS = 2_000_000L; // 2.0 ms
    public static final long FRAME_UPLOAD_BUDGET_BYTES = 4L * 1024L * 1024L; // 4 MiB
    public static final long FAILURE_BACKOFF_MS = 15_000L;
    public static final long DYNAMIC_WORLD_TTL_MS = 60_000L;
    private static final long OVER_BUDGET_WARN_INTERVAL_MS = 60_000L;

    public enum State {
        UNLOADED,
        QUEUED,
        LOADING_IO,
        PENDING_UPLOAD,
        READY,
        EVICTABLE_LRU,
        FAILED_BACKOFF
    }

    public record DiagnosticsSnapshot(
            boolean onDemandEnabled,
            SkinAssetConfig.MemoryTier resolvedTier,
            int maxTextureSize,
            long vramUsedBytes,
            long vramLimitBytes,
            long heapUsedBytes,
            long heapLimitBytes,
            int readyCount,
            int lruCount,
            int queuedCount,
            int loadingCount,
            int pendingUploadCount,
            int failedCount,
            int activeScopeCount,
            Map<AssetScopeKind, Integer> activeScopesByKind,
            int liveSharedTextures,
            int pendingTextureDeletes,
            long totalLoads,
            long totalEvictions,
            long totalDownsamples,
            long generation) {
    }

    private static final class EntrySlot {
        final String skinEntry;
        State state = State.UNLOADED;
        int refCount;
        LoadPriority priority = LoadPriority.DYNAMIC;
        long generation;
        long lastAccessMs;
        long becameEvictableMs;
        long retryAfterMs;
        @Nullable PreparedAsset<?> prepared;
        @Nullable ManagedSkinAsset asset;
        long dynamicTouchMs;

        EntrySlot(String skinEntry) {
            this.skinEntry = skinEntry;
        }
    }

    private record QueuedUpload(String skinEntry, long generation, LoadPriority priority, long seq) {
    }

    private final class TokenImpl implements ScopeToken {
        final AssetScopeKind kind;
        final Set<String> entries;
        boolean released;

        TokenImpl(AssetScopeKind kind, Set<String> entries) {
            this.kind = kind;
            this.entries = entries;
        }

        @Override
        public AssetScopeKind kind() {
            return kind;
        }

        @Override
        public boolean isReleased() {
            return released;
        }

        @Override
        public void release() {
            releaseScopeToken(this);
        }
    }

    private final SkinAssetLoader<?> defaultJsonLoader;
    private final SharedTexturePool texturePool;
    private final Supplier<ResourceManager> resourceManagerSupplier;
    private final Supplier<TextureManager> textureManagerSupplier;
    private final Supplier<SkinAssetConfig.EffectiveBudget> budgetSupplier;
    private final Supplier<Long> clockMs;
    private final java.util.function.Function<String, @Nullable SkinDefinition> definitionLookup;
    private final boolean requireTextureManager;

    private final Map<String, EntrySlot> slots = new HashMap<>();
    private final Set<TokenImpl> activeTokens = new HashSet<>();
    private final PriorityQueue<QueuedUpload> pendingUploads = new PriorityQueue<>(
            Comparator.comparingInt((QueuedUpload u) -> u.priority.ordinal())
                    .thenComparingLong(QueuedUpload::seq));
    private final AtomicLong uploadSeq = new AtomicLong();
    private final AtomicLong generation = new AtomicLong(1L);
    private final AtomicLong totalLoads = new AtomicLong();
    private final AtomicLong totalEvictions = new AtomicLong();
    private final AtomicLong totalDownsamples = new AtomicLong();

    private final ExecutorService ioExecutor;
    private volatile boolean shutdown;
    private long activeVramBytes;
    private long activeHeapBytes;
    private long lastOverBudgetWarnMs;

    public SkinMemoryGovernor(
            SkinAssetLoader<?> defaultJsonLoader,
            SharedTexturePool texturePool) {
        this(
                defaultJsonLoader,
                texturePool,
                () -> {
                    Minecraft mc = Minecraft.getInstance();
                    return mc == null ? null : mc.getResourceManager();
                },
                () -> {
                    Minecraft mc = Minecraft.getInstance();
                    return mc == null ? null : mc.getTextureManager();
                },
                SkinAssetConfig::effectiveBudget,
                System::currentTimeMillis,
                entry -> HabiSkinApi.fromEntry(entry).orElse(null),
                true);
    }

    /** Constructor with injectable dependencies for headless unit tests. */
    public SkinMemoryGovernor(
            SkinAssetLoader<?> defaultJsonLoader,
            SharedTexturePool texturePool,
            Supplier<ResourceManager> resourceManagerSupplier,
            Supplier<TextureManager> textureManagerSupplier,
            Supplier<SkinAssetConfig.EffectiveBudget> budgetSupplier,
            Supplier<Long> clockMs) {
        this(defaultJsonLoader, texturePool, resourceManagerSupplier, textureManagerSupplier,
                budgetSupplier, clockMs, entry -> HabiSkinApi.fromEntry(entry).orElse(null), false);
    }

    /** Full constructor with custom definition lookup for isolated headless unit tests. */
    SkinMemoryGovernor(
            SkinAssetLoader<?> defaultJsonLoader,
            SharedTexturePool texturePool,
            Supplier<ResourceManager> resourceManagerSupplier,
            Supplier<TextureManager> textureManagerSupplier,
            Supplier<SkinAssetConfig.EffectiveBudget> budgetSupplier,
            Supplier<Long> clockMs,
            java.util.function.Function<String, @Nullable SkinDefinition> definitionLookup,
            boolean requireTextureManager) {
        this.defaultJsonLoader = Objects.requireNonNull(defaultJsonLoader, "defaultJsonLoader");
        this.texturePool = Objects.requireNonNull(texturePool, "texturePool");
        this.resourceManagerSupplier = Objects.requireNonNull(resourceManagerSupplier, "resourceManagerSupplier");
        this.textureManagerSupplier = Objects.requireNonNull(textureManagerSupplier, "textureManagerSupplier");
        this.budgetSupplier = Objects.requireNonNull(budgetSupplier, "budgetSupplier");
        this.clockMs = Objects.requireNonNull(clockMs, "clockMs");
        this.definitionLookup = Objects.requireNonNull(definitionLookup, "definitionLookup");
        this.requireTextureManager = requireTextureManager;

        int threads = Math.max(2, Math.min(4, Runtime.getRuntime().availableProcessors() / 2));
        AtomicInteger id = new AtomicInteger(1);
        this.ioExecutor = Executors.newFixedThreadPool(threads, r -> {
            Thread t = new Thread(r, "habitrain-skin-io-" + id.getAndIncrement());
            t.setDaemon(true);
            t.setPriority(Math.max(Thread.MIN_PRIORITY, Thread.NORM_PRIORITY - 2));
            return t;
        });
    }

    public SharedTexturePool texturePool() {
        return texturePool;
    }

    public long currentGeneration() {
        return generation.get();
    }

    public void recordDownsample() {
        totalDownsamples.incrementAndGet();
    }

    synchronized State stateOf(String skinEntry) {
        EntrySlot slot = slots.get(skinEntry);
        return slot == null ? State.UNLOADED : slot.state;
    }

    public synchronized ScopeToken acquireScope(AssetScopeKind kind, Collection<String> skinEntries) {
        if (shutdown || kind == null || skinEntries == null || skinEntries.isEmpty()) {
            return new TokenImpl(kind == null ? AssetScopeKind.DYNAMIC_WORLD : kind, Set.of());
        }
        Set<String> normalized = new LinkedHashSet<>();
        for (String raw : skinEntries) {
            if (raw == null || raw.isBlank() || raw.endsWith("/default")) {
                continue;
            }
            normalized.add(raw);
        }
        TokenImpl token = new TokenImpl(kind, Set.copyOf(normalized));
        if (normalized.isEmpty()) {
            token.released = true;
            return token;
        }
        activeTokens.add(token);
        if (kind == AssetScopeKind.UI_ICON) {
            // UI_ICON tracks 2D flat icon screens only; never pins or loads 3D models.
            return token;
        }
        LoadPriority priority = priorityForScope(kind);
        long now = clockMs.get();
        for (String entry : normalized) {
            EntrySlot slot = slots.computeIfAbsent(entry, EntrySlot::new);
            slot.refCount++;
            slot.lastAccessMs = now;
            if (slot.state == State.EVICTABLE_LRU) {
                slot.state = State.READY;
                slot.becameEvictableMs = 0L;
            } else if (slot.state == State.UNLOADED
                    || (slot.state == State.FAILED_BACKOFF && now >= slot.retryAfterMs)) {
                scheduleLoadLocked(slot, priority, now);
            } else if (slot.state == State.QUEUED && priority.ordinal() < slot.priority.ordinal()) {
                slot.priority = priority;
            }
        }
        return token;
    }

    private synchronized void releaseScopeToken(TokenImpl token) {
        if (token.released) {
            return;
        }
        token.released = true;
        activeTokens.remove(token);
        if (token.kind == AssetScopeKind.UI_ICON) {
            return;
        }
        long now = clockMs.get();
        for (String entry : token.entries) {
            EntrySlot slot = slots.get(entry);
            if (slot == null) {
                continue;
            }
            slot.refCount = Math.max(0, slot.refCount - 1);
            if (slot.refCount == 0 && slot.dynamicTouchMs == 0L && slot.state == State.READY) {
                slot.state = State.EVICTABLE_LRU;
                slot.becameEvictableMs = now;
            }
        }
    }

    /** Requests asynchronous loading of one skin entry (non-blocking). */
    public synchronized void requestLoad(String skinEntry, LoadPriority priority) {
        if (shutdown || skinEntry == null || skinEntry.isBlank() || skinEntry.endsWith("/default")) {
            return;
        }
        long now = clockMs.get();
        EntrySlot slot = slots.computeIfAbsent(skinEntry, EntrySlot::new);
        slot.lastAccessMs = now;
        if (priority == LoadPriority.DYNAMIC || slot.refCount == 0) {
            slot.dynamicTouchMs = now;
        }
        if (slot.state == State.EVICTABLE_LRU) {
            slot.state = State.READY;
            slot.becameEvictableMs = 0L;
            return;
        }
        if (slot.state == State.UNLOADED
                || (slot.state == State.FAILED_BACKOFF && now >= slot.retryAfterMs)) {
            scheduleLoadLocked(slot, priority == null ? LoadPriority.DYNAMIC : priority, now);
        } else if (slot.state == State.QUEUED && priority != null && priority.ordinal() < slot.priority.ordinal()) {
            slot.priority = priority;
        }
    }

    /** Returns the ready managed asset if loaded and matching {@code type}, otherwise {@code null} (never blocks). */
    public synchronized <T extends ManagedSkinAsset> @Nullable T getIfReady(String skinEntry, Class<T> type) {
        if (skinEntry == null || type == null) {
            return null;
        }
        EntrySlot slot = slots.get(skinEntry);
        if (slot == null || (slot.state != State.READY && slot.state != State.EVICTABLE_LRU)) {
            return null;
        }
        ManagedSkinAsset asset = slot.asset;
        if (asset == null || !type.isInstance(asset)) {
            return null;
        }
        slot.lastAccessMs = clockMs.get();
        return type.cast(asset);
    }

    private void scheduleLoadLocked(EntrySlot slot, LoadPriority priority, long now) {
        SkinDefinition definition = definitionLookup.apply(slot.skinEntry);
        if (definition == null) {
            slot.state = State.FAILED_BACKOFF;
            slot.retryAfterMs = now + FAILURE_BACKOFF_MS;
            return;
        }
        ResourceManager resources = resourceManagerSupplier.get();
        if (resources == null && requireTextureManager) {
            return;
        }
        long gen = generation.get();
        slot.state = State.QUEUED;
        slot.priority = priority;
        slot.generation = gen;
        AssetBudgetHints hints = budgetSupplier.get().toHints();
        SkinAssetLoader<?> customLoader = SkinAssetApi.findCustomLoader(definition);
        SkinAssetLoader<?> loader = customLoader != null ? customLoader : defaultJsonLoader;
        SkinAssetKey key = new SkinAssetKey(slot.skinEntry, definition);

        ioExecutor.execute(() -> runIoTask(key, loader, resources, hints, gen, priority));
    }

    private void runIoTask(
            SkinAssetKey key,
            SkinAssetLoader<?> loader,
            ResourceManager resources,
            AssetBudgetHints hints,
            long taskGen,
            LoadPriority priority) {
        synchronized (this) {
            if (shutdown || generation.get() != taskGen) {
                return;
            }
            EntrySlot slot = slots.get(key.skinEntry());
            if (slot == null || slot.generation != taskGen || slot.state != State.QUEUED) {
                return;
            }
            slot.state = State.LOADING_IO;
        }

        PreparedAsset<?> prepared = null;
        boolean handoffSucceeded = false;
        try {
            prepared = loader.prepareAsync(key, resources, hints);
            if (prepared == null) {
                markFailed(key.skinEntry(), taskGen, null);
                return;
            }
            synchronized (this) {
                if (!shutdown && generation.get() == taskGen) {
                    EntrySlot slot = slots.get(key.skinEntry());
                    if (slot != null && slot.generation == taskGen && slot.state == State.LOADING_IO) {
                        slot.prepared = prepared;
                        slot.state = State.PENDING_UPLOAD;
                        pendingUploads.add(new QueuedUpload(
                                key.skinEntry(), taskGen, slot.priority, uploadSeq.incrementAndGet()));
                        handoffSucceeded = true;
                    }
                }
            }
        } catch (Throwable failure) {
            markFailed(key.skinEntry(), taskGen, failure);
        } finally {
            if (!handoffSucceeded && prepared != null) {
                closeQuietly(prepared);
            }
        }
    }

    private synchronized void markFailed(String skinEntry, long taskGen, @Nullable Throwable failure) {
        if (generation.get() != taskGen) {
            return;
        }
        EntrySlot slot = slots.get(skinEntry);
        if (slot == null || slot.generation != taskGen) {
            return;
        }
        slot.state = State.FAILED_BACKOFF;
        slot.retryAfterMs = clockMs.get() + FAILURE_BACKOFF_MS;
        if (failure != null) {
            HabiLotteryMod.LOGGER.debug("On-demand skin asset load failed for {}: {}", skinEntry, failure.toString());
        }
    }

    /**
     * Executed once per client tick on the render thread: commits queued GPU uploads within the
     * per-frame budget ({@value #FRAME_UPLOAD_BUDGET_NANOS} ns / {@value #FRAME_UPLOAD_BUDGET_BYTES} B),
     * expires dynamic touches, evicts zero-ref LRU/TTL entries, and drains up to 4 GPU deletes.
     */
    public void tickOnRenderThread() {
        if (shutdown) {
            return;
        }
        TextureManager textures = textureManagerSupplier.get();
        if (textures == null && requireTextureManager) {
            return;
        }

        long startNs = System.nanoTime();
        long uploadedBytes = 0L;
        int committedThisFrame = 0;

        while (true) {
            PreparedAsset<?> toCommit;
            String skinEntry;
            long taskGen;
            synchronized (this) {
                QueuedUpload next = pendingUploads.poll();
                if (next == null) {
                    break;
                }
                EntrySlot slot = slots.get(next.skinEntry);
                if (slot == null || slot.state != State.PENDING_UPLOAD || slot.prepared == null) {
                    continue;
                }
                if (next.generation != generation.get() || slot.generation != next.generation) {
                    PreparedAsset<?> stale = slot.prepared;
                    slot.prepared = null;
                    slot.state = State.UNLOADED;
                    closeQuietly(stale);
                    continue;
                }
                long estBytes = Math.max(0L, slot.prepared.estimatedUploadBytes());
                if (committedThisFrame > 0
                        && (System.nanoTime() - startNs >= FRAME_UPLOAD_BUDGET_NANOS
                        || uploadedBytes + estBytes > FRAME_UPLOAD_BUDGET_BYTES)) {
                    pendingUploads.add(next);
                    break;
                }
                toCommit = slot.prepared;
                slot.prepared = null;
                skinEntry = next.skinEntry;
                taskGen = next.generation;
                uploadedBytes += estBytes;
            }

            ManagedSkinAsset committed = null;
            try {
                committed = toCommit.commitOnRenderThread(textures);
            } catch (Throwable failure) {
                closeQuietly(toCommit);
                markFailed(skinEntry, taskGen, failure);
                continue;
            }

            boolean accepted = false;
            synchronized (this) {
                if (!shutdown && generation.get() == taskGen) {
                    EntrySlot slot = slots.get(skinEntry);
                    if (slot != null && slot.generation == taskGen && slot.state == State.PENDING_UPLOAD) {
                        if (committed == null) {
                            slot.state = State.FAILED_BACKOFF;
                            slot.retryAfterMs = clockMs.get() + FAILURE_BACKOFF_MS;
                        } else {
                            slot.asset = committed;
                            long now = clockMs.get();
                            slot.lastAccessMs = now;
                            activeVramBytes += Math.max(0L, committed.estimatedVramBytes());
                            activeHeapBytes += Math.max(0L, committed.estimatedHeapBytes());
                            if (slot.refCount > 0 || (slot.dynamicTouchMs > 0L && now - slot.dynamicTouchMs < DYNAMIC_WORLD_TTL_MS)) {
                                slot.state = State.READY;
                                slot.becameEvictableMs = 0L;
                            } else {
                                slot.state = State.EVICTABLE_LRU;
                                slot.becameEvictableMs = now;
                            }
                            totalLoads.incrementAndGet();
                            accepted = true;
                        }
                    }
                }
            }
            if (!accepted && committed != null) {
                unloadQuietly(committed, textures);
            }
            committedThisFrame++;
        }

        evictOverBudgetOrExpired(textures);
        texturePool.drainPendingDeletes(textures, SharedTexturePool.MAX_DELETES_PER_TICK);
    }

    private void evictOverBudgetOrExpired(TextureManager textures) {
        SkinAssetConfig.EffectiveBudget budget = budgetSupplier.get();
        long now = clockMs.get();
        List<ManagedSkinAsset> toUnload = new ArrayList<>();

        synchronized (this) {
            List<EntrySlot> evictable = new ArrayList<>();
            for (EntrySlot slot : slots.values()) {
                if (slot.state == State.READY && slot.refCount == 0 && slot.dynamicTouchMs > 0L
                        && now - slot.dynamicTouchMs >= DYNAMIC_WORLD_TTL_MS) {
                    slot.dynamicTouchMs = 0L;
                    slot.state = State.EVICTABLE_LRU;
                    slot.becameEvictableMs = now;
                }
                if (slot.state == State.EVICTABLE_LRU && slot.refCount == 0 && slot.asset != null) {
                    evictable.add(slot);
                }
            }

            // 1) Evict TTL-expired zero-ref entries first.
            Iterator<EntrySlot> it = evictable.iterator();
            while (it.hasNext()) {
                EntrySlot slot = it.next();
                if (slot.becameEvictableMs > 0L && now - slot.becameEvictableMs >= budget.idleTtlMillis()) {
                    toUnload.add(evictSlotLocked(slot));
                    it.remove();
                }
            }

            // 2) Evict oldest zero-ref LRU entries while VRAM or Heap exceeds soft budget.
            if (activeVramBytes > budget.vramLimitBytes() || activeHeapBytes > budget.heapLimitBytes()) {
                evictable.sort(Comparator.comparingLong(s -> s.lastAccessMs));
                for (EntrySlot slot : evictable) {
                    if (activeVramBytes <= budget.vramLimitBytes() && activeHeapBytes <= budget.heapLimitBytes()) {
                        break;
                    }
                    toUnload.add(evictSlotLocked(slot));
                }
                // Iron rule: never evict refCount > 0 entries; emit rate-limited warning if still over budget.
                if ((activeVramBytes > budget.vramLimitBytes() || activeHeapBytes > budget.heapLimitBytes())
                        && now - lastOverBudgetWarnMs >= OVER_BUDGET_WARN_INTERVAL_MS) {
                    lastOverBudgetWarnMs = now;
                    HabiLotteryMod.LOGGER.warn(
                            "Active pinned skin assets exceed soft budget (VRAM {}/{} MiB, Heap {}/{} MiB); retaining pinned entries",
                            String.format(java.util.Locale.ROOT, "%.1f", activeVramBytes / (1024.0 * 1024.0)),
                            budget.vramLimitBytes() / (1024L * 1024L),
                            String.format(java.util.Locale.ROOT, "%.1f", activeHeapBytes / (1024.0 * 1024.0)),
                            budget.heapLimitBytes() / (1024L * 1024L));
                }
            }
        }

        for (ManagedSkinAsset asset : toUnload) {
            unloadQuietly(asset, textures);
        }
    }

    private ManagedSkinAsset evictSlotLocked(EntrySlot slot) {
        ManagedSkinAsset asset = slot.asset;
        slot.asset = null;
        slot.state = State.UNLOADED;
        slot.becameEvictableMs = 0L;
        if (asset != null) {
            activeVramBytes = Math.max(0L, activeVramBytes - Math.max(0L, asset.estimatedVramBytes()));
            activeHeapBytes = Math.max(0L, activeHeapBytes - Math.max(0L, asset.estimatedHeapBytes()));
            totalEvictions.incrementAndGet();
        }
        return asset;
    }

    /**
     * Full eviction on DISCONNECT, F3+T reload, or quality/tier hot-switch.
     *
     * @param clearScopes true on DISCONNECT (drops all scopes); false on F3+T or quality switch
     *                    (preserves active scopes and re-enqueues pinned entries under the new generation)
     */
    public void invalidateAll(boolean clearScopes) {
        TextureManager textures = textureManagerSupplier.get();
        List<PreparedAsset<?>> preparedToClose = new ArrayList<>();
        List<ManagedSkinAsset> assetsToUnload = new ArrayList<>();
        List<String> toReloadAfter = new ArrayList<>();

        synchronized (this) {
            generation.incrementAndGet();
            pendingUploads.clear();
            if (clearScopes) {
                for (TokenImpl token : activeTokens) {
                    token.released = true;
                }
                activeTokens.clear();
            }
            for (EntrySlot slot : slots.values()) {
                if (slot.prepared != null) {
                    preparedToClose.add(slot.prepared);
                    slot.prepared = null;
                }
                if (slot.asset != null) {
                    assetsToUnload.add(slot.asset);
                    slot.asset = null;
                    totalEvictions.incrementAndGet();
                }
                slot.state = State.UNLOADED;
                slot.becameEvictableMs = 0L;
                slot.dynamicTouchMs = 0L;
                if (clearScopes) {
                    slot.refCount = 0;
                } else if (slot.refCount > 0) {
                    toReloadAfter.add(slot.skinEntry);
                }
            }
            if (clearScopes) {
                slots.clear();
            }
            activeVramBytes = 0L;
            activeHeapBytes = 0L;
        }

        for (PreparedAsset<?> p : preparedToClose) {
            closeQuietly(p);
        }
        for (ManagedSkinAsset a : assetsToUnload) {
            unloadQuietly(a, textures);
        }
        texturePool.releaseAll(textures);

        if (!clearScopes && !toReloadAfter.isEmpty()) {
            synchronized (this) {
                long now = clockMs.get();
                for (String entry : toReloadAfter) {
                    EntrySlot slot = slots.get(entry);
                    if (slot != null && slot.refCount > 0 && slot.state == State.UNLOADED) {
                        scheduleLoadLocked(slot, LoadPriority.MATCH_PLAYER, now);
                    }
                }
            }
        }
    }

    public void shutdown() {
        shutdown = true;
        invalidateAll(true);
        ioExecutor.shutdownNow();
    }

    public synchronized DiagnosticsSnapshot diagnostics() {
        SkinAssetConfig.EffectiveBudget budget = budgetSupplier.get();
        int ready = 0, lru = 0, queued = 0, loading = 0, pending = 0, failed = 0;
        for (EntrySlot slot : slots.values()) {
            switch (slot.state) {
                case READY -> ready++;
                case EVICTABLE_LRU -> lru++;
                case QUEUED -> queued++;
                case LOADING_IO -> loading++;
                case PENDING_UPLOAD -> pending++;
                case FAILED_BACKOFF -> failed++;
                default -> { }
            }
        }
        Map<AssetScopeKind, Integer> byKind = new EnumMap<>(AssetScopeKind.class);
        for (TokenImpl token : activeTokens) {
            byKind.merge(token.kind, 1, Integer::sum);
        }
        return new DiagnosticsSnapshot(
                SkinAssetConfig.isOnDemandEnabled(),
                budget.resolvedTier(),
                budget.maxTextureSize(),
                activeVramBytes,
                budget.vramLimitBytes(),
                activeHeapBytes,
                budget.heapLimitBytes(),
                ready,
                lru,
                queued,
                loading,
                pending,
                failed,
                activeTokens.size(),
                Map.copyOf(byKind),
                texturePool.liveTextureCount(),
                texturePool.pendingDeleteCount(),
                totalLoads.get(),
                totalEvictions.get(),
                totalDownsamples.get(),
                generation.get());
    }

    private static LoadPriority priorityForScope(AssetScopeKind kind) {
        return switch (kind) {
            case UI_3D -> LoadPriority.IMMEDIATE_PREVIEW;
            case MATCH -> LoadPriority.MATCH_PLAYER;
            case LOBBY_VISIBLE -> LoadPriority.UI_CURRENT_PAGE;
            case UI_ICON -> LoadPriority.UI_PREFETCH;
            case REPLAY -> LoadPriority.MATCH_PLAYER;
            case DYNAMIC_WORLD -> LoadPriority.DYNAMIC;
        };
    }

    private static void closeQuietly(PreparedAsset<?> prepared) {
        try {
            prepared.close();
        } catch (Throwable ignored) {
        }
    }

    private static void unloadQuietly(ManagedSkinAsset asset, @Nullable TextureManager textures) {
        try {
            asset.unload(textures);
        } catch (Throwable ignored) {
        }
    }
}
