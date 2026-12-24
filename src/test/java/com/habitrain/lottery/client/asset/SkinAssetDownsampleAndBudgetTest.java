package com.habitrain.lottery.client.asset;

import com.habitrain.lottery.api.skin.SkinDefinition;
import com.habitrain.lottery.api.skin.SkinQuality;
import com.habitrain.lottery.api.skin.client.asset.AssetBudgetHints;
import com.habitrain.lottery.api.skin.client.asset.AssetScopeKind;
import com.habitrain.lottery.api.skin.client.asset.LoadPriority;
import com.habitrain.lottery.api.skin.client.asset.ManagedSkinAsset;
import com.habitrain.lottery.api.skin.client.asset.PreparedAsset;
import com.habitrain.lottery.api.skin.client.asset.ScopeToken;
import com.habitrain.lottery.api.skin.client.asset.SkinAssetApi;
import com.habitrain.lottery.api.skin.client.asset.SkinAssetKey;
import com.habitrain.lottery.api.skin.client.asset.SkinAssetLoader;
import net.minecraft.client.renderer.texture.TextureManager;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.ResourceManager;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.*;

class SkinAssetDownsampleAndBudgetTest {

    private static int abgr(int a, int r, int g, int b) {
        return ((a & 0xFF) << 24) | ((b & 0xFF) << 16) | ((g & 0xFF) << 8) | (r & 0xFF);
    }

    @Test
    void premultipliedBoxDownsampleAvoidsDarkHalosAtTransparentEdges() {
        // 2x2 block: 1 opaque bright white pixel + 3 fully transparent black pixels.
        // Naive RGB averaging would yield RGB=(64,64,64), A=64 (dark grey fringe);
        // premultiplied alpha preserves RGB=(255,255,255), A=64.
        int[] src = new int[] {
                abgr(255, 255, 255, 255), abgr(0, 0, 0, 0),
                abgr(0, 0, 0, 0),         abgr(0, 0, 0, 0)
        };
        int[] dst = SkinAssetApi.downsamplePixels2x2Premul(src, 2, 2, 2);
        assertEquals(1, dst.length);
        int out = dst[0];
        int a = (out >>> 24) & 0xFF;
        int b = (out >>> 16) & 0xFF;
        int g = (out >>> 8) & 0xFF;
        int r = out & 0xFF;
        assertEquals(64, a);
        assertEquals(255, r);
        assertEquals(255, g);
        assertEquals(255, b);
    }

    @Test
    void animationStripDownsampleRespectsFrameBoundariesWithoutBleeding() {
        // 2x4 vertical strip containing two 2x2 frames: Frame 0 = pure red, Frame 1 = pure blue.
        int red = abgr(255, 255, 0, 0);
        int blue = abgr(255, 0, 0, 255);
        int[] src = new int[] {
                red, red,
                red, red,
                blue, blue,
                blue, blue
        };
        int[] dst = SkinAssetApi.downsamplePixels2x2Premul(src, 2, 4, 2);
        assertEquals(2, dst.length);
        assertEquals(red, dst[0], "Frame 0 must stay pure red");
        assertEquals(blue, dst[1], "Frame 1 must stay pure blue");
    }

    @Test
    void budgetComputationFollowsThreeTiersAndQualityOverrides() {
        long gib = 1024L * 1024L * 1024L;
        long mib = 1024L * 1024L;

        var low4g = SkinAssetConfig.computeBudget(4L * gib, SkinAssetConfig.MemoryTier.AUTO, SkinAssetConfig.TextureQuality.AUTO);
        assertEquals(SkinAssetConfig.MemoryTier.LOW, low4g.resolvedTier());
        assertEquals(24L * mib, low4g.vramLimitBytes());
        assertEquals(16L * mib, low4g.heapLimitBytes());
        assertEquals(1024, low4g.maxTextureSize());
        assertTrue(low4g.lowMemoryMode());

        var std6g = SkinAssetConfig.computeBudget(6L * gib, SkinAssetConfig.MemoryTier.AUTO, SkinAssetConfig.TextureQuality.AUTO);
        assertEquals(SkinAssetConfig.MemoryTier.STANDARD, std6g.resolvedTier());
        assertEquals(48L * mib, std6g.vramLimitBytes());
        assertEquals(32L * mib, std6g.heapLimitBytes());
        assertEquals(2048, std6g.maxTextureSize());
        assertFalse(std6g.lowMemoryMode());

        var high8g = SkinAssetConfig.computeBudget(8L * gib, SkinAssetConfig.MemoryTier.AUTO, SkinAssetConfig.TextureQuality.AUTO);
        assertEquals(SkinAssetConfig.MemoryTier.HIGH, high8g.resolvedTier());
        assertEquals(96L * mib, high8g.vramLimitBytes());
        assertEquals(64L * mib, high8g.heapLimitBytes());
        assertEquals(2048, high8g.maxTextureSize());

        // Explicit texture quality overrides
        var forcedCompact = SkinAssetConfig.computeBudget(12L * gib, SkinAssetConfig.MemoryTier.HIGH, SkinAssetConfig.TextureQuality.COMPACT_1024);
        assertEquals(1024, forcedCompact.maxTextureSize());
        assertTrue(forcedCompact.lowMemoryMode());

        var forcedFull = SkinAssetConfig.computeBudget(3L * gib, SkinAssetConfig.MemoryTier.LOW, SkinAssetConfig.TextureQuality.FULL_2048);
        assertEquals(2048, forcedFull.maxTextureSize());
    }

    private static final class DummyAsset implements ManagedSkinAsset {
        final String id;
        final long vram;
        final long heap;
        final AtomicBoolean unloaded = new AtomicBoolean();

        DummyAsset(String id, long vram, long heap) {
            this.id = id;
            this.vram = vram;
            this.heap = heap;
        }

        @Override public long estimatedVramBytes() { return vram; }
        @Override public long estimatedHeapBytes() { return heap; }
        @Override public void unload(TextureManager textures) { unloaded.set(true); }
    }

    private static final class DummyPrepared implements PreparedAsset<DummyAsset> {
        final DummyAsset asset;
        final long uploadBytes;
        final AtomicBoolean closed = new AtomicBoolean();

        DummyPrepared(DummyAsset asset, long uploadBytes) {
            this.asset = asset;
            this.uploadBytes = uploadBytes;
        }

        @Override public long estimatedUploadBytes() { return uploadBytes; }
        @Override public DummyAsset commitOnRenderThread(TextureManager textures) { return asset; }
        @Override public void close() { closed.set(true); }
    }

    private static SkinDefinition fakeDef(String type, String id) {
        return new SkinDefinition(type, id, 0xFFFFFF,
                ResourceLocation.fromNamespaceAndPath("test", "item/" + id), SkinQuality.BLUE);
    }

    private static void awaitPendingAndTick(SkinMemoryGovernor gov, String entry) throws InterruptedException {
        long deadline = System.currentTimeMillis() + 5000L;
        while (System.currentTimeMillis() < deadline) {
            gov.tickOnRenderThread();
            if (gov.getIfReady(entry, DummyAsset.class) != null) {
                return;
            }
            Thread.sleep(5L);
        }
        fail("Timed out waiting for asset to become ready: " + entry + ", state=" + gov.stateOf(entry));
    }

    @Test
    void governorEnforcesPinnedIronRuleLruAndTtlEvictionAndUiIconIsolation() throws Exception {
        long mib = 1024L * 1024L;
        AtomicLong clock = new AtomicLong(1_000L);
        var budget = new SkinAssetConfig.EffectiveBudget(
                SkinAssetConfig.MemoryTier.LOW, 2L * mib, 2L * mib, 5_000L, 1024, true);

        Map<String, SkinDefinition> defs = Map.of(
                "knife/a", fakeDef("knife", "a"),
                "knife/b", fakeDef("knife", "b"),
                "knife/c", fakeDef("knife", "c")
        );
        AtomicInteger prepareCount = new AtomicInteger();
        SkinAssetLoader<DummyAsset> loader = (key, resources, hints) -> {
            prepareCount.incrementAndGet();
            return new DummyPrepared(new DummyAsset(key.skinEntry(), 1_500_000L, 500_000L), 1_500_000L);
        };

        SkinMemoryGovernor gov = new SkinMemoryGovernor(
                loader, new SharedTexturePool(), () -> null, () -> null, () -> budget, clock::get, defs::get, false);
        try {
            // UI_ICON must never trigger 3D loads or pin 3D slots.
            ScopeToken iconScope = gov.acquireScope(AssetScopeKind.UI_ICON, List.of("knife/a", "knife/b"));
            assertEquals(SkinMemoryGovernor.State.UNLOADED, gov.stateOf("knife/a"));
            assertEquals(0, prepareCount.get());

            // Acquire MATCH scope for a and b (3 MB total > 2 MB budget), iron rule must keep both alive!
            ScopeToken matchA = gov.acquireScope(AssetScopeKind.MATCH, List.of("knife/a"));
            ScopeToken matchB = gov.acquireScope(AssetScopeKind.MATCH, List.of("knife/b"));
            awaitPendingAndTick(gov, "knife/a");
            awaitPendingAndTick(gov, "knife/b");
            DummyAsset assetA = gov.getIfReady("knife/a", DummyAsset.class);
            DummyAsset assetB = gov.getIfReady("knife/b", DummyAsset.class);
            assertNotNull(assetA);
            assertNotNull(assetB);
            gov.tickOnRenderThread();
            assertFalse(assetA.unloaded.get(), "Pinned asset A must never be evicted");
            assertFalse(assetB.unloaded.get(), "Pinned asset B must never be evicted");

            // Release A while UI_ICON still active: A must become EVICTABLE_LRU and immediately get evicted because VRAM > 2 MB.
            matchA.release();
            assertEquals(SkinMemoryGovernor.State.EVICTABLE_LRU, gov.stateOf("knife/a"));
            gov.tickOnRenderThread();
            assertTrue(assetA.unloaded.get(), "Unpinned over-budget asset A must be evicted even while UI_ICON is open");
            assertNull(gov.getIfReady("knife/a", DummyAsset.class));
            assertFalse(assetB.unloaded.get(), "Pinned asset B must stay alive");

            // Release B (now within budget: 1.5 MB <= 2 MB), stays in EVICTABLE_LRU until TTL expires.
            matchB.release();
            gov.tickOnRenderThread();
            assertFalse(assetB.unloaded.get(), "Within-budget asset B should stay warm before TTL");
            clock.addAndGet(5_001L);
            gov.tickOnRenderThread();
            assertTrue(assetB.unloaded.get(), "TTL-expired zero-ref asset B must be evicted");

            iconScope.release();
        } finally {
            gov.shutdown();
        }
    }

    @Test
    void governorClosesStalePreparedAssetsOnGenerationInvalidationAndCapsFrameUploadBytes() throws Exception {
        long mib = 1024L * 1024L;
        AtomicLong clock = new AtomicLong(10_000L);
        var budget = new SkinAssetConfig.EffectiveBudget(
                SkinAssetConfig.MemoryTier.HIGH, 96L * mib, 64L * mib, 60_000L, 2048, false);
        Map<String, SkinDefinition> defs = Map.of(
                "hat/slow", fakeDef("hat", "slow"),
                "hat/big1", fakeDef("hat", "big1"),
                "hat/big2", fakeDef("hat", "big2"),
                "hat/bad", fakeDef("hat", "bad")
        );

        CountDownLatch enteredSlow = new CountDownLatch(1);
        CountDownLatch allowSlowFinish = new CountDownLatch(1);
        DummyPrepared slowPrepared = new DummyPrepared(new DummyAsset("hat/slow", 1024, 1024), 1024);

        SkinAssetLoader<DummyAsset> loader = (key, resources, hints) -> {
            if ("hat/slow".equals(key.skinEntry())) {
                enteredSlow.countDown();
                try {
                    assertTrue(allowSlowFinish.await(5, TimeUnit.SECONDS));
                } catch (InterruptedException ie) {
                    Thread.currentThread().interrupt();
                    throw new java.io.IOException(ie);
                }
                return slowPrepared;
            }
            if ("hat/bad".equals(key.skinEntry())) {
                throw new RuntimeException("simulated broken json");
            }
            // Each big asset claims 3.5 MiB upload so two cannot commit in the same 4 MiB frame budget.
            return new DummyPrepared(new DummyAsset(key.skinEntry(), 3_500_000L, 100_000L), 3_500_000L);
        };

        SkinMemoryGovernor gov = new SkinMemoryGovernor(
                loader, new SharedTexturePool(), () -> null, () -> null, () -> budget, clock::get, defs::get, false);
        try {
            // 1) Generation invalidation closes in-flight PreparedAsset cleanly.
            gov.acquireScope(AssetScopeKind.UI_3D, List.of("hat/slow"));
            assertTrue(enteredSlow.await(5, TimeUnit.SECONDS));
            gov.invalidateAll(true);
            allowSlowFinish.countDown();
            long deadline = System.currentTimeMillis() + 5000L;
            while (!slowPrepared.closed.get() && System.currentTimeMillis() < deadline) {
                Thread.sleep(5L);
            }
            assertTrue(slowPrepared.closed.get(), "Stale PreparedAsset must be closed immediately to prevent off-heap leak");

            // 2) Failed load enters FAILED_BACKOFF.
            gov.requestLoad("hat/bad", LoadPriority.DYNAMIC);
            deadline = System.currentTimeMillis() + 5000L;
            while (gov.stateOf("hat/bad") != SkinMemoryGovernor.State.FAILED_BACKOFF && System.currentTimeMillis() < deadline) {
                Thread.sleep(5L);
            }
            assertEquals(SkinMemoryGovernor.State.FAILED_BACKOFF, gov.stateOf("hat/bad"));

            // 3) Frame upload byte cap (4 MiB): two 3.5 MiB uploads must span at least 2 ticks.
            gov.acquireScope(AssetScopeKind.MATCH, List.of("hat/big1", "hat/big2"));
            deadline = System.currentTimeMillis() + 5000L;
            while ((gov.stateOf("hat/big1") != SkinMemoryGovernor.State.PENDING_UPLOAD
                    || gov.stateOf("hat/big2") != SkinMemoryGovernor.State.PENDING_UPLOAD)
                    && System.currentTimeMillis() < deadline) {
                Thread.sleep(5L);
            }
            gov.tickOnRenderThread();
            int readyAfterOneTick = (gov.getIfReady("hat/big1", DummyAsset.class) != null ? 1 : 0)
                    + (gov.getIfReady("hat/big2", DummyAsset.class) != null ? 1 : 0);
            assertEquals(1, readyAfterOneTick, "Frame upload budget (4 MiB) must defer the second 3.5 MiB upload to next tick");
            gov.tickOnRenderThread();
            assertNotNull(gov.getIfReady("hat/big1", DummyAsset.class));
            assertNotNull(gov.getIfReady("hat/big2", DummyAsset.class));
        } finally {
            gov.shutdown();
        }
    }
}
