package com.habitrain.lottery.client;

import com.habitrain.lottery.api.skin.client.asset.AssetScopeKind;
import com.habitrain.lottery.api.skin.client.asset.ScopeToken;
import com.habitrain.lottery.client.asset.SkinAssetRuntime;
import com.habitrain.lottery.client.gui.CardGuiGameState;
import com.habitrain.lottery.skin.MatchSkinManifestNetwork;
import net.fabricmc.api.EnvType;
import net.fabricmc.api.Environment;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.multiplayer.ClientPacketListener;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Client-side receiver for {@link MatchSkinManifestNetwork.MatchSkinManifestS2CPayload}.
 *
 * <p>Acquires the {@link AssetScopeKind#MATCH} scope immediately when the server enters
 * {@code STARTING} (3-second fade-in window), releases extra lobby scopes, applies mid-match
 * incremental deltas, and releases the match scope when the round returns to lobby or disconnects.</p>
 */
@Environment(EnvType.CLIENT)
public final class MatchSkinClientBridge {
    private static final AtomicBoolean REGISTERED = new AtomicBoolean();
    private static final Set<String> CURRENT_MATCH_ENTRIES = new LinkedHashSet<>();
    private static int currentMatchEpoch = -1;
    private static ScopeToken matchScopeToken;
    private static boolean wasInMatch;

    private MatchSkinClientBridge() {
    }

    public static void register() {
        if (!REGISTERED.compareAndSet(false, true)) {
            return;
        }
        ClientPlayNetworking.registerGlobalReceiver(
                MatchSkinManifestNetwork.MatchSkinManifestS2CPayload.TYPE,
                (payload, ctx) -> {
                    ClientPacketListener originConn = ctx.player() == null ? null : ctx.player().connection;
                    ctx.client().execute(() -> {
                        if (originConn != null && ctx.client().getConnection() != originConn) {
                            return;
                        }
                        applyManifest(payload.matchEpoch(), payload.skinEntries(), payload.replace());
                    });
                });

        ClientTickEvents.END_CLIENT_TICK.register(client -> {
            if (client.level == null) {
                if (matchScopeToken != null || wasInMatch) {
                    releaseMatchScope();
                }
                wasInMatch = false;
                return;
            }
            boolean inMatch = CardGuiGameState.gameActiveOrStarting();
            if (wasInMatch && !inMatch) {
                // Client-side safety net: release MATCH scope back to LRU if server did not send clear packet.
                releaseMatchScope();
            }
            wasInMatch = inMatch;
        });

        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> {
            releaseMatchScope();
            wasInMatch = false;
        });
    }

    static void applyManifest(int epoch, List<String> entries, boolean replace) {
        if (replace) {
            currentMatchEpoch = epoch;
            CURRENT_MATCH_ENTRIES.clear();
            if (entries != null) {
                CURRENT_MATCH_ENTRIES.addAll(entries);
            }
            if (!CURRENT_MATCH_ENTRIES.isEmpty()) {
                SkinAssetRuntime.releaseLobbyScope();
            }
        } else {
            if (currentMatchEpoch >= 0 && epoch != currentMatchEpoch) {
                return;
            }
            if (entries == null || entries.isEmpty()) {
                return;
            }
            if (!CURRENT_MATCH_ENTRIES.addAll(entries)) {
                return;
            }
        }

        ScopeToken next = CURRENT_MATCH_ENTRIES.isEmpty()
                ? null
                : SkinAssetRuntime.acquireScope(AssetScopeKind.MATCH, CURRENT_MATCH_ENTRIES);
        ScopeToken prev = matchScopeToken;
        matchScopeToken = next;
        if (prev != null) {
            prev.release();
        }
    }

    public static void releaseMatchScope() {
        currentMatchEpoch = -1;
        CURRENT_MATCH_ENTRIES.clear();
        ScopeToken prev = matchScopeToken;
        matchScopeToken = null;
        if (prev != null) {
            prev.release();
        }
    }
}
