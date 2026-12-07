package com.habitrain.lottery;

import com.habitrain.lottery.api.skin.HabiSkinApi;
import com.habitrain.lottery.api.skin.SkinDefinition;
import com.habitrain.lottery.api.skin.SkinQuality;
import com.habitrain.lottery.api.skin.SkinRegistrationTransaction;
import com.habitrain.lottery.crate.CrateService;
import com.habitrain.lottery.network.ChunkedJsonTransfer;
import com.habitrain.lottery.network.TitlePageTransfer;
import com.habitrain.lottery.network.TitlePlayerPageS2C;
import com.habitrain.lottery.record.LocalMatchRecordStore;
import com.habitrain.lottery.storage.PlayerLotteryData;
import com.habitrain.lottery.storage.PlayerLotteryStore;
import com.habitrain.lottery.storage.WorldLotteryPaths;
import com.habitrain.lottery.title.LocalTitleStore;
import com.habitrain.lottery.title.TitleCatalog;
import net.exmo.sre.record.MatchRecord;
import net.minecraft.resources.ResourceLocation;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Comprehensive regression suite covering full-audit bug, concurrency, memory, and edge-case fixes.
 */
class AuditRegressionFixesTest {

    @TempDir
    Path temp;

    @AfterEach
    void tearDown() {
        HabiSkinApi.removeProvider("audit_test_provider");
        CrateService.onServerStopping();
        LocalTitleStore.get().reset();
        PlayerLotteryStore.get().reset();
        WorldLotteryPaths.clear();
    }

    @Test
    void canonicalSkinCountsDedupeAliasesFilterFalseAndExcludeDefaults() {
        PlayerLotteryData data = new PlayerLotteryData();
        data.unlocked = new LinkedHashMap<>();
        Map<String, Boolean> gunMap = new LinkedHashMap<>();
        gunMap.put("default", true);
        gunMap.put("crimson_ace", true);
        gunMap.put("locked_skin", false);
        data.unlocked.put("gun", gunMap);

        Map<String, Boolean> revolverMap = new LinkedHashMap<>();
        revolverMap.put("crimson_ace", true);
        revolverMap.put("gold_star", true);
        data.unlocked.put("revolver", revolverMap);

        Map<String, Boolean> knifeMap = new LinkedHashMap<>();
        knifeMap.put("frost_edge", true);
        data.unlocked.put("knife", knifeMap);

        assertEquals(3, PlayerLotteryStore.countCanonicalUnlocked(data),
                "Expected crimson_ace (deduped across gun/revolver), gold_star, and frost_edge");

        data.equipped = new LinkedHashMap<>();
        data.equipped.put("gun", "crimson_ace");
        data.equipped.put("revolver", "crimson_ace");
        data.equipped.put("knife", "default");
        data.equipped.put("bat", "");
        data.equipped.put("hat", "conductor_cap");

        assertEquals(2, PlayerLotteryStore.countCanonicalEquipped(data),
                "Expected revolver (deduped with gun) + hat, excluding default/blank");
    }

    @Test
    void peekCachedReturnsDefensiveCopyOnlyWhenResident() {
        WorldLotteryPaths.initForTests(temp);
        PlayerLotteryStore store = PlayerLotteryStore.get();
        UUID id = UUID.randomUUID();

        assertNull(store.peekCached(id), "Offline uncached player must not be loaded by peekCached");
        assertTrue(store.applyToPlayerWithRollback(id, d -> d.greenApples = 420));

        PlayerLotteryData snapshot = store.peekCached(id);
        assertNotNull(snapshot);
        assertEquals(420, snapshot.greenApples);
        snapshot.greenApples = 9999;
        assertEquals(420, store.peekCached(id).greenApples, "peekCached must return a defensive copy");
    }

    @Test
    void titleCatalogCopyAndLocalTitleStoreIsolateCallerMutations() {
        WorldLotteryPaths.initForTests(temp);
        LocalTitleStore store = LocalTitleStore.get();

        TitleCatalog initial = store.loadCatalog();
        TitleCatalog.TitleEntry entry = new TitleCatalog.TitleEntry();
        entry.id = "vip_star";
        entry.display = "[VIP]";
        initial.titles.add(entry);
        assertTrue(store.saveCatalogChecked(initial));

        TitleCatalog firstRead = store.loadCatalog();
        assertEquals(1, firstRead.titles.size());
        firstRead.titles.getFirst().display = "MUTATED_IN_CALLER";
        firstRead.titles.clear();

        TitleCatalog secondRead = store.loadCatalog();
        assertEquals(1, secondRead.titles.size());
        assertEquals("[VIP]", secondRead.titles.getFirst().display);
    }

    @Test
    void localMatchRecordStoreSelfHealsDuplicateIdsAndCorruptIndexLinesBelowCap() throws Exception {
        Path lotteryRoot = temp.resolve("world-records");
        MatchRecord r1 = new MatchRecord();
        r1.matchId = "dup_match";
        r1.createdAt = 1000L;
        r1.playerCount = 4;
        assertTrue(LocalMatchRecordStore.save(lotteryRoot, r1));

        Path indexFile = lotteryRoot.resolve("records").resolve("index.jsonl");
        Files.writeString(indexFile,
                Files.readString(indexFile, StandardCharsets.UTF_8) + "{corrupt-json-line\n",
                StandardCharsets.UTF_8);

        for (int i = 0; i < 5; i++) {
            MatchRecord updated = new MatchRecord();
            updated.matchId = "dup_match";
            updated.createdAt = 1001L + i;
            updated.playerCount = 6;
            assertTrue(LocalMatchRecordStore.save(lotteryRoot, updated));
        }

        List<String> nonBlank = Files.readAllLines(indexFile, StandardCharsets.UTF_8)
                .stream()
                .filter(s -> !s.isBlank())
                .toList();
        assertEquals(1, nonBlank.size(),
                "index.jsonl must compact duplicate matchIds and corrupt lines even below MAX_RECORDS");
    }

    @Test
    void skinApiFastPathAndTransactionRollbackStayConsistent() {
        long versionBefore = HabiSkinApi.catalogVersion();
        String prev = HabiSkinApi.beginProvider("audit_test_provider");
        try {
            HabiSkinApi.register(new SkinDefinition(
                    "revolver", "audit_revolver", 0,
                    ResourceLocation.parse("minecraft:item/iron_sword"), SkinQuality.GOLD));
        } finally {
            HabiSkinApi.endProvider(prev);
        }

        assertTrue(HabiSkinApi.catalogVersion() > versionBefore);
        assertTrue(HabiSkinApi.fromEntry("revolver/audit_revolver").isPresent());
        assertTrue(HabiSkinApi.fromEntry("gun/audit_revolver").isPresent(),
                "Legacy gun/ alias must resolve to canonical revolver/ entry");
        assertTrue(HabiSkinApi.fromEntry("  REVOLVER / AUDIT_REVOLVER ").isPresent());
        assertFalse(HabiSkinApi.fromEntry("revolver/audit_revolver/extra").isPresent());
        assertFalse(HabiSkinApi.fromEntry("/audit_revolver").isPresent());

        try {
            SkinRegistrationTransaction.run("audit_tx_rollback", () -> {
                HabiSkinApi.register(new SkinDefinition(
                        "knife", "rolled_back_knife", 0,
                        ResourceLocation.parse("minecraft:item/diamond_sword"), SkinQuality.RED));
                assertTrue(HabiSkinApi.fromEntry("knife/rolled_back_knife").isPresent());
                throw new IllegalStateException("simulate half-finished registrar failure");
            });
        } catch (IllegalStateException expected) {
            // Expected rollback trigger
        }

        assertFalse(HabiSkinApi.fromEntry("knife/rolled_back_knife").isPresent(),
                "Fast lookup cache must roll back cleanly when transaction aborts");
        assertFalse(HabiSkinApi.getSkins("knife").containsKey("rolled_back_knife"));
    }

    @Test
    void crateServiceCopyStateDeepCopiesPendingOpensAndCachesCatalogJson() throws Exception {
        WorldLotteryPaths.initForTests(temp);
        CrateService.onServerStarted();

        String firstCatalog = CrateService.catalogJson();
        String secondCatalog = CrateService.catalogJson();
        assertEquals(firstCatalog, secondCatalog);

        String prev = HabiSkinApi.beginProvider("audit_test_provider");
        try {
            HabiSkinApi.register(new SkinDefinition(
                    "knife", "catalog_cache_probe", 0,
                    ResourceLocation.parse("minecraft:item/stick"), SkinQuality.WHITE));
        } finally {
            HabiSkinApi.endProvider(prev);
        }
        assertNotNull(CrateService.catalogJson());

        CrateService.State original = new CrateService.State();
        CrateService.PendingOpen pending = new CrateService.PendingOpen();
        pending.openId = "open-1";
        pending.debited = false;
        pending.rewards.add(new CrateService.Reward("green_apples", "green_apples", 50));
        pending.skinDelta.put("knife/test", 1);
        original.pendingOpens.put(pending.openId, pending);

        Method copyState = CrateService.class.getDeclaredMethod("copyState", CrateService.State.class);
        copyState.setAccessible(true);
        CrateService.State copied = (CrateService.State) copyState.invoke(null, original);

        pending.debited = true;
        pending.rewards.clear();
        pending.skinDelta.put("knife/test", 99);

        CrateService.PendingOpen isolated = copied.pendingOpens.get("open-1");
        assertNotNull(isolated);
        assertFalse(isolated.debited, "copyState must deep-copy PendingOpen scalar fields");
        assertEquals(1, isolated.rewards.size(), "copyState must deep-copy PendingOpen reward list");
        assertEquals(1, isolated.skinDelta.get("knife/test"), "copyState must deep-copy PendingOpen maps");
    }

    @Test
    void titlePageAssemblerRejectsOversizedTotalUtf8AcrossValidChunks() {
        TitlePageTransfer.Assembler assembler = new TitlePageTransfer.Assembler();
        UUID transferId = UUID.randomUUID();
        String chunkPayload = "中".repeat(TitlePageTransfer.CHUNK_CHARS / 2); // ~36KB UTF-8 per chunk
        int chunkUtf8 = ChunkedJsonTransfer.utf8Length(chunkPayload);
        int neededChunks = (ChunkedJsonTransfer.S2C_MAX_TOTAL_UTF8_BYTES / chunkUtf8) + 2;

        TitlePlayerPageS2C completed = null;
        for (int i = 0; i < neededChunks; i++) {
            completed = assembler.accept(new TitlePlayerPageS2C(
                    chunkPayload, 0, 1, 1, transferId, i, neededChunks));
        }
        assertNull(completed, "Assembler must drop transfers exceeding S2C_MAX_TOTAL_UTF8_BYTES");
    }

    @Test
    void mcLoginDeflateAndInflateRoundTripCleanly() throws Exception {
        Class<?> loginClass = Class.forName("com.habitrain.lottery.prelaunch.late.McLoginClient");
        Method deflate = loginClass.getDeclaredMethod("deflate", byte[].class);
        Method inflate = loginClass.getDeclaredMethod("inflate", byte[].class, int.class);
        deflate.setAccessible(true);
        inflate.setAccessible(true);

        byte[] input = "habitrain_prelaunch_compression_payload_".repeat(128).getBytes(StandardCharsets.UTF_8);
        byte[] compressed = (byte[]) deflate.invoke(null, (Object) input);
        byte[] restored = (byte[]) inflate.invoke(null, compressed, input.length);
        assertArrayEquals(input, restored);
    }
}
