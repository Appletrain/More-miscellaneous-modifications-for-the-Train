package com.habitrain.lottery.record;

import com.habitrain.lottery.HabiLotteryMod;
import com.habitrain.lottery.network.MatchRecordNetwork;
import com.habitrain.lottery.storage.WorldLotteryPaths;
import io.wifi.starrailexpress.api.replay.GameReplayData;
import io.wifi.starrailexpress.api.replay.GameReplayManager;
import io.wifi.starrailexpress.api.replay.ReplayEvent;
import net.exmo.sre.record.MatchRecord;
import net.exmo.sre.record.MatchRecordStore;
import net.exmo.sre.record.network.RecordReplayS2CPayload;
import net.minecraft.core.RegistryAccess;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;

import java.util.Optional;
import java.util.concurrent.CompletableFuture;

/** Capture the world root before dispatch to the match-record executor. */
public final class LotteryRecordProvider implements MatchRecordStore.Provider {
    @Override public boolean available() { return WorldLotteryPaths.ready(); }

    @Override public CompletableFuture<Boolean> save(MatchRecord record) {
        var root = WorldLotteryPaths.root();
        return root != null && available() ? LocalMatchRecordStore.saveAsync(root, record) : MatchRecordStore.Provider.super.save(record);
    }

    @Override public CompletableFuture<MatchRecordStore.MatchPage> list(int offset, int limit) {
        var root = WorldLotteryPaths.root();
        return root != null && available() ? LocalMatchRecordStore.listWindowAsync(root, offset, limit) : MatchRecordStore.Provider.super.list(offset, limit);
    }

    @Override public CompletableFuture<Optional<MatchRecord>> load(String id) {
        var root = WorldLotteryPaths.root();
        return root != null && available() ? LocalMatchRecordStore.loadAsync(root, id) : MatchRecordStore.Provider.super.load(id);
    }

    @Override public boolean send(ServerPlayer player, RecordReplayS2CPayload replay) {
        return MatchRecordNetwork.send(player, replay);
    }

    @Override public void reset() { MatchDetailRecorder.reset(); }
    @Override public void beforeBuild(ServerLevel level) {
        try { MatchDetailRecorder.beforeBuildMatchRecord(level); }
        catch (RuntimeException e) { HabiLotteryMod.LOGGER.warn("Could not finalize match details", e); }
    }
    @Override public void enrich(GameReplayData data, MatchRecord record, RegistryAccess access) {
        try { MatchDetailRecorder.enrichBuiltMatchRecord(data, record, access); }
        catch (RuntimeException e) { HabiLotteryMod.LOGGER.warn("Could not append match details", e); }
    }
    @Override public Component timeline(GameReplayManager manager, GameReplayData.ReplayEvent data,
                                         ReplayEvent event, Component text) {
        return MatchReplayEventFormatter.resolveTimelineText(manager, data, event, text);
    }
}
