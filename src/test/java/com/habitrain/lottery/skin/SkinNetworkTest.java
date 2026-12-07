package com.habitrain.lottery.skin;

import com.habitrain.lottery.api.player.HabiSkinPlayerApi;
import com.habitrain.lottery.api.skin.HabiSkinApi;
import com.habitrain.lottery.api.skin.SkinDefinition;
import com.habitrain.lottery.api.skin.SkinQuality;
import com.habitrain.lottery.storage.PlayerLotteryStore;
import com.habitrain.lottery.storage.WorldLotteryPaths;
import io.netty.buffer.Unpooled;
import io.netty.handler.codec.DecoderException;
import net.minecraft.core.RegistryAccess;
import net.minecraft.network.RegistryFriendlyByteBuf;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.Arrays;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class SkinNetworkTest {
    @Test void backAppearanceResolutionTracksUnlockEquipAndRevoke(@TempDir Path temp) {
        String provider = "test_back_network_provider";
        String id = "net_back_test";
        UUID owner = UUID.randomUUID();
        PlayerLotteryStore.get().reset();
        WorldLotteryPaths.initForTests(temp);
        PlayerLotteryStore.get().onServerStarted(null);
        String prev = HabiSkinApi.beginProvider(provider);
        try {
            HabiSkinApi.register(SkinDefinition.builder("back", id, SkinQuality.RED).build());
            assertEquals(new BackSkinNetwork.Appearance(owner, ""), BackSkinNetwork.appearanceFor(owner));
            assertTrue(HabiSkinPlayerApi.unlock(owner, "back", id).ok());
            assertTrue(HabiSkinPlayerApi.equip(owner, "back", id).ok());
            assertEquals(new BackSkinNetwork.Appearance(owner, id), BackSkinNetwork.appearanceFor(owner));
            assertTrue(HabiSkinPlayerApi.lock(owner, "back", id).ok());
            assertEquals(new BackSkinNetwork.Appearance(owner, ""), BackSkinNetwork.appearanceFor(owner));
        } finally {
            HabiSkinApi.endProvider(prev);
            HabiSkinApi.removeProvider(provider);
            PlayerLotteryStore.get().reset();
            WorldLotteryPaths.clear();
        }
    }

    @Test void backAppearancePacketsIdentifyOwnersAndClearTheCosmetic() {
        var owner = java.util.UUID.randomUUID();
        var b = new RegistryFriendlyByteBuf(Unpooled.buffer(), RegistryAccess.EMPTY);
        try {
            for (String skin : new String[]{"travel_pack", ""}) {
                var appearance = new BackSkinNetwork.Appearance(owner, skin);
                BackSkinNetwork.Appearance.CODEC.encode(b, appearance);
                assertEquals(appearance, BackSkinNetwork.Appearance.CODEC.decode(b));
            }
            var entry = new SkinNetwork.Entry("back", "travel_pack", true, true, SkinQuality.RED);
            var catalog = new SkinNetwork.Snapshot(false, java.util.List.of(entry));
            SkinNetwork.Snapshot.CODEC.encode(b, catalog);
            assertEquals(catalog, SkinNetwork.Snapshot.CODEC.decode(b));
            assertFalse(b.isReadable());
        } finally { b.release(); }
    }

    @Test void soundPacketsPreservePerSkinChoices() {
        var b = new RegistryFriendlyByteBuf(Unpooled.buffer(), RegistryAccess.EMPTY);
        try {
            var request = new SkinNetwork.SoundRequest("revolver", "usp_s", false);
            SkinNetwork.SoundRequest.CODEC.encode(b, request);
            assertEquals(request, SkinNetwork.SoundRequest.CODEC.decode(b));
            var snapshot = new SkinNetwork.SoundSnapshot(java.util.List.of(
                    new SkinNetwork.SoundEntry("revolver", "usp_s", false),
                    new SkinNetwork.SoundEntry("revolver", "printstream", true)));
            SkinNetwork.SoundSnapshot.CODEC.encode(b, snapshot);
            assertEquals(snapshot, SkinNetwork.SoundSnapshot.CODEC.decode(b));
            assertFalse(b.isReadable());
        } finally { b.release(); }
    }

    @Test void soundSnapshotRejectsInvalidEntryCounts() {
        for (int count : new int[]{-1, SkinNetwork.MAX_ENTRIES + 1}) {
            var b = new RegistryFriendlyByteBuf(Unpooled.buffer(), RegistryAccess.EMPTY);
            try {
                b.writeVarInt(count);
                assertThrows(DecoderException.class, () -> SkinNetwork.SoundSnapshot.CODEC.decode(b));
            } finally { b.release(); }
        }
    }

    @Test void snapshotPreservesAllQualitiesAndOwnership() {
        var entries = Arrays.stream(SkinQuality.values())
                .map(q -> new SkinNetwork.Entry("knife", q.id(), q != SkinQuality.BLUE, q == SkinQuality.RED, q)).toList();
        var packet = new SkinNetwork.Snapshot(true, entries);
        var b = new RegistryFriendlyByteBuf(Unpooled.buffer(), RegistryAccess.EMPTY);
        try {
            SkinNetwork.Snapshot.CODEC.encode(b, packet);
            assertEquals(packet, SkinNetwork.Snapshot.CODEC.decode(b));
            assertFalse(b.isReadable());
        } finally { b.release(); }
    }

    @Test void snapshotRejectsInvalidEntryCounts() {
        for (int count : new int[]{-1, SkinNetwork.MAX_ENTRIES + 1}) {
            var b = new RegistryFriendlyByteBuf(Unpooled.buffer(), RegistryAccess.EMPTY);
            try {
                b.writeBoolean(false); b.writeVarInt(count);
                assertThrows(DecoderException.class, () -> SkinNetwork.Snapshot.CODEC.decode(b));
            } finally { b.release(); }
        }
    }
}
