package com.habitrain.lottery.card;

import com.habitrain.lottery.HabiLotteryMod;
import com.habitrain.lottery.util.FakePlayerGuards;
import io.wifi.starrailexpress.api.SRERole;
import io.wifi.starrailexpress.cca.SREGameWorldComponent;
import io.wifi.starrailexpress.event.OnGameEnd;
import io.wifi.starrailexpress.event.OnGameTrueStarted;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;

import java.util.Collection;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * In-memory shared match cooldown for role cards (all 4 faction cards + self-select card;
 * limit-break cards are excluded).
 *
 * <p>Lifecycle:
 * <ol>
 *   <li>Match 1: player activates a faction or self-select card in the lobby. If the card is
 *       honored at {@code OnGameTrueStarted}, {@link #markCardHonoredInMatch(UUID)} records
 *       the player. Refunded or aborted cards never call this method and never enter cooldown.</li>
 *   <li>Match 1 ends ({@code OnGameEnd}): players recorded in {@link #USED_IN_CURRENT_MATCH}
 *       enter cooldown for {@value #COOLDOWN_MATCHES_AFTER_USE} completed match.</li>
 *   <li>Match 2: while {@link #remainingMatches(UUID)} &gt; 0, all faction cards and self-select
 *       cards are blocked. When Match 2 truly starts ({@code OnGameTrueStarted}), cooldown
 *       players who actually participate in Match 2 are snapshotted.</li>
 *   <li>Match 2 ends ({@code OnGameEnd}): snapshotted participants have their remaining cooldown
 *       decremented by 1, allowing card use again before Match 3. Matches aborted before
 *       {@code OnGameTrueStarted} never populate participants and never clear cooldown.</li>
 *   <li>Server shutdown ({@code SERVER_STOPPING}): {@link #clear()} resets all runtime state.</li>
 * </ol>
 */
public final class CardUseCooldowns {
    public static final int COOLDOWN_MATCHES_AFTER_USE = 1;

    private static final Map<UUID, Integer> COOLDOWN_MATCHES = new ConcurrentHashMap<>();
    private static final Set<UUID> USED_IN_CURRENT_MATCH = ConcurrentHashMap.newKeySet();
    private static final Set<UUID> COOLDOWN_PARTICIPANTS_IN_CURRENT_MATCH = ConcurrentHashMap.newKeySet();
    private static final AtomicBoolean REGISTERED = new AtomicBoolean();

    private CardUseCooldowns() {
    }

    public static void register() {
        if (!REGISTERED.compareAndSet(false, true)) {
            return;
        }
        OnGameTrueStarted.EVENT.register(CardUseCooldowns::onGameTrueStarted);
        OnGameEnd.EVENT.register((level, game) -> onGameEnd());
        HabiLotteryMod.LOGGER.info("Registered shared role-card match cooldown hook");
    }

    /** Remaining full matches the player must participate in before using another role card. */
    public static int remainingMatches(UUID player) {
        if (player == null) {
            return 0;
        }
        return Math.max(0, COOLDOWN_MATCHES.getOrDefault(player, 0));
    }

    public static boolean isOnCooldown(UUID player) {
        return remainingMatches(player) > 0;
    }

    /**
     * Records that a faction or self-select card was honored (not refunded) when a match truly
     * started. Cooldown takes effect once that match ends.
     */
    public static synchronized void markCardHonoredInMatch(UUID player) {
        if (player != null) {
            USED_IN_CURRENT_MATCH.add(player);
        }
    }

    /**
     * Snapshots players currently on cooldown who are real participants in the match that just
     * truly started. Safe regardless of listener order with {@link #markCardHonoredInMatch(UUID)}
     * because current-match card users do not enter {@link #COOLDOWN_MATCHES} until
     * {@link #onGameEnd()}.
     */
    public static synchronized void recordMatchParticipants(Collection<UUID> participants) {
        COOLDOWN_PARTICIPANTS_IN_CURRENT_MATCH.clear();
        if (participants == null || participants.isEmpty()) {
            return;
        }
        for (UUID uid : participants) {
            if (uid != null && COOLDOWN_MATCHES.getOrDefault(uid, 0) > 0) {
                COOLDOWN_PARTICIPANTS_IN_CURRENT_MATCH.add(uid);
            }
        }
    }

    /**
     * Settles match end: first decrements cooldown for players who participated in this match
     * while already on cooldown, then puts players whose card was honored in this match into
     * cooldown. Aborted matches before {@code OnGameTrueStarted} leave both sets empty.
     */
    public static synchronized void onGameEnd() {
        for (UUID uid : COOLDOWN_PARTICIPANTS_IN_CURRENT_MATCH) {
            COOLDOWN_MATCHES.compute(uid, (k, remaining) -> {
                if (remaining == null || remaining <= 1) {
                    return null;
                }
                return remaining - 1;
            });
        }
        COOLDOWN_PARTICIPANTS_IN_CURRENT_MATCH.clear();

        for (UUID uid : USED_IN_CURRENT_MATCH) {
            COOLDOWN_MATCHES.merge(uid, COOLDOWN_MATCHES_AFTER_USE, Math::max);
        }
        USED_IN_CURRENT_MATCH.clear();
    }

    /** Clears all in-memory cooldown state on server shutdown or test reset. */
    public static synchronized void clear() {
        COOLDOWN_MATCHES.clear();
        USED_IN_CURRENT_MATCH.clear();
        COOLDOWN_PARTICIPANTS_IN_CURRENT_MATCH.clear();
    }

    private static void onGameTrueStarted(ServerLevel level) {
        if (level == null) {
            return;
        }
        Set<UUID> participants = new HashSet<>();
        try {
            SREGameWorldComponent game = SREGameWorldComponent.KEY.maybeGet(level).orElse(null);
            if (game != null && game.getRoles() != null) {
                for (Map.Entry<UUID, SRERole> entry : game.getRoles().entrySet()) {
                    UUID uid = entry.getKey();
                    if (uid == null || entry.getValue() == null) {
                        continue;
                    }
                    if (level.getPlayerByUUID(uid) instanceof ServerPlayer sp
                            && !sp.hasDisconnected()
                            && !FakePlayerGuards.isFakePlayer(sp)) {
                        participants.add(uid);
                    }
                }
            }
        } catch (RuntimeException e) {
            HabiLotteryMod.LOGGER.error("Failed collecting match participants for role-card cooldown", e);
        }
        recordMatchParticipants(participants);
    }
}
