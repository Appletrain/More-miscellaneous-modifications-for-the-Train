package com.habitrain.lottery.title;

import com.habitrain.lottery.HabiLotteryMod;
import com.habitrain.lottery.storage.WorldLotteryPaths;
import net.minecraft.network.protocol.game.ClientboundPlayerInfoUpdatePacket;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Collection;
import java.util.EnumSet;
import java.util.List;
import java.util.UUID;

/**
 * Bridge local title JSON ↔ optional upstream SRE {@code NameTagInventoryComponent}.
 */
public final class TitleService {
    private static final ThreadLocal<Boolean> APPLYING_LOCAL = ThreadLocal.withInitial(() -> Boolean.FALSE);
    private static final ThreadLocal<Boolean> FORCE_SYNCING = ThreadLocal.withInitial(() -> Boolean.FALSE);

    private static volatile boolean ccaResolved;
    private static Object ccaKey;
    private static Method ccaKeyGet;
    private static Method ccaClear;
    private static Method ccaAddNameTag;
    private static Method ccaSetCurrent;
    private static Method ccaGetCurrent;
    private static Method ccaSync;
    private static Field ccaNameTagsField;
    private static Field ccaCurrentField;

    private TitleService() {
    }

    private static boolean ensureCcaBridge() {
        if (ccaResolved) {
            return ccaKey != null;
        }
        synchronized (TitleService.class) {
            if (ccaResolved) {
                return ccaKey != null;
            }
            try {
                Class<?> comp = Class.forName("net.exmo.sre.nametag.NameTagInventoryComponent");
                ccaKey = comp.getField("KEY").get(null);
                ccaKeyGet = ccaKey.getClass().getMethod("get", Object.class);
                ccaClear = comp.getMethod("clear");
                ccaAddNameTag = comp.getMethod("addNameTag", String.class);
                ccaSetCurrent = comp.getMethod("setCurrentNameTag", String.class);
                ccaGetCurrent = comp.getMethod("getCurrentNameTag");
                ccaSync = comp.getMethod("sync");
                ccaNameTagsField = comp.getField("nameTags");
                ccaCurrentField = comp.getField("CurrentNameTag");
            } catch (Throwable ignored) {
                ccaKey = null;
            }
            ccaResolved = true;
            return ccaKey != null;
        }
    }

    public static Object ccaComponent(Player player) {
        if (player == null || !ensureCcaBridge()) {
            return null;
        }
        try {
            return ccaKeyGet.invoke(ccaKey, player);
        } catch (Throwable ignored) {
            return null;
        }
    }

    @SuppressWarnings("unchecked")
    public static List<String> ccaOwnedTitles(Player player) {
        Object c = ccaComponent(player);
        if (c == null || ccaNameTagsField == null) {
            return List.of();
        }
        try {
            Object raw = ccaNameTagsField.get(c);
            if (raw instanceof Collection<?> col) {
                List<String> out = new ArrayList<>(col.size());
                for (Object item : col) {
                    if (item instanceof String s) out.add(s);
                }
                return List.copyOf(out);
            }
        } catch (Throwable ignored) {
        }
        return List.of();
    }

    public static String ccaCurrentTitle(Player player) {
        Object c = ccaComponent(player);
        if (c == null) {
            return "";
        }
        try {
            Object val = ccaGetCurrent != null ? ccaGetCurrent.invoke(c) : ccaCurrentField.get(c);
            return val instanceof String s ? s : "";
        } catch (Throwable ignored) {
            return "";
        }
    }

    public static boolean isApplyingLocal() {
        return Boolean.TRUE.equals(APPLYING_LOCAL.get());
    }

    public static boolean isForceSyncing() {
        return Boolean.TRUE.equals(FORCE_SYNCING.get());
    }

    public static void onPlayerJoin(ServerPlayer player) {
        if (player == null || !WorldLotteryPaths.ready()) {
            return;
        }
        Object c = ccaComponent(player);
        if (c == null) {
            return;
        }
        APPLYING_LOCAL.set(Boolean.TRUE);
        try {
            TitlePaths.ensureDirs();
            LocalTitleStore.PlayerLoad load = LocalTitleStore.get().loadPlayerDetailed(player.getUUID());
            JoinPlan plan = planJoin(load, hasCcaTitles(c));
            if (plan == JoinPlan.KEEP_CCA) {
                if (load != null && load.corrupt()) {
                    HabiLotteryMod.LOGGER.error(
                            "Corrupt title JSON for {}, skipping CCA clear/save",
                            player.getUUID());
                }
                forceResync(player);
                return;
            }
            if (plan == JoinPlan.MIGRATE_CCA) {
                PlayerTitleData migrated = snapshot(c);
                if (!LocalTitleStore.get().savePlayer(player.getUUID(), migrated)) {
                    HabiLotteryMod.LOGGER.error(
                            "Failed migrating CCA titles to local JSON for {}", player.getUUID());
                }
                forceResync(player);
                return;
            }
            PlayerTitleData data = load.data();
            ccaClear.invoke(c);
            if (data != null && data.owned != null) {
                for (String t : data.owned) {
                    if (t != null && !t.isBlank()) {
                        ccaAddNameTag.invoke(c, t);
                    }
                }
            }
            if (data != null && data.current != null && !data.current.isBlank()
                    && data.owned != null && data.owned.contains(data.current)) {
                ccaSetCurrent.invoke(c, data.current);
            }
            PlayerTitleData next = snapshot(c);
            if (load.usedBackup() || data == null || !data.contentEquals(next)) {
                if (!LocalTitleStore.get().savePlayer(player.getUUID(), next)) {
                    HabiLotteryMod.LOGGER.error("Failed saving titles after JOIN apply for {}", player.getUUID());
                }
            }
            forceResync(player);
        } catch (Exception e) {
            HabiLotteryMod.LOGGER.error("title load failed for {}",
                    player.getGameProfile().getName(), e);
        } finally {
            APPLYING_LOCAL.set(Boolean.FALSE);
        }
    }

    public static void persistFromComponent(ServerPlayer player) {
        if (player == null || !WorldLotteryPaths.ready()) return;
        Object c = ccaComponent(player);
        if (c == null) return;
        if (!LocalTitleStore.get().savePlayer(player.getUUID(), snapshot(c))) {
            HabiLotteryMod.LOGGER.error("Title persist failed for {}; restoring committed component", player.getUUID());
            syncCommitted(player);
        }
    }

    /** Apply only the committed store to the component, suppressing persistence callbacks. */
    public static void syncCommitted(ServerPlayer player) {
        if (player == null) return;
        Object c = ccaComponent(player);
        if (c == null) return;
        var load = LocalTitleStore.get().loadPlayerDetailed(player.getUUID());
        if (!load.ok() || load.data() == null) return;
        boolean previous = isApplyingLocal();
        APPLYING_LOCAL.set(true);
        try {
            ccaClear.invoke(c);
            for (String title : load.data().owned) if (title != null && !title.isBlank()) ccaAddNameTag.invoke(c, title);
            ccaSetCurrent.invoke(c, load.data().current);
        } catch (Throwable t) {
            HabiLotteryMod.LOGGER.debug("title syncCommitted failed: {}", t.toString());
        } finally {
            APPLYING_LOCAL.set(previous);
        }
        forceResync(player);
    }

    /**
     * Immediately push the player's title CCA to every client and refresh tab/display-name caches.
     * Safe to call repeatedly; no-ops if CCA is unavailable.
     */
    public static void forceResync(ServerPlayer player) {
        if (player == null || player.hasDisconnected() || Boolean.TRUE.equals(FORCE_SYNCING.get())) {
            return;
        }
        Object c = ccaComponent(player);
        if (c == null) {
            return;
        }
        FORCE_SYNCING.set(Boolean.TRUE);
        try {
            ccaSync.invoke(c);

            MinecraftServer server = player.getServer();
            if (server != null) {
                server.getPlayerList().broadcastAll(new ClientboundPlayerInfoUpdatePacket(
                        EnumSet.of(ClientboundPlayerInfoUpdatePacket.Action.UPDATE_DISPLAY_NAME),
                        List.of(player)));
            }
        } catch (Throwable t) {
            HabiLotteryMod.LOGGER.debug("title forceResync failed for {}: {}",
                    player == null ? "?" : player.getGameProfile().getName(), t.toString());
        } finally {
            FORCE_SYNCING.set(Boolean.FALSE);
        }
    }

    public static boolean grantOnline(ServerPlayer player, String display) {
        if (player == null || !WorldLotteryPaths.ready()) return false;
        if (!LocalTitleStore.get().grant(player.getUUID(), display)) return false;
        syncCommitted(player);
        return true;
    }

    public static boolean grantOffline(UUID uuid, String display) {
        if (uuid == null || !WorldLotteryPaths.ready()) {
            return false;
        }
        return LocalTitleStore.get().grant(uuid, display);
    }

    public static boolean revokeOnline(ServerPlayer player, String display) {
        if (player == null || !WorldLotteryPaths.ready()) return false;
        if (!LocalTitleStore.get().revoke(player.getUUID(), display)) return false;
        syncCommitted(player);
        return true;
    }

    public static boolean revokeOffline(UUID uuid, String display) {
        if (uuid == null || !WorldLotteryPaths.ready()) {
            return false;
        }
        return LocalTitleStore.get().revoke(uuid, display);
    }

    public static boolean setCurrentOnline(ServerPlayer player, String display) {
        if (player == null || !WorldLotteryPaths.ready()) return false;
        if (!LocalTitleStore.get().setCurrent(player.getUUID(), display)) return false;
        syncCommitted(player);
        return true;
    }

    public static boolean setCurrentOffline(UUID uuid, String display) {
        if (uuid == null || !WorldLotteryPaths.ready()) {
            return false;
        }
        return LocalTitleStore.get().setCurrent(uuid, display);
    }

    public static void clearOnline(ServerPlayer player) {
        clearOnlineChecked(player);
    }

    public static boolean clearOnlineChecked(ServerPlayer player) {
        if (player == null || !WorldLotteryPaths.ready()) return false;
        if (!LocalTitleStore.get().clearChecked(player.getUUID())) return false;
        syncCommitted(player);
        return true;
    }

    public static void clearOffline(UUID uuid) {
        if (uuid == null || !WorldLotteryPaths.ready()) {
            return;
        }
        LocalTitleStore.get().clear(uuid);
    }

    static PlayerTitleData snapshot(Object c) {
        PlayerTitleData data = new PlayerTitleData();
        data.version = 1;
        data.owned = new ArrayList<>();
        data.current = "";
        if (c != null) {
            try {
                Object tags = ccaNameTagsField != null ? ccaNameTagsField.get(c) : null;
                if (tags instanceof Collection<?> col) {
                    for (Object item : col) {
                        if (item instanceof String s) data.owned.add(s);
                    }
                }
                Object cur = ccaCurrentField != null ? ccaCurrentField.get(c) : null;
                if (cur instanceof String s) {
                    data.current = s;
                }
            } catch (Throwable ignored) {
            }
        }
        data.updatedAt = System.currentTimeMillis();
        return data;
    }

    enum JoinPlan {
        MIGRATE_CCA,
        APPLY_LOCAL,
        KEEP_CCA
    }

    static JoinPlan planJoin(LocalTitleStore.PlayerLoad load, boolean ccaHasTitles) {
        if (load == null || load.corrupt()) {
            return JoinPlan.KEEP_CCA;
        }
        if (load.missing()) {
            // Non-empty CCA is source of truth; empty CCA must not write an empty JSON.
            return ccaHasTitles ? JoinPlan.MIGRATE_CCA : JoinPlan.KEEP_CCA;
        }
        return JoinPlan.APPLY_LOCAL;
    }

    private static boolean hasCcaTitles(Object c) {
        if (c == null) {
            return false;
        }
        try {
            Object cur = ccaCurrentField != null ? ccaCurrentField.get(c) : null;
            if (cur instanceof String s && !s.isBlank()) {
                return true;
            }
            Object tags = ccaNameTagsField != null ? ccaNameTagsField.get(c) : null;
            return tags instanceof Collection<?> col && !col.isEmpty();
        } catch (Throwable ignored) {
            return false;
        }
    }
}
