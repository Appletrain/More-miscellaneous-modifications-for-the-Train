package com.habitrain.lottery.skin;

import com.habitrain.lottery.api.skin.HabiSkinApi;
import com.habitrain.lottery.storage.PlayerLotteryStore;
import com.habitrain.lottery.util.FakePlayerGuards;
import net.fabricmc.fabric.api.entity.event.v1.ServerPlayerEvents;
import net.fabricmc.fabric.api.networking.v1.EntityTrackingEvents;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.PlayerLookup;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

import java.util.UUID;

/** Back cosmetics have no equipment slot; synchronize them across all online players. */
public final class BackSkinNetwork {
    private BackSkinNetwork() { }

    /** Empty skin means no back cosmetic (unequipped, revoked, or owner disconnected). */
    public record Appearance(UUID player, String skin) implements CustomPacketPayload {
        public static final Type<Appearance> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(
                "habitrain_lottery", "back_skin_v1"));
        public static final StreamCodec<RegistryFriendlyByteBuf, Appearance> CODEC = StreamCodec.of(
                (buf, p) -> {
                    buf.writeUUID(p.player);
                    buf.writeUtf(p.skin == null ? "" : p.skin, 48);
                },
                buf -> new Appearance(buf.readUUID(), buf.readUtf(48)));

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }
    }

    public static void register() {
        PayloadTypeRegistry.playS2C().register(Appearance.TYPE, Appearance.CODEC);
        // Keep START_TRACKING as a fallback for newly tracked or synthetic players;
        // never clear on STOP_TRACKING because disguised/shuffled players (e.g. jeb_)
        // may render the back cosmetic of an online player outside tracking range.
        EntityTrackingEvents.START_TRACKING.register((entity, observer) -> {
            if (entity instanceof ServerPlayer owner && !owner.hasDisconnected()
                    && !FakePlayerGuards.isFakePlayer(owner)
                    && !FakePlayerGuards.isFakePlayer(observer)) {
                send(observer, appearance(owner));
            }
        });
        // Defer until the normal JOIN handlers have loaded the authoritative world account.
        ServerPlayConnectionEvents.JOIN.register((handler, sender, server) -> server.execute(() -> {
            ServerPlayer joined = handler.player;
            if (joined != null && !joined.hasDisconnected()
                    && !FakePlayerGuards.isFakePlayer(joined)
                    && server.getPlayerList().getPlayer(joined.getUUID()) == joined) {
                syncOnlineSnapshot(joined, server);
                sync(joined);
            }
        }));
        ServerPlayConnectionEvents.DISCONNECT.register((handler, server) -> {
            ServerPlayer left = handler.player;
            if (left == null || FakePlayerGuards.isFakePlayer(left)
                    || server == null || server.getPlayerList() == null) {
                return;
            }
            Appearance cleared = new Appearance(left.getUUID(), "");
            for (ServerPlayer observer : server.getPlayerList().getPlayers()) {
                if (observer != null && observer != left && !observer.hasDisconnected()
                        && !FakePlayerGuards.isFakePlayer(observer)) {
                    send(observer, cleared);
                }
            }
        });
        ServerPlayerEvents.AFTER_RESPAWN.register((oldPlayer, newPlayer, alive) -> {
            if (newPlayer != null && !newPlayer.hasDisconnected() && !FakePlayerGuards.isFakePlayer(newPlayer)) {
                sync(newPlayer);
            }
        });
    }

    /** Called only after a saved equip/access change, or to reassert existing saved state. */
    public static void sync(ServerPlayer owner) {
        if (owner == null || owner.hasDisconnected() || FakePlayerGuards.isFakePlayer(owner)) {
            return;
        }
        Appearance appearance = appearance(owner);
        MinecraftServer server = owner.getServer();
        if (server != null && server.getPlayerList() != null) {
            boolean sentToOwner = false;
            for (ServerPlayer observer : server.getPlayerList().getPlayers()) {
                if (observer == null || observer.hasDisconnected() || FakePlayerGuards.isFakePlayer(observer)) {
                    continue;
                }
                if (observer == owner) {
                    sentToOwner = true;
                }
                send(observer, appearance);
            }
            if (!sentToOwner) {
                send(owner, appearance);
                for (ServerPlayer observer : PlayerLookup.tracking(owner)) {
                    send(observer, appearance);
                }
            }
            return;
        }
        send(owner, appearance);
        for (ServerPlayer observer : PlayerLookup.tracking(owner)) {
            send(observer, appearance);
        }
    }

    private static void syncOnlineSnapshot(ServerPlayer recipient, MinecraftServer server) {
        if (recipient == null || recipient.hasDisconnected() || FakePlayerGuards.isFakePlayer(recipient)
                || server == null || server.getPlayerList() == null) {
            return;
        }
        for (ServerPlayer online : server.getPlayerList().getPlayers()) {
            if (online == null || online == recipient || online.hasDisconnected()
                    || FakePlayerGuards.isFakePlayer(online)) {
                continue;
            }
            send(recipient, appearance(online));
        }
    }

    private static Appearance appearance(ServerPlayer owner) {
        return appearanceFor(owner.getUUID());
    }

    static Appearance appearanceFor(UUID ownerUuid) {
        var store = PlayerLotteryStore.get();
        String skin = "";
        if (ownerUuid != null && store.isTakeoverActive() && !store.isLoadFailed(ownerUuid)) {
            String equipped = store.getEquipped(ownerUuid, "back");
            if (HabiSkinApi.find("back", equipped).isPresent()
                    && store.isSkinUnlocked(ownerUuid, "back", equipped)) {
                skin = equipped;
            }
        }
        return new Appearance(ownerUuid, skin);
    }

    private static void send(ServerPlayer observer, Appearance appearance) {
        if (observer != null && !observer.hasDisconnected() && ServerPlayNetworking.canSend(observer, Appearance.TYPE)) {
            ServerPlayNetworking.send(observer, appearance);
        }
    }
}
