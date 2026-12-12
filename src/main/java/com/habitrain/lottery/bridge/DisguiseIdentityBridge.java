package com.habitrain.lottery.bridge;

import io.wifi.starrailexpress.SRE;
import io.wifi.starrailexpress.api.SRERole;
import io.wifi.starrailexpress.api.TMMRoles;
import io.wifi.starrailexpress.cca.SREGameWorldComponent;
import io.wifi.starrailexpress.cca.SREPlayerPsychoComponent;
import io.wifi.starrailexpress.game.roles.SpecialGameModeRoles;
import net.fabricmc.api.EnvType;
import net.fabricmc.api.Environment;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import org.agmas.noellesroles.game.roles.killer.embalmer.EmbalmerPlayerComponent;
import org.agmas.noellesroles.game.roles.killer.morphling.MorphlingPlayerComponent;
import org.agmas.noellesroles.game.roles.killer.skincrawler.SkincrawlerPlayerComponent;
import org.agmas.noellesroles.game.roles.neutral.amon.AmonPlayerComponent;
import org.agmas.noellesroles.init.ModEffects;
import org.agmas.noellesroles.utils.RoleUtils;
import pro.fazeclan.river.stupid_express.modifier.split_personality.cca.SkinSplitPersonalityComponent;

import java.lang.reflect.Field;
import java.util.UUID;

/**
 * Resolves the effective visual identity of a player across disguise, morph, skin-swap,
 * and anonymous fixed-skin mechanics so personal lottery cosmetics never leak real
 * identities during an active match ({@code I-13}).
 *
 * <p>The outer class is strictly dedicated-server safe; all client-only rendering hooks
 * live inside {@link Client}.
 */
public final class DisguiseIdentityBridge {

    public enum Kind {
        /** Render or apply the subject's own cosmetics. */
        SELF,
        /** Subject visually appears as another real player ({@link Resolution#targetUuid()}). */
        DISGUISED_AS,
        /** Subject wears an anonymous / fixed role skin; hide all personal cosmetics. */
        HIDDEN_ANONYMOUS
    }

    public record Resolution(Kind kind, UUID targetUuid, boolean psychoMode) {
        private static final Resolution SELF_INSTANCE = new Resolution(Kind.SELF, null, false);
        private static final Resolution HIDDEN_INSTANCE = new Resolution(Kind.HIDDEN_ANONYMOUS, null, false);
        private static final Resolution PSYCHO_INSTANCE = new Resolution(Kind.HIDDEN_ANONYMOUS, null, true);

        public Resolution(Kind kind, UUID targetUuid) {
            this(kind, targetUuid, false);
        }

        public static Resolution self() {
            return SELF_INSTANCE;
        }

        public static Resolution hidden() {
            return HIDDEN_INSTANCE;
        }

        /**
         * Active psycho mode: body/non-bat cosmetics stay anonymous ({@link Kind#HIDDEN_ANONYMOUS}),
         * while {@code "bat"} skins remain enabled because bats are specifically granted by psycho mode.
         */
        public static Resolution psycho() {
            return PSYCHO_INSTANCE;
        }

        public static Resolution disguisedAs(UUID targetUuid) {
            return targetUuid == null ? SELF_INSTANCE : new Resolution(Kind.DISGUISED_AS, targetUuid, false);
        }

        public boolean allowsOwnSkinFor(String skinType) {
            return kind == Kind.SELF || (psychoMode && "bat".equals(skinType));
        }
    }

    private static final Field AMON_DISGUISE_FIELD = findAmonDisguiseField();
    private static final ThreadLocal<java.util.IdentityHashMap<net.minecraft.world.level.Level, java.util.Map<UUID, UUID>>> SERVER_EMBALMER_BATCH =
            new ThreadLocal<>();

    private DisguiseIdentityBridge() {
    }

    /** Begins a single-tick server batch so embalmer masquerade swap maps are scanned once per level instead of O(N²). */
    public static void beginServerBatch() {
        SERVER_EMBALMER_BATCH.set(new java.util.IdentityHashMap<>(4));
    }

    /** Ends the single-tick server batch started by {@link #beginServerBatch()}. */
    public static void endServerBatch() {
        SERVER_EMBALMER_BATCH.remove();
    }

    private static Field findAmonDisguiseField() {
        try {
            Field f = AmonPlayerComponent.class.getDeclaredField("disguiseTarget");
            f.setAccessible(true);
            return f;
        } catch (ReflectiveOperationException | RuntimeException | LinkageError ignored) {
            return null;
        }
    }

    /**
     * Resolves a player's displayed identity on the logical server (e.g. thrown grenade
     * skin inheritance and explosion impact effects).
     */
    public static Resolution resolveServer(Player subject) {
        if (subject == null || subject.level() == null) {
            return Resolution.self();
        }
        try {
            if (SRE.isLobby) {
                return Resolution.self();
            }
            SREGameWorldComponent game = SREGameWorldComponent.KEY.getNullable(subject.level());
            if (game == null || game.gameStatus == SREGameWorldComponent.GameStatus.INACTIVE) {
                return Resolution.self();
            }
            if (subject.hasEffect(ModEffects.DISGUISE)) {
                return Resolution.hidden();
            }
            SREPlayerPsychoComponent psycho = SREPlayerPsychoComponent.KEY.getNullable(subject);
            if (psycho != null && psycho.psychoTicks > 0) {
                return Resolution.psycho();
            }
            if (RoleUtils.isPlayerTheJob(subject, TMMRoles.LOOSE_END)
                    || RoleUtils.isPlayerTheJob(subject, SpecialGameModeRoles.SUPER_LOOSE_END)) {
                return Resolution.hidden();
            }
            SRERole role = game.getRole(subject);
            if (role != null
                    && (role.getNormalSkin(subject, false) != null || role.getNormalSkin(subject, true) != null)) {
                return Resolution.hidden();
            }
            var worldModifiers = org.agmas.harpymodloader.component.WorldModifierComponent.KEY.getNullable(subject.level());
            if (worldModifiers != null
                    && worldModifiers.isModifier(subject, pro.fazeclan.river.stupid_express.constants.SEModifiers.JEB_)) {
                return Resolution.hidden();
            }

            UUID target = resolveServerDisguiseTarget(subject);
            if (target != null && !target.equals(subject.getUUID())) {
                return Resolution.disguisedAs(target);
            }
        } catch (RuntimeException | LinkageError ignored) {
            // Upstream component unavailable: keep gameplay running without crashing.
        }
        return Resolution.self();
    }

    private static UUID resolveServerDisguiseTarget(Player subject) {
        SkinSplitPersonalityComponent split = SkinSplitPersonalityComponent.KEY.getNullable(subject);
        if (split != null && split.getSkinToAppearAs() != null) {
            return split.getSkinToAppearAs();
        }
        MorphlingPlayerComponent morph = MorphlingPlayerComponent.KEY.getNullable(subject);
        if (morph != null && morph.getMorphTicks() > 0 && morph.disguise != null) {
            return morph.disguise;
        }
        UUID embalmerSwap = resolveEmbalmerSwap(subject);
        if (embalmerSwap != null) {
            return embalmerSwap;
        }
        SkincrawlerPlayerComponent skincrawler = SkincrawlerPlayerComponent.KEY.getNullable(subject);
        if (skincrawler != null && skincrawler.stolenSkin != null) {
            return skincrawler.stolenSkin;
        }
        if (AMON_DISGUISE_FIELD != null) {
            AmonPlayerComponent amon = AmonPlayerComponent.KEY.getNullable(subject);
            if (amon != null) {
                try {
                    Object raw = AMON_DISGUISE_FIELD.get(amon);
                    if (raw instanceof UUID hostUuid) {
                        return hostUuid;
                    }
                } catch (IllegalAccessException ignored) {
                }
            }
        }
        return null;
    }

    private static UUID resolveEmbalmerSwap(Player subject) {
        net.minecraft.world.level.Level level = subject.level();
        var batch = SERVER_EMBALMER_BATCH.get();
        if (batch != null) {
            java.util.Map<UUID, UUID> swaps = batch.get(level);
            if (swaps == null) {
                swaps = buildLevelEmbalmerSwaps(level);
                batch.put(level, swaps);
            }
            return swaps.get(subject.getUUID());
        }
        for (Player candidate : level.players()) {
            EmbalmerPlayerComponent embalmer = EmbalmerPlayerComponent.KEY.getNullable(candidate);
            if (embalmer != null
                    && embalmer.masqueradeActive
                    && embalmer.masqueradeTicksLeft > 0
                    && embalmer.skinSwaps != null) {
                UUID swapped = embalmer.skinSwaps.get(subject.getUUID());
                if (swapped != null) {
                    return swapped;
                }
            }
        }
        return null;
    }

    private static java.util.Map<UUID, UUID> buildLevelEmbalmerSwaps(net.minecraft.world.level.Level level) {
        java.util.Map<UUID, UUID> merged = null;
        for (Player candidate : level.players()) {
            EmbalmerPlayerComponent embalmer = EmbalmerPlayerComponent.KEY.getNullable(candidate);
            if (embalmer != null
                    && embalmer.masqueradeActive
                    && embalmer.masqueradeTicksLeft > 0
                    && embalmer.skinSwaps != null
                    && !embalmer.skinSwaps.isEmpty()) {
                if (merged == null) {
                    merged = new java.util.HashMap<>();
                }
                for (var entry : embalmer.skinSwaps.entrySet()) {
                    if (entry.getKey() != null && entry.getValue() != null) {
                        merged.putIfAbsent(entry.getKey(), entry.getValue());
                    }
                }
            }
        }
        return merged == null ? java.util.Map.of() : merged;
    }

    /**
     * Resolves the visual identity of a player carrying the {@code jeb_} shuffle modifier.
     *
     * <p>When {@code hasJeb} is {@code true}, a missing/unpopulated shuffle target returns
     * {@link Resolution#hidden()} instead of {@link Resolution#self()} so personal cosmetics
     * never leak during the initial 0-5s entry window or before skin caches populate. If the
     * shuffle explicitly rolled {@code subjectUuid}, {@link Resolution#self()} matches the
     * rolled body skin; any other target resolves to {@link Resolution#disguisedAs(UUID)}.</p>
     *
     * @return non-null resolution when {@code hasJeb} is {@code true}, or {@code null} otherwise
     */
    static Resolution resolveJebTarget(boolean hasJeb, UUID subjectUuid, UUID shuffledTargetUuid) {
        if (!hasJeb) {
            return null;
        }
        if (shuffledTargetUuid == null) {
            return Resolution.hidden();
        }
        if (shuffledTargetUuid.equals(subjectUuid)) {
            return Resolution.self();
        }
        return Resolution.disguisedAs(shuffledTargetUuid);
    }

    @Environment(EnvType.CLIENT)
    public static final class Client {
        private Client() {
        }

        public static Resolution resolve(LivingEntity entity) {
            if (!(entity instanceof net.minecraft.client.player.AbstractClientPlayer player)) {
                return Resolution.self();
            }
            if (isLobby()) {
                return Resolution.self();
            }
            if (hasDisguiseEffect(player)) {
                return Resolution.hidden();
            }
            if (isPsycho(player)) {
                return Resolution.psycho();
            }
            if (isConcealedByFixedSkin(player)) {
                return Resolution.hidden();
            }
            Resolution jebResolution = resolveJeb(player);
            if (jebResolution != null) {
                return jebResolution;
            }
            UUID ownerUuid = resolveDisplayedOwner(player);
            if (ownerUuid != null && !ownerUuid.equals(player.getUUID())) {
                return Resolution.disguisedAs(ownerUuid);
            }
            return Resolution.self();
        }

        private static boolean isLobby() {
            try {
                return SRE.isLobby || io.wifi.starrailexpress.client.SREClient.isInLobby;
            } catch (RuntimeException | LinkageError ignored) {
                return false;
            }
        }

        private static boolean hasDisguiseEffect(net.minecraft.client.player.AbstractClientPlayer player) {
            try {
                return player.hasEffect(ModEffects.DISGUISE);
            } catch (RuntimeException | LinkageError ignored) {
                return false;
            }
        }

        private static boolean isPsycho(net.minecraft.client.player.AbstractClientPlayer player) {
            try {
                return io.wifi.starrailexpress.client.SREClient.PLAYER_PSYCHO_CACHE
                        .getOrDefault(player.getUUID(), false);
            } catch (RuntimeException | LinkageError ignored) {
                return false;
            }
        }

        private static boolean isConcealedByFixedSkin(net.minecraft.client.player.AbstractClientPlayer player) {
            try {
                if (io.wifi.starrailexpress.client.SREClient.getLooseEndPenalty()) {
                    return true;
                }
                if (player.level() != null
                        && (RoleUtils.isPlayerTheJob(player, TMMRoles.LOOSE_END)
                        || RoleUtils.isPlayerTheJob(player, SpecialGameModeRoles.SUPER_LOOSE_END))) {
                    return true;
                }
                if (io.wifi.starrailexpress.client.SREClient.gameComponent != null) {
                    SRERole role = io.wifi.starrailexpress.client.SREClient.gameComponent.getRole(player.getUUID());
                    if (role != null) {
                        boolean slim = player.getSkin().model() == net.minecraft.client.resources.PlayerSkin.Model.SLIM;
                        if (role.getNormalSkin(player, slim) != null) {
                            return true;
                        }
                    }
                }
            } catch (RuntimeException | LinkageError ignored) {
            }
            return false;
        }

        private static Resolution resolveJeb(net.minecraft.client.player.AbstractClientPlayer player) {
            try {
                var level = player.level();
                if (level == null) {
                    return null;
                }
                var worldModifiers = org.agmas.harpymodloader.component.WorldModifierComponent.KEY.getNullable(level);
                if (worldModifiers == null
                        || !worldModifiers.isModifier(player, pro.fazeclan.river.stupid_express.constants.SEModifiers.JEB_)) {
                    return null;
                }
                var cache = org.agmas.noellesroles.client.NoellesrolesClient.JEB_SHUFFLED_PLAYER_ENTRIES_CACHE;
                UUID shuffledTarget = cache == null ? null : cache.get(player.getUUID());
                return resolveJebTarget(true, player.getUUID(), shuffledTarget);
            } catch (RuntimeException | LinkageError ignored) {
                return null;
            }
        }

        private static UUID resolveDisplayedOwner(net.minecraft.client.player.AbstractClientPlayer player) {
            try {
                return io.wifi.starrailexpress.hat.HatEquipmentApi.resolveDisplayedOwnerUuid(player);
            } catch (RuntimeException | LinkageError ignored) {
                return null;
            }
        }
    }
}
