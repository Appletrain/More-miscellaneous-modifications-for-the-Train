package com.habitrain.lottery.skin;

import io.netty.buffer.Unpooled;
import io.netty.handler.codec.DecoderException;
import net.minecraft.core.RegistryAccess;
import net.minecraft.network.RegistryFriendlyByteBuf;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class MatchSkinManifestNetworkTest {

    private RegistryFriendlyByteBuf buffer() {
        return new RegistryFriendlyByteBuf(Unpooled.buffer(), RegistryAccess.EMPTY);
    }

    @Test
    void codecRoundTripsManifestEntriesAndReplaceFlag() {
        var payload = new MatchSkinManifestNetwork.MatchSkinManifestS2CPayload(
                42,
                List.of("knife/emerald_claw", "revolver/usp_s", "hat/cat_ears", "back/awp_dragon_lore"),
                true);
        var buf = buffer();
        try {
            MatchSkinManifestNetwork.MatchSkinManifestS2CPayload.CODEC.encode(buf, payload);
            var decoded = MatchSkinManifestNetwork.MatchSkinManifestS2CPayload.CODEC.decode(buf);
            assertEquals(payload, decoded);
            assertFalse(buf.isReadable());
        } finally {
            buf.release();
        }
    }

    @Test
    void codecRejectsOversizedEntryListBeforeAllocation() {
        var buf = buffer();
        try {
            buf.writeVarInt(7);
            buf.writeVarInt(MatchSkinManifestNetwork.MAX_ENTRIES + 1);
            assertThrows(DecoderException.class,
                    () -> MatchSkinManifestNetwork.MatchSkinManifestS2CPayload.CODEC.decode(buf));
        } finally {
            buf.release();
        }
    }
}
