package com.habitrain.lottery.client;

import io.wifi.starrailexpress.SREClientConfig;
import io.wifi.starrailexpress.api.role.RoleClient;
import io.wifi.starrailexpress.client.util.ClientKeyEdgeGuard;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;

/** Data/protocol adapter for the non-skin controls formerly hosted in the upstream screen. */
public final class WardrobeExtras {
    private static boolean keybindRegistered;
    private static final ClientKeyEdgeGuard.KeyLatch SKINS_KEY_LATCH = new ClientKeyEdgeGuard.KeyLatch();

    private WardrobeExtras() {}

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

    public static boolean matchesOpenKey(int key, int scan) {
        return RoleClient.skinsKey() != null && RoleClient.skinsKey().matches(key, scan);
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
