package com.habitrain.lottery.client.record;

import com.habitrain.core.api.client.replay.MatchReplayClientApi;
import net.minecraft.client.gui.screens.Screen;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class MatchReplayTableBridgeTest {
    @Test
    void nearbyTableStateComputesClampedProgressAndFollowPresence() {
        var playing = new MatchReplayTableBridge.NearbyTableState(
                "134142b4-3b6f-4aa1-b4bd-db01e433403c", "Express", 300.0, 1200,
                2.0f, false, false, false, "00000000-0000-0000-0000-000000000001", "Alice",
                false, true, 6.5);
        assertEquals(0.25, playing.progress(), 1e-6);
        assertTrue(playing.hasFollowPlayer());

        var clamped = new MatchReplayTableBridge.NearbyTableState(
                "id", "Map", 9999.0, 100, 1.0f, true, false, true, "", "", false, true, 4.0);
        assertEquals(1.0, clamped.progress(), 1e-6);
        assertFalse(clamped.hasFollowPlayer());

        var zeroDur = new MatchReplayTableBridge.NearbyTableState(
                "id", "Map", 10.0, 0, 1.0f, false, true, false, null, "", false, true, 2.0);
        assertEquals(0.0, zeroDur.progress(), 1e-6);
        assertFalse(zeroDur.hasFollowPlayer());
    }

    @Test
    void unboundTableReturnsNoStateOrControls() {
        assertNull(MatchReplayTableBridge.pollNearbyTable());
        assertFalse(MatchReplayTableBridge.control("TOGGLE_PAUSE", 0.0, null, false));
        assertNull(MatchReplayTableBridge.openNearbyTableExport(null));
        assertNull(MatchReplayTableBridge.openNearbyTablePreview(null));
    }

    @Test
    void nearbyTableAndControlsUseTheLiveCoreBridge() {
        var uuid = java.util.UUID.randomUUID();
        MatchReplayClientApi.installNearbyTableBridge(new MatchReplayClientApi.NearbyTableBridge() {
            @Override public MatchReplayClientApi.NearbyTableInfo nearestActiveTable(double distance) {
                assertEquals(16, distance);
                return new MatchReplayClientApi.NearbyTableInfo(net.minecraft.core.BlockPos.ZERO,
                        "round", "Express", 80, 100, 1, false, false, false, uuid, "Alice", true, false, 4);
            }

            @Override public boolean controlNearestTable(double distance, String action, double arg,
                                                         java.util.UUID target, boolean flag) {
                return distance == 16 && action.equals("follow") && uuid.equals(target) && flag;
            }

            @Override public Screen openNearbyTableExport(Screen parent, double distance) { return parent; }
            @Override public Screen openNearbyTablePreview(Screen parent, double distance) { return parent; }
        });
        try {
            var view = MatchReplayTableBridge.pollNearbyTable();
            assertNotNull(view);
            assertEquals("round", view.roundId());
            assertEquals(uuid.toString(), view.followPlayerUuid());
            assertEquals(0.8, view.progress());
            assertTrue(MatchReplayTableBridge.control("follow", 0, uuid.toString(), true));
        } finally {
            MatchReplayClientApi.installNearbyTableBridge(null);
        }
        assertNull(MatchReplayTableBridge.pollNearbyTable());
    }
}
