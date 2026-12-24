package com.habitrain.lottery.skin;

import io.netty.handler.codec.DecoderException;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Lightweight S2C protocol carrying deduplicated canonical skin entries ({@code "<type>/<id>"})
 * for the active match so clients can preload them asynchronously during the 3-second
 * {@code STARTING} fade-in window and release the scope when the match ends.
 *
 * <p>Strictly zero upstream SRE references (guarded by {@code verifyIndependentSkins}).</p>
 */
public final class MatchSkinManifestNetwork {
    public static final int MAX_ENTRIES = 256;
    public static final int MAX_ENTRY_LENGTH = 64;
    private static final AtomicBoolean REGISTERED = new AtomicBoolean();

    private MatchSkinManifestNetwork() {
    }

    public record MatchSkinManifestS2CPayload(
            int matchEpoch,
            List<String> skinEntries,
            boolean replace) implements CustomPacketPayload {

        public static final Type<MatchSkinManifestS2CPayload> TYPE = new Type<>(
                ResourceLocation.fromNamespaceAndPath("habitrain_lottery", "match_skin_manifest_v1"));

        public static final StreamCodec<RegistryFriendlyByteBuf, MatchSkinManifestS2CPayload> CODEC = StreamCodec.of(
                (buf, payload) -> {
                    buf.writeVarInt(payload.matchEpoch);
                    List<String> list = payload.skinEntries == null ? List.of() : payload.skinEntries;
                    int count = Math.min(MAX_ENTRIES, list.size());
                    buf.writeVarInt(count);
                    for (int i = 0; i < count; i++) {
                        String entry = list.get(i);
                        buf.writeUtf(entry == null ? "" : entry, MAX_ENTRY_LENGTH);
                    }
                    buf.writeBoolean(payload.replace);
                },
                buf -> {
                    int epoch = buf.readVarInt();
                    int count = buf.readVarInt();
                    if (count < 0 || count > MAX_ENTRIES) {
                        throw new DecoderException("Match skin manifest exceeds entry cap: " + count);
                    }
                    List<String> entries = new ArrayList<>(count);
                    for (int i = 0; i < count; i++) {
                        String entry = buf.readUtf(MAX_ENTRY_LENGTH);
                        if (!entry.isBlank()) {
                            entries.add(entry);
                        }
                    }
                    boolean replace = buf.readBoolean();
                    return new MatchSkinManifestS2CPayload(epoch, List.copyOf(entries), replace);
                });

        public MatchSkinManifestS2CPayload {
            skinEntries = skinEntries == null ? List.of() : List.copyOf(skinEntries);
        }

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }
    }

    public static void register() {
        if (!REGISTERED.compareAndSet(false, true)) {
            return;
        }
        PayloadTypeRegistry.playS2C().register(
                MatchSkinManifestS2CPayload.TYPE,
                MatchSkinManifestS2CPayload.CODEC);
    }
}
