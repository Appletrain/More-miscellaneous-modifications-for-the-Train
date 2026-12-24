package com.habitrain.lottery.client;

import com.habitrain.lottery.title.TitleService;
import io.wifi.starrailexpress.SREClientConfig;
import io.wifi.starrailexpress.api.role.RoleClient;
import io.wifi.starrailexpress.client.util.ClientKeyEdgeGuard;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.Minecraft;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

import java.lang.reflect.Constructor;
import java.util.List;

/** Data/protocol adapter for the non-skin controls formerly hosted in the upstream screen. */
public final class WardrobeExtras {
    private static boolean keybindRegistered;
    private static final ClientKeyEdgeGuard.KeyLatch SKINS_KEY_LATCH = new ClientKeyEdgeGuard.KeyLatch();

    private static volatile boolean titlePayloadResolved;
    private static CustomPacketPayload.Type<?> titlePayloadType;
    private static Constructor<?> titlePayloadCtor;

    private WardrobeExtras() {}

    private static boolean ensureTitlePayloadBridge() {
        if (titlePayloadResolved) {
            return titlePayloadType != null && titlePayloadCtor != null;
        }
        synchronized (WardrobeExtras.class) {
            if (titlePayloadResolved) {
                return titlePayloadType != null && titlePayloadCtor != null;
            }
            try {
                Class<?> cls = Class.forName("io.wifi.starrailexpress.network.UpdateNameTagSelectedPayload");
                Object id = cls.getField("ID").get(null);
                if (id instanceof CustomPacketPayload.Type<?> type) {
                    titlePayloadType = type;
                    titlePayloadCtor = cls.getConstructor(String.class);
                }
            } catch (Throwable ignored) {
                titlePayloadType = null;
                titlePayloadCtor = null;
            }
            titlePayloadResolved = true;
            return titlePayloadType != null && titlePayloadCtor != null;
        }
    }

    /** Hooks the upstream {@code key.starrailexpress.skins} keybind into the independent wardrobe. */
    public static void registerKeybind() {
        if (keybindRegistered) {
            return;
        }
        keybindRegistered = true;
        ClientTickEvents.END_CLIENT_TICK.register(client -> {
            if (RoleClient.skinsKey() == null || client == null || client.player == null || client.level == null) {
                SKINS_KEY_LATCH.reset();
                return;
            }
            if (SKINS_KEY_LATCH.consumeRisingEdge(client, RoleClient.skinsKey()) && client.screen == null) {
                SKINS_KEY_LATCH.suppressUntilRelease(RoleClient.skinsKey());
                SkinClient.openWardrobe(client, null);
            }
        });
    }

    public static void suppressOpenKeyUntilRelease() {
        SKINS_KEY_LATCH.suppressUntilRelease(RoleClient.skinsKey());
    }

    public static void drainKeyClicks() {
        SKINS_KEY_LATCH.suppressUntilRelease(RoleClient.skinsKey());
    }

    public static List<String> titles() {
        var player = Minecraft.getInstance().player;
        return player == null ? List.of() : TitleService.ccaOwnedTitles(player);
    }

    public static String equippedTitle() {
        var player = Minecraft.getInstance().player;
        return player == null ? "" : TitleService.ccaCurrentTitle(player);
    }

    public static boolean canEquipTitle() {
        return ensureTitlePayloadBridge() && ClientPlayNetworking.canSend(titlePayloadType);
    }

    public static boolean matchesOpenKey(int key, int scan) {
        return RoleClient.skinsKey() != null && RoleClient.skinsKey().matches(key, scan);
    }

    public static void equipTitle(String id) {
        if (!ensureTitlePayloadBridge()) {
            return;
        }
        try {
            Object payload = titlePayloadCtor.newInstance(id);
            if (payload instanceof CustomPacketPayload packet) {
                ClientPlayNetworking.send(packet);
            }
        } catch (Throwable ignored) {
        }
    }

    public static int hatMode() {
        var config = SREClientConfig.instance();
        return config.hideAllHats ? 2 : config.showOwnHatOnly ? 1 : 0;
    }

    public static void cycleHatMode() {
        int next = (hatMode() + 1) % 3;
        var config = SREClientConfig.instance();
        config.hideAllHats = next == 2;
        config.showOwnHatOnly = next == 1;
        SREClientConfig.HANDLER.save();
    }
}
