package com.habitrain.lottery.client;

import com.habitrain.lottery.HabiLotteryMod;
import com.habitrain.lottery.client.asset.SkinAssetConfig;
import com.habitrain.lottery.client.asset.SkinAssetConfig.HatVisibility;
import io.wifi.starrailexpress.SREClientConfig;
import io.wifi.starrailexpress.api.role.RoleClient;
import io.wifi.starrailexpress.client.util.ClientKeyEdgeGuard;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.minecraft.world.InteractionResult;

/** Data/protocol adapter for the non-skin controls formerly hosted in the upstream screen. */
public final class WardrobeExtras {
    private static boolean keybindRegistered;
    private static boolean hatVisibilityRegistered;
    private static volatile boolean hatVisibilityRestored;
    private static final ClientKeyEdgeGuard.KeyLatch SKINS_KEY_LATCH = new ClientKeyEdgeGuard.KeyLatch();

    interface HatFlags {
        boolean hideAllHats();
        boolean showOwnHatOnly();
        void set(boolean hideAllHats, boolean showOwnHatOnly);
    }

    private WardrobeExtras() {}

    /** Hooks the upstream {@code key.starrailexpress.skins} keybind into the independent wardrobe. */
    public static void registerKeybind() {
        registerHatVisibilityPersistence();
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

    /**
     * Persists the wardrobe hat display mode in {@code config/habitrain_lottery-client.json} and
     * reapplies it to {@link SREClientConfig} on startup, world join, and upstream config reloads.
     *
     * <p>{@code config/starrailexpress-client.json} is forcibly overwritten by AutoModpack on
     * managed packs, so writing only to the upstream file loses the player's choice across launches.</p>
     */
    public static void registerHatVisibilityPersistence() {
        if (hatVisibilityRegistered) {
            return;
        }
        hatVisibilityRegistered = true;
        restoreSavedHatMode();
        ClientPlayConnectionEvents.JOIN.register((handler, sender, client) -> restoreSavedHatMode());
        try {
            ClothConfigBridge.attachListeners();
        } catch (RuntimeException | LinkageError e) {
            HabiLotteryMod.LOGGER.warn("Could not attach SREClientConfig hat visibility listeners", e);
        }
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

    public static void restoreSavedHatMode() {
        restoreSavedHatMode(liveFlags());
    }

    public static int hatMode() {
        return hatMode(liveFlags());
    }

    public static void cycleHatMode() {
        cycleHatMode(liveFlags());
    }

    static void restoreSavedHatMode(HatFlags flags) {
        hatVisibilityRestored = true;
        HatVisibility saved = SkinAssetConfig.hatVisibility();
        if (saved != null) {
            applyHatVisibility(flags, saved);
        }
    }

    static int hatMode(HatFlags flags) {
        if (!hatVisibilityRestored) {
            restoreSavedHatMode(flags);
        }
        return readHatVisibility(flags).mode();
    }

    static void cycleHatMode(HatFlags flags) {
        HatVisibility next = HatVisibility.fromMode(hatMode(flags)).next();
        SkinAssetConfig.setHatVisibility(next);
        applyHatVisibility(flags, next);
    }

    static HatVisibility readHatVisibility(HatFlags flags) {
        if (flags == null) {
            return HatVisibility.SHOW_ALL;
        }
        return HatVisibility.fromFlags(flags.hideAllHats(), flags.showOwnHatOnly());
    }

    static void applyHatVisibility(HatFlags flags, HatVisibility visibility) {
        if (flags == null || visibility == null) {
            return;
        }
        flags.set(visibility.hideAllHats(), visibility.showOwnHatOnly());
    }

    static void onConfigLoaded(HatFlags flags) {
        HatVisibility saved = SkinAssetConfig.hatVisibility();
        if (saved != null) {
            applyHatVisibility(flags, saved);
        }
    }

    static void onConfigSaved(HatFlags flags) {
        if (flags == null) {
            return;
        }
        HatVisibility current = readHatVisibility(flags);
        if (SkinAssetConfig.hatVisibility() != null || current != HatVisibility.SHOW_ALL) {
            SkinAssetConfig.setHatVisibility(current);
        }
    }

    static void resetHatVisibilityStateForTest() {
        hatVisibilityRestored = false;
    }

    private static HatFlags liveFlags() {
        return wrap(SREClientConfig.instance());
    }

    private static HatFlags wrap(SREClientConfig config) {
        if (config == null) {
            return null;
        }
        return new HatFlags() {
            @Override
            public boolean hideAllHats() {
                return config.hideAllHats;
            }

            @Override
            public boolean showOwnHatOnly() {
                return config.showOwnHatOnly;
            }

            @Override
            public void set(boolean hideAllHats, boolean showOwnHatOnly) {
                config.hideAllHats = hideAllHats;
                config.showOwnHatOnly = showOwnHatOnly;
            }
        };
    }

    /** Isolates optional Cloth Config AutoConfig listener types from headless test classloading. */
    private static final class ClothConfigBridge {
        private static void attachListeners() {
            me.shedaniel.autoconfig.ConfigHolder<SREClientConfig> holder = SREClientConfig.HANDLER.getHandler();
            if (holder == null) {
                return;
            }
            holder.registerLoadListener((h, config) -> {
                onConfigLoaded(wrap(config));
                return InteractionResult.PASS;
            });
            holder.registerSaveListener((h, config) -> {
                onConfigSaved(wrap(config));
                return InteractionResult.PASS;
            });
        }
    }
}
