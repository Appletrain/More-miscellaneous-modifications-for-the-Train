package com.habitrain.lottery.client.record;

import com.habitrain.core.api.client.replay.MatchReplayClientApi;
import net.minecraft.client.gui.screens.Screen;
import org.jetbrains.annotations.Nullable;

/** Client-only adapter to the Core replay API. No table or screen references survive a poll. */
public final class MatchReplayTableBridge {
    private static volatile @Nullable NearbyTableState testOverrideState;

    static void setTestOverrideState(@Nullable NearbyTableState state) {
        testOverrideState = state;
    }

    public record NearbyTableState(
            String roundId,
            String mapName,
            double currentTick,
            int durationTicks,
            float speed,
            boolean paused,
            boolean preparing,
            boolean finishedHold,
            String followPlayerUuid,
            String followPlayerName,
            boolean killCloseupEnabled,
            boolean roofCutaway,
            double distanceBlocks
    ) {
        public double progress() {
            return durationTicks <= 0 ? 0.0 : Math.clamp(currentTick / (double) durationTicks, 0.0, 1.0);
        }

        public boolean hasFollowPlayer() {
            return followPlayerUuid != null && !followPlayerUuid.isEmpty();
        }
    }

    private MatchReplayTableBridge() {}

    public static Screen openReplay(Screen parent, String matchId, boolean export) {
        return MatchReplayClientApi.open(parent, matchId, export);
    }

    public static @Nullable NearbyTableState pollNearbyTable() {
        var override = testOverrideState;
        if (override != null) return override;
        var info = MatchReplayClientApi.nearbyTable();
        if (info == null || info.roundId().isEmpty()) return null;
        return new NearbyTableState(info.roundId(), info.mapName(),
                Double.isFinite(info.currentTick()) ? info.currentTick() : 0, info.durationTicks(),
                Float.isFinite(info.speed()) ? info.speed() : 1, info.paused(), info.preparing(),
                info.finishedHold(), info.followPlayerUuid() == null ? "" : info.followPlayerUuid().toString(),
                info.followPlayerName(), info.killCloseupEnabled(), info.roofCutaway(),
                Double.isFinite(info.distanceBlocks()) ? info.distanceBlocks() : 0);
    }

    public static boolean control(String action, double numericArg, @Nullable String uuidArg, boolean flagArg) {
        return MatchReplayClientApi.controlNearbyTable(action, numericArg, uuidArg, flagArg);
    }

    public static @Nullable Screen openNearbyTableExport(Screen parent) {
        return MatchReplayClientApi.openNearbyTableExport(parent);
    }

    public static @Nullable Screen openNearbyTablePreview(Screen parent) {
        return MatchReplayClientApi.openNearbyTablePreview(parent);
    }
}
