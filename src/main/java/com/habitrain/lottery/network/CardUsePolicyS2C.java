package com.habitrain.lottery.network;

import com.habitrain.lottery.HabiLotteryMod;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/** Sent on join and policy changes, independently of inventory request acknowledgements. */
public record CardUsePolicyS2C(boolean enabled) implements CustomPacketPayload {
    public static final Type<CardUsePolicyS2C> TYPE =
            new Type<>(ResourceLocation.fromNamespaceAndPath(HabiLotteryMod.MOD_ID, "card_use_policy"));
    public static final StreamCodec<RegistryFriendlyByteBuf, CardUsePolicyS2C> CODEC = StreamCodec.of(
            (buf, value) -> buf.writeBoolean(value.enabled),
            buf -> new CardUsePolicyS2C(buf.readBoolean())
    );

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
